# 이슈 #135 — 결제 기록과 원장이 어긋나면 경보가 남는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/135
> PRD: `docs/result/prd/donation.md`
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

후원 PRD D8에 따라 단식 원장(각 계정의 포인트 변동을 한 줄씩 기록)을 유지한다. 결제 상태별 원장 세 규칙과 계정의 `held`(취소 처리 중 사용을 막아 둔 포인트)를 SQL 한 문장으로 읽는다. 시간별 회차는 `created_at`, `credited_at`, `cancel_requested_at`, `cancel_failed_at`, `cancelled_at` 중 하나가 최근 70분 안인 결제와 그 회원의 계정을 본다. 그 계정의 기대 `held`는 시간에 관계없이 회원의 모든 `CANCELLING` 결제 금액을 더한 값이다. 새벽 회차는 결제와 계정 전체를 본다.

### 타입

```java
// PointLedgerReconciler
Optional<LedgerReconcileResult> reconcileRecent();
Optional<LedgerReconcileResult> reconcileAll();

// PointMapper
List<LedgerReconcileResult.ChargeMismatch> findChargeMismatches(@Param("recentOnly") boolean recentOnly);

// LedgerReconcileResult
record LedgerReconcileResult(long accounts, long mismatches, long pendingRequests,
                             long paymentMismatches, long heldMismatches) {
    record ChargeMismatch(String paymentId, PaymentStatus status, Long ledgerSum, Long accountId) {}
}
```

잠금을 잡지 못한 회차는 기존대로 `Optional.empty()`를 반환한다. 조회 결과에서 결제 경보에 필요한 행은 `paymentId`, `status`, `ledgerSum`을 채우고, 계정 경보에 필요한 행은 `accountId`를 채운다.

### 에러 케이스

| 상황 | ERROR 로그 |
| --- | --- |
| 결제 상태와 결제에 연결된 원장 줄이 어긋난다 | `CHARGE_PAYMENT_MISMATCH paymentId=… status=… ledgerSum=…` |
| 계정의 `held`와 해당 회원의 `CANCELLING` 결제 금액 합이 어긋난다 | `POINT_HELD_MISMATCH accountId=…` |

대조가 찾아낸 어긋남은 로그와 회차 결과에 기록한다. 결제·원장·계정 데이터는 그대로 둔다.

### 이 이슈에서 만들지 않는 것

대조에서 발견한 데이터의 자동 복구와 결제사 호출은 범위 밖이다.

## 범위 확인

저장 구조와 외부 API 변경은 없다. 변경 대상은 `PointLedgerReconciler`, `LedgerReconcileResult`, `PointMapper.xml`과 대조 통합 테스트다. XML 조회에 대응하는 `PointMapper.java` 메서드 한 개 추가도 시그니처 승인 범위에 포함한다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `reconcileAll` — should report zero mismatches and no ERROR logs when paid charges, cancelled charges, automatic cancellations and free charges agree
- [x] [정상] `reconcileRecent` — should report no mismatch when held equals the sum of recent and old cancelling payments for a selected account

### 경계

- [x] [경계] `reconcileRecent` — should alert for each mismatched payment when only one of its five activity timestamps is 69 minutes old
- [x] [경계] `reconcileRecent` — should skip a mismatched payment whose charge is 71 minutes old while the daily reconciliation alerts
- [x] [경계] `reconcileAll` — should report no mismatch when a cancellation transaction has written changes and has not committed

### 예외

- [x] [예외] `reconcileAll` — should log one payment ERROR and preserve the data when the ledger line of a credited payment was deleted
- [x] [예외] `reconcileAll` — should alert for a cancelled payment when its cancellation ledger line is missing
- [x] [예외] `reconcileAll` — should alert for a rejected payment when a charge ledger line is linked to it
- [x] [예외] `reconcileAll` — should alert for wrong amounts when a credited payment has the wrong charge amount and a cancelled payment has a nonzero ledger sum
- [x] [예외] `reconcileRecent` — should log one account ERROR and preserve held when held is raised for a member with recent payments
- [x] [예외] `reconcileAll` — should alert for raised held when the member has no payment and the hourly reconciliation skips the account

---

## 기존 구현으로 이미 동작하는 시나리오

