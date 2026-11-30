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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-11-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

검증 시점 HEAD `71cff45`. `PointServiceTest`(9)·`PointControllerTest`(4)·`PointIntegrationTest`(17) 30개, 프론트 `PointChargeModal.test.tsx`·`MyPointsPage.test.tsx` 16개를 직접 다시 돌려 전부 통과를 확인했다.

### AC 1 — Given 계정 행이 없는 회원, When 보유 포인트를 읽으면, Then `{balance: 0}`

✅ 충족
- 테스트: `should return balance 0 when a member with no point account reads their points` (backend/src/test/java/com/livestream/donation/PointIntegrationTest.java:230) — 새 회원으로 `GET /api/me/points`, `{"balance":0}` STRICT 비교
- 테스트: `should return 0 when the member has no hold account` (PointServiceTest.java:65)
- 구현: `PointService.balance()`의 `findHoldBalance(...).orElse(0L)` (PointService.java:25-27), `PointController.balance()` (PointController.java:22-25), SQL `findHoldBalance` (PointMapper.xml:5-7)
- 근거: 진짜 Oracle에서 계정 행이 없는 회원의 응답 본문을 정확히 비교한다. 행이 있을 때 실제 값을 읽는 것도 `should return the charged balance …`(:218)가 따로 본다

### AC 2 — Given 보유 0, When 1,000 충전, Then 201 `{amount: 1000, balance: 1000}`, 원장 `CHARGE` +1,000 `balance_after` 1,000 한 줄

✅ 충족
- 테스트: `should return 201 with amount 1000 and balance 1000 when a member with 0 points charges 1,000` (PointIntegrationTest.java:193) — 201 + 본문 STRICT
- 테스트: `should write one CHARGE ledger line of +1,000 with balance_after 1,000 …` (PointIntegrationTest.java:203) — `queryForMap`은 행이 정확히 1개가 아니면 예외라 "한 줄"까지 단언된다. `KIND`·`AMOUNT`·`BALANCE_AFTER` 각각 확인
- 테스트: `should write one CHARGE ledger line with the amount and the new balance …` (PointServiceTest.java:86)
- 구현: `PointService.charge()` (PointService.java:31-44) — MERGE, 조건부 UPDATE RETURNING, `insertLedger(..., "CHARGE", amount, change.getBalance())`가 같은 `@Transactional`. 컨트롤러 201 (PointController.java:27-31)
- 근거: 최소 금액 1,000(하한 경계의 통과 쪽)이 실제로 통과하는 것도 이 테스트가 겸한다

### AC 3 — Given 회원, When 999·1,500·100,001 충전, Then 각각 400 `INVALID_INPUT`, 보유·원장 그대로. 100,000은 성공

✅ 충족
- 테스트: `… charges 999` (PointIntegrationTest.java:290), `… charges 1,500` (:303), `… charges 100,001` (:316) — 각각 400 + `$.code` = `INVALID_INPUT`, 그리고 보유 3,000·원장 줄 1개 그대로를 단언
- 테스트: `should return 201 when a member charges 100,000` (PointIntegrationTest.java:240)
- 테스트: 서비스 단위 999·1,500·100,001 (PointServiceTest.java:105/114/123) — `BusinessException` + 코드 `INVALID_INPUT` + `verifyNoInteractions(pointMapper)`
- 구현: `amount < CHARGE_MIN || amount > CHARGE_MAX || amount % CHARGE_UNIT != 0` (PointService.java:33-35), 어떤 매퍼 호출보다 먼저
- 근거: 하한(999 거부 / 1,000 통과 — AC 2), 상한(100,000 통과 / 100,001 거부), 단위(1,500 거부) 경계 양쪽이 모두 있다

### AC 4 — Given 보유 995,000, When 10,000 충전, Then 409 `POINT_BALANCE_LIMIT`, 995,000 그대로. 5,000이면 1,000,000

