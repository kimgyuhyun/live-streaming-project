# 이슈 #80 — 보유·적립 포인트가 원장과 어긋나면 경보가 남는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/80
> PRD: `docs/result/prd/donation.md`
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- PRD D3 — 잔액이 계정 행(`point_account.balance`)과 원장 합(`SUM(point_ledger.amount)`) 두 곳에 있다. 누가 SQL로 한쪽만 고치면 어긋나고, 대조가 그것을 잡는다.
- PRD 작은 결정 "정합성 대조" — 1시간마다 최근 70분 안에 원장이 움직인 계정, 하루 한 번(새벽 4시) 전체 계정. SQL 한 문장으로 비교(Oracle 문장 단위 읽기 일관성(한 SQL 문장은 시작 시점의 데이터를 본다) 덕분에 진행 중 후원으로 오탐하지 않는다). Redis 잠금을 잡은 한 대만. 어긋나면 ERROR, 고치지 않는다. 남은 요청 기록 수도 로그.
- PRD 작은 결정 "스케줄러 스레드" — `spring.task.scheduling.pool.size: 4`(#74에서 이미 들어감. 이 이슈는 주석의 작업 목록에 원장 대조를 더한다).

### 타입

```java
// com.livestream.donation
// 한 회차 결과. INFO 로그와 같은 값
record LedgerReconcileResult(long accounts, long mismatches, long pendingRequests) {}

// 어긋난 계정 한 줄(매퍼 결과)
record LedgerMismatch(long accountId, long balance, long ledgerSum) {}

@Component
class PointLedgerReconciler {
    static final String RECENT_LOCK_KEY = "point-ledger:reconcile:recent:lock"; // TTL 50분, 풀지 않음(PointRequestPurger와 같음)
    static final String ALL_LOCK_KEY    = "point-ledger:reconcile:all:lock";    // TTL 23시간, 풀지 않음

    // 잠금을 못 잡으면 empty
    Optional<LedgerReconcileResult> reconcileRecent();  // 최근 70분 안에 원장이 움직인 계정
    Optional<LedgerReconcileResult> reconcileAll();     // 전체 계정
}

@Configuration @EnableScheduling
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class PointLedgerReconcileScheduler {
    @Scheduled(fixedRate = 1, timeUnit = TimeUnit.HOURS)
    void runRecent();
    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul")
    void runAll();
    // 실패하면 WARN "원장 대조 실패 cause={SimpleName}"만. 예외 메시지는 남기지 않는다(기존 스케줄러 관례)
}
```

```java
// PointMapper (SQL은 resources/mapper/donation/PointMapper.xml)
long countLedgerAccounts(@Param("recentOnly") boolean recentOnly);
// point_account LEFT JOIN point_ledger, GROUP BY a.id, a.balance HAVING a.balance <> NVL(SUM(l.amount), 0)
// recentOnly면 a.id IN (SELECT account_id FROM point_ledger WHERE created_at >= SYSTIMESTAMP - INTERVAL '70' MINUTE)
List<LedgerMismatch> findLedgerMismatches(@Param("recentOnly") boolean recentOnly);

// PointRequestMapper
long countAll();   // 남은 요청 기록 수
```

### 로그

| 수준 | 모양 |
| --- | --- |
| ERROR | `POINT_LEDGER_MISMATCH accountId={} balance={} ledgerSum={}` (이슈 원문 그대로) |
| INFO | `원장 대조 scope={recent\|all} accounts={} mismatches={} pendingRequests={}` |
| WARN | `원장 대조 실패 cause={예외 클래스 이름}` |

### 에러 케이스

API가 없어 사용자에게 가는 오류 코드는 없다. 잠금을 못 잡으면 `Optional.empty()`.

### 판단이 갈린 지점

- 어긋남 판정은 한 문장, 대상 계정 수는 별도 문장. 같은 시점이 필요한 것은 판정뿐이고, 수는 INFO 기록용이다. `COUNT(*) OVER()`로 묶으면 어긋남 0건일 때 행이 없어 수를 못 얻는다.
- 70분 기준은 `SYSTIMESTAMP`(DB 시계). 원장 `created_at`이 DB 기본값이라 같은 시계를 쓴다.
- ERROR 로그에 `diff=`를 더하지 않는다. AC의 "차이 100"은 테스트에서 `balance − ledgerSum`으로 확인한다.
- AC6은 `ApplicationContextRunner`(Spring 설정 일부만 띄우는 테스트 도구)로 확인한다. `application.yml`의 실제 `pool.size`, `PointLedgerReconcileScheduler`, 30초까지 붙잡히는 가짜 원장 대조, 짧은 주기의 대리 작업(방송 대조 자리)을 함께 띄운다. 실제 `BroadcastReconciler`는 첫 실행이 1분 뒤라 테스트가 1분을 넘고, `@SpringBootTest`로 스케줄링을 켜면 컨텍스트가 갈려 Oracle 컨테이너가 새로 뜬다.

### 이 이슈에서 만들지 않는 것

- 어긋난 잔액 자동 수정(PRD 금지)
- `balance_after` 이어짐 검사(D3 Consequences에 있으나 이슈의 "정한 것"에 없다)
- 외부 경보 전송(ERROR 로그까지)
- 새벽 4시 cron 시각 자체의 테스트(설정값. 테스트는 `reconcileAll()`을 직접 부른다)

---

## 테스트 시나리오

테스트 위치: `PointLedgerReconcilerIntegrationTest`(`@SpringBootTest` + Testcontainers, 로그는 `OutputCaptureExtension`으로 잡는다. 어긋남은 SQL `UPDATE point_account SET balance = …`로 직접 만든다), `PointLedgerReconcileSchedulerTest`(`ApplicationContextRunner`).
DB를 다른 테스트와 같이 쓰므로 "ERROR가 없다"는 그 테스트가 만든 계정 ID로 판정한다.

### 정상

- [x] [정상] `reconcileRecent` — should log no POINT_LEDGER_MISMATCH for accounts that charged and donated when the hourly reconciliation runs
- [x] [정상] `reconcileRecent` — should log the number of checked accounts at INFO when the hourly reconciliation runs
- [x] [정상] `reconcileRecent` — should log the remaining request record count at INFO when the hourly reconciliation runs
- [x] [정상] `runRecent` — should run another scheduled job on time while the hourly reconciliation is held for 30 seconds

### 경계

- [x] [경계] `reconcileRecent` — should catch a diverged account whose last ledger line was written 69 minutes ago
- [x] [경계] `reconcileRecent` — should skip a diverged account whose last ledger line was written 71 minutes ago
- [x] [경계] `reconcileRecent` — should skip a diverged account that moved only 3 days ago
- [x] [경계] `reconcileAll` — should log POINT_LEDGER_MISMATCH for a diverged account that moved only 3 days ago
- [x] [경계] `reconcileAll` — should log POINT_LEDGER_MISMATCH for an account that has a balance but no ledger line
- [x] [경계] `reconcileRecent` — should log no POINT_LEDGER_MISMATCH for the donors and the streamer while 100 donations to one channel are in flight
- [x] [경계] `reconcileRecent` — should let only one of two hourly reconciliations that start at the same time run
- [x] [경계] `reconcileAll` — should let only one of two daily reconciliations that start at the same time run

### 예외

- [x] [예외] `reconcileRecent` — should log POINT_LEDGER_MISMATCH at ERROR with the account ID and a balance 100 above the ledger sum when a recently moved HOLD balance is raised by 100 with SQL
- [x] [예외] `reconcileRecent` — should keep the raised balance when it logs a mismatch
- [x] [예외] `reconcileRecent` — should log mismatches=1 at INFO when one checked account diverges
- [x] [예외] `reconcileRecent` — should log POINT_LEDGER_MISMATCH for an EARN account whose balance is lowered by 100 with SQL
- [x] [예외] `runRecent` — should log a warning with only the exception type when the hourly reconciliation fails

---

## 기존 구현으로 이미 동작하는 시나리오

없음. 대조 클래스·매퍼 문장이 모두 새로 생긴다. `pool.size: 4`는 이미 있지만(`backend/src/main/resources/application.yml:23-26`, #74), 그것을 확인하는 `runRecent` 시나리오는 원장 대조가 붙잡혀 있는 상태까지 확인하므로 스텁에서는 실패한다.

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 충전·후원이 오간 계정들 → ERROR 없음, INFO에 대상 계정 수 | 테스트 | `[정상] reconcileRecent — should log no POINT_LEDGER_MISMATCH for accounts that charged and donated …`<br>`[정상] reconcileRecent — should log the number of checked accounts at INFO …`<br>이슈 "정한 것"의 어긋난 수·남은 요청 기록 수 INFO: `… remaining request record count …`, `… mismatches=1 at INFO …` |
| 2. 최근 움직인 `HOLD`의 `balance`를 SQL로 +100 → 1시간 대조에서 계정 ID와 차이 100이 ERROR, `balance`는 그대로 | 테스트 | `[예외] … at ERROR with the account ID and a balance 100 above the ledger sum …`(ID·차이·ERROR 수준)<br>`[예외] … should keep the raised balance …`(고치지 않음)<br>`[예외] … EARN account whose balance is lowered by 100 …`(적립·음의 차이)<br>"최근"의 경계: 69분 전 잡음 / 71분 전 안 잡음. 뺀 경계: 정확히 70분 — 준비 SQL과 대조 SQL 사이에도 DB 시계가 흘러 결과가 실행마다 흔들린다. 69·71분이 양쪽을 덮는다 |
| 3. 3일 전에만 움직인 계정을 SQL로 바꿈 → 1시간 대조는 안 잡고 하루 대조는 잡음 | 테스트 | `[경계] reconcileRecent — should skip … only 3 days ago`<br>`[경계] reconcileAll — should log … only 3 days ago`<br>추가: `[경계] reconcileAll — … balance but no ledger line`(원장 줄이 0개인 계정도 전체 대조가 본다) |
| 4. 같은 채널에 후원 100건 동시 + 대조 → ERROR 없음 | 테스트 | `[경계] reconcileRecent — should log no POINT_LEDGER_MISMATCH for the donors and the streamer while 100 donations …`(후원 스레드 100개가 도는 동안 대조를 잠금 지우고 되풀이). 뺀 경계: 99·101건 — 100은 판정 기준이 아니라 부하 크기다 |
| 5. 서버 2개가 같은 회차 → 한 대만 | 테스트 | `[경계] reconcileRecent — … only one of two hourly …`<br>`[경계] reconcileAll — … only one of two daily …`<br>(한 JVM 두 스레드. 잠금은 Redis라 서버 수와 무관 — PRD 테스트 결정과 같은 근거) |
| 6. 원장 대조를 30초 늦춤 → 그동안 방송 대조(1분)가 제때 | 테스트 | `[정상] runRecent — should run another scheduled job on time while the hourly reconciliation is held for 30 seconds`. 대리 작업은 짧은 주기로 둔다(시그니처 판단 지점). 뺀 경계: 30초는 판정 기준이 아니라 지연 크기다 |

**AC에 없는데 추가한 시나리오:** `[예외] runRecent — should log a warning with only the exception type …` — 기존 스케줄러(`BroadcastReconciler`·`PointRequestPurgeScheduler`)와 같이 실패 시 SQL 조각이 섞인 예외 메시지를 로그에 남기지 않는다(보안 관례). 이슈 "정한 것"의 INFO 항목(어긋난 수·남은 요청 기록 수)은 AC 1에 묶었다.

**커버리지:** AC 6개 / 시나리오 17개 / 미커버 0개 / 테스트 아닌 확인 0개

---

## Red 기록

실행: `PointLedgerReconcileSchedulerTest`(2개, 컨테이너 없음)와 `PointLedgerReconcilerIntegrationTest`(15개, Testcontainers)를 파일 단위로 한 번씩 돌렸다(컨테이너 기동을 시나리오마다 내지 않으려고). 17개 모두 stub의 `UnsupportedOperationException("not implemented")`로 실패했다(동시 실행 테스트 3개는 그 예외를 감싼 `ExecutionException`, 붙잡힘 테스트는 "원장 대조가 시작되지 않았다" 단언). `check-scenarios.mjs 80 origin/main`: 시나리오 17 · 테스트 17 · 불일치 0.
전체 `{test}`는 Green에서 돌린다 — 이번 변경은 새 파일과 매퍼 인터페이스 선언 2개뿐이고, 통합 테스트 컨텍스트가 그 선언을 실은 채 떴다.

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

### 단언 메모
- `should log mismatches=1 at INFO when one checked account diverges` — DB를 다른 테스트와 같이 써서 이미 어긋난 계정(예: `PointHistoryIntegrationTest`가 잔액 0으로 만든 계정)이 회차에 섞인다. 그래서 계정 하나를 어긋나게 만들기 전후 두 회차의 `mismatches=` 차이가 1인지를 본다.

---

## Green 기록

- 17/17 통과. 백엔드 전체 `./gradlew test` 통과(BUILD SUCCESSFUL). 프론트 `npm test`는 이 worktree에 `node_modules`가 없어 돌지 않았다 — 이 이슈는 `frontend/`를 건드리지 않는다(`git diff origin/main -- frontend` 없음).
- 커버리지: 설정의 `coverage`가 비어 있어 측정하지 않았다.
- 테스트를 한 곳 고쳤다(사용자 승인): `should log the number of checked accounts at INFO …`의 기대값 SQL이 `created_at >= SYSTIMESTAMP - …`라 JDBC 세션 시간대(Asia/Seoul)로 해석돼 9시간 밀렸다(기대 0, 실제 6). 구현과 같이 `CAST(SYSTIMESTAMP AS TIMESTAMP)`로 바꿨다. 단언과 시나리오 문장은 그대로다.
- AC6 테스트가 실제로 스레드 수를 보는지 확인하려고 `pool.size`를 잠시 1로 바꿔 돌렸다 → 그 테스트만 실패. 4로 되돌렸다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

기준 실행: `PointLedgerReconcilerIntegrationTest*` + `PointLedgerReconcileSchedulerTest*` → 17/17 통과(reconcileRecent 12, reconcileAll 3, runRecent 2). 변이 검사는 지정받은 AC 2·3·4·5에만 했고(변이 8개, 실행 6회), 모두 잡혔다. 매번 원래대로 되돌렸고 `git status --short` 출력은 비어 있다.

**사용자 지시 확인 (어긋남은 SQL로 직접, ERROR는 로그 캡처로):** 지켜졌다.
- 어긋남: `shiftBalance()`가 원장을 거치지 않고 `UPDATE point_account SET balance = balance + ? WHERE id = ?`를 직접 실행한다(PointLedgerReconcilerIntegrationTest.java:127-129). 오래된 계정·원장이 없는 계정도 SQL `INSERT`로 만든다(:114-124, :379).
- 로그 캡처: 클래스에 `@ExtendWith(OutputCaptureExtension.class)`(:48). `MISMATCH` 정규식이 `\sERROR\s.*POINT_LEDGER_MISMATCH accountId=… balance=… ledgerSum=…`이라 수준(ERROR)까지 본다(:51-52). 변이 M1(`log.error`→`log.warn`)에서 어긋남을 잡아야 하는 테스트 5개가 모두 실패해, 수준 검사가 실제로 작동함을 확인했다.

### AC 1 — Given 충전·후원이 오간 계정들, When 대조가 돌면, Then ERROR가 없고 INFO에 대상 계정 수가 남는다

✅ 충족
- 테스트: `should log no POINT_LEDGER_MISMATCH for accounts that charged and donated when the hourly reconciliation runs` (PointLedgerReconcilerIntegrationTest.java:168-180), `should log the number of checked accounts at INFO when the hourly reconciliation runs` (:182-194), `should log the remaining request record count at INFO …` (:196-210), `should log mismatches=1 at INFO when one checked account diverges` (:331-344)
- 구현: `PointLedgerReconciler.reconcile()` (PointLedgerReconciler.java:44-58) — INFO `원장 대조 scope={} accounts={} mismatches={} pendingRequests={}` (:54-55). `countLedgerAccounts`·`findLedgerMismatches` (PointMapper.xml `ledgerTargets`·두 select), `countAll` (PointRequestMapper.xml)
- 근거: 실제 충전(`pointService.charge`)과 실제 후원(`donationService.donate`, MediaMTX 훅으로 방송 시작) 뒤 두 계정(HOLD·EARN)에 대해 ERROR 줄이 없음을 단언. 공유 DB라 "ERROR 없음"을 이 테스트의 계정 ID로 좁힌 것은 시나리오 문서의 근거대로 타당하다. INFO 대상 계정 수는 SQL로 따로 센 최근 70분 원장 계정 수(DISTINCT)와 같은지 비교한다. 변이 M4(70분 필터 제거)에서 이 단언이 실패해 수를 실제로 본다는 것을 확인했다. 이 AC는 변이 지정 대상이 아니다.

### AC 2 — Given SQL로 한 `HOLD` 계정의 `balance`를 100 올림(최근에 움직인 계정), When 1시간 대조가 돌면, Then 그 계정 ID와 차이 100이 ERROR로 남고 `balance`는 고쳐지지 않는다

✅ 충족
- 테스트: `should log POINT_LEDGER_MISMATCH at ERROR with the account ID and a balance 100 above the ledger sum when a recently moved HOLD balance is raised by 100 with SQL` (:303-316), `should keep the raised balance when it logs a mismatch` (:318-329), `should log POINT_LEDGER_MISMATCH for an EARN account whose balance is lowered by 100 with SQL` (:346-357), 경계 `… 69 minutes ago` (:212-221) / `… 71 minutes ago` (:223-232)
- 구현: `findLedgerMismatches` (PointMapper.xml — `LEFT JOIN … GROUP BY a.id, a.balance HAVING a.balance <> NVL(SUM(l.amount), 0)`), ERROR 로그 (PointLedgerReconciler.java:49-52). 쓰기 문장이 없다(고치지 않음)
- 근거: 실제 충전 1,000 뒤 SQL로 +100 → 그 계정의 ERROR 줄이 `POINT_LEDGER_MISMATCH accountId={ID} balance=1100 ledgerSum=1000`로 끝나는지 정확히 단언(차이 100 = 1100−1000). 대조 후 `balance`가 1,100 그대로인지 DB에서 읽어 단언.
- 경계: 69분 잡음 / 71분 안 잡음. 정확히 70분을 뺀 이유(준비 SQL과 대조 SQL 사이에 DB 시계가 흘러 실행마다 흔들린다)는 성립한다 — 70분 경계에 놓인 행은 대조 시점의 `SYSTIMESTAMP`에 따라 판정이 바뀐다.
- 변이: M1 ERROR→WARN → 5개 실패(이 AC의 ERROR 단언 포함). M2 로그의 `ledgerSum`에 `balance`를 찍음 → `… balance 100 above …`, `… EARN … lowered by 100 …`, `… no ledger line` 실패. M3 경보 뒤 `UPDATE point_account SET balance = 원장 합`으로 고침 → `should keep the raised balance …` 실패.

### AC 3 — Given 3일 전에만 움직인 계정의 `balance`를 SQL로 바꿈, When 1시간 대조가 돌면, Then 잡지 않고, 하루 대조가 돌면 잡는다

✅ 충족
- 테스트: `reconcileRecent — should skip a diverged account that moved only 3 days ago` (:234-243), `reconcileAll — should log POINT_LEDGER_MISMATCH for a diverged account that moved only 3 days ago` (:364-373), `reconcileAll — should log POINT_LEDGER_MISMATCH for an account that has a balance but no ledger line` (:375-387)
- 구현: `ledgerTargets`의 `<if test="recentOnly"> WHERE a.id IN (… created_at >= CAST(SYSTIMESTAMP AS TIMESTAMP) - INTERVAL '70' MINUTE)` (PointMapper.xml), `reconcileRecent()`는 `true`, `reconcileAll()`은 `false` (PointLedgerReconciler.java:35-42)
- 근거: 원장 줄을 `SYSTIMESTAMP - 4320분`으로 넣은 계정에 SQL +100 → 1시간 대조에선 ID가 ERROR에 없고, 하루 대조에선 있다. 원장 줄이 0개인 계정도 전체 대조가 `ledgerSum=0`으로 잡는다.
- 변이: M4 70분 필터 제거 → `skip … 3 days ago`, `skip … 71 minutes ago`, `number of checked accounts` 실패. M5 `reconcileAll()`이 최근만 보게 → `reconcileAll` 두 테스트 실패.

### AC 4 — Given 같은 채널에 후원 100건을 동시에 보내는 중, When 대조가 함께 돌면, Then ERROR가 없다(진행 중 후원으로 오탐하지 않는다)

✅ 충족
- 테스트: `should log no POINT_LEDGER_MISMATCH for the donors and the streamer while 100 donations to one channel are in flight` (:245-295)
- 구현: `findLedgerMismatches`가 잔액과 원장 합을 한 SELECT 문장으로 읽는다(PointMapper.xml) — Oracle 문장 단위 읽기 일관성
- 근거: 후원자 100명 각각 실제 충전 후, 같은 채널로 실제 `donationService.donate`를 스레드 100개로 동시에 보내고, 같은 출발 래치에서 한 스레드가 잠금을 지우며 `reconcileRecent()`를 후원이 끝날 때까지 되풀이한다. 후원 Future를 모두 `get`(120초)으로 기다리고, 대조가 1회 이상 돌았는지 확인한 뒤, 후원자 HOLD 100개 + 스트리머 EARN에 ERROR 줄이 없음을 단언. 테스트 트랜잭션이 없어 각 후원이 커밋된다(:44 주석, 클래스에 `@Transactional` 없음).
- 뺀 경계(99·101건): 100은 판정 기준이 아니라 부하 크기라는 이유가 성립한다.
- 변이: M8 잔액과 원장 합을 두 SELECT로 따로 읽어 Java에서 비교 → 이 테스트가 실패(이 테스트의 계정 8개 `[84, 89, 96, 100, 102, 106, 109, 112]`가 오탐으로 ERROR). 같은 변이에서 어긋남을 잡는 테스트들은 모두 통과해, 이 테스트가 "한 문장으로 읽는가"를 실제로 가른다는 것이 확인됐다.

### AC 5 — Given 서버 2개가 같은 회차에 대조를 시작, Then 한 대만 돈다

✅ 충족
- 테스트: `reconcileRecent — should let only one of two hourly reconciliations that start at the same time run` (:297-301), `reconcileAll — should let only one of two daily reconciliations that start at the same time run` (:389-393), 공용 `raceTwo` (:396-417)
- 구현: `redis.opsForValue().setIfAbsent(lockKey, "1", lockTtl)` 실패 시 `Optional.empty()` (PointLedgerReconciler.java:45-47). 키 `point-ledger:reconcile:recent:lock`(50분)·`…:all:lock`(23시간), 풀지 않음
- 근거: 두 스레드를 래치로 같이 출발시켜 반환이 정확히 `[true, false]`(순서 무관)인지 단언. 잠금이 Redis에 있어 한 JVM의 두 스레드로 두 서버를 대신하는 근거(시나리오 문서, PRD 테스트 결정)는 성립한다.
- 변이: M6 잠금 무시(항상 잡은 것으로) → 두 테스트 실패(`[true, true]`). M7 확인 후 설정(`hasKey` 다음 `set`, 원자적이지 않음) → 두 테스트 실패.

### AC 6 — Given 원장 대조를 일부러 30초 늦춤, Then 그동안 방송 대조(1분)가 제때 돈다

✅ 충족
- 테스트: `runRecent — should run another scheduled job on time while the hourly reconciliation is held for 30 seconds` (PointLedgerReconcileSchedulerTest.java:48-79)
- 구현: `PointLedgerReconcileScheduler.runRecent()` `@Scheduled(fixedRate = 1, timeUnit = HOURS)` (PointLedgerReconcileScheduler.java:28-35), `spring.task.scheduling.pool.size: 4` (application.yml:25-26)
- 근거: `ApplicationContextRunner`에 실제 `application.yml`의 `pool.size`를 읽어 넣고, 실제 스케줄러 설정 + 최대 30초 붙잡히는 가짜 원장 대조 + 200ms 주기 대리 작업을 띄운다. 원장 대조가 시작돼 붙잡힌 뒤 2초 동안 대리 작업이 3회 이상 돌았는지 단언. 대리 작업·짧은 관찰 창을 쓴 이유(실제 `BroadcastReconciler`는 첫 실행이 1분 뒤, `@SpringBootTest` 스케줄링은 컨텍스트가 갈림)와 "30초는 지연 크기"라는 뺀 경계 이유는 성립한다 — 판정 대상은 "원장 대조가 스레드를 쥐고 있어도 다른 작업이 도는가"이고, 그것을 본다. 이 AC는 변이 지정 대상이 아니다(Green 기록에 `pool.size=1`로 이 테스트만 실패했다는 기록이 있으나 이번에 다시 돌리지 않았다).

### 요약

```
AC 6개 중 — ✅ 6 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

가짜 테스트(단언 없음, 기다리지 않는 비동기, 목 반환값 그대로 단언, `Exception.class` 단언)는 없다. 동시 실행 테스트는 모두 `Future.get(시간 제한)`으로 결과를 기다린다.

약한 단언(판정을 바꾸지 않음):
- (선택) "안 잡는다"를 보는 테스트들이 대조가 실제로 돌았는지(잠금을 잡았는지)를 단언하지 않는다 — `noAlertForNormalFlow` (:177), `skipsAt71Minutes` (:229), `skipsThreeDaysOld` (:240). `@BeforeEach`가 잠금을 지워 지금은 돈다(그리고 M4에서 71분·3일 테스트가 실패해 실제로 가른다는 것을 확인). 조이려면 `assertThat(reconciler.reconcileRecent()).isPresent()`처럼 반환을 받아 함께 확인하거나, `lastSummary(output)`가 있는지 본다.
- (선택) `noFalseAlarmDuringDonations`는 대조가 1회 이상 돌았는지만 본다(:282). 그 1회가 후원과 겹쳤는지는 보장하지 않는다. M8에서 오탐이 실제로 잡혀 겹침이 일어남은 확인했다. 조이려면 대조 회차 수 하한을 2 이상으로 두거나, 후원 완료 전에 끝난 회차 수를 센다.

### 실행한 명령 목록

1. `cat .claude/harness.json && gh issue view 80 && git diff origin/main...HEAD --stat` → 설정 확인(scenariosDir=docs/result/scenarios), AC 6개, 변경 12파일
2. `cat docs/result/scenarios/issue-80.md` + 구현 4파일 + `git diff origin/main...HEAD -- backend/src/main/resources …PointMapper.java …PointRequestMapper.java` → AC 대조표·뺀 경계·구현·매퍼 SQL 확인
3. `cat -n PointLedgerReconcilerIntegrationTest.java PointLedgerReconcileSchedulerTest.java` → 테스트 17개 본문 확인
4. `ls backend/src/main/resources backend/src/test/resources; grep logging/pattern …; docker ps` → 로그 패턴 커스텀 없음(기본 패턴에 수준이 공백으로 둘러싸임), Docker 동작 중
5. `./gradlew test --tests "PointLedgerReconcilerIntegrationTest*" --tests "PointLedgerReconcileSchedulerTest*"` → BUILD SUCCESSFUL, 결과 XML: runRecent 2/0, reconcileAll 3/0, reconcileRecent 12/0(테스트/실패). 캡처된 출력에 `ERROR … POINT_LEDGER_MISMATCH accountId=1 balance=1100 ledgerSum=1000` 확인
6. M1 `log.error`→`log.warn` + 통합 테스트 → 5 실패(3 days ago(all), no ledger line, balance 100 above, EARN lowered, 69 minutes) → `git checkout`, 상태 깨끗
7. `grep -n "(" PointMapper.java` → 메서드 목록 확인(M3용 임시 update를 따로 둬야 함)
8. M2(로그 ledgerSum←balance)+M3(경보 뒤 잔액을 원장 합으로 UPDATE) + 통합 테스트 → 4 실패(no ledger line, balance 100 above, EARN lowered, keep the raised balance) → 되돌림, 상태 깨끗
9. `grep reuse TestcontainersConfiguration.java ~/.testcontainers.properties` → 재사용 설정 없음(M3가 쓴 DB는 실행마다 새로 뜨는 컨테이너)
10. M4 `<if test="recentOnly">`→`<if test="false">` + 통합 테스트 → 3 실패(checked accounts, 71 minutes, 3 days ago(recent)) → 되돌림, 상태 깨끗
11. M5 `reconcileAll()`이 recentOnly=true + 통합 테스트 → 2 실패(reconcileAll 3 days ago, no ledger line) → 되돌림, 상태 깨끗
12. M6 잠금 우회(`if (false && …)`) + 통합 테스트 → 2 실패(two hourly, two daily) → 되돌림, 상태 깨끗
13. M7(`hasKey` 후 `set`)+M8(잔액·원장 합을 두 SELECT로 읽어 Java 비교) + 통합 테스트 → 3 실패(two daily, two hourly, 100 donations in flight) → 되돌림, `git status --short` 비어 있음
14. 결과 XML의 `<failure>` 확인 → 잠금 테스트 `[true, true]`, 후원 테스트는 이 테스트 계정 8개가 ERROR에 나옴(오탐)
15. `grep "정합성 대조\|스케줄러 스레드" docs/result/prd/donation.md; grep pool application.yml` → PRD 결정(70분·새벽 4시·한 문장·Redis 잠금·고치지 않음·pool 4)과 구현 일치

---

## 리팩토링

대상 없음. 점검 파일: `PointLedgerReconciler.java`·`PointLedgerReconcileScheduler.java`·`LedgerMismatch.java`·`LedgerReconcileResult.java`·`PointMapper.xml`·`PointRequestMapper.xml`. 스케줄러의 catch 두 곳은 같은 모양이지만 두 번이라 공통화하지 않는다(세 번째부터). 잠금 TTL은 이미 이름 붙은 상수이고, 70분은 SQL 조각(`ledgerTargets`) 한 곳에만 있다.

---

## 보안 점검

- 타입: 백엔드 `compileJava compileTestJava` 통과. 프론트 `tsc -b`·`npm audit`은 이 worktree에 `node_modules`가 없어 돌리지 않았다 — 이 이슈는 `frontend/`를 바꾸지 않는다.
- 비밀값: 바뀐 소스에서 비밀값 패턴·알려진 키 접두사 없음. 브랜치가 커밋한 `.env` 없음.
- 로그: ERROR·INFO에 남는 것은 계정 ID·잔액·원장 합·개수뿐(회원 이메일·닉네임 없음). 실패 WARN은 예외 클래스 이름만 남기고 메시지(SQL 조각)를 남기지 않는다(테스트로 확인).
- SQL: 동적 값 없음(`recentOnly`는 `<if>` 분기뿐, 문자열 치환 `${}` 없음).

### 🔴 즉시 수정
없음

### 🟡 권장 수정
- `PointMapper.xml` `findLedgerMismatches`·`PointLedgerReconciler.java:49-52` — 어긋난 계정을 개수 제한 없이 전부 읽어 한 줄씩 ERROR로 남긴다. 대량으로 어긋난 사고(잘못된 일괄 UPDATE 등)에서는 회차마다 수만 줄의 ERROR와 그만큼의 리스트가 생긴다. 지금 동작에는 문제가 없고 PRD가 "계정마다 ERROR"로 정했으므로 고치지 않는다. 고친다면 상위 N개만 찍고 나머지는 INFO의 `mismatches=`로 세는 방식(별도 이슈).

### ⚪ 무시 가능
- 대조가 중간에 실패하면 잠금(50분·23시간)이 남아 그 회차를 건너뛴다 — 다음 회차가 다시 보고, 잠금을 풀면 다른 서버가 같은 회차에 또 도는 것을 막지 못한다(`PointRequestPurger`와 같은 선택).
- 하루 대조는 원장 전체를 읽는다 — PRD 작은 결정이 정한 비용(새벽 4시 한 번). 성능 항목이며 보안 위험이 아니다.