없음. 정상 및 경계의 로그 부재 검사는 새 회차 결과의 결제·`held` 건수와 함께 확인한다.

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 정상 결제 충전·충전 취소·자동 취소·무료 충전의 전체 대조는 어긋남 0건이며 ERROR 로그가 없다 | 테스트 | `reconcileAll` — should report zero mismatches and no ERROR logs when paid charges, cancelled charges, automatic cancellations and free charges agree |
| `CREDITED` 원장 줄을 지우면 결제 번호로 ERROR 한 번을 남기고 데이터는 그대로다 | 테스트 | `reconcileAll` — should log one payment ERROR and preserve the data when the ledger line of a credited payment was deleted |
| 취소 원장이 없는 `CANCELLED`, 충전 원장이 있는 `REJECTED`는 각각 ERROR를 남긴다 | 테스트 | `reconcileAll` — should alert for a cancelled payment when its cancellation ledger line is missing<br>`reconcileAll` — should alert for a rejected payment when a charge ledger line is linked to it |
| 최근 결제 회원의 `held`를 1,000 늘리면 시간별 회차가 잡고 결제가 없는 회원은 새벽 회차가 잡아 각 계정으로 ERROR를 남긴다 | 테스트 | `reconcileRecent` — should log one account ERROR and preserve held when held is raised for a member with recent payments<br>`reconcileAll` — should alert for raised held when the member has no payment and the hourly reconciliation skips the account. 1,000은 예시값이다. |
| 취소 처리 중인 결제가 있어도 대조가 정상으로 본다 | 테스트 | `reconcileRecent` — should report no mismatch when held equals the sum of recent and old cancelling payments for a selected account<br>`reconcileAll` — should report no mismatch when a cancellation transaction has written changes and has not committed |
| 71분 전에 충전된 어긋난 결제는 시간별 회차에서 빠지고 새벽 회차에서 잡힌다 | 테스트 | `reconcileRecent` — should skip a mismatched payment whose charge is 71 minutes old while the daily reconciliation alerts<br>`reconcileRecent` — should alert for each mismatched payment when only one of its five activity timestamps is 69 minutes old. 뺀 경계: 정확히 70분은 DB가 저장과 대조 각각에서 현재 시각을 읽으므로 통합 테스트에서 두 시각을 같게 고정하기 어렵다. 기존 대조와 같이 하한을 포함하는 비교 연산자를 코드에서 확인한다. |

**커버리지:** AC 6개 / 시나리오 11개 / 미커버 0개 / 테스트 아닌 확인 0개

---

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 취소 트랜잭션의 중간 상태를 읽어 경보가 발생한다 | 시나리오 | [경계] `reconcileAll` — should report no mismatch when a cancellation transaction has written changes and has not committed |
| 최근 결제로 선택한 계정의 `held`를 비교할 때 오래된 `CANCELLING` 결제를 합계에서 빼 버린다 | 시나리오 | [정상] `reconcileRecent` — should report no mismatch when held equals the sum of recent and old cancelling payments for a selected account |
| 원장 줄의 존재만 확인해 금액이 어긋난 결제가 통과한다 | 시나리오 | [예외] `reconcileAll` — should alert for wrong amounts when a credited payment has the wrong charge amount and a cancelled payment has a nonzero ledger sum |
| 두 서버가 같은 회차에서 같은 경보를 낸다 | 이미 막힘 | `backend/src/main/java/com/livestream/donation/PointLedgerReconciler.java:44`의 Redis 회차 잠금 |

## Red 기록

Oracle 통합 테스트 11개 실행, 모두 예상대로 실패했다. 8개는 ERROR 경보를 기대했지만 없었고, 3개는 새 회차 결과의 `UnsupportedOperationException: not implemented`를 확인했다. Gradle 종료 코드 1.

### 기존 구현으로 통과

없음

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-15). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

검증 대상은 `feat/donation/issue-135`의 Green 커밋 `475c0da0683ca59c65844f033ad5d177597114f1`이다. 아래에서 테스트는 `backend/src/test/java/com/livestream/donation/PointLedgerReconcilerPaymentIntegrationTest.java`, SQL은 `backend/src/main/resources/mapper/donation/PointMapper.xml`, 대조기는 `backend/src/main/java/com/livestream/donation/PointLedgerReconciler.java`를 가리킨다.

