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

### 측정 계획 (AC 6·7) — 2차안(전후 짝 측정, 승인)

> 1차안(#81 표와 비교)은 #81 기준선(66604dc) 뒤에 #75 후원 알림(커밋 뒤 Redis 발행)이 들어와 슬롯 효과와 알림 비용이 섞여서 바꿨다.

**짝.** "슬롯 없는 기준선" = 이 이슈의 부모 `0de1f83`의 백엔드(main 병합 `ce750c1`은 문서·설정만 들어와 백엔드가 같다). "슬롯 적용본" = 이 브랜치. 두 커밋의 `backend/src/main` 차이는 슬롯뿐이다 — `DonationService.java`(슬롯 선택·슬롯 생성), `EarnChange.java`(새 타입), `PointMapper.java`(`createEarnSlots`, `addToEarn` 인자), `PointMapper.xml`(`createEarnSlots`·`addToEarn`·`findEarnBalance`·`findLedgerMismatches`), `V14__create_point_account_slot.sql`(5파일 +127 −20). 기준선을 먼저, 슬롯 적용본을 다음에 잰다. #81 표는 참고로만 옆에 적는다.

**같게 두는 것.** 측정 스크립트(`perf/donation-load.js`·`donation-common.js` 그대로), 조건(api 2대 각 1코어·512MB, Hikari 10, Tomcat 200, Oracle 1코어·2GB, 회원 2,000명 차례로, 횟수 제한 켬, 1건 100포인트, 워밍업 50/s 30초), 회차마다 초기화(포인트 표 + `point:rate:*`), 회차 순서(스모크 → 100 ×3 → 500 ×3), 같은 스택 데이터(기준선이 만든 회원·채널 위에 슬롯 적용본을 올린다 — 이때 V14가 행이 있는 DB에 적용되어 AC 8을 같은 흐름에서 확인한다), 다른 작업 없는 호스트(측정 중 테스트·빌드·다른 측정 금지, 시작 때 `docker ps`를 남긴다). 기준선 DB에는 슬롯 표가 없어 초기화·대조 SQL은 `0de1f83`의 것을 쓴다(`SQL_REV`).

| 단계 | 회차 | 횟수 | 시간 |
| --- | --- | --- | --- |
| 기준선 | 스택 기동(0de1f83 백엔드로 api 이미지, Oracle 초기화) + 데모 채널·송출 + 회원 준비 | 1 | 약 11분 |
| 기준선 | 스모크 target 100(판정 안 함) | 1 | 5.5분 |
| 기준선 | target 100 | 3 | 16.5분 |
| 기준선 | target 500 | 3(조기 멈춤이면 1) | 17분(5.7분) |
| 슬롯 | api 다시 빌드(V14 적용) + 마이그레이션 확인 | 1 | 약 4분 |
| 슬롯 | 스모크 · target 100 ×3 · target 500 ×3 | 위와 같음 | 39분(27.7분) |
| 슬롯 | (조건부) 계단 500~900 → 200~400 → 120~180, 단계 60초·쉬지 않음(#81과 같은 값·순서) | 판정이 기준선과 다를 때만 1씩 | 19.4분 |

- **예상 총 소요:** 계단 없이 최대 약 93분(500이 두 단계 모두 조기 멈춤이면 약 70분), 계단까지 최대 약 113분.
- **예산:** 계획 전체 누적 170분(113 × 1.5). 스택 기동·재빌드·재시작·재개를 모두 포함하고, 실행기를 다시 불러도 `plan-start`의 처음 시각에서 잰다. 넘으면 남은 회차를 돌지 않는다.
- **반복·조기 멈춤:** 판정 조합마다 3회, 3회 모두 통과해야 합격. 1회차가 dropped > 목표 요청의 10% 또는 p95 ≥ 1,500ms면 남은 반복을 건너뛰고 "불합격(조기 멈춤)" — 그 조합에는 중앙값을 내지 않는다. 측정 중 유효 조건을 바꾸면 끝난 회차에 소급하지 않는다.
- **계단 조건:** 슬롯 적용본의 target 100·500 판정 중 하나라도 기준선과 다르면 슬롯 적용본에서 계단을 잰다. 기준선 계단은 다시 재지 않고 #81 계단을 참고로 둔다(스택을 기준선으로 되돌리면 V14가 적용된 DB를 기준선 앱이 다룰 수 없다).
- **실행기:** `perf/donation-measure.sh`(start / baseline / slots). 회차는 `perf/donation-run.sh`. 종료 코드 0 통과·99 기준 미달(유효) / 10 대조 불일치 / 11 잠금 표본 실패(0,0으로 채우지 않는다) / 12 k6 0·99 외 / 13 결과 폴더 있음 / 20 예산 초과 / 21 요약 값 못 읽음. meta.txt: 앱 커밋·작업 트리 변경 수·스크립트 해시·SQL 해시·시작·끝·setup_done(측정 구간 = setup_done + 30초)·표본 수·k6 종료 코드·어긋난 계정.
- **병목 근거:** 1초마다 `enq: TX` 대기 세션 수(`locks.csv`) + 대기 대상 객체·SQL(`locks-targets.csv`, `row_wait_obj#` → 객체 이름, sql_id·앞 80자) + Hikari 30초 통계(`pool.csv`, waiting — 측정 compose에서만 `HikariPool` DEBUG 로그를 켠다). 결론은 관측 / 유력 원인 / 확정으로 나누고, "EARN 행"은 대기 대상이 `POINT_ACCOUNT`의 `addToEarn` UPDATE일 때만 확정한다.
- **판정 칸:** 측정 유효(도구 종료 코드, 실제 전송 대 목표, 정합성 대조) / 제품 기준(합격·불합격·판정 보류) / AC 충족.

### 이 이슈에서 만들지 않는 것

- 슬롯 수 설정화, 슬롯 합치기
- Hikari 풀·Tomcat 스레드·Oracle CPU 조정 — 한 번에 한 가지만
- 화면 변경
- PRD D4 본문 결정은 바꾸지 않는다(Green에서 "B를 #97에서 만들었다" 한 줄만 덧붙인다)

---

## 테스트 시나리오

### 정상

- [x] [정상] `donate` — should add the received amount to exactly one earn slot between 0 and 15 when a member donates 300
- [x] [정상] `donate` — should create sixteen earn slots when this donation creates the streamer's earn account
- [x] [정상] `POST /api/channels/{channelId}/donations` — should leave the streamer's earn slots summing to 300 when a member donates 300 to a live channel
- [x] [정상] `POST /api/channels/{channelId}/donations` — should write the RECEIVE ledger line with balance after 500 when the streamer already earned 200 and a member donates 300
- [x] [정상] `earnings` — should return 600 when earn slots 0, 7 and 15 hold 100, 200 and 300
- [x] [정상] `donation-reset.sql` — should leave no earn slots

### 경계

- [x] [경계] `donate` — should not create earn slots when the streamer's earn account already exists
- [x] [경계] `donate` — should not create earn slots when another donation created the streamer's earn account first
- [x] [경계] `POST /api/channels/{channelId}/donations` — should spread donations over more than one earn slot when 50 different members each donate 100 to the same channel at the same time
- [x] [경계] `POST /api/channels/{channelId}/donations` — should keep the earn slot sum equal to the RECEIVE ledger sum when 50 different members each donate 100 to the same channel at the same time
- [x] [경계] `POST /api/channels/{channelId}/donations` — should create exactly sixteen earn slots when two members make the streamer's first donations at the same time
- [x] [경계] `earnings` — should return zero when the streamer's earn account has sixteen empty slots
- [x] [경계] `reconcileAll` — should log no POINT_LEDGER_MISMATCH for an EARN account whose three ledger lines landed in three different slots
- [x] [경계] `reconcileAll` — should count an EARN account with sixteen slots as one checked account
- [x] [경계] `donation-verify.sql` — should not count an earned account whose ledger lines are spread over several slots that sum to the ledger

### 예외

- [x] [예외] `POST /api/channels/{channelId}/donations` — should leave every earn slot unchanged when a member with 200 donates 300
- [x] [예외] `reconcileRecent` — should log POINT_LEDGER_MISMATCH for an EARN account when one of its earn slots is raised by 100 with SQL
- [x] [예외] `reconcileAll` — should log POINT_LEDGER_MISMATCH for an EARN account whose account row balance is raised by 100 with SQL while its slots match the ledger
- [x] [예외] `donation-verify.sql` — should count an earned account whose slot sum differs from its ledger sum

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

## Green 기록

- 운영 코드: `V14__create_point_account_slot.sql`, `EarnChange.java`, `PointMapper.java`·`PointMapper.xml`, `DonationService.java`. 시그니처는 승인본 그대로다.
- Green에서 고친 테스트: `DonationPerfSqlTest`의 초기화 테스트가 다른 테스트가 만든 `EARN` 계정에 슬롯을 다시 넣다 PK 충돌 → 슬롯이 없는 `EARN` 계정에만 넣도록(`NOT EXISTS`) 바꿨다(사용자 승인 A). 단언은 그대로다.
- 전체 테스트 중 `NginxChannelCacheTest`가 타이밍으로 한 번 실패했고 그 클래스만 다시 돌려 통과했다(이번 변경과 무관한 시간 의존 테스트).
- 측정 도구 수정(측정 전, 끝난 회차에 소급 없음):
  - `perf/donation-run.sh` — 결과 폴더가 있으면 멈춘다(13), 잠금 표본 실패를 0,0으로 채우지 않는다(11), 대기 대상 객체·SQL(`locks-targets.csv`)·Hikari 대기(`pool.csv`) 수집, meta에 앱 커밋·작업 트리 변경 수·스크립트/SQL 해시·`setup_done`·표본 수·k6 종료 코드.
  - 새 DB의 `v$system_event`에 `enq: TX` 행이 없어 앞 표본이 비는 문제 → `NVL(SUM(...),0)`. 이 때문에 끝난 첫 기준선 스모크는 `docs/perf/issue-97/aborted/baseline-1/`로 옮기고 판정에 쓰지 않았다.
  - `perf/compose.donation.yml` — `LOGGING_LEVEL_…` 환경 변수는 바인딩에서 소문자가 되어 Hikari DEBUG가 켜지지 않아 `SPRING_APPLICATION_JSON`으로 켠다.
  - `perf/donation-measure.sh`(새 파일) — 기준선·슬롯 단계 실행기. 누적 170분 예산, 재개, 조기 멈춤, 조건부 계단.

## 측정 환경

| 항목 | 값 |
| --- | --- |
| 날짜 | 2026-12-02 04:14Z ~ 05:20Z (누적 66분, 예산 170분) |
| 기준선 앱 | `0de1f83`(이 이슈의 부모) 백엔드 |
| 슬롯 적용본 앱 | `ce750c1` + 작업 트리 변경 14개(이 이슈의 Green 코드, 커밋 전) |
| 측정 스택 | compose 프로젝트 `live-streaming-perf97`, nginx `127.0.0.1:18000`, 데모 채널 2. 끝난 뒤 이 프로젝트만 `down`(볼륨 유지, `-v` 없음) |
| 조건 | #81과 같음: api 2대 각 1코어·512MB, Hikari 10, Tomcat 200, Oracle Free 1코어·2GB, 회원 2,000명 차례로, 횟수 제한 켬, 1건 100포인트, 워밍업 50/s 30초, 회차마다 포인트 표·`point:rate:*` 초기화 |
| 같은 PC에서 돌던 것 | 사용자 스택 `live-streaming`(데모 송출 포함, 측정 내내 Up)과 `ott-*` 컨테이너 — 건드리지 않았다. 목록은 `docs/perf/issue-97/host-before.txt`, 회차별 `meta.txt`의 `user_demo_stream`·`other_containers`. 측정 중 이 PC에서 테스트·빌드·다른 측정은 돌리지 않았다. 슬롯 단계 중 측정 DB에 `v$sql` 조회를 몇 번 했다(가벼운 조회) |
| 원시 결과 | `docs/perf/issue-97/{baseline,slots}/{smoke,target-100-r*,target-500-r1}/` — `summary.json`·`meta.txt`·`stats.csv`·`locks.csv`·`locks-targets.csv`·`lock-event.csv`·`pool.csv`·`verify.txt`, 진행 기록 `progress.log`, 판정 `verdicts` |

## 마이그레이션 확인

AC 8. 기준선 측정이 남긴 데이터(V13 상태) 위에서 슬롯 적용본 api가 뜨며 V14가 적용됐다.

| | 적용 전 (`migration-before.txt`) | 적용 뒤 (`migration-after.txt`) |
| --- | --- | --- |
| `EARN` | 1계정, 행 잔액 1,950,200 | 1계정, 행 잔액 0, 슬롯 16개, 슬롯 합 1,950,200(전부 슬롯 0) |
| `HOLD` | 2,000계정, 18,049,800 | 그대로 |
| `donation-verify.sql` | — | 2,001계정 중 어긋남 0 |

## 후원 부하 측정

측정 구간 = `setup_done` + 30초부터 180초. CPU는 그 구간 `docker stats` 평균(코어 1개 = 100%). "TX 대기"는 `v$system_event`의 `enq: TX - row lock contention` 회차 앞뒤 차이(건 / 누적 대기 시간). 풀 대기는 Hikari 30초 통계의 waiting(api 하나 기준).

| 앱 | 조합 | 회차 | 처리량/s | p50 | p95 | p99 | 응답 | 부족 외 실패 | dropped | 어긋난 계정 | CPU api1/api2/Oracle | TX 대기 | 풀 대기 평균/최대 | 측정 유효 | 제품 기준 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 기준선 | 스모크 100 | 1 | 63.6 | 14.9 | 105.8 | 669.5 | 201 17,987 | 0 | 14 | 0 | 31/32/39% | 15,865 / 131.8s | 0/0 | 판정 안 함 | — |
| 기준선 | 100/s | r1 | 67.5 | 14.3 | 72.8 | 468.8 | 201 17,997 | 0 | 3 | 0 | 24/24/36% | 8,987 / 33.7s | 0/0 | 미달(dropped 3/18,000) | 판정 보류 |
| 기준선 | 100/s | r1b | 67.4 | 14.5 | 48.6 | 148.5 | 201 18,001 | 0 | 0 | 0 | 25/24/37% | 4,703 / 18.6s | 0/0 | 유효 | 통과 |
| 기준선 | 100/s | r2 | 68.3 | 14.0 | 46.2 | 139.9 | 201 18,001 | 0 | 0 | 0 | 24/24/36% | 3,605 / 12.3s | 0/0 | 유효 | 통과 |
| 기준선 | 100/s | r3 | 67.8 | 14.5 | 46.3 | 183.8 | 201 18,001 | 0 | 0 | 0 | 25/25/39% | 5,571 / 21.2s | 0/0 | 유효 | 통과 |
| 기준선 | **100/s 판정** | | | | 중앙값 46.3 | | | | | | | | | | **합격** |
| 기준선 | 500/s | r1 | 117.0 | 5,507 | 7,440 | 8,544 | 201 31,758 | 0 | 58,243 | 0 | 48/47/97% | 475,236 / 2,747.8s | 189.5/190 | 유효(전송 31,757/90,000, 기준 미달) | 불합격(조기 멈춤) |
| 슬롯 | 스모크 100 | 1 | 62.9 | 16.3 | 61.9 | 247.6 | 201 18,000 | 0 | 0 | 0 | 35/35/44% | 270 / 2.3s | 0/0 | 판정 안 함 | — |
| 슬롯 | 100/s | r1 | 65.7 | 16.9 | 81.8 | 314.7 | 201 18,001 | 0 | 0 | 0 | 28/28/45% | 284 / 5.5s | 0/0 | 유효 | 통과 |
| 슬롯 | 100/s | r2 | 67.1 | 15.6 | 58.0 | 209.5 | 201 18,001 | 0 | 0 | 0 | 28/28/45% | 237 / 1.6s | 0/0 | 유효 | 통과 |
| 슬롯 | 100/s | r3 | 65.8 | 13.9 | 41.0 | 241.9 | 201 18,001 | 0 | 0 | 0 | 23/23/36% | 247 / 1.0s | 0/0 | 유효 | 통과 |
| 슬롯 | **100/s 판정** | | | | 중앙값 58.0 | | | | | | | | | | **합격** |
| 슬롯 | 500/s | r1 | 165.2 | 3,975 | 5,285 | 6,008 | 201 44,290 | 0 | 45,710 | 0 | 53/54/94% | 14,434 / 304.4s | 174.3/190 | 유효(전송 44,290/90,000, 기준 미달) | 불합격(조기 멈춤) |

- 처리량/s는 k6 전체 실행 시간으로 나눈 값이라 목표 초당 건수보다 낮게 나온다(#81과 같은 계산).
- 500/s는 두 앱 모두 1회차에서 조기 멈춤 조건(dropped > 10%, p95 ≥ 1,500ms)에 걸려 2·3회차를 돌지 않았고 중앙값을 내지 않는다.
- 판정이 기준선과 같아(100 합격, 500 조기 멈춤) 계획대로 계단(500~900·200~400·120~180)은 재지 않았다(`VERDICT-CHANGED no`).

**AC 판정.** AC 6: 100/s 합격, 500/s 불합격(조기 멈춤) → **AC 6 미충족**(500/s, 후속 #104). AC 5: 측정한 모든 회차에서 어긋난 계정 0 → 충족. AC 7: 같은 조건으로 짝 측정·비교 완료. 판정이 기준선과 같아 계획대로 계단은 재지 않았다. 한계가 행 잠금에서 커밋 대기로 옮겨 간 것은 `## 원인과 다음 조치`에 적었다.

### #81과 비교 (참고)

#81(기준선 `66604dc`, #75 후원 알림 전)의 500/s는 3회 모두 불합격, 중앙값 처리량 151.8/s·p95 8,518ms·Oracle CPU 91~100%·TX 대기 36.5~42.7만 건. 이번 기준선 500/s(117.0/s, p95 7,440ms, Oracle 97%, 47.5만 건)와 같은 모양이다. 판정은 이번 짝(기준선 대 슬롯)으로만 내린다.

## 원인과 다음 조치

**관측.**
- 슬롯으로 `enq: TX` 대기는 500/s에서 47.5만 건·2,748초 → 1.4만 건·304초(약 −97%·−89%), 100/s에서 3.6~5.6천 건 → 230~280건으로 줄었다.
- 500/s 대기 대상: 기준선은 `POINT_ACCOUNT`의 `addToEarn` UPDATE(sql_id `dwkn5t239qjn4`, 2,488 대기 표본), 슬롯은 `POINT_ACCOUNT_SLOT`의 슬롯 UPDATE(`8a1qrw8rj8r21`, 252 표본)와 슬롯 합 SELECT(`51ua46najcn4u`, 5). 1초 표본의 대기 세션 평균이 14.7 → 1.5로 줄었다.
- 그래도 500/s는 불합격이다. 처리량 117 → 165/s(+41%), p95 7,440 → 5,285ms. Oracle CPU는 97% → 94%로 두 쪽 다 1코어를 거의 다 쓰고, Hikari 대기는 api마다 190 → 174(풀 10개에 요청 약 180개가 줄 섬). api CPU는 약 50%.
- 100/s는 두 쪽 다 합격(p95 중앙값 46.3 → 58.0ms, 둘 다 300ms의 1/5 이하). 어긋난 계정은 모든 회차 0.

- 진단 회차(아래 `### 진단 회차`): 슬롯 적용본 500/s 측정 구간 190초 동안 Oracle DB time 2,267초 중 `log file sync`(커밋 대기)가 1,463초(65%), DB CPU 148초(7%), `enq: TX` 233초(10%), `log file switch (checkpoint incomplete)` 227초(10%)였다. 커밋은 초당 426건으로, 후원 1건에 2번이다. 커밋 1건의 평균 대기는 18ms.

**유력 원인.** 슬롯을 넣은 뒤 500/s의 남은 한계는 커밋(redo 쓰기) 대기다. 세션이 기다린 시간의 2/3가 `log file sync`이고, 잠금(10%)이나 SQL 실행 CPU보다 훨씬 크다. 커밋이 느린 이유로 두 가지를 볼 수 있다. 하나는 Oracle 1코어가 94%까지 차서 LGWR(redo를 쓰는 백그라운드 프로세스)가 CPU를 늦게 받는 것이다. 다른 하나는 Docker 볼륨에 redo를 쓰는 속도다. `log file switch (checkpoint incomplete)`가 227초인 것은 redo 로그 파일이 이 쓰기 양(초당 1.5MB)에 비해 작다는 뜻이다.

**확정.**
- 확정: 기준선 500/s의 주된 대기는 EARN 한 행의 잠금이다(대기 대상이 `POINT_ACCOUNT`의 `addToEarn` UPDATE).
- 확정: 슬롯 적용본 500/s에서 세션 대기의 주된 몫은 행 잠금이 아니라 커밋 대기(`log file sync` 65%)다. 같은 구간에서 `v$system_event`와 `v$sys_time_model`의 차이로 쟀다.
- 확인 안 함: 커밋이 느린 이유가 LGWR의 CPU 부족인지 디스크 쓰기인지. PDB에서 조회해 `log file parallel write`(LGWR의 쓰기 시간)와 background CPU가 보이지 않았다(0으로 나옴). CDB 루트에서 조회해야 가를 수 있다.

**다음 조치(사용자 결정 2026-12-02: 가).** 슬롯만으로는 이슈 합격 기준(500/s p95 ≤ 300ms)에 닿지 않았다. AC 6의 500/s는 미충족으로 기록하고 이 이슈를 닫는다. 이 이슈가 없애려던 행 잠금 줄은 사라졌고, 다음 한계인 커밋 대기는 후속 이슈 #104(후원 1건의 커밋 대기를 줄여 인기 채널 초당 500건을 맞춘다)에서 다룬다. #104는 CDB 루트 진단으로 LGWR 쓰기 시간과 CPU를 먼저 가른다.

### 진단 회차 (slots/diag-500)

판정 회차가 아니다. 슬롯 적용본, 같은 조건, 500/s 1회. `perf/donation-diag.sh`가 `perf/donation-run.sh`를 돌리면서, 측정 구간(setup_done + 30초부터 190초) 앞뒤로 `perf/donation-diag.sql`(v$sqlarea·v$system_event·v$sys_time_model·v$sysstat)을 찍었다. 차이는 `perf/donation-diag-diff.mjs`로 냈다. 표본 조회 1번에 Oracle CPU 약 0.06초가 든다. 측정 스택은 볼륨을 그대로 둔 채 다시 띄웠고, 회차가 끝난 뒤 `-v` 없이 내렸다. 그동안 사용자 스택은 Up 상태 그대로였다.

| 처리량/s | p50 | p95 | p99 | 응답 | 부족 외 실패 | dropped | 어긋난 계정 | CPU api1/api2/Oracle | TX 대기 | 풀 대기 평균/최대 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 137.4 | 4,239 | 5,786 | 6,697 | 201 42,540 | 0 | 47,461 | 0 | 64/64/94% | 12,435 / 253.8s | 188.8/190 |

| 시간 모델(190초) | 초 |
| --- | --- |
| DB time | 2,267.3 |
| DB CPU | 148.2 |
| sql execute elapsed | 696.7 |
| parse time elapsed | 15.8 (파싱 3,000/s, 하드 파싱 2/s) |

| 대기 이벤트 | 건 | 초 |
| --- | --- | --- |
| log file sync (Commit) | 80,960 | 1,463.4 |
| enq: TX - row lock contention | 11,661 | 232.6 |
| log file switch (checkpoint incomplete) | 507 | 227.4 |
| buffer busy waits | 19,131 | 60.0 |
| log file switch completion | 358 | 29.0 |

SQL별 CPU 상위는 슬롯 적립 블록(7.7초, 실행당 191µs·경과 7.3ms), 원장 INSERT(7.0초), HOLD 차감 블록(6.9초), 요청 기록 INSERT(5.9초) 순이다. 어느 SQL도 DB CPU의 5%를 넘지 않는다. 전체 목록은 `docs/perf/issue-97/slots/diag-500/diag-summary.txt`에 있다. 3위인 `3kcdydr8zg8bu`(3.7초)는 측정 도구 `sample-locks.sh`의 1초 표본 조회다.
