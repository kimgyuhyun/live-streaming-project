# 이슈 #74 — 같은 충전·후원 요청을 다시 보내도 한 번만 처리된다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/74
> PRD: `docs/result/prd/donation.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 결정

- **PRD D2(요청 기록 테이블)** — `point_request`, `(member_id, request_key)` 유니크. 선점(짧은 트랜잭션, `PROCESSING`, 만료 30초) → 본 처리(돈 이동 + `DONE`·응답이 한 트랜잭션) → 업무 오류(`BusinessException`)면 실패 응답을 짧은 트랜잭션으로 `DONE` 저장, 그 밖의 예외는 저장하지 않는다. 선점·본 처리·실패 저장은 서로 다른 클래스(같은 클래스 안 호출은 트랜잭션 경계가 생기지 않는다).
- **D2 유니크 위반 분기** — 지문이 다르면 422 `POINT_REQUEST_KEY_REUSED`, `DONE`이면 저장한 상태 코드·본문 재생, 만료 전 `PROCESSING`이면 409 `POINT_REQUEST_IN_PROGRESS` + `Retry-After: 1`, 만료 뒤면 `UPDATE ... WHERE status = 'PROCESSING' AND lease_until < SYSTIMESTAMP`로 넘겨받아(1행일 때만) 처리한다.
- **작은 결정** — 충전·후원 POST만 `Idempotency-Key` 필수. 오류 코드 `POINT_REQUEST_KEY_REQUIRED`(400)·`POINT_REQUEST_IN_PROGRESS`(409)·`POINT_REQUEST_KEY_REUSED`(422). 요청 기록 지우기는 1시간마다 Redis 잠금을 잡은 한 대만 `created_at < 지금 − 24시간`을 1,000행씩. 스케줄러 스레드 `spring.task.scheduling.pool.size: 4`. 색인 `point_request(created_at)`.
- **작은 결정(테스트)** — 같은 요청 재현은 `@SpringBootTest` + Testcontainers Oracle + 스레드 100개, 테스트 트랜잭션 없이(`defect-repro`). 서버 2개 확인은 #81 측정에서.
- **횟수 제한(D2 순서 2)은 #76** 이다. 이 이슈에서는 선점 → 본 처리 → 실패 저장만 만든다.

### DB

`V13__create_point_request.sql`

```sql
CREATE TABLE point_request (
    id              NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    member_id       NUMBER             NOT NULL,
    request_key     VARCHAR2(36)       NOT NULL,   -- 소문자로 맞춘 UUID 문자열
    kind            VARCHAR2(10)       NOT NULL,   -- CHARGE · DONATION
    fingerprint     CHAR(64)           NOT NULL,   -- SHA-256 16진수
    status          VARCHAR2(10)       NOT NULL,   -- PROCESSING · DONE
    lease_until     TIMESTAMP          NOT NULL,
    response_status NUMBER(3),
    response_body   VARCHAR2(1000 CHAR),
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT uk_point_request_key UNIQUE (member_id, request_key),   -- member_id 외래 키 색인을 겸한다
    CONSTRAINT fk_point_request_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT ck_point_request_kind CHECK (kind IN ('CHARGE', 'DONATION')),
    CONSTRAINT ck_point_request_status CHECK (status IN ('PROCESSING', 'DONE'))
);
CREATE INDEX idx_point_request_created ON point_request (created_at);
```

시각은 모두 DB의 `SYSTIMESTAMP`로 잰다(서버 2대의 시계가 어긋나도 만료 판정이 같다).

### 백엔드 타입 (`com.livestream.donation`)

```java
public enum PointRequestKind { CHARGE, DONATION }

// 선점에 쓰는 값 묶음
public record PointRequestCommand(long memberId, String requestKey, PointRequestKind kind, String fingerprint) {}

// 돌려줄(또는 재생할) 응답. body는 JSON 문자열 그대로
public record StoredResponse(int status, String body) {}

// point_request 한 행을 읽은 것. expired = lease_until < SYSTIMESTAMP (DB가 계산)
public record PointRequest(String fingerprint, String status, boolean expired,
                           Integer responseStatus, String responseBody) {}

// 키 검사. UUID 형식(8-4-4-4-12 16진수)이 아니거나 null·빈 값이면 BusinessException(POINT_REQUEST_KEY_REQUIRED).
// 돌려주는 값은 소문자로 맞춘 키
public final class PointRequestKeys {
    public static String require(String header);
}

// 지문 = SHA-256(경로 + "\n" + 정규화한 본문) 16진수 64자
public final class RequestFingerprint {
    public static String of(String path, String canonicalBody);
}