### AC 1 — 정상 결제 충전·충전 취소·자동 취소·무료 충전의 전체 대조는 불일치와 ERROR가 없다

✅ 충족

- 테스트 `acceptsNormalMix`(62–84행)는 `CREDITED`, `CANCELLED`, `REJECTED`와 결제 ID 없는 무료 충전을 Oracle에 넣고 전체 회차에서 원장·결제·`held` 불일치 증가량이 모두 0인지 확인한다. 새 계정과 결제 ID의 ERROR도 검사한다.
- SQL 227–250행에서 결제별 원장 종류·개수·합을 비교하며 무료 충전은 결제와 연결되지 않는다. 자동 취소 완료가 `REJECTED`라는 점은 `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:139`에서 확인했다.

### AC 2 — CREDITED 원장 줄을 삭제하면 결제 번호로 ERROR 한 번을 남기고 데이터를 보존한다

✅ 충족

- 테스트 `alertsWithoutRepairingDeletedCharge`(89–109행)는 실제 SQL DELETE로 한 줄을 지운 뒤 해당 결제 ID·상태·합계 0을 담은 ERROR 한 건을 확인한다(299–317행). 이후 원장 부재, 결제 상태와 금액, 계정 잔액을 다시 읽어 확인한다.
- SQL 227–239행의 LEFT JOIN이 원장 없는 결제를 유지한다. 대조기 44–65행의 조회와 로그에는 정정 쓰기가 없다. 검출 생략과 WARN 하향 변이는 각각 경보 개수 기대값 1에 실제 0으로 실패했다. 경보 후 금액을 2,000으로 수정하는 변이는 보존 단언의 기대값 1,000에 실제 2,000으로 실패했다.

### AC 3 — 취소 원장이 없는 CANCELLED와 충전 원장이 있는 REJECTED에 각각 ERROR를 남긴다

✅ 충족

- 테스트 `alertsMissingCancellation`(114–121행), `alertsRejectedWithCharge`(126–133행)가 각 결제의 상태와 원장 합 1,000을 담은 ERROR 한 건을 확인한다. `alertsWrongLedgerAmounts`(138–149행)는 원장 줄이 있어도 금액이 어긋난 경우를 추가로 확인한다.
- SQL 240–242행이 취소의 종류·개수·합 및 거절 결제의 원장 부재를 검사한다. 검출 조건을 각각 무효화하자 두 테스트 모두 경보 개수 기대값 1에 실제 0으로 실패했다.

### AC 4 — held를 1,000 늘리면 최근 결제 회원은 시간별 회차가, 결제 없는 회원은 새벽 회차가 잡아 계정 ERROR를 남긴다

✅ 충족

- 테스트 `alertsOnceForHeldWithRecentPayments`(251–263행)는 최근 결제 두 건이 같은 회원에 속해도 계정 ERROR가 한 번이고 `held`가 1,000으로 보존되는지 확인한다. `findsHeldWithoutPaymentOnlyInDailyRun`(154–163행)는 결제 없는 회원의 시간별 0건과 전체 회차 1건을 확인한다. NULL 합계를 0으로 처리하는 경로도 실행한다. 1,000은 데이터 변경의 예시값이다.
- SQL 245–250행은 `HOLD` 계정의 `held`를 모든 취소 진행 결제 합계와 비교하고, 시간별 회차에서만 최근 결제가 있는 계정으로 한정한다. 대조기 55–58행이 계정 ID로 ERROR를 남긴다. 초과 `held`를 누락하는 변이에서 두 테스트 모두 경보 개수 기대값 1에 실제 0으로 실패했다.

### AC 5 — 취소 처리 중인 결제를 불일치로 보지 않는다

✅ 충족

- 테스트 `includesOldCancellingPaymentsInHeld`(199–214행)는 정상 `CANCELLING` 결제 두 건 중 오래된 결제도 기대 `held`에 합산되는지 확인한다. `ignoresUncommittedCancellation`(169–189행)는 별도 트랜잭션으로 미커밋 취소 작업과 같은 시간에 전체 회차를 실행해 결제와 계정 경보가 없음을 확인한다.
- SQL 214–250행의 단일 SELECT가 결제 상태·원장·보류 포인트를 같은 시점에서 비교한다. 238–239행은 `CANCELLING`에 정상 충전과 같은 원장 규칙을 적용한다. 정상 `CANCELLING`을 경보 대상으로 만드는 변이에서 결제 불일치 기대값 0에 실제 1로 실패했다.