✅ 충족
- 테스트: `should return 409 POINT_BALANCE_LIMIT and keep 995,000 …` (PointIntegrationTest.java:329) — 409 + `$.code` + DB 보유 995,000
- 테스트: `should make the balance exactly 1,000,000 when a member with 995,000 charges 5,000` (PointIntegrationTest.java:248) — 201 + DB 보유 1,000,000(V11 `CHECK`가 있는 상태에서 정확히 상한이 허용됨도 겸한다)
- 테스트: `should throw POINT_BALANCE_LIMIT without writing a ledger line …` (PointServiceTest.java:132)
- 구현: `addToHold`의 `WHERE ... AND balance + #{amount} <= 1000000 RETURNING id, balance INTO ...` (PointMapper.xml:23-32), 0행이면 `balance` null이라 `POINT_BALANCE_LIMIT` (PointService.java:38-41), `ErrorCode.POINT_BALANCE_LIMIT(HttpStatus.CONFLICT, …)` (ErrorCode.java:28)
- 근거: 상한 정확히(=1,000,000) 통과와 초과 거부가 진짜 Oracle에서 확인된다

### AC 5 — Given 비로그인, When 충전하거나 보유 포인트를 읽으면, Then 401

✅ 충족
- 테스트: `should return 401 when a visitor who is not logged in reads points` (PointIntegrationTest.java:342), `… charges points` (:348) — 세션 쿠키 없이 보안 필터를 모두 거쳐 401
- 구현: 기존 `SecurityConfig`의 `anyRequest().authenticated()`(이번 이슈에서 손대지 않음)
- 근거: Red에서 구현 없이 통과한 두 테스트라, Green 기록의 변이 확인(`/api/me/points/**` `permitAll()` 시 두 테스트 실패)이 테스트가 실제로 보안 설정에 묶여 있음을 보인다. 이 변이는 이번 검증에서 다시 돌리지 않았다

### AC 6 — Given 방어 전 코드, 보유 990,000, When 10,000 × 10 동시, Then 성공 수·최종 보유·원장 합이 기록되고 PR 본문 "방어 전" 칸에 남는다

⚠️ 부분 충족
- 방어 전 코드: 커밋 `cbcb1de`의 `PointService.charge()`는 `findHoldBalance(...) + amount`를 Java에서 `HOLD_MAX`와 비교한 뒤 `setHoldBalance`(`UPDATE point_account SET balance = #{balance} WHERE id = #{accountId}`)로 덮어쓴다. 이슈 본문의 "읽고 Java에서 상한을 확인해 `SET balance = :new`" 그대로다(`git show cbcb1de:…/PointService.java`, `…/PointMapper.xml:20-27`). 그 커밋의 마이그레이션은 V10뿐이라(`git ls-tree cbcb1de …/db/migration`) `CHECK`가 결함을 가리지 않았다
- 기록: 이 문서 `### Green 기록` 표 — 방어 전 성공 10/10, 최종 보유 1,000,000/1,000,000, 원장 합 1,090,000/1,090,000, 차이 90,000(2회). 커밋 `cbcb1de` 메시지에도 같은 수치
- 재현 조건: `raceTenChargesFrom990000` (PointIntegrationTest.java:178-186) — 서비스 충전으로 990,000을 만들고(원장 합 = 보유에서 출발) 스레드 10 + `CountDownLatch` 동시 출발, 각자 커밋
- 부족한 점: AC의 "PR 본문 '방어 전' 칸에 남는다"는 아직 확인할 수 없다. PR이 없다(`gh pr list --head feat/donation/issue-72 --state all` 출력 없음). 수치는 문서와 커밋 메시지에만 있다. 방어 전 수치는 이번 검증에서 `cbcb1de`를 다시 돌려 재현하지 않았다(기록과 코드의 정합만 확인)

### AC 7 — Given 방어 후 코드, 같은 조건, Then 성공 1, 9건 `POINT_BALANCE_LIMIT`, 보유 1,000,000, 원장 합 = 보유

