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

### 리뷰 후 추가

- [x] [예외] `V14__create_point_account_slot.sql` — should keep the earn account row plus slot sum equal to its ledger sum when another session commits an earn update while the migration runs (hold that session's uncommitted EARN row UPDATE before the slot INSERT, commit it while the zeroing UPDATE waits)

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
- **규칙 우선순위(사용자 결정 2026-12-02).** dropped > 목표 요청의 10%는 조기 멈춤 불합격(측정 유효)이고, RULE(A)의 무효 처리(판정 보류 후 다시 재기)는 dropped가 10% 이하일 때만 한다. 그래서 500/s r1 두 회차는 "유효(기준 미달)"이고, 기준선 100/s r1(dropped 3)은 무효로 보고 r1b로 다시 쟀다.
- 500/s는 두 앱 모두 1회차에서 조기 멈춤 조건(dropped > 10%, p95 ≥ 1,500ms)에 걸려 2·3회차를 돌지 않았고 중앙값을 내지 않는다.
- 판정이 기준선과 같아(100 합격, 500 조기 멈춤) 계획대로 계단(500~900·200~400·120~180)은 재지 않았다(`VERDICT-CHANGED no`). AC 검증이 계단이 없는 것을 ❌로 짚었고, 사용자 결정(A)에 따라 슬롯 적용본 계단을 따로 쟀다(`## 인기 채널 한계`).

**AC 판정.** AC 6: 100/s 합격, 500/s 불합격(조기 멈춤) → **AC 6 미충족**(500/s, 후속 #104). AC 5: 측정한 모든 회차에서 어긋난 계정 0 → 충족. AC 7: 같은 조건으로 짝 측정·비교를 했다. 계단은 실행기에서 건너뛰었고, AC 검증 뒤 사용자 결정(A)으로 따로 쟀다. 한계는 #81의 140~160에서 160~180으로 옮겨 갔다(`## 인기 채널 한계`). 한계가 행 잠금에서 커밋 대기로 옮겨 간 것은 `## 원인과 다음 조치`에 적었다.

### #81과 비교 (참고)

#81(기준선 `66604dc`, #75 후원 알림 전)의 500/s는 3회 모두 불합격, 중앙값 처리량 151.8/s·p95 8,518ms·Oracle CPU 91~100%·TX 대기 36.5~42.7만 건. 이번 기준선 500/s(117.0/s, p95 7,440ms, Oracle 97%, 47.5만 건)와 같은 모양이다. 판정은 이번 짝(기준선 대 슬롯)으로만 내린다.

## 인기 채널 한계

AC 7. 슬롯 적용본(`166ee7f`, 측정 때와 같은 `backend/src/main`)으로 계단을 1회 쟀다(2026-12-02 13:34~13:54Z, 사용자 결정 A). 조건은 위 측정과 같고(회원 2,000명, 횟수 제한 켬, 회원 차례로), 단계당 60초다. 판정하지 않고 기록만 한다. 순서와 값은 #81과 같다. `steps`(500~900) → `steps-down`(200~400) → `steps-fine`(120~180). 측정 스택은 볼륨을 그대로 두고 빌드 없이 다시 띄웠고, 끝난 뒤 `-v` 없이 내렸다. 사용자 스택은 Up 상태 그대로였다. 원시 결과는 `docs/perf/issue-97/slots/{steps,steps-down,steps-fine}/`에 있다.

CPU·잠금 대기·풀 대기는 각 단계 60초 구간의 평균이다(구간 = setup_done + 30초 워밍업 뒤 60초씩). 풀 대기 표본은 Hikari 30초 통계라 단계마다 4개(api 2대 × 2)뿐이다. #81 칸은 `issue-81.md` `## 인기 채널 한계`의 p95다(슬롯 없음, #75 알림 전 코드).

| 초당 목표 | 처리량(/s) | p50 | p95 | p99 | dropped | 부족 외 실패 | api-1 / api-2 | Oracle | 잠금 대기 세션 평균 | 풀 대기 평균 | #81 p95 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 120 | 120.0 | 14 | 30 | 115 | 0 | 0 | 28 / 29% | 44% | 0.0 | 0 | 27.4 |
| 140 | 139.3 | 16 | **285** | 1,295 | 46 | 0 | 30 / 32% | 51% | 0.1 | 0 | 138.2 |
| 160 | 160.0 | 16 | 135 | 492 | 0 | 0 | 36 / 36% | 56% | 0.0 | 0 | **3,993** |
| 180 | 180.0 | 18 | **434** | 752 | 0 | 0 | 42 / 40% | 63% | 0.2 | 0 | 2,072 |
| 200 | 199.9 | 18 | **718** | 1,017 | 8 | 0 | 46 / 46% | 70% | 0.4 | 12 | 4,163 |
| 300 | 238.4 | 2,285 | 4,201 | 5,043 | 3,699 | 0 | 57 / 56% | 100% | 1.0 | 190 | 6,107 |
| 400 | 220.1 | 3,593 | 5,088 | 5,951 | 10,797 | 0 | 49 / 50% | 84% | 1.3 | 190 | 6,702 |
| 500 | 237.8 | 4,291 | 6,085 | 6,991 | 15,731 | 0 | 75 / 77% | 91% | 1.7 | 189 | 7,216 |
| 600 | 243.4 | 5,111 | 6,856 | 7,597 | 21,399 | 0 | 54 / 56% | 92% | 1.3 | 190 | 8,693 |
| 700 | 234.1 | 6,185 | 8,131 | 8,997 | 27,957 | 0 | 55 / 57% | 96% | 1.1 | 190 | 9,971 |
| 800 | 232.5 | 7,215 | 9,912 | 11,195 | 34,051 | 0 | 53 / 53% | 93% | 0.9 | 187 | 14,085 |
| 900 | 222.1 | 8,350 | 12,640 | 14,390 | 40,675 | 0 | 51 / 50% | 82% | 0.9 | 190 | 15,914 |

- 모든 단계의 응답은 201뿐이다. 세 회차 모두 k6 exit 0이고, 대조 어긋남은 0이다(`meta.txt` `mismatched 0`).
- `enq: TX` 누적(회차 앞뒤 차이): `steps` 19,129건 / 364초, `steps-down` 8,371건 / 142초, `steps-fine` 1,560건 / 27초. #81 `steps-fine`(120~180)은 272,902건 / 1,826초였다.

**관측.**
- 처리량은 초당 약 220~245건에서 더 늘지 않는다. #81은 약 150~185건이었다.
- p95가 300ms를 처음 넘는 단계는 180이다(434ms). 140의 285ms는 기준 아래지만 그 단계에서만 p99 1,295ms에 dropped 46이 나와 짧은 멈춤이 섞였다. 160은 135ms다. 한 번만 잰 값이라 140~180 사이의 순서는 흔들릴 수 있다.
- 200은 처리량 199.9로 목표를 거의 따라가지만 p95 718ms다. 300부터 Oracle CPU가 84~100%이고 풀 대기가 190으로 찬다. 잠금 대기 세션은 어느 단계에서도 평균 2를 넘지 않는다(#81은 160부터 14~17).

**인기 채널 한계(p95 300ms를 넘는 지점).** 초당 160(135ms)과 180(434ms) 사이다. #81은 140과 160 사이였다. 포화 처리량은 약 180 → 약 240/s(+30%)다. 한계를 넘은 뒤에도 행 잠금 줄은 다시 생기지 않는다. 남은 한계는 `## 원인과 다음 조치`의 진단대로 커밋 대기와 Oracle 1코어다.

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

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-02). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

대상: 브랜치 `feat/donation/issue-97`, HEAD `166ee7f`(Green). 기준 `main`. 변이 검사는 지정받은 AC 1·2·4·5에만 했다.

### AC 1 — 후원마다 `EARN` 슬롯 16개 중 무작위 하나에 더한다

✅ 충족
- 테스트:
  - `should add the received amount to exactly one earn slot between 0 and 15 when a member donates 300` (DonationServiceTest.java:222)
  - `should create sixteen earn slots when this donation creates the streamer's earn account` (DonationServiceTest.java:235)
  - `should not create earn slots when the streamer's earn account already exists` (DonationServiceTest.java:246)
  - `should not create earn slots when another donation created the streamer's earn account first` (DonationServiceTest.java:257)
  - `should spread donations over more than one earn slot when 50 different members each donate 100 …` (DonationIntegrationTest.java:488)
  - `should create exactly sixteen earn slots when two members make the streamer's first donations at the same time` (DonationIntegrationTest.java:511)
  - `should leave the streamer's earn slots summing to 300 …` (DonationIntegrationTest.java:460)
- 구현:
  - 슬롯 선택 `DonationService.pickEarnSlot()`(DonationService.java:87-88)은 `ThreadLocalRandom.nextInt(16)`이다.
  - 슬롯 생성은 `createEarnAccountIfAbsent`(DonationService.java:103-113)가 한다. MERGE가 1일 때만 `createEarnSlots`를 부르고, `DuplicateKeyException`이면 만들지 않는다.
  - 적립은 `addToEarn`(PointMapper.xml:105-118)이다. `AND slot = #{slot}`(112행)으로 슬롯 한 행만 UPDATE한다.
- 근거:
  - 단위 테스트가 호출 1회와 슬롯 범위 0~15, 계정을 새로 만들 때만 슬롯 16개를 만드는 것을 단언한다.
  - 통합 테스트가 슬롯 번호 0..15가 정확히 16개인 것, 후원 50건이 2개 이상 슬롯에 퍼지는 것, 합이 300인 것을 단언한다.
  - 뺀 경계(슬롯 −1·16)의 이유는 성립한다. Java는 `nextInt(16)`으로만 고르고, V14에 `CHECK (slot BETWEEN 0 AND 15)`가 있다.
- 변이 검사(모두 잡힘):
  - M1 `pickEarnSlot`이 항상 0을 돌려준다 → `should spread donations over more than one earn slot …` 실패
  - M2 `createEarnSlots` 호출을 지운다 → `should create sixteen earn slots when this donation creates …`, `should create exactly sixteen earn slots when two members …`가 실패하고, 후원을 거치는 통합 테스트 17개도 함께 실패
  - M2b `DuplicateKeyException`일 때도 `created = true` → `should not create earn slots when another donation created … first` 실패
  - M3 `addToEarn`이 슬롯 16개를 모두 UPDATE → `should leave the streamer's earn slots summing to 300 …`, `should keep the earn slot sum equal to the RECEIVE ledger sum …` 등 7개 실패

### AC 2 — 적립 포인트 = 슬롯 합

✅ 충족
- 테스트:
  - `should return 600 when earn slots 0, 7 and 15 hold 100, 200 and 300` (StudioRevenueIntegrationTest.java:75)
  - `should return zero when the streamer's earn account has sixteen empty slots` (StudioRevenueIntegrationTest.java:85)
  - `should return zero before the first donation even when the streamer has hold points` (StudioRevenueIntegrationTest.java:95)
  - `should leave the streamer's earn slots summing to 300 …` (DonationIntegrationTest.java:460)
- 구현: `findEarnBalance`(PointMapper.xml:14-20)는 `a.balance + NVL(SUM(s.balance),0)`이고 계정마다 GROUP BY한다. `StudioRevenueService.java:22`
- 근거: 끝 슬롯 0·15와 가운데 7에 값을 두고 API 응답 600을 STRICT JSON으로 단언한다. 빈 슬롯 16개는 0, 계정이 없으면 0이다.
- 변이 검사: M4 `findEarnBalance`가 계정 행만 읽는다 → `should return 600 when earn slots 0, 7 and 15 …`와 기존 `should return 600 earned points after receiving 100, 200 and 300 points`가 실패해 잡혔다. 빈 슬롯 테스트는 이 변이에서도 통과한다. 이미 동작한다고 선언한 회귀 방어라 예상대로다.

### AC 3 — 원장·요청 기록·API는 그대로

✅ 충족 (변이 검사 없음)
- 테스트:
  - `should write the RECEIVE ledger line with balance after 500 when the streamer already earned 200 and a member donates 300` (DonationIntegrationTest.java:472)
  - `should leave every earn slot unchanged when a member with 200 donates 300` (DonationIntegrationTest.java:522)
  - 기존 `DonationIntegrationTest` 27개, `PointRequestIntegrationTest` 40개, `DonationServiceTest` 21개가 통과
- 구현: `DonationService.donate`(DonationService.java:65-83)의 원장·donation 기록은 바뀌지 않았다. `addToEarn`의 `balance`는 같은 블록의 슬롯 합이다(PointMapper.xml:115-116).
- 근거:
  - `git diff main...HEAD`에 `DonationControllerTest`는 없다.
  - `PointRequestIntegrationTest`·`DonationIntegrationTest`에서 바뀐 것은 `balanceOf`(계정 행 + 슬롯 합)와 `signUp`(UUID) 도우미뿐이고, 기존 단언은 그대로다.
  - 부족 시 슬롯 16개가 전과 같은지(`isEqualTo(before)`)와 409를 단언한다.

### AC 4 — "적립 = 원장 합" 대조(#80)는 슬롯 합으로 본다

✅ 충족
- 테스트:
  - `should log POINT_LEDGER_MISMATCH for an EARN account when one of its earn slots is raised by 100 with SQL` (PointLedgerReconcilerIntegrationTest.java:366)
  - `should log no POINT_LEDGER_MISMATCH for an EARN account whose three ledger lines landed in three different slots` (:423)
  - `should log POINT_LEDGER_MISMATCH for an EARN account whose account row balance is raised by 100 with SQL while its slots match the ledger` (:433)
  - `should count an EARN account with sixteen slots as one checked account` (:447)
  - `should keep the earn slot sum equal to the RECEIVE ledger sum when 50 different members …` (DonationIntegrationTest.java:499)
  - 기존 `should log no POINT_LEDGER_MISMATCH … while 100 donations to one channel are in flight` (:265)
- 구현: `findLedgerMismatches`(PointMapper.xml:147-159)는 슬롯 합과 원장 합을 계정마다 상관 부분 조회로 따로 더한다. 조인 부풀림이 없다.
- 근거: 어긋남 로그 줄의 `balance=600 ledgerSum=500`을 정확히 단언한다. 슬롯 3곳과 원장 3줄은 어긋남이 아니다. 계정 수 차이는 1이다.
- 변이 검사(모두 잡힘):
  - M5 대조가 계정 행만 본다 → 슬롯 +100 테스트, 계정 행 +100 테스트, 슬롯 3곳 테스트, 기존 정상 흐름 2개 실패
  - M6 슬롯과 원장을 한 번에 LEFT JOIN하고 GROUP BY → `three ledger lines landed in three different slots`, `account row balance is raised …`, `one of its earn slots is raised …`, `100 donations … in flight` 실패

### AC 5 — 측정 뒤 보유·적립 포인트 = 원장의 합

✅ 충족 (테스트 + 측정 기록, 증거마다 따로 판정)
- 테스트(SQL이 맞는지):
  - `should count an earned account whose slot sum differs from its ledger sum` (DonationPerfSqlTest.java:204)
  - `should not count an earned account whose ledger lines are spread over several slots that sum to the ledger` (:191)
  - `should leave no earn slots` (:260)
  - 구현: `perf/donation-verify.sql`(슬롯 합·원장 합을 상관 부분 조회로 따로), `perf/donation-reset.sql`(`point_account` 앞에서 `DELETE FROM point_account_slot`)
- 변이 검사(모두 잡힘):
  - M7 verify SQL이 계정 행만 본다 → 위 verify 테스트 2개 실패
  - M8 reset에서 슬롯 DELETE를 뺀다 → `should leave no earn slots`와 reset 테스트 2개 실패
- 측정 기록:
  - 측정 유효: 판정 회차마다 `verify.txt`를 남겼다. 기준선 6개, 슬롯 5개, 진단 1개 폴더 모두 `ACCOUNTS 2001 MISMATCHED 0`이고 `meta.txt`도 `mismatched 0`이다.
  - 제품 기준: 합격(어긋남 0)
  - AC 충족: ✅
- 참고: 근거 칸의 `## 인기 채널 한계` 절은 문서에 없다. 계단을 재지 않아서다. 판정 회차가 모두 `## 후원 부하 측정` 표에 있어 판정에는 영향이 없다.

### AC 6 — 초당 100·500건 3분(회원 2,000명, Spring 2개, 횟수 제한 켬): p95 ≤ 300ms, 부족 외 실패 0

❌ 미충족 (500/s). 측정 기록, 변이 검사 없음. 사용자 결정(2026-12-02, 가)으로 후속 #104에 넘김.

| 조합(슬롯 적용본) | 측정 유효 | 제품 기준 | AC 충족 |
| --- | --- | --- | --- |
| 100/s r1~r3 | 유효. k6 exit 0 ×3, 전송 18,000/18,000 ×3, dropped 0, 대조 어긋남 0 | 합격. p95 81.8 / 58.0 / 41.0ms, 중앙값 58.0ms, 부족 외 실패 0 | 100/s 부분 ✅ |
| 500/s r1 | 포화 근거가 있다. k6 exit 99, 전송 44,290/90,000, dropped 45,710. 생성기가 아니라 대상이 포화된 근거: Hikari 대기 평균 174/최대 190, Oracle CPU 94%, p95 5,285ms. 대조 어긋남 0 | 불합격(조기 멈춤). 1회만 돌았고 중앙값은 내지 않았다(규칙대로) | ❌ |

- 근거: `docs/perf/issue-97/slots/target-{100-r1,100-r2,100-r3,500-r1}/summary.json`에서 p95·dropped·unexpected를 직접 뽑았다. 문서 표와 같다. `slots/verdicts`는 `target-100 pass`, `target-500 fail-early`다.
- 문서의 모순 하나: `progress.log` 04:47:21Z의 RULE(A)는 "dropped가 0이 아닌 회차는 측정 무효(판정 보류)"라고 정했다. 그런데 표는 500/s r1 두 회차(dropped 58,243·45,710)를 "유효"로 적었다. 조기 멈춤 규칙(dropped > 10%면 불합격)이 RULE(A)보다 앞선다는 설명이 문서에 없다. AC 6 판정은 어느 쪽으로 읽어도 ❌이라 바뀌지 않는다.

### AC 7 — #81과 같은 조건으로 다시 재서 비교하고, 계단 120~900으로 한계가 어디로 옮겨 가는지 남긴다

❌ 미충족 (측정 기록, 변이 검사 없음)
- 충족한 부분(비교):
  - 짝 측정(기준선 `0de1f83`과 슬롯 적용본)을 같은 스크립트로 돌렸다. `scripts_sha256 2464f88db1323854`가 두 단계 `meta.txt`에서 같다.
  - 같은 스택·초기화·Oracle 1코어로 재고, `## 후원 부하 측정` 표와 `### #81과 비교 (참고)`에 남겼다.
  - 병목이 이동한 것은 `## 원인과 다음 조치`·`### 진단 회차`에 관측/유력 원인/확정으로 나눠 적었다. 행 잠금 대기는 −97%로 줄었고, 대신 `log file sync`가 65%다.
- 빠진 부분(계단·한계):
  1. 계단(500~900·200~400·120~180)을 재지 않았다(`progress.log` 05:20:46Z `VERDICT-CHANGED no`). AC 대조표가 근거로 가리킨 `## 인기 채널 한계` 절이 문서에 없다(`grep -n "^#" issue-97.md`에 없음). 두 앱 모두 "100 합격, 500 불합격"만 알려져 있어, 슬롯 적용본의 한계(p95가 300ms를 넘는 초당 건수)가 어디로 옮겨 갔는지 기록이 없다. 측정 계획(2차안)이 계단을 조건부로 바꾼 것은 승인됐지만, AC 7 문장은 고치지 않았다.
  2. 계단을 건너뛴 조건은 기준선 100/s 판정에 달려 있다. 그 판정은 측정 도중 바꾼 규칙으로 뒤집혔다.
     - `progress.log`: 04:41:24Z `VERDICT baseline/target-100 fail`(r1 dropped 3)
     - 04:47:21Z RULE(A)로 r1을 무효 처리하고 r1b를 다시 쟀다
     - 04:52:39Z `VERDICT baseline/target-100 pass`
     - 측정 계획 102행은 "측정 중 유효 조건을 바꾸면 끝난 회차에 소급하지 않는다"이다. 소급하지 않았다면 기준선 100은 fail, 슬롯 100은 pass로 판정이 달라 계단이 돌았어야 한다.
     - 이 규칙 변경은 사용자 결정(A)이다. r1은 r1b로 다시 쟀다. r2·r3은 새 규칙으로도 유효다(dropped 0). 500/s r1은 다시 재지 않고 "유효"로 셌다. AC 6에 적은 것과 같은 모순이다.
- 참고:
  - 측정한 슬롯 적용본은 `ce750c1` + 작업 트리 변경 14개(커밋 전)다. 그것이 지금 Green 커밋 `166ee7f`의 `backend/src/main`과 같은지는 확인 안 함(이미지 해시와 대조하지 않았다).
  - 측정 compose에 Hikari DEBUG 로그(`SPRING_APPLICATION_JSON`)를 더해서 #81과 조건이 조금 다르다. 짝 두 단계에는 똑같이 적용됐다.
  - 시계 오차 기록은 없다. 지연은 k6 자체 시간으로 냈다.

### AC 8 — 행이 있는 DB에 V14를 적용해도 적립 포인트가 그대로다

✅ 충족 (수동 확인, 변이 검사 없음)
- 근거:
  - `docs/perf/issue-97/migration-before.txt`: EARN 1계정 1,950,200, HOLD 2,000계정 18,049,800
  - `migration-after.txt`(04:53:37Z): EARN 계정 행 0, 슬롯 16개, 슬롯 합 1,950,200(슬롯 0), HOLD는 그대로, `donation-verify.sql` 2,001계정 어긋남 0
  - 구현: `V14__create_point_account_slot.sql`의 INSERT … CROSS JOIN 16과 `UPDATE … SET balance = 0 WHERE type = 'EARN'`
- 참고: 적용 대상 데이터는 #81 데이터가 아니라 이번 기준선 측정이 남긴 V13 데이터다. AC 대조표의 문구가 실제와 다르다. EARN 계정은 1개뿐이다.

### 요약

```
AC 8개 중 — ✅ 5 / ⚠️ 0 / ❌ 2 (+ AC 6은 100/s 합격·500/s 미충족)
```

AC 1·2·3·4·5·8 ✅, AC 6 ❌(500/s, #104로 넘김), AC 7 ❌(계단·한계 기록 없음)

### 갭이 있는 AC에 대한 추가 시나리오 제안

- AC 6: 이 이슈 안에서 붙일 테스트 시나리오는 없다(측정 기록). #104 측정 계획에 아래를 둔다.
  - [ ] [측정] 슬롯 적용본 + #104 변경으로 target 500 ×3: p95 ≤ 300ms, 부족 외 실패 0, dropped 0, 어긋난 계정 0
  - 문서 정리: 500/s r1의 "측정 유효" 칸에 "dropped > 10%는 조기 멈춤 규칙상 불합격, RULE(A)의 무효 처리는 dropped ≤ 10%일 때만"처럼 두 규칙의 우선순위를 적는다.
- AC 7: 둘 중 하나를 고른다.
  - [ ] [측정] 슬롯 적용본 계단 500~900 → 200~400 → 120~180(단계 60초, #81과 같은 값·순서)을 1회 재고, `## 인기 채널 한계` 절에 p95가 300ms를 넘는 초당 건수를 #81 계단(140~160 사이)과 나란히 적는다
  - 또는 사용자가 "계단 생략"을 받아들이면 AC 7 문장을 "판정이 기준선과 같으면 계단을 재지 않는다"로 고친다. 기준선 100/s 판정을 RULE(A)로 소급 변경한 사실과 그 때문에 `VERDICT-CHANGED`가 no가 된 것을 `## 후원 부하 측정`에 적는다.

### 가짜 테스트 목록

AC를 맡은 가짜 테스트는 없다. `rejects.toThrow()`형 무인자 단언, await 누락, 단언 없는 테스트, 목 반환값 단언, 구현과 같은 식으로 계산한 기대값은 보이지 않았다. 약한 단언(기록용):

- (선택) `should spread donations over more than one earn slot …` (DonationIntegrationTest.java:488): `hasSizeGreaterThan(1)`이라 `nextInt(2)`처럼 슬롯 2개만 쓰는 구현도 통과한다. 조이려면 단위 테스트에서 `addToEarn` 캡처로 후원 1,000건의 슬롯을 모아 0..15가 모두 나왔는지 본다(16개 중 하나라도 안 나올 확률은 약 1e-27).
- (선택) `should create exactly sixteen earn slots when two members make the streamer's first donations at the same time` (DonationIntegrationTest.java:511): MERGE 경합(`DuplicateKeyException` 경로)이 실제로 났는지 강제하지도, 확인하지도 않는다. 두 후원이 모두 성공했는지도 단언하지 않는다. 경합 경로는 단위 테스트(:257)가 지킨다.

### 실행한 명령 목록

1. `cat .claude/harness.json; git status --short; git log --oneline -6; gh issue view 97` → 설정 확인, 트리 깨끗, 이슈 본문의 "할 것"·"합격 기준" 확인
2. Read `docs/result/scenarios/issue-97.md` → AC 대조표 8개, 측정·마이그레이션 절 확인
3. `git diff --stat main...HEAD`, `git diff main...HEAD -- backend/src/main perf/donation-verify.sql perf/donation-reset.sql` → 운영 코드 5파일과 perf SQL 변경 확인
4. `git diff main...HEAD -- <테스트 6파일>` → 새 테스트 19개 본문과 도우미 변경 확인(DonationControllerTest는 변경 없음)
5. `./gradlew test --tests DonationServiceTest --tests DonationIntegrationTest --tests StudioRevenueIntegrationTest --tests PointLedgerReconcilerIntegrationTest --tests DonationPerfSqlTest --tests PointRequestIntegrationTest` → BUILD SUCCESSFUL. 결과 XML에서 실패 0을 확인(예: DonationIntegration 27, donate 21, earnings 4, reconcileAll 6, reconcileRecent 13, verify 9, reset 3)
6. `node .../harness/scripts/check-scenarios.mjs 97 main` → 시나리오 19, 테스트 19, 불일치 0
7. Grep `findEarnBalance|findLedgerMismatches|donation-verify|donation-reset` → 사용처 확인(StudioRevenueService:22, Reconciler:48, DonationPerfSqlTest:41-42)
8. 변이 A(M1·M4·M5·M7)를 적용하고 통합 4클래스 실행 → 80개 중 10개 실패, 대상 테스트 모두 실패
9. `git checkout -- backend/src/main perf/donation-verify.sql` → 복구
10. 변이 B(M3·M6·M8)를 적용하고 DonationIntegrationTest·PointLedgerReconcilerIntegrationTest·DonationPerfSqlTest 실행 → 58개 중 14개 실패, 대상 테스트 모두 실패. 첫 M3 시도는 RETURNING 다중 행 오류가 되는 형태라 실행 전에 고쳐 다시 적용했다
11. `git checkout -- backend/src/main perf/donation-reset.sql`, M2 적용, DonationServiceTest·DonationIntegrationTest 실행 → 48개 중 19개 실패(슬롯 생성 단위 테스트와 16개 슬롯 통합 테스트 포함)
12. 복구 후 M2b 적용, DonationServiceTest 실행 → 21개 중 1개 실패(`… another donation created … first`)
13. `git checkout -- backend/src/main; git status --short; git diff HEAD --stat` → 출력 없음(깨끗). DonationServiceTest 다시 실행해 BUILD SUCCESSFUL
14. `cat verdicts`, 회차별 `verify.txt`·`meta.txt` → 모든 회차 mismatched 0, 기준선 `target-100 fail`이 나중에 `pass`로 바뀐 것을 확인
15. `cat docs/perf/issue-97/progress.log` → 04:47:21Z RULE(A)로 기준선 r1을 소급 무효 처리, 05:20:46Z `VERDICT-CHANGED no`
16. `cat migration-before.txt migration-after.txt` → EARN 1,950,200이 V14 뒤 슬롯 0으로 옮겨져 합이 같고, 대조 어긋남 0
17. node로 summary.json 추출 → 슬롯 100 r1~r3 p95 81.8/58.0/41.0, dropped 0, unexpected 0. 슬롯 500 p95 5,284.7, dropped 45,710. 기준선 500 p95 7,440.2, dropped 58,243
18. `git log -3`, `git show --stat 166ee7f`, `git diff main...HEAD -- perf/compose.donation.yml` → Green 커밋 13:18Z(측정은 04:14~05:20Z, 작업 트리로), Hikari DEBUG 추가 확인
19. `grep -n "^#" issue-97.md`, `grep -n "인기 채널 한계"` → `## 인기 채널 한계` 절이 없다(대조표 170·172행에서 참조만 한다)

### 구현자 이견

- AC 7 "측정한 슬롯 적용본이 Green 커밋과 같은지 확인 안 함": 측정 뒤 `backend/src/main`을 고치지 않았다. 측정 때 작업 트리 변경 14개를 그대로 `166ee7f`로 커밋했다. 측정 뒤 커밋에 새로 들어간 것은 문서와 `perf/donation-diag*` 진단 도구뿐이다. 이미지 해시와 대조하지는 않았다.
- AC 6·7 "RULE(A)와 500/s '유효'의 모순": 500/s r1은 RULE(A)가 생기기 전에 승인된 계획의 조기 멈춤 규칙(dropped > 목표 요청의 10%면 불합격)에 걸렸다. 실행기도 그 순서로 판정했다. 두 규칙의 우선순위는 사용자가 정하지 않았고 문서에도 적혀 있지 않다. 이 점은 검증기 지적이 맞다. 검증 뒤 사용자가 우선순위를 정했고, `## 후원 부하 측정`에 한 줄로 적었다.
- AC 7 "계단·한계 기록 없음": 검증 뒤 사용자 결정(A)으로 슬롯 적용본 계단(120~900)을 1회 쟀고 `## 인기 채널 한계`에 남겼다. 한계는 #81의 140~160에서 160~180으로 옮겨 갔다. 사용자 결정으로 AC 검증은 다시 돌리지 않았다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-02). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 🔴 1 — V14가 슬롯을 만든 뒤 계정 행을 0으로 덮는 사이, 커밋된 적립이 사라진다
- 위치: `backend/src/main/resources/db/migration/V14__create_point_account_slot.sql:16-22`
- 상황: api-1·api-2를 한 대씩 다시 띄우는 배포 중의 일이다. 구조는 compose.yml:24의 "한 대가 죽어도 다른 대가 받는다"이다. 새 버전 api-1이 V14를 돌리는 동안, 아직 옛 버전인 api-2가 적립 계정이 이미 있는 스트리머에게 들어온 후원을 처리한다. 옛 코드의 `UPDATE point_account SET balance = balance + 100 … type='EARN'`이 V14의 `INSERT … SELECT a.balance`(슬롯 0으로 복사) 뒤에 커밋되거나, 그 시점에 아직 커밋 전일 수 있다. 그러면 이어지는 `UPDATE point_account SET balance = 0 WHERE type = 'EARN'`이 그 100을 지운다. 결과: 적립 포인트(계정 행 0 + 슬롯 합) = 원장 합 − 100. RECEIVE 원장 줄은 남으므로 "적립 = 원장 합"이 깨지고, 대조가 `POINT_LEDGER_MISMATCH`를 낸다. 대조는 고치지 않는다.
- 근거: `INSERT … SELECT`는 원본 행을 잠그지 않고 그 순간 커밋된 값만 읽는다. 뒤의 `UPDATE … = 0`은 행 잠금을 기다렸다가, 그 사이 커밋된 값을 반영하지 않고 0을 쓴다. 값을 옮기는 것이 아니라 덮는다. 두 문장 사이에 잠금이 없다. 배포 중 두 버전이 겹치는 짧은 구간에서만 생기지만 원장 불변식이 깨지는 경로라 🔴로 둔다. 이번 AC 8 확인(`## 마이그레이션 확인`)은 부하 없는 DB에서 했으므로 이 경로를 보지 않았다.
- 바꿀 방향(참고):
  - 읽기 식이 이미 "계정 행 + 슬롯 합"이다. 잔액을 옮기지 않으면(슬롯 16개를 0으로만 만들고 `UPDATE … = 0`을 빼면) 덮을 일이 없다. 이때는 `addToEarn`의 `balance_after`에도 계정 행을 더해야 한다(`PointMapper.xml:115-116`).
  - 또는 INSERT 앞에서 `LOCK TABLE point_account IN EXCLUSIVE MODE`로 두 문장 사이의 쓰기를 막는다.
- 제안 시나리오: - [ ] [예외] `V14__create_point_account_slot.sql` — should keep the earn account row plus slot sum equal to its ledger sum when another session commits an earn update while the migration runs (hold that session's uncommitted EARN row UPDATE before the slot INSERT, commit it while the zeroing UPDATE waits)

### 🔴 2 — 측정 실행기가 원장 대조에 실패한 회차를 이어서 돌 때 유효 회차로 다시 쓴다
- 위치: `perf/donation-measure.sh:74-79`(재사용 조건). `perf/donation-run.sh`는 meta에 `echo "k6 exit $K6_EXIT"`를 먼저 쓰고 나서 `exit 10`/`exit 11`로 끝난다.
- 상황: `target-100-r2`가 k6 0으로 끝났다. 그런데 원장 대조에서 어긋난 계정이 1개 나왔거나 잠금 표본이 60개 미만이라 `donation-run.sh`가 10(또는 11)로 끝나고, 실행기는 `STOP`한다. 같은 단계를 다시 부르면 `target-100-r2/meta.txt`에 `k6 exit 0`이 있으므로 `REUSE … k6=0`, `valid`로 세고, 그 조합이 `pass`가 된다. 결과: 원장 불일치(AC 5)나 잠금 표본 실패가 있던 회차가 합격 판정에 들어간다. 머리 주석 8행 "남은 회차와 무효 회차만 돈다"와도 어긋난다.
- 근거: `k6_exit_of`는 meta의 `k6 exit` 줄만 읽고 `mismatched`·`lock_sample_failed` 줄은 보지 않는다. `donation-run.sh`는 이 두 실패를 meta에 적고 `k6 exit` 줄도 남긴 뒤, 실패는 종료 코드로만 알린다. 이번 기록에는 영향이 없다. `docs/perf/issue-97/{baseline,slots}/*/meta.txt`는 모두 `mismatched 0`이다. `lock_sample_failed`가 있는 것은 `aborted/baseline-1/smoke`뿐이고, 여기에는 `k6 exit` 줄이 없어 재사용되지 않았다.
- 제안 시나리오: - [ ] [예외] `donation-measure.sh` — should run the round again instead of reusing it when its meta.txt records k6 exit 0 but mismatched 1 (resume the phase after donation-run.sh exited 10)

### 🟡 1 — 슬롯 없는 적립 계정이 생기면 그 스트리머 후원이 영영 500으로 실패한다
- 위치: `backend/src/main/java/com/livestream/donation/DonationService.java:103-113`, `backend/src/main/resources/mapper/donation/PointMapper.xml:109-116`
- 상황: 🔴 1과 같은 배포 구간에 옛 버전 api가 어떤 스트리머의 첫 후원을 처리하면, V14 뒤인데도 슬롯 없이 `EARN` 계정만 생긴다. 그 뒤 새 버전에서는 이렇게 된다.
  - `createEarnAccountIfAbsent`가 0(이미 있음)을 돌려주므로 슬롯을 만들지 않는다.
  - `addToEarn`의 UPDATE가 0행이라 `accountId`·`balance`가 NULL이 된다.
  - `insertLedger`가 `point_ledger.account_id NOT NULL`(V10:15)에 걸려 롤백된다.

  돈은 움직이지 않는다. 그래서 🔴가 아니다. 하지만 손으로 슬롯을 넣기 전까지 그 채널 후원은 전부 실패하고, 요청 기록은 `PROCESSING`으로 남는다. 현재 코드만 도는 동안에는 이 상태가 생기지 않는다.
- 어긋난 규칙: 시그니처의 "계정이 보이면(커밋됐으면) 슬롯 16개도 있다"는 가정에 기대는데, 코드가 그 가정을 지키지 않는 경로가 있다.
- 바꿀 방향: `addToEarn`이 0행이면 원인이 드러나는 업무 예외로 끊는다. 또는 0행일 때 슬롯을 만들고 다시 더한다(`MERGE`로 슬롯 16개를 보장).

### ⚪ 1 — 슬롯 수 16이 세 곳에 따로 있다
`DonationService.EARN_SLOTS`(27행), V14의 `CHECK (slot BETWEEN 0 AND 15)`, `CONNECT BY LEVEL <= 16` 세 곳이다. 슬롯 수 설정화는 이번 범위 밖으로 정했으므로 기록만 한다. 바꿀 때 셋을 함께 바꿔야 한다는 주석이 V14나 상수 옆에 있으면 충분하다.

### ⚪ 2 — `EarnChange`가 `HoldChange`와 필드 넷이 같다
`slot` 하나만 다르다. 시그니처에서 승인한 모양이고 두 클래스 모두 작아서 기록만 한다.

### ⚪ 3 — EARN 원장의 `balance_after`는 더 이상 앞줄과 이어지지 않는다
`PointMapper.xml:115-116`. 다른 슬롯의 동시 커밋이 섞이므로, PRD D3 Consequences의 "`balance_after` 이어짐으로 증명"이 EARN에서는 성립하지 않는다. 시그니처의 "판단이 갈렸던 지점"에서 사용자가 승인했으므로 결함으로 보지 않는다. D3 문장과 어긋난다는 점만 기록한다.

### ⚪ 4 — 회차 시작 전 잠금 표본이 실패하면 같은 단계를 다시 부를 때 13으로 멈춘다
`perf/donation-run.sh`는 폴더와 meta를 만든 뒤 `exit 11`로 끝나므로 `k6 exit` 줄이 남지 않는다. 그래서 실행기는 이 회차를 재사용하지 않고 같은 이름으로 다시 돌리려다가 "결과 폴더 있음"(13)으로 멈춘다. 이번에도 `aborted/baseline-1/smoke`를 손으로 옮겼다. 수동 개입이 필요할 뿐 잘못된 판정을 내지는 않는다.

### 요약

🔴 2 / 🟡 1 / ⚪ 4

### 판단하지 않은 것

- AC 충족 여부(측정 판정 규칙 RULE(A)의 우선순위 등) — `harness:ac-verifier`의 몫이고, 이미 `## AC 검증`에 있다
- `findLedgerMismatches`·`donation-verify.sql`을 계정마다 스칼라 서브쿼리로 바꾼 것이 하루 한 번 전체 대조에 주는 비용 — 결함이 아니라 성능 판단이다. 계정 수가 적어 지금 잴 근거가 없다
- 측정 결과 자체(p95, 한계 160~180)의 해석 — 리뷰 범위는 코드다
- 비밀값·로그 — `/harness:security-review`의 몫이다. `perf/compose.donation.yml`의 Hikari DEBUG 로그는 측정 스택에만 붙는다
- `perf/donation-load.js`·`donation-common.js` — 이번 diff에서 바뀌지 않았다
- `docs/perf/issue-97/**` 측정 산출물 — 코드가 아니라 기록이다. 🔴 2의 근거로 meta만 읽었다

### 실행한 명령

1. `cat .claude/harness.json && git diff main...HEAD --stat` — 설정과 변경 범위 확인. 운영 코드 5파일 + perf 스크립트 10파일
2. `git diff main...HEAD -- backend/src/main` — 운영 코드 변경 전체 읽기
3. `grep -n "^## " …issue-97.md; grep -n … prd/donation.md` — 읽을 절 찾기. PRD D1·D2·D3·D4와 시나리오 문서의 `## 시그니처`·`## 놓치기 쉬운 위험`을 읽음
4. `cat -n DonationService.java | sed -n 40,115p; cat -n PointMapper.xml` — 변경 뒤 전체 흐름 확인
5. Grep `EARN|point_account|addToEarn|findEarnBalance` (backend/src/main) — 적립 계정을 만들거나 계정 행 잔액을 직접 읽는 다른 경로가 없음을 확인. 🟡 1이 옛 버전 코드에서만 생기는 근거
6. `grep … db/migration` — `point_ledger.account_id NOT NULL`(V10:15) 확인. 🟡 1의 실패 지점
7. `sed -n 1,38p compose.yml; grep api-1|api-2` — api 두 대 구조 확인. 🔴 1·🟡 1에서 배포 중 두 버전이 겹친다는 근거
8. `git diff main...HEAD -- perf/compose.donation.yml perf/donation-reset.sql perf/donation-verify.sql perf/donation-sql.sh perf/sample-locks.sh` — 측정 SQL·표본 스크립트 변경 읽기
9. `git diff main...HEAD -- perf/donation-run.sh; cat -n perf/donation-measure.sh` — 회차 스크립트와 실행기 읽기(🔴 2)
10. `grep -H "mismatched|lock_sample|k6 exit" docs/perf/issue-97/*/*/meta.txt …; cat progress.log` — 🔴 2가 이번 기록에 영향을 줬는지 확인. 전부 `mismatched 0`이라 영향 없음
11. `cat -n perf/donation-diag.sh perf/donation-diag.sql perf/donation-diag-diff.mjs` — 진단 도구 읽기. 결함 없음
12. `grep -n "^## 코드 리뷰" …; tail -5 …` — 기존 리뷰 절이 없음을 확인

테스트·self-test·드라이런은 돌리지 않았다.

### 구현자 이견

(없음)

### 결함 처리

- 🔴 1 — 고침: 테스트 실패 확인 후 수정. `PointAccountSlotMigrationTest`가 실제 순서를 만든다. 별도 스키마를 Flyway로 V13까지 올리고, 적립 500과 원장 500을 둔다. V14의 CREATE TABLE을 돌린 뒤 다른 세션이 EARN 행에 +100과 원장 줄을 쓰고 커밋하지 않는다. 이어서 V14의 나머지 문장을 한 트랜잭션으로 돌린다. V14 세션이 그 세션의 잠금을 기다리는 것(`v$session.blocking_session`)을 단언한 뒤 커밋한다. 방어 전: 적립 500 / 원장 600(100 유실, `expected: 600L but was: 500L`). 방어 후(V14에 `LOCK TABLE point_account IN EXCLUSIVE MODE`): 600 / 600. 재현 중 하나 더 확인했다. 커밋 전 쓰기가 V14 시작 전부터 있으면 CREATE TABLE(외래 키)이 `ORA-00054`로 바로 실패한다. 이 경우 유실이 아니라 배포 실패가 된다. 이번에 바꾸지 않았다. 측정 스택 볼륨(`live-streaming-perf97`)에는 바뀌기 전 V14가 적용돼 있어, 다음에 그 볼륨으로 앱을 띄우면 Flyway 체크섬 검증이 실패한다. 그 볼륨을 새로 만들거나 `flyway repair`가 필요하다. main과 사용자 스택에는 V14가 없어 영향이 없다.
- 🔴 2 — 고침: `perf/donation-measure.sh`에 `reusable`을 더했다. 재사용 조건은 k6 종료 코드 있음 + `mismatched 0` + `lock_sample_failed` 없음이다. 셸이라 자동 테스트가 없어 fixture로 확인했다. 고치기 전: meta가 `k6 exit 0`이고 `mismatched 1`인 회차와 `lock_sample_failed`인 회차를 REUSE했다. 고친 뒤: 둘 다 RUN이다. 정상 회차(`k6 exit 99`, `mismatched 0`)는 그대로 REUSE한다. `docs/perf/issue-97/{baseline,slots}`의 실제 회차 15개도 전부 그대로 REUSE한다.
- 🟡 1 — 기록만(사용자 결정): 슬롯 없는 적립 계정이 생기는 경로는 배포 중 옛 버전과 새 버전이 겹칠 때뿐이다. 이번에는 고치지 않는다.

## Refactor

**리팩토링 대상 없음.** 커밋 없음.

- 점검한 파일(`git diff main...HEAD`의 `srcGlobs`, 테스트 제외):
  - `DonationService.java`, `EarnChange.java`, `PointMapper.java`, `PointMapper.xml`, `V14__create_point_account_slot.sql`
  - `perf/` 스크립트·SQL: `donation-run.sh`, `donation-measure.sh`, `donation-diag.sh`·`.sql`·`-diff.mjs`, `donation-sql.sh`, `donation-verify.sql`, `donation-reset.sql`, `sample-locks.sh`, `compose.donation.yml`
- 기준: 중복, 이름, 단일 책임, 불필요한 복잡도, 컨벤션.
  - 같은 로직이 세 번 나오는 곳은 없다.
  - 슬롯 선택(`pickEarnSlot`)과 슬롯 생성(`createEarnAccountIfAbsent`)은 이미 한 가지 일씩 한다.
- 손대지 않은 것:
  - ⚪ 1(슬롯 수 16이 Java 상수·V14 CHECK·`CONNECT BY`에 따로 있음): 슬롯 수를 바꾸는 일은 이번 범위 밖이다. V14 안의 두 값은 이미 적용된 마이그레이션이라 주석을 달면 체크섬만 바뀐다. 바꿀 때는 새 마이그레이션에서 세 곳을 함께 고친다.
  - ⚪ 2(`EarnChange`·`HoldChange` 필드 중복): 시그니처에서 승인한 모양이고, 두 번째 등장이라 공통화하지 않는다.
  - 🟡 1: 사용자 결정으로 기록만 한다(`### 결함 처리`).
  - AC 검증의 "(선택)" 약한 단언 두 개(`hasSizeGreaterThan(1)`, 첫 후원 경합이 실제로 났는지 확인 안 함): 테스트 강화라 리팩토링 대상이 아니다. 원문에 남아 있다.

## 보안 점검

- 타입 검사(`compileJava compileTestJava`, `frontend npx tsc -b`): 통과, 오류 0.
- 의존성(`frontend npm audit`): 0건. 이번 브랜치는 `frontend`를 바꾸지 않았다. 백엔드에는 의존성을 더하지 않았다(Flyway·Testcontainers는 이미 있음). `securityExceptions`는 비어 있다.
- 비밀값:
  - `srcGlobs`에서 하드코딩 패턴과 알려진 접두사가 0건이다.
  - `.env`는 스테이징에도 브랜치 diff에도 없다.
  - 브랜치 diff 전체에 측정 비밀번호(`PERF_PASSWORD` 값)와 세션 쿠키가 0건이다.
  - 커밋된 측정 산출물 148개에 이메일·bcrypt 해시·세션 쿠키·`setup_data`가 0건이다. `*.log`는 gitignore라 올라가지 않는다.

### 🔴 즉시 수정 필요

없음.

### 🟡 권장 수정

없음. 코드 리뷰 🟡 1(슬롯 없는 적립 계정이면 후원 실패)은 보안이 아닌 동작 문제이고, 사용자 결정으로 기록만 한다.

### ⚪ 무시 가능

- `PointAccountSlotMigrationTest.java`: 테스트 스키마 비밀번호 `v14race`를 하드코딩했다. Testcontainers 안에서만 만들고 테스트가 끝나면 `DROP USER … CASCADE`로 지우는 일회용 값이다. 같은 테스트가 쓰는 `system` 비밀번호는 컨테이너 객체에서 읽는다.
- `perf/donation-diag.sh`·`sample-locks.sh`: `system` 계정으로 V$ 뷰를 읽는다. 측정 스택 전용이다. 비밀번호는 기존 `donation-sql.sh`처럼 `.env`에서 읽어 sqlplus 표준 입력으로만 넘기므로 명령 인자에 남지 않는다.
- `perf/compose.donation.yml`: Hikari DEBUG 로그는 측정 compose에서만 켠다. 로그에 찍히는 것은 풀 통계(total·active·idle·waiting)뿐이다.
- `docs/perf/issue-97/**/diag-*.csv`·`locks-targets.csv`: `v$sqlarea` SQL 원문 앞부분을 남긴다. 앱 SQL은 바인드 변수라 값이 들어가지 않는다. 위 패턴 검사로 개인정보가 없음을 확인했다.