### AC 6 — 71분 전 어긋난 결제는 시간별 회차에서 빠지고 새벽 회차에서 발견된다

✅ 충족

- 테스트 `skipsOldMismatchUntilDailyRun`(238–246행)는 같은 결제에 시간별 ERROR 0건, 전체 ERROR 1건을 확인한다. `selectsEachActivityTimestamp`(219–233행)는 다섯 타임스탬프를 각각 하나만 69분 전으로 바꿔 각 결제를 탐지하는지 확인한다.
- SQL 218–224행에서 다섯 컬럼의 70분 하한 비교를 OR로 잇고 전체 회차에는 조건이 없다. 시나리오 표에 기록된 정확히 70분 경계 제외 사유를 확인했다. Oracle의 데이터 저장 시각과 조회 시각이 따로 흐르는 통합 테스트에서 정확히 일치시키기 어려워 다섯 하한의 포함 연산자 `>=`를 코드에서 확인했다. 정확히 70분인 데이터의 실제 조회는 미검증이다.
- `backend/src/main/java/com/livestream/donation/PointLedgerReconcileScheduler.java:28` 및 37행의 시간별·한국 시간 새벽 4시 연결을 확인했다. 통합 테스트는 회차 메서드를 직접 실행했다. 스케줄 시각 도달은 미검증이다.

### 요약

AC 6개 중 — ✅ 6 / ⚠️ 0 / ❌ 0. 변이 6회에서 예상한 단언 실패를 모두 확인했고 원복 후 Oracle·Redis 통합 테스트 11개가 통과했다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트와 약한 단언

가짜 테스트 없음. (선택) `acceptsNormalMix`(81–84행)는 공유 DB의 기존 경보를 허용하도록 새 데이터의 ID가 찍힌 ERROR를 검사한다. 격리 DB를 쓰면 전체 회차에서 캡처한 대조기 ERROR가 0건인지 직접 단언할 수 있다.

### 실행한 명령 목록

1. `git status --short --branch`, `git rev-parse HEAD`, `git diff --stat 436ef31 HEAD` 및 `git diff --no-color 436ef31 HEAD -- backend/src/main` — 기준 브랜치, Green 커밋 및 구현 범위 확인. `Get-Content -Encoding UTF8`와 `rg -n`으로 시나리오·PRD D8·테스트·스케줄러·매퍼의 근거 줄 확인.
2. `./gradlew test --tests 'PointLedgerReconcilerPaymentIntegrationTest*' --console=plain` — Oracle·Redis 기준 11개 통과. 첫 집계에서 테스트 없는 바깥 XML을 하나로 세었고, `rg -n '<testsuite |<testcase ' backend/build/test-results/test -g '*PointLedgerReconcilerPaymentIntegrationTest*.xml'`으로 0+4+7임을 확인했다.
3. `./gradlew test --tests 'PointLedgerReconcilerPaymentIntegrationTest*.alertsWithoutRepairingDeletedCharge' --console=plain` — AC 2 검출 누락과 WARN 하향에서 각각 ERROR 단언 실패. 최초 데이터 수정 변이(+1)는 Oracle 금액 제약에 막혀 판정에서 제외했다. 제약에 맞춘 +1,000 변이의 재실행에서 금액 보존 단언 실패 확인.
4. `./gradlew test --tests 'PointLedgerReconcilerPaymentIntegrationTest*.alertsMissingCancellation' --tests 'PointLedgerReconcilerPaymentIntegrationTest*.alertsRejectedWithCharge' --console=plain` — AC 3 양쪽 검출 누락 변이에서 각각 ERROR 단언 실패.
5. `./gradlew test --tests 'PointLedgerReconcilerPaymentIntegrationTest*.alertsOnceForHeldWithRecentPayments' --tests 'PointLedgerReconcilerPaymentIntegrationTest*.findsHeldWithoutPaymentOnlyInDailyRun' --console=plain` — AC 4 초과 `held` 누락 변이에서 두 회차의 ERROR 단언 실패.
6. `./gradlew test --tests 'PointLedgerReconcilerPaymentIntegrationTest*.includesOldCancellingPaymentsInHeld' --console=plain` — AC 5 정상 취소 진행 건 오탐 변이에서 불일치 건수 단언 실패.
7. `./gradlew test --tests 'PointLedgerReconcilerPaymentIntegrationTest*' --console=plain` 및 `git diff --exit-code -- backend/src/main backend/src/test` — 원본 바이트 복구 후 11개 통과와 운영·테스트 소스 변경 없음 확인. 결제사 실호출과 전체 애플리케이션 테스트 재실행은 이 검증 범위에서 수행하지 않았다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-15). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