public record ChargeRequest(long amount) {
    public String canonical();            // "amount=1000"
}
public record DonationRequest(long amount, String message) {
    public String canonical();            // "amount=300\nmessage=" + MessageText.normalize(message ?? "")
}
```

```java
// 1. 선점 — 짧은 트랜잭션
@Component
class PointRequestClaimer {
    // 비어 있으면 처리권을 얻었다(새로 INSERT했거나 만료된 PROCESSING을 넘겨받음). 값이 있으면 재생할 응답.
    // 지문이 다르면 BusinessException(POINT_REQUEST_KEY_REUSED),
    // 만료 전 PROCESSING(또는 넘겨받기 UPDATE가 0행)이면 RetryLaterException(POINT_REQUEST_IN_PROGRESS, 1)
    @Transactional
    Optional<StoredResponse> claim(PointRequestCommand command);
}

// 2. 본 처리 — 돈 이동과 DONE·201 응답 저장이 한 트랜잭션
@Component
class PointRequestCompleter {
    @Transactional
    StoredResponse complete(long memberId, String requestKey, Supplier<?> work);   // work 결과를 JSON으로 저장·반환(201)
}

// 3. 실패 저장 — 짧은 트랜잭션
@Component
class PointRequestFailureRecorder {
    @Transactional
    StoredResponse record(long memberId, String requestKey, BusinessException failure); // {code, message}와 그 상태 코드
}

// 흐름(트랜잭션 없음): claim → (처리권이면) complete → BusinessException이면 record. 그 밖의 예외는 그대로 던진다
@Service
public class PointRequestGuard {
    public StoredResponse handle(PointRequestCommand command, Supplier<?> work);
}

// 요청 기록 지우기. Redis 잠금 point-request:purge:lock(SET NX, 50분 만료, 풀지 않음)을 잡은 한 대만
// created_at < SYSTIMESTAMP - 24시간을 1,000행씩(한 번에 한 트랜잭션) 지운다.
// 잠금을 못 잡으면 OptionalLong.empty(), 잡았으면 지운 행 수
@Component
class PointRequestPurger {
    OptionalLong purge();
}

// 1시간마다 purge(). app.scheduling.enabled=false면 띄우지 않는다(BroadcastReconciler와 같은 모양)
@Configuration @EnableScheduling @ConditionalOnProperty(...)
class PointRequestPurgeScheduler { @Scheduled(fixedRate = 1, timeUnit = HOURS) void run(); }
```

```java
@Mapper
public interface PointRequestMapper {
    void insertProcessing(PointRequestCommand command);           // 유니크 위반이면 DuplicateKeyException
    Optional<PointRequest> findByKey(@Param("memberId") long memberId, @Param("requestKey") String requestKey);
    int takeOverExpired(@Param("memberId") long memberId, @Param("requestKey") String requestKey);   // 1이면 넘겨받음
    int markDone(@Param("memberId") long memberId, @Param("requestKey") String requestKey,
                 @Param("responseStatus") int responseStatus, @Param("responseBody") String responseBody);
    int deleteOlderThanDayBatch();                                // ROWNUM <= 1000
}
```

컨트롤러(응답은 `StoredResponse`를 그대로 — 첫 응답과 재생이 같은 바이트다):

```java
@PostMapping("/api/me/points/charges")
ResponseEntity<String> charge(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                              @RequestBody ChargeRequest request, @AuthenticationPrincipal LoginMember loginMember);

@PostMapping("/api/channels/{channelId}/donations")
ResponseEntity<String> donate(@PathVariable long channelId,
                              @RequestHeader(name = "Idempotency-Key", required = false) String key,
                              @RequestBody DonationRequest request, @AuthenticationPrincipal LoginMember loginMember);
```

`PointService.charge(memberId, amount)`·`DonationService.donate(memberId, channelId, amount, message)`는 바꾸지 않는다. `@Transactional`(REQUIRED)이라 `PointRequestCompleter`의 트랜잭션에 합류한다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP | 문구 |
| ---- | --------- | ---- | ---- |
| 키 없음 · 빈 값 · UUID 형식 아님 | `POINT_REQUEST_KEY_REQUIRED` | 400 | 잘못된 요청입니다. 다시 시도해 주세요 |
| 같은 키, 다른 경로·본문(지문 다름) | `POINT_REQUEST_KEY_REUSED` | 422 | 이미 처리한 요청과 내용이 다릅니다. 다시 시도해 주세요 |
| 같은 키, 처음 요청이 아직 처리 중(만료 전) | `POINT_REQUEST_IN_PROGRESS` + `Retry-After: 1` | 409 | 처리 중입니다. 잠시 후 다시 시도해 주세요 |
| 같은 키, 처음 결과가 `DONE` | 저장한 상태 코드·본문 그대로 | 201 또는 저장된 실패 | — |

문구 "처리 중입니다. 잠시 후 다시 시도해 주세요"는 사양 8절 "같은 요청" 그대로다. 나머지 두 문구는 사양에 없어 정했다.

### 화면 (`frontend/src`)

```typescript
// api/client.ts — ApiError가 응답 헤더를 함께 든다(Retry-After를 읽으려고)
export class ApiError extends Error {
  constructor(status: number, body: unknown, headers?: Headers)
  readonly headers: Headers | null
}