✅ 충족
- 테스트: `should succeed exactly once and reject the other 9 with POINT_BALANCE_LIMIT …` (PointIntegrationTest.java:259) — `outcomes`를 `Map.of("success", 1, "POINT_BALANCE_LIMIT", 9)`와 동등 비교(다른 예외가 섞이면 키가 생겨 실패)
- 테스트: `should end at 1,000,000 with the ledger sum equal to the balance …` (PointIntegrationTest.java:269) — DB 보유와 원장 합이 둘 다 1,000,000
- 구현: 조건부 UPDATE (PointMapper.xml:23-32) + 0행 판정 (PointService.java:38-41)
- 근거: 이번 검증 실행에서 `[defect-repro] charge race outcomes={success=1, POINT_BALANCE_LIMIT=9} balance=1000000 ledgerSum=1000000 ledgerLines=11`이 두 번 출력됐다(테스트 결과 XML)

### AC 8 — Given `CHECK` 마이그레이션 뒤, When SQL로 `HOLD` 잔액을 1,000,001이나 -1로 고치면, Then DB가 거부

✅ 충족
- 테스트: `should reject an SQL update that sets a HOLD balance to 1,000,001` (PointIntegrationTest.java:358), `… to -1` (:369) — `jdbcTemplate.update`가 `DataIntegrityViolationException`
- 구현: `V11__add_point_account_balance_checks.sql` — `CHECK (balance >= 0)`, `CHECK (type <> 'HOLD' OR balance <= 1000000)`. V10은 Red 커밋 이후 바뀌지 않았다(`git diff --stat 0d1f629 HEAD -- V10…` 출력 없음)
- 근거: 거부 쪽 두 값과, 허용 쪽 경계(1,000,000은 AC 4 테스트가 V11 아래에서 통과)가 있다. 단언 예외가 `DataIntegrityViolationException`이라 어느 제약에 걸렸는지는 보지 않는다(아래 약한 단언 참고). 이 UPDATE가 바꾸는 열은 `balance` 하나라 다른 제약에 걸릴 길은 사실상 없다

### AC 9 — Given 내 포인트 화면, Then 보유 포인트가 서버 값으로 보인다

✅ 충족
- 테스트: `should show the balance from the server` (frontend/src/pages/MyPointsPage.test.tsx:79) — `fetchPointBalance` 가짜가 12,000을 주면 `12,000P` 표시
- 구현: `useQuery` `['points']`·`fetchPointBalance`·`enabled: me.isSuccess` (frontend/src/pages/MyPointsPage.tsx:52), 표시 (MyPointsPage.tsx:91-93), `fetchPointBalance`는 `GET /me/points` (frontend/src/api/points.ts:15-17)
- 근거: 고정값 0이 사라지고 API 값이 그대로 보인다. 읽기 실패 시 "-"도 별도 테스트(:111)

### AC 10 — Given 충전 팝업, When 5,000 충전, Then 팝업이 닫히고 보유 포인트가 5,000 늘어 보인다

✅ 충족
- 테스트: `should close the popup and show the balance increased by 5,000 when 5,000 is charged` (MyPointsPage.test.tsx:85) — 12,000에서 시작, 충전 후 dialog가 사라지고 카드에 `17,000P`
- 테스트: `should send the amount 5,000 when 포인트 충전하기 is clicked with 5,000` (frontend/src/components/PointChargeModal.test.tsx:83) — `chargePoints(5000)` 호출
- 테스트: `should pass the new balance to onCharged when the charge succeeds` (PointChargeModal.test.tsx:93)
- 구현: `useMutation`의 `onSuccess`가 `onCharged(result.balance)` (frontend/src/components/PointChargeModal.tsx:43-46), `handleCharged`가 `setQueryData` 후 `setChargeOpen(false)` (MyPointsPage.tsx:73-76), `chargePoints`는 `POST /me/points/charges` (points.ts:20-22)
- 근거: 17,000은 가짜 API 응답값이지만, 화면이 "응답의 새 보유로 고친다"는 설계이므로 그 값이 카드에 반영되는 것이 검사 대상이다. 보낸 금액이 5,000인 것은 팝업 테스트가 따로 본다