Green `475c0da0683ca59c65844f033ad5d177597114f1`을 기준점 `436ef31`과 비교했다.

### 범위 대조

- ✅ 저장 구조 변경 없음 — `backend/src/main/resources/db/migration/`
- ✅ 외부 API와 응답 변경 없음 — Green 변경 파일 목록
- ✅ 회차 잠금 안에서 결제·보류 포인트 불일치 경보와 집계 추가 — `backend/src/main/java/com/livestream/donation/PointLedgerReconciler.java`
- ✅ 회차 집계와 조회 결과 타입 추가 — `backend/src/main/java/com/livestream/donation/LedgerReconcileResult.java`
- ✅ D8 결제·보류 포인트 대조 조회 추가 — `backend/src/main/resources/mapper/donation/PointMapper.xml`
- ✅ 승인된 조회 메서드 한 개 추가 — `backend/src/main/java/com/livestream/donation/PointMapper.java`
- ✅ 결제 대조 통합 테스트 신설 — `backend/src/test/java/com/livestream/donation/PointLedgerReconcilerPaymentIntegrationTest.java`
- ✅ 기존 테스트 기대값 변경 없음 — `backend/src/test/`, `frontend/src/`
- ✅ 기존 Redis 키·TTL·스케줄 유지 — `backend/src/main/java/com/livestream/donation/PointLedgerReconciler.java`, `backend/src/main/java/com/livestream/donation/PointLedgerReconcileScheduler.java`

### 동작과 정합성

- `PointMapper.xml:225`의 결제별 원장 집계는 전체 원장 줄 수, 종류별 줄 수, 금액 합으로 D8의 상태별 조건을 확인한다. 결제 외래 키가 없는 무료 충전은 결제 조인에 들어오지 않는다. `PointMapper.xml:219`의 시간별 필터는 다섯 시각의 하한을 모두 포함한다.
- `PointMapper.xml:244`의 `held` 비교는 최근 결제가 있는 회원을 고르고 해당 회원의 모든 `CANCELLING`을 합산한다. 두 비교 결과를 한 SQL의 `UNION ALL`로 읽어 취소 트랜잭션이 커밋되기 전 변경을 일부만 보는 경로를 막는다.
- `PointLedgerReconciler.java:44`의 기존 잠금을 잡은 회차에서 새 조회를 실행한다. 같은 결제의 집계는 한 행이고 회원별 보유 계정의 유일성이 스키마에 있으므로 각 불일치에 ERROR 한 건을 남긴다. 처리 중 예외는 스케줄러의 기존 실패 로그로 이어진다.

### ⚪ 1 — 시간별 원장 조인의 읽기량은 실행 계획 확인 필요

- **위치** `backend/src/main/resources/mapper/donation/PointMapper.xml:219`, `backend/src/main/resources/mapper/donation/PointMapper.xml:233`, `backend/src/main/resources/db/migration/V27__hold_points_for_charge_cancellation.sql:7`
- **상황과 영향** 과거 결제·원장이 많이 쌓이고 최근 결제가 적은 시간별 회차에서는 최근 행만 집계하더라도 Oracle이 오래된 원장 블록까지 읽는 실행 계획을 택할 수 있다. 회차 조회 시간과 DB 읽기량이 누적 데이터에 따라 늘 수 있다.
- **근거** 결제 후보는 시간 열 다섯 개의 OR로 좁히고 원장은 일반 열 `l.charge_payment_id`로 조인한다. 원장에 있는 결제 유일 색인은 `CASE WHEN charge_payment_id IS NOT NULL THEN charge_payment_id END` 표현식으로 시작한다. SQL과 색인 정의는 확인했고 실제 계획과 지연은 확인하지 못했다.
- **필요한 검증** 현재 Oracle Free 이미지에서 누적 원장은 크고 최근 70분 결제 후보가 적은 대표 데이터로 시간별 SQL의 실제 실행 계획을 확인한다. 원장 접근 경로, 읽은 블록 수, 회차 시간을 본다.