// api/pointRequest.ts
export const REQUEST_TIMEOUT_MS = 5_000
export const NETWORK_RETRIES = 2
// 같은 키로 POST. 5초 안에 응답이 없거나 네트워크 오류면 같은 키로 2번까지 다시 보낸다.
// 409 POINT_REQUEST_IN_PROGRESS면 Retry-After초(없으면 1초) 기다렸다 같은 키로 다시(이 횟수는 2번에 세지 않는다 —
// 서버가 30초 뒤 넘겨받으므로 끝이 있다). 그 밖의 응답은 api()와 같다
export function postPointRequest<T>(path: string, body: unknown, key: string): Promise<T>
// 이 실패 뒤에도 같은 키를 계속 써야 하는가. 응답을 못 받은 것(네트워크·시간 초과)·5xx·409 처리 중이면 true,
// 서버가 결과를 준 것(저장된 실패·422·400)이면 false
export function keepsKey(error: unknown): boolean

// api/points.ts · api/donations.ts — 키를 받는다
export function chargePoints(amount: number, key: string): Promise<ChargeResponse>
export function donate(channelId: number, amount: number, message: string, key: string): Promise<DonationResponse>
```

`DonationModal`·`PointChargeModal`의 Props는 바뀌지 않는다. 팝업 안에서 누를 때 `crypto.randomUUID()`로 키를 만들어 `useRef`에 두고, 성공하거나 `keepsKey`가 false인 실패를 받으면 비운다. 금액·메시지를 바꾸면 비운다(다른 요청이다). 팝업을 닫았다 열면 새 컴포넌트라 새 키다.

### 이 이슈에서 만들지 않는 것

- 횟수 제한(D2 순서 2) — #76
- 남은 요청 기록 수 로그(대조 작업) — #80
- 서버 2개에 나눠 보내는 재현·측정 — #81. 이 이슈의 재현은 한 JVM에서 스레드 100개(PRD 작은 결정 "테스트")

---

## 테스트 시나리오

### 정상

- [x] [정상] `PointRequestKeys.require` — should return the key in lower case when the header is an upper-case UUID
- [x] [정상] `RequestFingerprint.of` — should return 64 hex characters that are equal for the same path and body
- [x] [정상] `RequestFingerprint.of` — should return different fingerprints when the charge amounts differ
- [x] [정상] `RequestFingerprint.of` — should return different fingerprints when the same donation body goes to different channel paths
- [x] [정상] `PointRequestGuard.handle` — should run the work and return its stored 201 when the claim is acquired
- [x] [정상] `PointRequestGuard.handle` — should return the stored response without running the work when the claim returns a replay
- [x] [정상] `PointController` — should send the stored status and JSON body as they are when the guard returns a stored response
- [x] [정상] `DonationController` — should send the stored status and JSON body as they are when the guard returns a stored response
- [x] [정상] `PointRequestIntegration` — should return the same 201 and body when a member charges 1,000 again with the same key and body
- [x] [정상] `PointRequestIntegration` — should leave one CHARGE ledger line when a member charges 1,000 twice with the same key and body
- [x] [정상] `PointRequestIntegration` — should return the same 201 and body and leave one DONATE ledger line when a member donates 300 twice with the same key and body
- [x] [정상] `PointRequestIntegration` — should process both charges when members A and B charge with the same key string
- [x] [정상] `PointRequestPurger` — should delete a request record created 24 hours and 1 minute ago when the purge runs
- [x] [정상] `PointRequestPurger` — should keep a request record created 23 hours ago when the purge runs
- [x] [정상] `postPointRequest` — should send the key in the Idempotency-Key header
- [x] [정상] `postPointRequest` — should wait the Retry-After seconds and resend with the same key when the server answers 409 POINT_REQUEST_IN_PROGRESS
- [x] [정상] `keepsKey` — should keep the key after a network error
- [x] [정상] `keepsKey` — should keep the key after a 500 response
- [x] [정상] `donate` — should resend the donation with the same key when the first response does not arrive within 5 seconds
- [x] [정상] `DonationModal` — should send a new key when the popup is reopened after a successful donation and 후원하기 is clicked again
- [x] [정상] `DonationModal` — should send the same key when 후원하기 is clicked again after a request that got no response
- [x] [정상] `PointChargeModal` — should send a UUID key with the charge when 포인트 충전하기 is clicked

### 경계

- [x] [경계] `PointRequestKeys.require` — should throw POINT_REQUEST_KEY_REQUIRED when the header is empty
- [x] [경계] `PointRequestKeys.require` — should throw POINT_REQUEST_KEY_REQUIRED when a valid UUID has one extra character
- [x] [경계] `RequestFingerprint.of` — should return the same fingerprint when two donation messages differ only by a line break and surrounding spaces
- [x] [경계] `PointRequestIntegration` — should replay the first 201 when a member donates again with the same key and a message that differs only by surrounding spaces
- [x] [경계] `PointRequestIntegration` — should return 409 POINT_REQUEST_IN_PROGRESS with Retry-After 1 when the same key arrives while the first request is still processing
- [x] [경계] `PointRequestIntegration` — should write one CHARGE ledger line when the same key arrives after the lease of a PROCESSING record has expired
- [x] [경계] `PointRequestIntegration` — should mark the record DONE with status 201 when the same key arrives after the lease of a PROCESSING record has expired
- [x] [경계] `PointRequestRace` — should write exactly one DONATE ledger line when a hundred donations with the same key arrive at the same time
- [x] [경계] `PointRequestRace` — should answer one 201 and only POINT_REQUEST_IN_PROGRESS or a replayed 201 for the rest, adding up to 100, when a hundred donations with the same key arrive at the same time
- [x] [경계] `PointRequestRace` — should keep the hold and earned balances equal to their ledger sums when a hundred donations with the same key arrive at the same time
- [x] [경계] `PointRequestRace` — should write one DONATE ledger line when the client gives up after 1 second on a donation the server delays by 2 seconds and resends the same key
- [x] [경계] `PointRequestRace` — should give the resend the first result when the client gives up after 1 second on a donation the server delays by 2 seconds
- [x] [경계] `PointRequestPurger` — should delete all 1,001 old records when the purge runs
- [x] [경계] `PointRequestPurger` — should let only one of two purges that run at the same time delete
- [x] [경계] `postPointRequest` — should not resend when the response arrives 4.9 seconds after sending
- [x] [경계] `postPointRequest` — should resend with the same key when a network error occurs
- [x] [경계] `postPointRequest` — should throw after the third attempt when every attempt fails with a network error
- [x] [경계] `DonationModal` — should send a new key when the amount is changed after a request that got no response

### 예외

- [x] [예외] `PointRequestKeys.require` — should throw POINT_REQUEST_KEY_REQUIRED when the header is missing
- [x] [예외] `PointRequestKeys.require` — should throw POINT_REQUEST_KEY_REQUIRED when the header is not in the 8-4-4-4-12 hex form
- [x] [예외] `PointRequestGuard.handle` — should record the business failure and return it when the work throws a BusinessException
- [x] [예외] `PointRequestGuard.handle` — should rethrow without recording when the work throws a non-business exception
- [x] [예외] `PointRequestIntegration` — should return 400 POINT_REQUEST_KEY_REQUIRED and keep the balance, ledger and request records when a member charges without a key
- [x] [예외] `PointRequestIntegration` — should return 400 POINT_REQUEST_KEY_REQUIRED and keep the balance, ledger and request records when a member charges with a key that is not a UUID
- [x] [예외] `PointRequestIntegration` — should return 400 POINT_REQUEST_KEY_REQUIRED and create no donation when a member donates without a key
- [x] [예외] `PointRequestIntegration` — should return 400 POINT_REQUEST_KEY_REQUIRED and create no donation when a member donates with a key that is not a UUID
- [x] [예외] `PointRequestIntegration` — should return 422 POINT_REQUEST_KEY_REUSED when a member charges 2,000 with the key of a successful 1,000 charge
- [x] [예외] `PointRequestIntegration` — should keep the balance at 1,000 when a member charges 2,000 with the key of a successful 1,000 charge
- [x] [예외] `PointRequestIntegration` — should return 422 POINT_REQUEST_KEY_REUSED when a member donates to another channel with the key of an earlier donation
- [x] [예외] `PointRequestIntegration` — should replay 409 POINT_INSUFFICIENT when a member retries a donation that failed for insufficient points with the same key after charging
- [x] [예외] `PointRequestIntegration` — should create no donation and keep the charged balance when a member retries a donation that failed for insufficient points with the same key after charging
- [x] [예외] `postPointRequest` — should throw the ApiError without resending when the server answers 409 POINT_INSUFFICIENT
- [x] [예외] `keepsKey` — should drop the key after 409 POINT_INSUFFICIENT
- [x] [예외] `keepsKey` — should drop the key after 422 POINT_REQUEST_KEY_REUSED
- [x] [예외] `DonationModal` — should send a new key when 후원하기 is clicked again after the server rejects with DONATION_NOT_LIVE

테스트 위치:
- 백엔드 `backend/src/test/java/com/livestream/donation/`
  - `PointRequestKeysTest`·`RequestFingerprintTest`
  - `PointRequestGuardTest`(Mockito)
  - `PointControllerTest`·`DonationControllerTest`(기존 파일)
  - `PointRequestIntegrationTest`(`@Nested` `PointRequestIntegration`·`PointRequestRace`·`PointRequestPurger`, 테스트 트랜잭션 없음)
- 화면 `frontend/src/api/pointRequest.test.ts`·`api/donations.test.ts`·`components/DonationModal.test.tsx`·`components/PointChargeModal.test.tsx`(기존 파일)

기존 테스트 손질(이름은 그대로 둔다):
- `PointControllerTest`·`DonationControllerTest`는 `PointRequestGuard`를 `@MockitoBean`으로 바꾸고 키를 붙인다.
- `PointIntegrationTest`·`DonationIntegrationTest`의 HTTP 충전·후원 도우미에 새 UUID 키를 붙인다.
- `DonationModal.test`·`PointChargeModal.test`의 호출 인자 단언에 키 인자를 더한다.

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| ------------------------------- | --------- | ----------- |
| [정상] `PointRequestIntegration` — should process both charges when members A and B charge with the same key string | `backend/src/main/java/com/livestream/donation/PointController.java:29` (헤더를 보지 않고 매번 충전한다) | #72 |

이 테스트는 "회원이 다르면 같은 키라도 따로 센다"를 지킨다. 방어를 넣은 뒤 키를 회원과 함께 묶지 않으면(키 단독 유니크) 이 테스트가 깨진다.

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 키 없이 또는 UUID가 아닌 키로 충전·후원하면 400 `POINT_REQUEST_KEY_REQUIRED`이고 아무것도 바뀌지 않는다 | 테스트 | `[예외] PointRequestIntegration` 키 없음·UUID 아님 × 충전·후원 4개(400·코드 + 보유·원장·요청 기록 또는 후원 없음)<br>`[예외]·[경계] PointRequestKeys.require` 없음·빈 값·형식 아님·한 글자 더<br>뺀 경계: 키 길이 35자 — "형식 아님"(8-4-4-4-12가 아닌 것)이 덮는다 |
| 2. K로 1,000 충전 성공 뒤 같은 K·같은 본문이면 같은 201·본문, 원장 1줄 | 테스트 | `[정상] PointRequestIntegration — should return the same 201 and body …`<br>`[정상] PointRequestIntegration — should leave one CHARGE ledger line …`<br>`[정상] … donates 300 twice …`(후원도 같다)<br>`[경계] … message that differs only by surrounding spaces`(정규화 뒤 같은 본문) |
| 3. 같은 K로 2,000 충전이면 422 `POINT_REQUEST_KEY_REUSED` | 테스트 | `[예외] … charges 2,000 with the key of a successful 1,000 charge` 422 · 보유 1,000 유지<br>`[예외] … donates to another channel with the key …`(경로가 지문에 든다)<br>`[정상]·[경계] RequestFingerprint.of` |
| 4. 보유 0에서 K 후원이 `POINT_INSUFFICIENT`로 실패, 충전 뒤 같은 K면 같은 409 재생, 후원 없음 | 테스트 | `[예외] … should replay 409 POINT_INSUFFICIENT …`<br>`[예외] … should create no donation and keep the charged balance …`<br>`[예외] PointRequestGuard.handle — should record the business failure …` |
| 5. 회원 A와 B가 같은 키 문자열로 각각 충전하면 둘 다 처리 | 테스트 | `[정상] … members A and B charge with the same key string`(기존 구현으로 통과 — 위 절) |
| 6. 방어 전 같은 키 후원 100건 동시 → 원장 줄 수·응답 종류별 수 기록, PR 본문 "방어 전" 칸 | PR 본문 | `## 방어 전 재현` 절(명령·방어 전 코드 조각·원장 줄 수·응답 종류별 수). 같은 테스트(`PointRequestRace` 100건 2개)를 방어 전 코드로 돌린 결과다 |
| 7. 방어 후 같은 조건 → 원장 `DONATE` 1줄, 201 1 + 409 처리 중 + 재생 201 = 100 | 테스트 | `[경계] PointRequestRace` 원장 1줄 · 응답 합 100 · 원장 합 = 보유·적립 |
| 8. 2초 늦춘 서버 + 1초 뒤 끊는 클라이언트, 같은 키로 재전송 → 원장 1줄, 재전송은 첫 결과(방어 전 2줄 기록) | 테스트 + PR 본문 | `[경계] PointRequestRace — … gives up after 1 second …` 원장 1줄 · 첫 결과<br>방어 전 수치는 `## 방어 전 재현` 절<br>서버 지연과 끊기는 HTTP가 아니라 서비스 수준에서 재현한다. 본 처리 Supplier가 2초 쉬고, 클라이언트 쪽은 1초 뒤 결과를 버리고 같은 키로 다시 부른다(409면 1초 기다렸다 다시). HTTP 서버를 따로 띄우면 컨텍스트와 Oracle 컨테이너가 하나 더 뜬다 |
| 9. 만료 지난 `PROCESSING`(본 처리 미커밋) + 같은 키 → 한 번 처리되고 `DONE` | 테스트 | `[경계] … after the lease … expired` 원장 1줄 · `DONE`·201<br>`[경계] … while the first request is still processing` 만료 전은 409<br>뺀 경계: 정확히 만료 시각 — 시각을 DB `SYSTIMESTAMP`로 재서 테스트가 그 순간을 고정할 수 없다. 만료 전(+30초)·후(−1초)로 앞뒤를 본다 |
| 10. 24시간 지난 기록과 23시간 지난 기록, 지우기 → 앞의 것만. 서버 2개 동시에 돌려도 한 대만 | 테스트 | `[정상] PointRequestPurger` 24시간 1분 지운다 · 23시간 남긴다<br>`[경계] … only one of two purges …`<br>`[경계] … all 1,001 old records`(1,000행 묶음 경계)<br>뺀 경계: 정확히 24시간 — 같은 이유(DB 시각). 23시간·24시간 1분으로 앞뒤를 본다 |
| 11. 후원 팝업, 첫 응답이 5초 안에 오지 않으면 같은 키로 다시(모의 API) | 테스트 | `[정상] donate — should resend … within 5 seconds`(가짜 fetch)<br>`[경계] postPointRequest` 4.9초면 다시 보내지 않음 · 네트워크 오류면 다시 보냄 · 세 번째 실패 뒤 포기<br>`[정상] postPointRequest — Retry-After …`<br>`[정상] DonationModal — same key … no response`<br>뺀 경계: 정확히 5초 — 가짜 타이머에서 5,000ms에 중단이 걸리므로 "5초 안에 오지 않음"과 같다 |
| 12. 후원 성공 뒤 팝업을 다시 열어 후원하면 새 키 | 테스트 | `[정상] DonationModal — new key when the popup is reopened …`<br>`[예외] DonationModal — new key … DONATION_NOT_LIVE`<br>`[경계] DonationModal — new key when the amount is changed …`<br>`keepsKey` 4개 |

