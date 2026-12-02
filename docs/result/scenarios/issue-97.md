# 이슈 #97 — 인기 채널 적립을 슬롯 16개로 나눠 행 잠금 줄을 없앤다(PRD D4 대비책 B)

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/97
> PRD: `docs/result/prd/donation.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- **PRD D4 대비책 B** — `point_account_slot(account_id, slot, balance)`로 `EARN`을 슬롯 16개로 나누고 후원마다 무작위 슬롯 하나에 더한다. 적립 포인트 = 슬롯 합. 원장·요청 기록·API는 그대로. 다시 여는 조건("측정에서 사양 기준을 넘으면 B")이 #81에서 충족됐다(초당 500 p95 8.5초).
- **PRD D1** — 잠그는 순서는 그대로 후원자 `HOLD` → 스트리머 `EARN`(이제 슬롯 행 하나). 적립 UPDATE에 `timeout="3"`. 슬롯 합 읽기는 잠그지 않는다.
- **PRD D3** — 원장 한 줄 모양 그대로. RECEIVE 줄의 `balance_after`는 갱신 직후 같은 블록에서 읽은 슬롯 합(그 트랜잭션이 보는 적립 포인트).
- **#80 정합성 대조** — 잔액 = `a.balance + NVL(슬롯 합, 0)`. `HOLD`는 슬롯이 없어 그대로, `EARN`은 계정 행이 0이라 슬롯 합. 누가 SQL로 `EARN` 계정 행을 고쳐도 어긋남으로 잡힌다.

### 저장 구조 — `V14__create_point_account_slot.sql`

```sql
CREATE TABLE point_account_slot (
    account_id NUMBER     NOT NULL,
    slot       NUMBER(2)  NOT NULL,
    balance    NUMBER(19) DEFAULT 0 NOT NULL,
    CONSTRAINT pk_point_account_slot PRIMARY KEY (account_id, slot),   -- 외래 키 색인을 겸한다
    CONSTRAINT fk_point_account_slot_account FOREIGN KEY (account_id) REFERENCES point_account (id),
    CONSTRAINT ck_point_account_slot_balance CHECK (balance >= 0),
    CONSTRAINT ck_point_account_slot_range CHECK (slot BETWEEN 0 AND 15)
);
-- 행이 있는 DB용: 기존 EARN마다 슬롯 16개, 기존 잔액은 슬롯 0으로 옮기고 계정 행은 0
INSERT INTO point_account_slot (account_id, slot, balance)
    SELECT a.id, s.n, CASE WHEN s.n = 0 THEN a.balance ELSE 0 END
    FROM point_account a CROSS JOIN (SELECT LEVEL - 1 AS n FROM dual CONNECT BY LEVEL <= 16) s
    WHERE a.type = 'EARN';
UPDATE point_account SET balance = 0 WHERE type = 'EARN';
```

### 타입

```java
// com.livestream.donation.EarnChange — PointMapper.addToEarn의 입력과 출력
public class EarnChange {
    public EarnChange(long memberId, long amount, int slot);
    public long getMemberId(); public long getAmount(); public int getSlot();
    public Long getAccountId(); public void setAccountId(Long accountId);   // RETURNING
    public Long getBalance();   public void setBalance(Long balance);       // 갱신 뒤 슬롯 합
}
```

```java
// com.livestream.donation.PointMapper (SQL은 mapper/donation/PointMapper.xml)
int createEarnSlots(@Param("memberId") long memberId, @Param("slotCount") int slotCount); // 그 회원 EARN 계정에 슬롯 0..n-1
void addToEarn(EarnChange change);         // HoldChange → EarnChange. CALLABLE, timeout 3:
                                           // 슬롯 한 행 UPDATE ... RETURNING account_id, 같은 블록에서 SUM(slot) → balance