### AC 11 — Given 충전이 `POINT_BALANCE_LIMIT`로 거부됨, Then 팝업에 "보유 포인트는 1,000,000포인트를 넘을 수 없습니다", 팝업은 열려 있다

✅ 충족
- 테스트: `should keep the popup open with 보유 포인트는 1,000,000포인트를 넘을 수 없습니다 when the charge is rejected with POINT_BALANCE_LIMIT` (MyPointsPage.test.tsx:97) — 409 `ApiError`를 던지게 하고, 미리 잡아 둔 dialog 노드의 글에 문구가 나타나기를 기다린다
- 테스트: `should return 409 with code POINT_BALANCE_LIMIT when service rejects the charge over the limit` (PointControllerTest.java:217)
- 구현: `mutation.isError`이면 `errorMessage(mutation.error)`를 `role="alert"`로 (PointChargeModal.tsx:132-136). `errorMessage`는 서버 본문 `message`를 쓴다 (frontend/src/api/client.ts:38-44). 서버 문구는 `ErrorCode.POINT_BALANCE_LIMIT` 메시지로 사양 표(docs/result/spec-fixed.md:242)와 같은 글
- 근거: 실패 시 `onCharged`·`onClose`를 부르지 않으므로 팝업이 남는다. 테스트는 "열려 있음"을 따로 단언하지 않고, 팝업이 닫혔다면 떼어진 노드에 문구가 그려지지 않아 실패하는 방식으로 간접 확인한다(약하지만 성립)

---

### 요약

```
AC 11개 중 — ✅ 10 / ⚠️ 1 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

AC 6은 테스트로 막을 갭이 아니라 기록 위치의 문제다.

- AC 6: `/harness:create-pr` 단계에서 PR 본문에 이 문서 `### Green 기록`의 표(방어 전 1회차/2회차, 방어 후)를 그대로 옮긴다. PR이 생긴 뒤 `gh pr view` 본문에 "방어 전" 칸(성공 10, 최종 보유 1,000,000, 원장 합 1,090,000)이 있으면 AC 6은 충족이다.

(선택) 약한 단언을 조이는 시나리오:

- [ ] [예외] `PointIntegration` — should reject an SQL update that sets a HOLD balance to 1,000,001 with the hold max constraint
- [ ] [예외] `MyPointsPage` — should still show the charge popup after the charge is rejected with POINT_BALANCE_LIMIT

### 가짜 테스트 목록

가짜 테스트(인자 없는 예외 단언, `await` 누락, 단언 없음, 목 반환값만 단언)는 찾지 못했다. 약한 단언 두 곳:

- `PointIntegrationTest.java:363-365`, `:374-376` — `isInstanceOf(DataIntegrityViolationException.class)`만 본다. 메시지에 `CK_POINT_ACCOUNT_HOLD_MAX` / `CK_POINT_ACCOUNT_BALANCE_MIN`이 있는지(`hasMessageContaining`)를 더하면 어느 제약이 막았는지까지 고정된다.
- `MyPointsPage.test.tsx:107-108` — 팝업이 열려 있음을 간접으로만 본다. 문구 확인 뒤 dialog가 여전히 있는지(`getByRole` dialog `포인트 충전하기`)를 단언하면 명시된다.

### 실행한 명령 목록