**AC에 없는데 추가한 시나리오**
- `PointRequestGuard.handle — should rethrow without recording when the work throws a non-business exception`: D2 순서 4("그 밖의 예외는 저장하지 않는다")를 지킨다.
- `PointRequestRace — should keep the hold and earned balances equal to their ledger sums …`: 사양 재현 기준 "모든 상황 뒤 보유·적립 = 원장의 합"을 지킨다.
- `PointChargeModal — should send a UUID key …`: 충전 팝업도 같은 규칙을 쓴다(이슈 본문 "화면" 항목은 충전·후원 둘 다 해당).
- `PointController`·`DonationController` 응답 통과 2개: 첫 응답과 재생이 같은 바이트가 되는지 확인한다.

**커버리지:** AC 12개 / 시나리오 57개 / 미커버 0개 / 테스트 아닌 확인 2개(AC 6은 PR 본문, AC 8은 테스트 + PR 본문)

---

## Red 기록

실행 방식: 단위·컨트롤러 테스트는 클래스별로 돌려 실패를 봤다. 컨테이너를 띄우는 `PointRequestIntegrationTest`는 파일을 다 쓴 뒤 파일 단위로 한 번 돌렸다(`PointIntegrationTest`·`DonationIntegrationTest`와 함께). 화면 테스트는 파일 단위로 돌렸다.

