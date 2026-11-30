# 이슈 #72 — 포인트를 충전하고 내 포인트에서 보유 포인트를 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/72
> PRD: `docs/result/prd/donation.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 결정

- **PRD D3(계정 행 + 단식 원장)** — `point_account`(`HOLD`/`EARN`, `(member_id, type)` 유니크), `point_ledger`(`transfer_id`·`kind`·`amount`·`balance_after`), 시퀀스 `point_transfer_seq`. 충전 한 건 = 원장(장부 — 포인트가 움직인 기록을 한 줄씩 쌓는 표) 1줄(`HOLD` +), 같은 트랜잭션.
- **PRD D1(조건부 UPDATE)** — `HOLD`를 `MERGE`로 만든 뒤 `UPDATE ... SET balance = balance + :amount WHERE ... AND balance + :amount <= 1000000 RETURNING`. 0행이면 `POINT_BALANCE_LIMIT`. UPDATE에 `timeout="3"`(JDBC 쿼리 타임아웃). 새 잔액은 `RETURNING`으로 받고 다시 읽지 않는다.
- **PRD 작은 결정** — 패키지 `com.livestream.donation`, API `GET /api/me/points`·`POST /api/me/points/charges`, 충전 응답 201 `{amount, balance}`, 실패 `{code, message}`, 금액 규칙 위반은 `INVALID_INPUT`, 화면은 `PointChargeModal`·`pointCharge.ts` 틀.
- **이슈 본문 "이 이슈에서 정한 것"** — `CHECK` 제약은 재현을 마친 뒤 **다음 번호 마이그레이션**으로 따로. `Idempotency-Key`는 #74. 방어 전(읽고 Java에서 상한 확인 → `SET balance = :new`)으로 사양 재현 기준 2를 먼저 돌려 수치를 남긴다(`defect-repro`).

### DB

`V10__create_point_account.sql`

```sql
CREATE TABLE point_account (
    id        NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    member_id NUMBER       NOT NULL,
    type      VARCHAR2(10) NOT NULL,          -- HOLD 보유 / EARN 적립
    balance   NUMBER(19)   DEFAULT 0 NOT NULL,
    CONSTRAINT uk_point_account_member_type UNIQUE (member_id, type),
    CONSTRAINT fk_point_account_member FOREIGN KEY (member_id) REFERENCES member (id)
);
CREATE TABLE point_ledger (
    id            NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id    NUMBER       NOT NULL,
    transfer_id   NUMBER       NOT NULL,
    kind          VARCHAR2(10) NOT NULL,      -- CHARGE · DONATE · RECEIVE
    amount        NUMBER(19)   NOT NULL,      -- 부호 있음
    balance_after NUMBER(19)   NOT NULL,
    created_at    TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT fk_point_ledger_account FOREIGN KEY (account_id) REFERENCES point_account (id)
);
CREATE INDEX idx_point_ledger_account ON point_ledger (account_id, created_at, id);
CREATE SEQUENCE point_transfer_seq;
```

`V11__add_point_account_balance_checks.sql` (재현을 마친 뒤)

```sql
ALTER TABLE point_account ADD CONSTRAINT ck_point_account_balance_min CHECK (balance >= 0);
ALTER TABLE point_account ADD CONSTRAINT ck_point_account_hold_max CHECK (type <> 'HOLD' OR balance <= 1000000);
```

### 타입

```java
// ── com.livestream.donation ──────────────────────────────
public record PointBalanceResponse(long balance) {}
public record ChargeRequest(long amount) {}
public record ChargeResponse(long amount, long balance) {}

// UPDATE의 입력과 RETURNING 출력을 함께 담는 매퍼 파라미터
public class HoldChange { long memberId; long amount; Long accountId; Long balance; /* getter·setter */ }

// SQL은 resources/mapper/donation/PointMapper.xml
@Mapper
public interface PointMapper {
    Optional<Long> findHoldBalance(long memberId);
    // MERGE. 없으면 만들고 1, 있으면 0
    int createHoldAccountIfAbsent(long memberId);
    // statementType CALLABLE: BEGIN UPDATE ... RETURNING id, balance INTO ...; END;  timeout="3"
    // 상한을 넘으면 0행이라 accountId·balance가 null로 남는다
    void addToHold(HoldChange change);
    long nextTransferId();
    void insertLedger(long accountId, long transferId, String kind, long amount, long balanceAfter);
}