1. `cat .claude/harness.json` → scenariosDir `docs/result/scenarios` 확인
2. `gh issue view 72` → AC 11개 확인
3. `cat docs/result/scenarios/issue-72.md` + `ls` donation 소스·테스트·마이그레이션·매퍼 → 시나리오 37, AC 대조표, Green 기록 확인. 테스트 파일 3개, V10·V11 있음
4. `cat -n` PointService·PointController·PointMapper·PointMapper.xml·V10·V11, `grep` ErrorCode → 구현 확인, `POINT_BALANCE_LIMIT`는 CONFLICT
5. `cat -n` PointIntegrationTest / PointServiceTest / PointControllerTest → 단언 본문 확인
6. `cat -n` points.ts·PointChargeModal.tsx·MyPointsPage.tsx와 두 테스트 파일 → 화면 구현·단언 확인
7. `grep errorMessage client.ts`, `grep 1,000,000 pointCharge.ts spec-fixed.md` → 서버 message를 표시, 사양 문구와 일치
8. `git show cbcb1de --stat`, `git show cbcb1de:` PointService.java·PointMapper.xml, `git show e63eed1 --stat`, `git log main..HEAD`, `git ls-tree cbcb1de` migration → 방어 전 코드가 read-then-set, 그 시점 V11 없음
9. `gh pr list --head feat/donation/issue-72 --state all` → 출력 없음(PR 없음). `git diff --stat 0d1f629 HEAD --` V10 → 출력 없음(V10 불변)
10. `JAVA_HOME=$HOME/.jdks/liberica-21.0.7 ./gradlew test --tests "com.livestream.donation.*"` → BUILD SUCCESSFUL. 결과 XML: Controller 4, Integration 17, Service 2+7, 실패 0. `[defect-repro]` 출력 2회 모두 success=1, POINT_BALANCE_LIMIT=9, balance=1000000, ledgerSum=1000000
11. `npx vitest run PointChargeModal.test.tsx MyPointsPage.test.tsx` → 2 files, 16 tests passed
12. `node` harness `scripts/check-scenarios.mjs 72 main` → 시나리오 37 · 테스트 37 · 불일치 0

### 구현자 이견

- **AC 6 (⚠️ PR 본문 칸)** — 판정 근거(PR이 아직 없다)는 사실이다. 이번 작업은 지시상 PR을 만들지 않는다(시나리오~보안 점검까지). 방어 전·후 수치 표는 이 문서 "### Green 기록"에 있고, PR을 만드는 단계(`/harness:create-pr`)에서 그 표를 본문 "방어 전/방어 후" 칸으로 옮기면 충족된다. 코드·테스트로 메울 갭은 아니라고 본다.

---

## 리팩터

- 범위: `git diff origin/main...HEAD`의 소스 16개(donation 패키지 8, `ErrorCode`, V10·V11, `PointMapper.xml`, 프론트 `api/points.ts`·`PointChargeModal.tsx`·`.module.css`·`MyPointsPage.tsx`·`.module.css`).
- 고친 것(커밋 `refactor: bind the point hold limit to PointService.HOLD_MAX`): `PointMapper.xml` `addToHold`의 상한 숫자 `1000000`을 `<bind name="holdMax" value="@com.livestream.donation.PointService@HOLD_MAX"/>` + `#{holdMax}`로 바꿨다. 기준: 매직 넘버 + 방어를 넣은 뒤 쓰이지 않던 상수. 상한이 Java 상수 한 곳에 모인다(V11 `CHECK`의 숫자는 마이그레이션이라 그대로).
- 함께(사용자 승인, 리팩터 아님 — `test:` 커밋 따로): AC 검증의 약한 단언 두 곳을 조였다. `CHECK` 테스트가 걸린 제약 이름(`CK_POINT_ACCOUNT_HOLD_MAX`·`CK_POINT_ACCOUNT_BALANCE_MIN`)을, `MyPointsPage`의 상한 거부 테스트가 팝업이 열려 있음을 직접 단언한다. 시나리오 문장은 그대로.
- 손대지 않은 것: 그 밖의 파일은 기준에 걸리는 것이 없다. `"CHARGE"` 문자열은 한 곳뿐(세 번째 반복 전).
- 테스트: 시작(Green 마지막 전체 실행)·끝(리팩터 뒤 전체 `{test}`) 모두 백엔드 BUILD SUCCESSFUL·프론트 187개 통과.