결과: 새 시나리오 테스트 57개 중 56개 실패, 1개 통과(아래 선언한 것). 실패 이유는 둘 중 하나다 — stub의 `not implemented`(`UnsupportedOperationException`·`Error: not implemented`), 또는 아직 키를 보지 않는 컨트롤러·팝업에 대한 단언 실패(`AssertionError`). 컴파일·모듈 오류는 없다.

손질한 기존 테스트 중 화면 2개(`DonationModal — should send the channel id, the amount and the message …`, `PointChargeModal — should send the amount 5,000 …`)는 키 인자 단언을 더해 Green 전까지 실패한다. 백엔드 기존 테스트(`PointControllerTest`·`DonationControllerTest`의 기존 4개, `PointIntegrationTest`·`DonationIntegrationTest`)는 키를 붙인 채 통과한다 — 컨트롤러가 아직 헤더를 보지 않는다.

`check-scenarios.mjs 74 origin/main`: 시나리오 57 · 더한 테스트 57 · 불일치 0.

### 기존 구현으로 통과
- `should process both charges when members A and B charge with the same key string` — `backend/src/main/java/com/livestream/donation/PointController.java:29`

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- `PointController — should send the stored status and JSON body as they are when the guard returns a stored response`, `DonationController` 같은 문장 — 원인: `@BeforeEach`에서 처리를 그대로 부르게 한 목을 `given(guard.handle(any(), any()))`로 다시 스텁하면서, 스텁하는 호출 자체가 앞의 답(null work로 `get()`)을 불러 NPE가 났다(나쁜 실패) / 고친 것: `willReturn(...).given(guard).handle(any(), any())` 꼴로 스텁 / 고친 뒤 실패: `AssertionError`(기대 409·201, 컨트롤러가 아직 가드를 부르지 않아 서비스 목의 null 응답)