@Service
public class PointService {
    public static final long CHARGE_MIN = 1_000, CHARGE_MAX = 100_000, CHARGE_UNIT = 1_000, HOLD_MAX = 1_000_000;
    // 계정 행이 없으면 0
    public long balance(long memberId);
    // 금액 규칙 위반 INVALID_INPUT(아무것도 바꾸지 않는다), 상한 초과 POINT_BALANCE_LIMIT.
    // 동시 첫 충전으로 MERGE가 DuplicateKeyException이면 이미 있는 것으로 친다(FollowService와 같은 처리)
    @Transactional public ChargeResponse charge(long memberId, long amount);
}

@RestController
class PointController {
    @GetMapping("/api/me/points")          PointBalanceResponse balance(LoginMember);                    // 200
    @PostMapping("/api/me/points/charges") ResponseEntity<ChargeResponse> charge(ChargeRequest, LoginMember); // 201
}
// SecurityConfig는 그대로. anyRequest().authenticated()가 비로그인을 401로 막는다

// ── com.livestream.common.error.ErrorCode 추가 ─────────
POINT_BALANCE_LIMIT(HttpStatus.CONFLICT, "보유 포인트는 1,000,000포인트를 넘을 수 없습니다"),
```

### 프론트

```typescript
// api/points.ts
export interface PointBalanceResponse { balance: number }
export interface ChargeResponse { amount: number; balance: number }
export function fetchPointBalance(): Promise<PointBalanceResponse>    // GET /me/points
export function chargePoints(amount: number): Promise<ChargeResponse> // POST /me/points/charges

// components/PointChargeModal.tsx
type Props = { balance: number; onClose: () => void; onCharged: (balance: number) => void }
//   포인트 충전하기 → chargePoints(amount). 요청 중 버튼을 막는다
//   성공 → onCharged(새 보유). 실패 → errorMessage(e)를 role=alert로, 팝업은 열어 둔다. "준비 중" 문구는 지운다

// pages/MyPointsPage.tsx
//   useQuery(['points'], fetchPointBalance). 읽기 전·실패면 "-"를 보이고 충전하기를 막는다
//   onCharged → setQueryData(['points'], {balance}) 후 팝업을 닫는다
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 999 / 1,500 / 100,001 / 숫자가 아닌 값 | `INVALID_INPUT` (기존) | 400 |
| 충전 뒤 보유가 1,000,000을 넘는다 | `POINT_BALANCE_LIMIT` (추가) | 409 |
| 비로그인 | `UNAUTHENTICATED` (기존, 보안 필터) | 401 |

### 판단이 갈린 곳 (2026-11-30 사용자가 추천안대로 승인)

1. **금액 규칙 검사 위치** — `PointService.charge`. 규칙이 한 곳에 모이고 Spring 없이 단위 테스트로 증명된다. 서버 문구는 "입력값이 올바르지 않습니다" 하나(화면이 먼저 같은 규칙으로 막는다).
2. **RETURNING 받는 방식** — MyBatis `CALLABLE` + PL/SQL 블록의 `RETURNING ... INTO` OUT 파라미터. 0행이면 null.
3. **보유 포인트를 읽기 전·읽지 못함** — "-"를 보이고 충전하기를 막는다. 0으로 보이면 팝업의 상한 미리 검사가 틀린 잔액으로 돈다.
4. **새 회원의 동시 첫 충전** — `DuplicateKeyException`을 "이미 있음"으로 치고 경계 시나리오로 못 박는다(AC 밖. 처리하지 않으면 500).

### 이 이슈에서 만들지 않는 것