### 요약

**🔴 0 / 🟡 0 / ⚪ 1 · 범위 ❌ 0**

### 판단하지 않은 것

- AC 충족 및 신설 테스트의 단언은 AC 검증 범위다. 코드 리뷰에서는 테스트를 다시 실행하지 않았다.
- 비밀값·의존성 취약점·로그 개인정보는 보안 점검 범위다.
- Oracle 실제 실행 계획과 누적 데이터에서의 시간별 대조 성능은 실행으로 확인하지 않았다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 대상, 등급, 기록 형식을 확인했다.
2. `git status --short --branch`, `git diff 436ef31...475c0da0683ca59c65844f033ad5d177597114f1 --stat` — 대상 브랜치와 기존 AC 기록 수정 상태를 확인했고, Green diff를 운영 파일 4개, 신설 테스트 1개, 시나리오 1개로 좁혔다.
3. `rg -n`의 제목 검색을 `docs/result/prd/donation.md`, `docs/result/scenarios/issue-135.md`, `docs/conventions.md`에 실행하고 `Get-Content -Encoding UTF8 .claude/harness.json`으로 운영·생성 파일 경로 설정을 확인했다.
4. `Get-Content -Encoding UTF8 ... | Select-Object -Skip ... -First ...` — 시나리오의 시그니처·승인 범위·위험, PRD D8, 컨벤션의 트래픽 경로와 백엔드 계층 규칙을 확인했다.
5. `git diff --name-status 436ef31...475c0da0683ca59c65844f033ad5d177597114f1`, `git rev-parse HEAD`, `git diff --diff-filter=M 436ef31...475c0da0683ca59c65844f033ad5d177597114f1 -- backend/src/test frontend/src` — 변경 목록과 Green HEAD를 재확인했고 기존 테스트 수정은 없었다.
6. `rg -n '^'`로 `PointLedgerReconciler.java`, `LedgerReconcileResult.java`, `PointMapper.java`를 확인하고 `git diff -U20 436ef31...475c0da0683ca59c65844f033ad5d177597114f1 -- backend/src/main/resources/mapper/donation/PointMapper.xml`로 신규 SQL을 확인했다. `rg -n`으로 XML 조회 위치 및 마이그레이션의 결제·포인트 색인 후보를 찾았다.
7. `rg -n '^'`로 `V27__hold_points_for_charge_cancellation.sql`, `V22__create_charge_payment.sql`, `V10__create_point_account.sql`을 확인했다. `rg -n`으로 결과 타입의 운영 호출자, PRD D7·D8 관련 문장, `ChargePaymentMapper.xml`의 다섯 시간 열 기록 방식을 확인했다.
8. `Get-Content -Encoding UTF8 docs/result/prd/donation.md | Select-Object -Skip 300 -First 13`, 스케줄러와 두 매퍼의 `rg -n` 검색 — 기존 시간별·새벽 회차, 실패 로그, 보유 계정 UPDATE 조건, Oracle 이미지와 MyBatis 설정을 확인했다. 취소 전용 클래스 이름과 시간대 설정을 대상으로 한 검색에는 일치가 없었다.
9. `rg -n 'startMemberCancellation\(|declineMemberCancellation\(|LocalDateTime.now\(' backend/src/main/java`, `git diff -U6 436ef31...475c0da0683ca59c65844f033ad5d177597114f1 -- backend/src/main/java/com/livestream/donation/PointLedgerReconciler.java`, `Get-Content -Encoding UTF8 docs/result/scenarios/issue-135.md | Select-Object -Skip 54 -First 44` — 시간값의 호출 경로, 회차 잠금 유지, 선언된 경계 시나리오를 확인했다.
10. `rg -n`으로 정산·취소 경로의 시간 타입과 DB 현재 시각 조회를 추적하고, `git log -4 --format='%h %s' 475c0da0683ca59c65844f033ad5d177597114f1`로 단계 커밋을 확인했다. XML에서 줄 번호를 패턴으로 찾으려던 검색에는 일치가 없어 후속 검색을 SQL 본문으로 바꿨다.
11. `rg -n`으로 새 SQL의 조건·조인·집계 위치, `PaymentStatus`, `databaseNow` 사용처를 확인했다. `git diff --check 436ef31...475c0da0683ca59c65844f033ad5d177597114f1`는 통과했다. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-135.md -Tail 5`로 AC 검증 기록의 끝을 확인했다.

## 리팩터

`LedgerReconcileResult`, `PointLedgerReconciler`, `PointMapper.java`, `PointMapper.xml`을 중복, 네이밍, 책임, 복잡도, 프로젝트 컨벤션 기준으로 점검했다. 리팩토링 대상은 없었다. 기준선은 AC 검증에서 운영 파일을 원복한 뒤 통과한 Oracle·Redis 통합 테스트 11개다.

## 보안 점검

- 🔴 즉시 수정 필요 0개. Gradle `compileJava compileTestJava`와 프론트 `npx tsc -b`가 통과했다. `npm audit`과 Trivy 0.70.0의 Gradle 잠금 파일 검사에서 각각 0건이었다. 잠금 파일과 의존성 설정은 이 이슈에서 바뀌지 않았다.
- 🟡 권장 수정 0개. `PointMapper.xml`의 `findChargeMismatches`는 내부 회차 플래그로 조건절을 선택하는 읽기 쿼리다. 외부에서 받은 문자열이나 SQL 문자열 치환을 사용하지 않는다. `PointLedgerReconciler`의 새 ERROR 로그에는 내부 결제 식별자, 결제 상태, 원장 합계 또는 계정 식별자가 들어간다. 인증정보·개인정보 필드·결제사 응답은 기록하지 않는다. API, 인증, 세션, 쿠키와 브라우저 번들 노출 경로 변경은 없었다. 운영 소스의 하드코딩 비밀값 패턴과 이번 브랜치의 `.env` 변경을 검사했다.
- ⚪ 기존 감사 예외 대장에는 6건이 있다. `backend/.trivyignore.yaml`이 정한 재검토일은 2027-03-10이다. Spring MVC XSLT·SSE 뷰, Spring Web HTML 오류 렌더링, Log4j JSON 직렬화 경로는 이번 변경에서 도입되지 않았다. commons-compress 2건은 기존 Testcontainers 테스트 경로 예외다. 감사 예외를 추가하지 않았다.

실제 포트원 호출, 정확히 70분인 데이터의 조회 실행, 스케줄 시각 도달 실행, Oracle 운영 데이터 실행 계획은 미검증이다.

전체 검증은 백엔드 Gradle 테스트 1,135개 중 1개 실패로 중단됐다. `NginxChannelCacheTest.asksSpringAgainAfterOneSecond`가 Spring 호출 2회를 기대했으나 1회였다(`NginxChannelCacheTest.java:209`). 클래스 단독 재실행은 14개 중 1개 실패였다. 처음 실패한 테스트는 통과했지만 같은 2.1초 만료를 검증하는 `returnsFreshAnswerAfterOneSecond`에서 이전 응답과 같은 응답을 받았다(`NginxChannelCacheTest.java:220`). 이번 변경은 채널이나 nginx 코드를 변경하지 않는다. 2.1초 뒤에도 캐시 응답이 나오는 원인은 미확인이다. 전체 검증의 프론트 린트·빌드·테스트와 perf-guard는 미실행이다.

두 번째 전체 검증에서 nginx 캐시 14개는 모두 통과했다. 백엔드 1,135개 중 1개가 실패했다. 기준 `main` 첫 전체 테스트에서도 실패한 `PointPaymentIntegrationTest.settlesRefundWhenReleaseCommitsFirst`가 `recheck.get`에서 15초 `TimeoutException`을 냈다(`PointPaymentIntegrationTest.java:1200`). 이 테스트 단독 재실행은 통과했다. 시간 초과 원인은 미확인이다. 별도로 실행한 프론트 린트·빌드·테스트 422개와 perf-guard도 통과했다.

세 번째 전체 검증에서는 백엔드 빌드와 테스트 1,135개, 프론트 린트·빌드와 테스트 422개, perf-guard가 통과했다. 재실행 사이에 운영 코드와 테스트는 바뀌지 않았다.

전체 검증: {verify} 통과, 코드 지문 8fa503cda77c408edb5477b3f5435e90147f3b20