### 그 밖
- 워크트리에 `frontend/node_modules`가 없어 `npm ci`를 돌렸다(lock 파일 그대로, `package.json` 변경 없음).

---

## 방어 전 재현

AC 6·8의 "방어 전" 수치. PR 본문 표의 "방어 전" 칸에 이 절의 값을 옮긴다. defect-repro 절차에 따라 방어(선점·유니크 판정)를 넣기 전에 같은 테스트를 돌려 남겼다. (2026-12-01, 로컬 Testcontainers Oracle Free·Redis, 한 JVM 스레드 100개)

### 방어 전 코드 ("키를 받지만 조회해서 없으면 처리")

`PointRequestGuard`의 흐름(조회 → 처리 → 업무 오류면 실패 저장)은 방어 후와 같다. 선점과 본 처리 두 단계만 아래처럼 두었다. `point_request`의 `(member_id, request_key)` 유니크 제약은 마이그레이션에 그대로 있다. 그래서 늦게 끝난 요청은 기록 INSERT에서 걸려 500(`DuplicateKeyException`)이 되는데, 돈은 이미 움직인 뒤다.

```java
// PointRequestClaimer.claim — 선점하지 않는다. DONE 기록이 있으면 재생, 없으면 처리권
return pointRequestMapper.findByKey(command.memberId(), command.requestKey())
        .filter(found -> "DONE".equals(found.status()))
        .map(found -> new StoredResponse(found.responseStatus(), found.responseBody()));

// PointRequestCompleter.complete — 트랜잭션을 걸지 않는다. 처리(각자 커밋)한 뒤에 결과를 기록한다
Object result = work.get();
StoredResponse response = new StoredResponse(201, toJson(result));
pointRequestMapper.insertProcessing(new PointRequestCommand(memberId, requestKey, PointRequestKind.DONATION, "0".repeat(64)));
pointRequestMapper.markDone(memberId, requestKey, response.status(), response.body());
return response;
```