Optional<Long> findEarnBalance(long memberId);   // 그대로. SQL만 슬롯 합
long countLedgerAccounts(boolean recentOnly);    // 그대로(슬롯 조인으로 계정 수가 늘지 않아야 한다)
List<LedgerMismatch> findLedgerMismatches(boolean recentOnly); // 잔액 = a.balance + NVL(슬롯 합, 0)
```

```java
// com.livestream.donation.DonationService
public static final int EARN_SLOTS = 16;
// 슬롯은 ThreadLocalRandom.current().nextInt(EARN_SLOTS).
// createEarnAccountIfAbsent: MERGE가 1(새로 만듦)이면 같은 트랜잭션에서 createEarnSlots(streamerId, EARN_SLOTS).
// 동시에 온 첫 후원의 늦은 쪽은 지금처럼 DuplicateKeyException = 이미 있음(먼저 커밋한 쪽이 계정과 슬롯 16개를 같이 만들었다)
```

perf 스크립트: `perf/donation-verify.sql`은 대조와 같은 식, `perf/donation-reset.sql`은 `point_account` 앞에서 `DELETE FROM point_account_slot`, `perf/donation-run.sh`는 결과 폴더만 `ISSUE` 변수(기본 81)로 받는다. 측정 조건은 바꾸지 않는다.

### 판단이 갈렸던 지점 (2026-12-02 사용자 승인)

- RECEIVE `balance_after` — 슬롯 합(A)을 골랐다. 슬롯 한 칸 잔액(B)은 비용이 없지만 컬럼 뜻이 바뀐다. 어느 쪽이든 동시에 커밋되는 다른 슬롯 때문에 EARN 줄의 `balance_after`가 앞줄과 그대로 이어지지는 않는다. 이 값을 읽는 곳은 충전 내역(HOLD)뿐이다.
- 슬롯은 계정을 만들 때 16개를 한 번에 만든다. 슬롯마다 지연 MERGE는 첫 삽입 경쟁이 16곳으로 는다.
- 슬롯은 Java에서 고른다. SQL `WHERE slot = DBMS_RANDOM...`은 행마다 다시 계산되어 0행이나 여러 행이 바뀔 수 있다.
- 기존 테스트의 `balanceOf(…, "EARN")` 조회 도우미는 "계정 행 + 슬롯 합"을 읽게 바꾼다(저장 위치가 바뀐 것이고 단언은 그대로). `DonationServiceTest`의 `addToEarn` 가짜는 `EarnChange`로.

### 에러 케이스

새로 만들지 않는다. API 응답·오류 코드·원장 줄 수는 그대로다.

### 측정 계획 (AC 6·7)

조건은 #81과 같다: `perf/compose.donation.yml`(`-p live-streaming-perf`), api 2대(각 1코어·512MB, Hikari 10, Tomcat 200), Oracle `cpus: 1.0`·2GB, k6 2.1.0, nginx 경유, 회원 2,000명 차례로, 횟수 제한 켬, 1건 100포인트, 워밍업 50/s 30초, 회차마다 `donation-reset.sql` + `point:rate:*` 삭제 → 측정 → `donation-verify.sql`. 바꾸는 것은 슬롯 하나다. 원시 결과는 `docs/perf/issue-97/{이름}/`.

| 회차 | 목적 | 횟수 | 1회 시간(고정비·setup 약 1.8분 + 워밍업 0.5분 + 부하) | 합 |
| --- | --- | --- | --- | --- |
| 스택 기동·빌드 | V14 적용, 데모 채널·송출 | 1 | 약 10분 | 10분 |
| 마이그레이션 확인 | 볼륨에 남은 #81 데이터에서 V14 뒤 `donation-verify.sql` 어긋난 계정 0, 슬롯 수 = EARN 계정 × 16 | 1 | 약 1분 | 1분 |
| 회원 준비 | `donation-prepare.js`(이미 있으면 409로 넘어감) | 1 | 약 3분 | 3분 |
| 스모크 | target 100, 도구·슬롯 확인(판정 안 함, 스택 직후 첫 회차) | 1 | 5.5분 | 5.5분 |
| 판정 target 100 | 합격 기준 | 3 | 5.5분 | 16.5분 |
| 판정 target 500 | 합격 기준 | 3(조기 멈춤 규칙) | 5.7분 | 17분 |
| 계단 120·140·160·180 | 한계 이동(#81 `steps-fine`과 같은 값) | 1 | 6.3분 | 6.3분 |
| 계단 200·300·400 | 〃(#81 `steps-down`) | 1 | 5.6분 | 5.6분 |
| 계단 500·600·700·800·900 | 〃(#81 `steps`) | 1 | 7.5분 | 7.5분 |

- **반복·조기 멈춤:** 판정 조합마다 3회, 3회 모두 통과해야 합격. 1회차가 `dropped_iterations` > 목표 요청 수의 10% 또는 p95 ≥ 1,500ms(기준의 5배)면 그 조합의 남은 회차를 건너뛰고 "불합격(조기 멈춤)". 합격 쪽에는 쓰지 않는다.
- **계단:** #81과 같은 값·같은 방식(단계 60초, 단계 사이 쉬지 않음 — 기준선과 비교하려고 같게 둔다). 계단은 판정하지 않고 기록한다. 900까지 안 넘으면 "이 조건에서 900 초과"로 적는다(회원 2,000명·1분 30회 제한 때문에 1,000부터는 조건이 깨진다). 계단 회차는 더하지 않는다.
- **예상 총 소요:** 약 72분(최대). 500이 조기 멈춤이면 약 61분. 실제 소요가 1.5배(약 108분)를 넘으면 남은 회차를 돌지 않고 멈춘다.
- **도구 실패로 멈추는 경우:** k6 종료 코드가 0·99가 아니다, `verify.txt`의 어긋난 계정이 0이 아니다, 응답에 의도하지 않은 429·5xx가 있다.
- 사용자 스택(`live-streaming`)은 건드리지 않는다. 끝나면 측정 스택만 `down`(볼륨 옵션 없이).

### 이 이슈에서 만들지 않는 것

- 슬롯 수 설정화, 슬롯 합치기
- Hikari 풀·Tomcat 스레드·Oracle CPU 조정 — 한 번에 한 가지만
- 화면 변경
- PRD D4 본문 결정은 바꾸지 않는다(Green에서 "B를 #97에서 만들었다" 한 줄만 덧붙인다)

---

## 테스트 시나리오

### 정상

- [ ] [정상] `donate` — should add the received amount to exactly one earn slot between 0 and 15 when a member donates 300
- [ ] [정상] `donate` — should create sixteen earn slots when this donation creates the streamer's earn account
- [ ] [정상] `POST /api/channels/{channelId}/donations` — should leave the streamer's earn slots summing to 300 when a member donates 300 to a live channel
- [ ] [정상] `POST /api/channels/{channelId}/donations` — should write the RECEIVE ledger line with balance after 500 when the streamer already earned 200 and a member donates 300
- [ ] [정상] `earnings` — should return 600 when earn slots 0, 7 and 15 hold 100, 200 and 300
- [ ] [정상] `donation-reset.sql` — should leave no earn slots

### 경계

- [ ] [경계] `donate` — should not create earn slots when the streamer's earn account already exists
- [ ] [경계] `donate` — should not create earn slots when another donation created the streamer's earn account first
- [ ] [경계] `POST /api/channels/{channelId}/donations` — should spread donations over more than one earn slot when 50 different members each donate 100 to the same channel at the same time
- [ ] [경계] `POST /api/channels/{channelId}/donations` — should keep the earn slot sum equal to the RECEIVE ledger sum when 50 different members each donate 100 to the same channel at the same time
- [ ] [경계] `POST /api/channels/{channelId}/donations` — should create exactly sixteen earn slots when two members make the streamer's first donations at the same time
- [ ] [경계] `earnings` — should return zero when the streamer's earn account has sixteen empty slots
- [ ] [경계] `reconcileAll` — should log no POINT_LEDGER_MISMATCH for an EARN account whose three ledger lines landed in three different slots
- [ ] [경계] `reconcileAll` — should count an EARN account with sixteen slots as one checked account
- [ ] [경계] `donation-verify.sql` — should not count an earned account whose ledger lines are spread over several slots that sum to the ledger

### 예외

- [ ] [예외] `POST /api/channels/{channelId}/donations` — should leave every earn slot unchanged when a member with 200 donates 300
- [ ] [예외] `reconcileRecent` — should log POINT_LEDGER_MISMATCH for an EARN account when one of its earn slots is raised by 100 with SQL
- [ ] [예외] `reconcileAll` — should log POINT_LEDGER_MISMATCH for an EARN account whose account row balance is raised by 100 with SQL while its slots match the ledger
- [ ] [예외] `donation-verify.sql` — should count an earned account whose slot sum differs from its ledger sum

---

## 기존 구현으로 이미 동작하는 시나리오

Red를 돌리기 전에 선언했다(2026-12-02 사용자 승인). 슬롯 조인을 넣다가 틀리면 깨지는 회귀 방어라, 슬롯을 읽지 않는 지금 코드에서도 통과한다.

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| ------------------------------- | --------- | ----------- |
| [경계] `reconcileAll` — should count an EARN account with sixteen slots as one checked account | `backend/src/main/resources/mapper/donation/PointMapper.xml:117` | #80 |
| [경계] `earnings` — should return zero when the streamer's earn account has sixteen empty slots | `backend/src/main/resources/mapper/donation/PointMapper.xml:13`, `backend/src/main/java/com/livestream/donation/StudioRevenueService.java:22` | #78 |

---

## AC 대조

이슈 본문에 AC 목록이 따로 없어 "할 것"과 "합격 기준"을 조건 단위로 쪼갰다. AC 8은 저장소 규칙(CLAUDE.md "행이 있는 DB에서도 적용되게")에서 왔다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 후원마다 `EARN` 슬롯 16개 중 무작위 하나에 더한다 | 테스트 | `[정상] donate — … exactly one earn slot between 0 and 15 …`, `[정상] donate — should create sixteen earn slots …`, `[경계] donate — … already exists`, `[경계] donate — … created … first`, `[경계] POST … — should spread donations over more than one earn slot …`, `[경계] POST … — should create exactly sixteen earn slots when two members make the streamer's first donations at the same time`.<br>뺀 경계: 슬롯 번호 −1·16 — Java가 `nextInt(16)`으로만 고르고 `CHECK (slot BETWEEN 0 AND 15)`가 막는다. 슬롯 0·15 끝값은 `[정상] earnings`가 읽기 쪽에서 쓴다 |
| 2. 적립 포인트 = 슬롯 합 | 테스트 | `[정상] earnings — should return 600 when earn slots 0, 7 and 15 …`, `[경계] earnings — … sixteen empty slots`, `[정상] POST … — … earn slots summing to 300 …`. 계정이 없을 때 0은 기존 `StudioRevenueIntegrationTest` "should return zero before the first donation …"가 그대로 지킨다 |
| 3. 원장·요청 기록·API는 그대로 | 테스트 | `[정상] POST … — should write the RECEIVE ledger line with balance after 500 …`, `[예외] POST … — should leave every earn slot unchanged when a member with 200 donates 300`. 응답 모양·원장 줄 수·요청 기록은 기존 `DonationIntegrationTest`·`PointRequestIntegrationTest`·`DonationControllerTest`가 단언을 바꾸지 않고 다시 통과해야 한다(조회 도우미만 슬롯 합으로) |
| 4. "적립 = 원장 합" 대조(#80)는 슬롯 합으로 본다 | 테스트 | `[예외] reconcileRecent — … one of its earn slots is raised by 100 …`, `[예외] reconcileAll — … account row balance is raised by 100 … while its slots match …`, `[경계] reconcileAll — … three ledger lines landed in three different slots`(조인으로 합이 부풀지 않는다), `[경계] reconcileAll — should count an EARN account with sixteen slots as one checked account`, `[경계] POST … — should keep the earn slot sum equal to the RECEIVE ledger sum …` |
| 5. 측정 뒤 보유·적립 포인트 = 원장의 합 | 테스트 + 측정 기록 | SQL이 맞는지: `[예외] donation-verify.sql — … slot sum differs …`, `[경계] donation-verify.sql — … spread over several slots …`, `[정상] donation-reset.sql — should leave no earn slots`. 결과: `## 후원 부하 측정`·`## 인기 채널 한계` 표의 "어긋난 계정" 칸과 `docs/perf/issue-97/{회차}/verify.txt` |
| 6. 초당 100·500건 3분(회원 2,000명, Spring 2개, 횟수 제한 켬): p95 ≤ 300ms, 부족 외 실패 0 | 측정 기록 | `## 후원 부하 측정` 절. 기준은 #81과 같은 k6 thresholds(`http_req_duration{scenario:target} p(95)<=300`, `unexpected_failures count==0`, 유효 조건 `dropped_iterations count==0`). 조합마다 3회(조기 멈춤 규칙). 부하 지연은 자동 테스트로 묶으면 흔들린다 |
| 7. #81과 같은 조건으로 다시 재서 비교하고, 계단 120~900으로 한계가 어디로 옮겨 가는지 남긴다 | 측정 기록 | `## 인기 채널 한계`·`## #81과 비교` 절. 같은 스크립트·데이터·초기화·Oracle 1코어·풀·스레드 기본값, 바꾼 것은 슬롯뿐. 계단 12단계 값은 #81과 같다. `## 측정 환경`에 대상 커밋·도구 버전 |
| 8. 행이 있는 DB에 V14를 적용해도 적립 포인트가 그대로다 | 수동 확인 | `## 마이그레이션 확인` 절. 측정 스택 Oracle 볼륨에 남은 #81 데이터(V13 상태)에 V14가 적용된 직후 `donation-verify.sql` 어긋난 계정 0, `EARN` 계정 수 × 16 = 슬롯 수. 테스트 DB는 빈 DB로 시작해 V14가 옮길 행이 없다 |

**커버리지:** AC 8개 / 시나리오 19개 / 미커버 0개 / 테스트 아닌 확인 4개(AC 5는 테스트 + 측정 기록)

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 대조 SQL이 원장과 슬롯을 한 번에 조인하면 원장 합이 슬롯 수만큼 부풀어(또는 슬롯 합이 원장 줄 수만큼) 정상 계정을 어긋남으로, 어긋난 계정을 정상으로 본다 | 시나리오 | [경계] `reconcileAll` — should log no POINT_LEDGER_MISMATCH for an EARN account whose three ledger lines landed in three different slots / [경계] `donation-verify.sql` — should not count an earned account whose ledger lines are spread over several slots that sum to the ledger |
| 같은 스트리머의 첫 후원이 동시에 오면 슬롯이 16개가 아니게(빠지거나 겹치게) 만들어진다 | 시나리오 | [경계] `POST /api/channels/{channelId}/donations` — should create exactly sixteen earn slots when two members make the streamer's first donations at the same time |
| 기존 적립 잔액이 있는 DB에서 V14 뒤 적립 포인트가 사라지거나 두 배가 된다 | 수동 확인 | AC 8, `## 마이그레이션 확인` |
| 슬롯을 SQL에서 무작위로 고르면 한 후원이 0개나 여러 슬롯에 더해진다 | 시나리오 | [정상] `donate` — should add the received amount to exactly one earn slot between 0 and 15 when a member donates 300 |
| 슬롯 합을 읽는 SELECT가 다른 슬롯을 잠가 줄이 다시 생기거나 데드락이 난다 | 이미 막힘 | Oracle 일반 SELECT는 행을 잠그지 않는다. 잠금 순서 `HOLD` → 슬롯 하나는 D1(`DonationService.java:63-67`) 그대로. 동시 50건 시나리오가 데드락 없이 끝나는지 함께 본다 |

---

## Red 기록

새 테스트 19개. `DonationServiceTest`(단위)는 파일 단위로 바로 돌렸고, 통합 테스트(`DonationIntegrationTest`·`StudioRevenueIntegrationTest`·`PointLedgerReconcilerIntegrationTest`·`DonationPerfSqlTest`)는 컨테이너를 띄우므로 다 쓰고 한 번에 돌렸다. `check-scenarios.mjs 97 main`: 시나리오 19 · 더한 테스트 19 · 불일치 0.

- 좋은 실패 17개: 단위 4개는 stub `DonationService.pickEarnSlot()`의 `UnsupportedOperationException: not implemented`. 통합은 단언 실패(슬롯이 비어 있음, 대조가 계정 행만 봄, verify SQL이 슬롯을 안 봄) 또는 stub 경유 not implemented. `donation-reset.sql`은 슬롯이 남아 `point_account` 삭제가 외래 키(`fk_point_account_slot_account`)에 걸린다 — 슬롯을 지우지 않는 결함 그대로다.
- stub: `EarnChange`(타입), `PointMapper.createEarnSlots`(XML `RAISE_APPLICATION_ERROR … not implemented`), `PointMapper.addToEarn`의 인자 타입(`HoldChange` → `EarnChange`, SQL은 그대로), `DonationService.EARN_SLOTS`·`pickEarnSlot()`(not implemented), `V14__create_point_account_slot.sql`(테이블 정의만 — 테스트가 슬롯을 심으려면 표가 있어야 한다. 기존 행 옮기기는 Green).
- **기존 테스트가 Red 동안 실패한다.** `donate`가 stub `pickEarnSlot()`을 지나가므로 후원을 거치는 기존 테스트(단위·통합)가 not implemented로 실패한다. stub이 후원 경로 한가운데 있어서 생기는 것이고 Green에서 돌아와야 한다.
- 전체 실행(`{test}`): 백엔드 824개 중 69개 실패 = 새 테스트 17개 + 후원을 거치는 기존 테스트 52개(`DonationServiceTest` 9, `DonationIntegrationTest` 12, `StudioRevenueIntegrationTest` 13, `PointRequestIntegrationTest` 11, `ChatWebSocketIntegrationTest` 5, `PointLedgerReconcilerIntegrationTest` 2 — 모두 stub의 not implemented 또는 그 때문에 후원이 안 된 결과). 새 테스트 중 통과 2개는 위에서 선언한 것. 프론트 268개 통과.
- 테스트 도우미를 바꾼 것(단언은 그대로): `DonationIntegrationTest`·`PointRequestIntegrationTest`의 `balanceOf`는 "계정 행 + 슬롯 합"을 읽는다(적립 포인트가 슬롯으로 옮겨 간다). `DonationServiceTest`의 `addToEarn` 가짜는 `EarnChange`로. `DonationPerfSqlTest.clearPointTables`는 `point_account_slot`부터 지운다.

### 기존 구현으로 통과
- `should count an EARN account with sixteen slots as one checked account` — `backend/src/main/resources/mapper/donation/PointMapper.xml:117`
- `should return zero when the streamer's earn account has sixteen empty slots` — `backend/src/main/resources/mapper/donation/PointMapper.xml:13`, `StudioRevenueService.java:22`

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- `should spread donations over more than one earn slot when 50 different members each donate 100 to the same channel at the same time` — 원인: 회원 50명을 만드는 `DonationIntegrationTest.signUp()`이 6자리 난수 이메일을 써 공유 DB의 다른 회원과 겹쳤다(`BusinessException: 이미 가입된 이메일입니다` — 나쁜 실패) / 고친 것: `signUp()`의 이메일·닉네임을 UUID로 / 고친 뒤 실패: `AssertionError`(값이 있는 슬롯 0개, 기대 2개 이상)