- `Idempotency-Key`(#74), 횟수 제한(#76), 충전·사용 내역 표(#77 — 탭 모양 그대로), 정합성 대조(#80), 서버 2개 측정(#81)
- 매퍼 단독 `@MybatisTest` — SQL은 통합 테스트가 진짜 Oracle로 확인한다
- E2E(Playwright 설정이 없다)
- UPDATE `timeout="3"`은 테스트로 증명하지 않는다(매퍼 XML 속성)

---

## 테스트 시나리오

### 정상

- [x] [정상] `PointService.balance` — should return the hold balance when the member has a hold account
- [x] [정상] `PointService.charge` — should return the amount and the new balance when the charge stays within 1,000,000
- [x] [정상] `PointService.charge` — should write one CHARGE ledger line with the amount and the new balance when the charge succeeds
- [x] [정상] `PointController` — should return 200 with the balance when a member reads their points
- [x] [정상] `PointController` — should return 201 with amount and balance when a member charges points
- [x] [정상] `PointIntegration` — should return 201 with amount 1000 and balance 1000 when a member with 0 points charges 1,000
- [x] [정상] `PointIntegration` — should write one CHARGE ledger line of +1,000 with balance_after 1,000 when a member with 0 points charges 1,000
- [x] [정상] `PointIntegration` — should return the charged balance when a member reads their points after charging
- [x] [정상] `MyPointsPage` — should show the balance from the server
- [x] [정상] `MyPointsPage` — should close the popup and show the balance increased by 5,000 when 5,000 is charged
- [x] [정상] `PointChargeModal` — should send the amount 5,000 when 포인트 충전하기 is clicked with 5,000
- [x] [정상] `PointChargeModal` — should pass the new balance to onCharged when the charge succeeds

### 경계

- [x] [경계] `PointService.balance` — should return 0 when the member has no hold account
- [x] [경계] `PointService.charge` — should still charge when creating the hold account hits a duplicate key
- [x] [경계] `PointIntegration` — should return balance 0 when a member with no point account reads their points
- [x] [경계] `PointIntegration` — should return 201 when a member charges 100,000
- [x] [경계] `PointIntegration` — should make the balance exactly 1,000,000 when a member with 995,000 charges 5,000
- [x] [경계] `PointIntegration` — should succeed exactly once and reject the other 9 with POINT_BALANCE_LIMIT when a member with 990,000 sends ten 10,000 charges at the same time
- [x] [경계] `PointIntegration` — should end at 1,000,000 with the ledger sum equal to the balance when a member with 990,000 sends ten 10,000 charges at the same time
- [x] [경계] `PointIntegration` — should charge every request when a member with no point account sends five 1,000 charges at the same time
- [x] [경계] `PointChargeModal` — should disable the charge button while the charge request is pending

### 예외

- [x] [예외] `PointService.charge` — should throw INVALID_INPUT without touching the account when the amount is 999
- [x] [예외] `PointService.charge` — should throw INVALID_INPUT without touching the account when the amount is 1,500
- [x] [예외] `PointService.charge` — should throw INVALID_INPUT without touching the account when the amount is 100,001
- [x] [예외] `PointService.charge` — should throw POINT_BALANCE_LIMIT without writing a ledger line when the balance would exceed 1,000,000
- [x] [예외] `PointController` — should return 409 with code POINT_BALANCE_LIMIT when service rejects the charge over the limit
- [x] [예외] `PointController` — should return 400 with code INVALID_INPUT when the amount is not a number
- [x] [예외] `PointIntegration` — should return 400 INVALID_INPUT and keep the balance and ledger when a member charges 999
- [x] [예외] `PointIntegration` — should return 400 INVALID_INPUT and keep the balance and ledger when a member charges 1,500
- [x] [예외] `PointIntegration` — should return 400 INVALID_INPUT and keep the balance and ledger when a member charges 100,001
- [x] [예외] `PointIntegration` — should return 409 POINT_BALANCE_LIMIT and keep 995,000 when a member with 995,000 charges 10,000
- [x] [예외] `PointIntegration` — should return 401 when a visitor who is not logged in reads points
- [x] [예외] `PointIntegration` — should return 401 when a visitor who is not logged in charges points
- [x] [예외] `PointIntegration` — should reject an SQL update that sets a HOLD balance to 1,000,001
- [x] [예외] `PointIntegration` — should reject an SQL update that sets a HOLD balance to -1
- [x] [예외] `MyPointsPage` — should keep the popup open with 보유 포인트는 1,000,000포인트를 넘을 수 없습니다 when the charge is rejected with POINT_BALANCE_LIMIT
- [x] [예외] `MyPointsPage` — should show - and disable 충전하기 when the balance request fails

### Red 기록

- 만든 stub: `donation/PointService`·`PointController`(본문 `UnsupportedOperationException`), `PointMapper`(선언만), `HoldChange`·`PointBalanceResponse`·`ChargeRequest`·`ChargeResponse`, `ErrorCode.POINT_BALANCE_LIMIT`, 프론트 `api/points.ts`(`throw`), `PointChargeModal` Props에 `onCharged`(타입만. `MyPointsPage`는 빈 함수를 넘긴다).
- 마이그레이션 `V10__create_point_account.sql`도 Red에 넣었다(#37과 같은 이유 — 스키마가 없으면 통합 테스트가 단언에 닿지 못한다). `CHECK`는 넣지 않았다(재현 뒤 V11).
- 기존 테스트 손질: `PointChargeModal.test.tsx`의 기존 5개를 `QueryClientProvider`와 `onCharged`로 감싸는 `renderModal`로 바꿨다(팝업이 `useMutation`을 쓰게 된다). `MyPointsPage.test.tsx`에 `api/points.ts` 가짜를 더했고, 기존 "should open the charge popup from 충전하기"는 보유 포인트가 읽힌 뒤(`12,000P`) 누르도록 바꿨다 — 읽기 전에는 충전하기가 막히므로(승인된 판단 3). 이 기존 테스트는 Red에서 실패한다(12,000P가 아직 없다).
- 실행: 단위·컨트롤러는 파일마다, 통합(`PointIntegrationTest`)은 다 쓰고 파일 단위로 한 번, 프론트는 두 파일. 끝에 전체 `{test}` 한 번 — 백엔드 604개 중 27개 실패(전부 이번 이슈), 프론트 187개 중 8개 실패(전부 이번 이슈 파일). 다른 회귀 없음.
- 결과: 시나리오 37개 = 백엔드 30 + 프론트 7. **34개 실패**(단언 또는 stub의 not implemented). `check-scenarios.mjs 72 main`: 시나리오 37 · 테스트 37 · 불일치 0.
- **구현 없이 통과한 3개**
  - `PointIntegration — should return 401 when a visitor who is not logged in reads points` / `… charges points`: `SecurityConfig`의 `anyRequest().authenticated()`가 이미 막는다.
  - `PointController — should return 400 with code INVALID_INPUT when the amount is not a number`: 기존 `GlobalExceptionHandler`의 `HttpMessageNotReadableException` 처리가 이미 400 `INVALID_INPUT`을 준다.
  - 사용자 판단(2026-11-30): 그대로 두고 Green에서 변이로 확인한다.

### Green 기록

**동시 충전 상한 재현 (defect-repro, 사양 재현 기준 2)** — Testcontainers Oracle(`gvenzl/oracle-free:23.26.4-slim-faststart`), 한 JVM, 스레드 10개가 `CountDownLatch`로 동시에 출발해 각자 `PointService.charge(회원, 10,000)`를 부르고 각자 커밋(테스트 트랜잭션 없음), 커넥션 풀 기본(10). 시작 보유 990,000은 서비스 충전 10번(100,000 × 9 + 90,000)으로 만들어 원장 합 = 보유에서 출발한다.

방어 전 구현(커밋 `feat: charge points with read-then-set balance before the limit defense`): 잔액을 읽고 Java에서 `잔액 + 금액 <= 1,000,000`을 확인한 뒤 `UPDATE point_account SET balance = :new`(임시 매퍼 `findHoldAccountId`·`setHoldBalance`).

| 항목 | 방어 전 (1회차 / 2회차) | 방어 후 |
| --- | --- | --- |
| 동시 요청 | 10 | 10 |
| 성공 | **10 / 10** | **1 / 1** |
| `POINT_BALANCE_LIMIT` | 0 / 0 | 9 / 9 |
| 그 밖의 실패 | 0 / 0 | 0 / 0 |
| 최종 보유 | 1,000,000 / 1,000,000 | 1,000,000 / 1,000,000 |
| 원장 합 | **1,090,000 / 1,090,000** | 1,000,000 / 1,000,000 |
| 원장 줄 | 20 / 20 (준비 10 + 동시 10) | 11 / 11 (준비 10 + 동시 1) |
| 보유와 원장 합의 차이 | **90,000 / 90,000** | **0 / 0** |
| 동시 구간 시간 | 55ms / 46ms | 16ms / 12ms |

- 10건 모두 990,000을 읽고 "넘지 않는다"고 판단해 1,000,000으로 덮어썼다. 보유는 상한을 넘지 않았지만 **9건(90,000)의 충전이 원장에만 있고 보유에는 없다**(잃어버린 갱신). 회원은 성공 응답 10개를 받았다.
- 이 상태에서 실패한 테스트: 동시성 두 개(위 수치), `CHECK` 두 개(V11 전). `PointServiceTest`의 `charge` 묶음은 방어 후 매퍼 메서드(`addToHold`)를 전제로 써서 이 커밋에서는 실패한다(방어 커밋에서 통과).

방어 후(커밋 `fix: guard the point charge limit with a conditional update`): `UPDATE point_account SET balance = balance + :amount WHERE member_id = :m AND type = 'HOLD' AND balance + :amount <= 1000000 RETURNING id, balance INTO ...`(PL/SQL 블록, MyBatis `CALLABLE`, `timeout="3"`). 0행이면 `POINT_BALANCE_LIMIT`. 임시 매퍼 메서드는 지웠다. 같은 테스트를 두 번 돌려 위 표의 "방어 후" 칸을 얻었다. 이 커밋에서 `PointServiceTest`·`PointControllerTest`·`PointIntegrationTest` 30개 중 실패는 `CHECK` 두 개뿐(V11 전).

**`CHECK` 마이그레이션** — 재현을 마친 뒤 `V11__add_point_account_balance_checks.sql`로 따로 넣었다(V10은 고치지 않았다). `balance >= 0`, `type <> 'HOLD' OR balance <= 1000000`. 넣은 뒤 `PointIntegrationTest` 17개 전부 통과(`CHECK` 두 개 포함).

**구현 없이 통과했던 테스트의 변이 확인** (확인 뒤 되돌렸다)

| 변이 | 실패한 테스트 |
| --- | --- |
| `SecurityConfig`에 `/api/me/points/**` `permitAll()` | `PointIntegration` 401 두 개 |
| `GlobalExceptionHandler`의 `HttpMessageNotReadableException` 처리(`@ExceptionHandler`)를 뗌 | `PointController — should return 400 with code INVALID_INPUT when the amount is not a number` |

**구현하며 정한 것 (시그니처 밖의 세부)**

- `addToHold`의 상한 1,000,000은 SQL에 숫자로 적었다(이슈 본문의 문장 그대로). `PointService.HOLD_MAX`와 V11 `CHECK`가 같은 값이다.
- 잠금 순서: 충전은 `point_account` HOLD 행 하나만 잠근다(원장은 INSERT만). 후원(#73)의 순서(후원자 HOLD → 스트리머 EARN)와 엇갈리지 않는다.
- 화면: `MyPointsPage`가 `['points']`를 회원 조회가 성공한 뒤에만 읽는다(`enabled: me.isSuccess` — 비로그인이면 401을 한 번 더 부르지 않는다). 충전 성공은 응답의 `balance`로 캐시를 고치고 팝업을 닫는다. 읽기 전·실패면 "-"와 막힌 충전하기(`.primaryButton:disabled`는 팝업 충전하기 버튼의 막힌 모양과 같은 변수).
- 팝업: 요청 중 충전하기를 막고(`mutation.isPending`), 실패하면 서버 문구(`errorMessage`)를 기존 `.error` 모양으로 보인다. 금액을 바꾸면 실패 문구를 지운다. "준비 중" 문구와 그 스타일(`.status`)은 지웠다.
- `mutationFn`은 `(value) => chargePoints(value)`로 감쌌다. TanStack Query v5가 두 번째 인자(컨텍스트)를 넘겨 `toHaveBeenCalledWith(5000)`이 깨진다.
- 커버리지 명령(`coverage`)이 설정에 없어 측정하지 않았다.
- 실행: 백엔드는 묶음별(방어 전 → 방어 → V11 → 변이)로 `Point*` 세 파일, 프론트는 두 파일 + `pointCharge.test.ts`, 끝에 전체 `{test}` 한 번.
- 전체 `{test}` 결과: 백엔드 BUILD SUCCESSFUL(실패 0), 프론트 187개 전부 통과.
- 워크트리에 `node_modules`가 없어 `frontend`에서 `npm ci`를 했다(lockfile 그대로, 의존성 변경 없음).

---

## AC 대조

| AC | 커버하는 시나리오 |
| --- | --- |
| 1. 계정 행이 없는 회원, 보유 읽기 → `{balance: 0}` | `[경계] PointIntegration — should return balance 0 when a member with no point account reads their points`<br>`[경계] PointService.balance — should return 0 when the member has no hold account` |
| 2. 보유 0, 1,000 충전 → 201 `{1000, 1000}`, 원장 `CHARGE` +1,000 `balance_after` 1,000 한 줄 | `[정상] PointIntegration — should return 201 with amount 1000 and balance 1000 …`<br>`[정상] PointIntegration — should write one CHARGE ledger line of +1,000 …`<br>`[정상] PointService.charge — should write one CHARGE ledger line …` |
| 3. 999·1,500·100,001 → 400 `INVALID_INPUT`, 보유·원장 그대로. 100,000은 성공 | `[예외] PointIntegration — … charges 999` / `1,500` / `100,001`<br>`[예외] PointService.charge — … 999` / `1,500` / `100,001`<br>`[경계] PointIntegration — should return 201 when a member charges 100,000` |
| 4. 보유 995,000, 10,000 → 409 `POINT_BALANCE_LIMIT`, 그대로. 5,000 → 1,000,000 | `[예외] PointIntegration — should return 409 POINT_BALANCE_LIMIT and keep 995,000 …`<br>`[경계] PointIntegration — should make the balance exactly 1,000,000 …`<br>`[예외] PointService.charge — should throw POINT_BALANCE_LIMIT …` |
| 5. 비로그인 충전·읽기 → 401 | `[예외] PointIntegration — should return 401 … reads points`<br>`[예외] PointIntegration — should return 401 … charges points` |
| 6. 방어 전, 990,000에 10,000 × 10 동시 → 성공 수·최종 보유·원장 합 기록 | 아래 경계 동시성 두 시나리오를 **방어 전 코드로 돌려** 깨지는 수치를 Green 기록에 남긴다(테스트로 남는 것은 방어 후 기대) |
| 7. 방어 후 같은 조건 → 성공 1, 9건 `POINT_BALANCE_LIMIT`, 보유 1,000,000, 원장 합 = 보유 | `[경계] PointIntegration — should succeed exactly once and reject the other 9 …`<br>`[경계] PointIntegration — should end at 1,000,000 with the ledger sum equal to the balance …` |
| 8. `CHECK` 마이그레이션 뒤 SQL로 `HOLD` 1,000,001·-1 → DB 거부 | `[예외] PointIntegration — should reject an SQL update that sets a HOLD balance to 1,000,001` / `-1` |
| 9. 내 포인트 화면에 서버 보유 포인트 | `[정상] MyPointsPage — should show the balance from the server` |
| 10. 충전 팝업에서 5,000 충전 → 팝업 닫힘, 보유 +5,000 | `[정상] MyPointsPage — should close the popup and show the balance increased by 5,000 …`<br>`[정상] PointChargeModal — should send the amount 5,000 …` / `should pass the new balance to onCharged …` |
| 11. `POINT_BALANCE_LIMIT` 거부 → 팝업에 문구, 팝업 열림 | `[예외] MyPointsPage — should keep the popup open with 보유 포인트는 1,000,000포인트를 넘을 수 없습니다 …`<br>`[예외] PointController — should return 409 with code POINT_BALANCE_LIMIT …` |

**AC에 없는데 넣은 시나리오**

- `PointIntegration — … no point account sends five 1,000 charges at the same time`, `PointService.charge — … duplicate key` — 승인된 판단 4(동시 첫 충전이 500이 되지 않게).
- `MyPointsPage — should show - and disable 충전하기 when the balance request fails` — 승인된 판단 3.
- `PointChargeModal — should disable the charge button while the charge request is pending` — 이슈 본문 "누르는 동안 버튼을 막는다"(AC 목록에는 없다).
- `PointIntegration — should return the charged balance when a member reads their points after charging` — 읽기가 계정 행을 실제로 읽는지(AC 1은 계정 없음만 본다).
- `PointController` 4개 — 컨벤션의 컨트롤러 계층 테스트.

**커버리지:** AC 11개 / 시나리오 37개(백엔드 30 · 프론트 7) / 미커버 0개 (AC 6은 같은 테스트를 방어 전 코드로 돌린 기록으로 충족)