### 명령

```bash
cd backend && JAVA_HOME="$HOME/.jdks/liberica-21.0.7" ./gradlew test --tests 'com.livestream.donation.PointRequestIntegrationTest$Race' -i | grep '\[defect-repro\]'
```

`PointRequestRace`의 테스트 5개가 각자 상황을 다시 만들어 돌린다. 그래서 같은 상황 수치가 여러 줄 나온다. 아래 표는 두 번 실행한 줄을 모두 모은 것이다.

### 재현 기준 3 — 같은 키 후원 100건 동시 (보유 5,000, 100포인트씩)

| 항목 | 방어 전 (실행 6회) | 방어 후 기대(AC 7) |
| --- | --- | --- |
| 원장 `DONATE` 줄 수 | **50** (6회 모두) | 1 |
| `donation` 줄 수 | 50 | 1 |
| 본 처리 실행 수 | 95~100 | 1 |
| 응답 201 | 1~2 (본문 1종류) | 첫 1 + 재생 |
| 응답 409 `POINT_INSUFFICIENT` (저장된 실패) | 49~50 | 0 |
| 응답 500 (`DuplicateKeyException`, 기록 INSERT에서) | 49 | 0 |
| 응답 409 `POINT_REQUEST_IN_PROGRESS` | 0 | 나머지 |
| 보유 / 적립 | 0 / 5,000 | 4,900 / 100 |
| 보유·적립 = 원장 합 | 맞음(#73 조건부 UPDATE가 지킨다) | 맞음 |
| 걸린 시간 | 583~981ms | 측정값 |

같은 요청 한 번이 50번 처리됐다. 보유가 바닥나 멈췄을 뿐이다. 보유가 더 많았다면 본 처리가 실행된 수(95~100)만큼 빠져나갔을 것이다. 원장 합이 맞는 것은 #73의 조건부 차감 덕분이고, "같은 요청 한 번"은 지켜지지 않았다.

### 재현 기준 4 — 본 처리 2초 지연 + 1초 뒤 끊고 같은 키로 재전송 (보유 5,000, 300포인트)

| 항목 | 방어 전 (실행 2회) | 방어 후 기대(AC 8) |
| --- | --- | --- |
| 원장 `DONATE` 줄 수 | **2** (2회 모두) | 1 |
| `donation` 줄 수 | 2 | 1 |
| 재전송 응답 | 201, 자기 처리 결과(`donationId`가 첫 요청과 다름) | 첫 결과 재생 |
| 첫 요청 결과 | 돈 이동 커밋 뒤 기록 INSERT에서 `DuplicateKeyException`(500) | 201 |

재전송은 첫 요청이 끝나기 전(1초)에 도착했다. 조회해도 기록이 없어 그대로 한 번 더 처리했다. 늦게 끝난 첫 요청은 결과를 남기지 못했다.

이 두 줄은 첫 요청의 `ExecutionException`을 잡아 출력하도록 테스트를 잠시 고쳐서 얻었다. 고친 테스트로는 이 수치만 재고 바로 되돌렸으며, 커밋된 테스트는 그대로다. 그대로 두면 첫 요청이 예외로 끝나 출력 전에 테스트가 멈춘다.

### 방어 후 — 같은 명령 (선점 + 유니크 판정을 넣은 뒤)

| 상황 | 방어 후 측정 |
| --- | --- |
| 기준 3: 원장 `DONATE` 줄 수 · `donation` 줄 수 · 본 처리 실행 수 | 1 · 1 · 1 (3회 모두) |
| 기준 3: 응답 | 201 1~9건(본문 1종류 = 첫 201 + 재생) + 409 `POINT_REQUEST_IN_PROGRESS` 91~99건, 합 100 |
| 기준 3: 보유 / 적립 (= 원장 합) | 4,900 / 100 |
| 기준 3: 걸린 시간 | 99~184ms |
| 기준 4: 원장 `DONATE` 줄 수 | 1 (2회 모두) |
| 기준 4: 재전송 | 1초에 409 처리 중 → `Retry-After` 1초 뒤 201, 본문이 첫 결과와 같음(`donationId` 같음) |

처음 방어를 넣고 돌렸을 때는 원장이 16~19줄 생겼다. 원인은 만료 판정이었다. `TIMESTAMP` 컬럼을 `SYSTIMESTAMP`(시간대 있음)와 바로 비교하면 Oracle이 컬럼 값을 세션(JVM, +09:00) 시간대로 읽는다. 컨테이너 DB 시간대(UTC)와 9시간 어긋나서, 방금 선점한 기록도 만료된 것으로 보고 넘겨받았다. 비교를 `CAST(SYSTIMESTAMP AS TIMESTAMP)`로 바꿔 고쳤다(`PointRequestMapper.xml`). 같은 원인으로 23시간 된 기록이 지워지던 것도 함께 고쳐졌다.

---

## Green 기록

- 시나리오 57개 전부 통과(체크박스 57/57). 전체 회귀: 백엔드 705개, 화면 241개 모두 통과. `npx tsc -b`·`npm run lint`도 통과했다.
- 커버리지: `harness.json`의 `coverage` 명령이 비어 있어 재지 않았다.
- 5회 루프에 걸린 묶음은 없다. `PointRequestIntegration`·`PointRequestRace`·`PointRequestPurger`는 두 번째 실행에서 통과했다. 첫 실행 6개 실패의 원인은 위 "방어 후" 절의 시간대 비교였다.
- 시그니처 밖에서 더한 것:
  - `PointRequestKeys.HEADER` 상수
  - `StoredResponse.toResponseEntity()`(패키지 안에서만 쓴다)
  - `PointRequestPurgeScheduler`(시그니처에 적은 그대로)
  - 화면 훅 `components/usePointRequestKey.ts`: 두 팝업이 같은 키 수명 규칙을 쓴다. 시그니처 승인 7번 규칙을 옮긴 것이다
- `ApiError`가 응답 헤더를 들도록 `api()`가 `res.headers`를 넘긴다(시그니처 승인 9번).
