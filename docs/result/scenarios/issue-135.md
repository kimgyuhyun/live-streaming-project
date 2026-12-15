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