---

## 보안 점검

- 타입: `{typecheck}` — `compileJava compileTestJava` 성공, `tsc -b` 성공.
- 의존성: `{audit}`(`npm audit`) 0건. 이번 이슈는 의존성을 바꾸지 않았다(워크트리에 `npm ci`만). 백엔드 감사 명령은 설정에 없다. `securityExceptions` 대장은 비어 있다(설정값 없음).
- 비밀값: 바뀐 소스에서 시크릿 패턴·알려진 접두사 0건, `.env` 추적·커밋 0건, `VITE_`·`import.meta.env` 사용 없음.
- 인증·권한: 두 API 모두 `anyRequest().authenticated()`(비로그인 401 — 변이로 확인). 회원 id는 세션 주체(`LoginMember`)에서만 읽는다 — 요청 본문·경로로 남의 계정을 고를 수 없다.
- CSRF: `POST /api/me/points/charges`는 `OriginValidationFilter`(안전하지 않은 메서드에 `Origin` 검사)를 거친다. 통합 테스트가 허용 `Origin`을 실어 보낸다.
- SQL: `${}` 문자열 치환 없음. PL/SQL 블록도 전부 바인드 변수(`#{}`). `holdMax`는 Java 상수를 `<bind>`로 바인드한다.
- 입력: 금액은 `long`. 숫자 아님·`long` 범위 밖은 400 `INVALID_INPUT`(기존 처리), 음수·0·규칙 위반은 서비스가 `INVALID_INPUT`. 잔액 합은 Oracle `NUMBER`라 넘침이 없다.
- 로그·에러: 바뀐 운영 코드에 로그 출력 없음. 실패 응답은 기존 `{code, message}`.

| 분류 | 파일·줄 | 무엇 | 왜 이 분류 | 어떻게 |
| --- | --- | --- | --- | --- |
| 🔴 | — | 없음 | | |
| 🟡 | `frontend/src/components/PointChargeModal.tsx:22`(안내보기) | "같은 충전 요청이 두 번 들어와도 … 한 번만 충전됩니다" — `Idempotency-Key`는 #74라 이 이슈만 머지된 동안에는 사실과 다르다(버튼 막기는 편의일 뿐, 응답이 늦어 다시 보내면 두 번 들어간다) | 동작은 하지만 사용자에게 틀린 약속. 이슈 본문이 이 상태를 허용했다 | #74에서 멱등 처리를 넣으면 맞게 된다. #74 전에 배포한다면 이 줄을 잠시 빼는 것을 검토 |
| 🟡 | `PointController`·`PointService.charge` | 충전 횟수 제한이 없다. 무료라 자동으로 반복하면 원장이 커진다 | 사양 8절 횟수 제한은 #76 범위 | #76(1분 30회) |
| 🟡 | `PointMapper.xml` `addToHold` `timeout="3"` | 행 잠금 대기가 3초를 넘으면 JDBC 쿼리 타임아웃 예외가 처리기 없이 500으로 나간다(본문은 Spring 기본 오류, 내부 정보 없음). 화면은 "잠시 후 다시 시도해 주세요" | 의도된 끊기라 동작은 맞다. 응답 코드만 일반 500 | 측정(#81)에서 실제로 나오면 전용 코드(예: 409·503)를 검토 |
| ⚪ | `PointIntegrationTest.java:183` | `System.out.printf`로 `[defect-repro]` 수치 출력 | 테스트 코드, 개인정보 없음(회원 id도 찍지 않는다). 재현 수치를 남기는 용도 | 그대로 |
| ⚪ | `V11` `CHECK` | 앱 경로에서 `CHECK` 위반 예외(`DataIntegrityViolationException`)를 처리하지 않는다 | 조건부 UPDATE가 먼저 막아 앱에서는 닿지 않는다. SQL 직접 수정을 막는 마지막 방어선 | 그대로 |

🔴가 없어 수정·재스캔 단계는 건너뛰었다.
