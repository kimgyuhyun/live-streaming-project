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
