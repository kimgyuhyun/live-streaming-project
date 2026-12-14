# 이슈 #132 — 포인트를 줄 수 없는 결제는 자동으로 전액 취소된다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/132
> PRD: `docs/result/prd/donation.md`
> 상태: 시나리오 확정

## 시그니처

### 관련 ADR

D5의 상태 조건부 갱신과 원장을 유지한다. D6의 완료·웹훅·재확인이 D7의 자동 취소를 공유한다. 확정 트랜잭션이 REJECTING을 커밋하면 그 호출에서 취소를 한 번 시도한다. 취소 시각과 횟수는 별도 커밋을 끝낸 뒤 포트원으로 보낸다.

| 진입점 | 입력과 결과 |
| --- | --- |
| `PaymentGateway.cancelPayment(String paymentId, Long currentCancellableAmount)` | `PaymentCancellationResult`의 `SUCCEEDED`, `DECLINED`, `UNKNOWN`, `REQUEST_ERROR`. 전액 취소이며, LIMIT에는 기록 금액으로 잔여 취소 금액을 검증하고 MISMATCH에는 null을 전달한다. |
| `PortOneCancellation.cancel(PaymentClient, String, Long)` | SDK 0.24.2의 전액 취소 요청을 보내고 결과를 위 네 값으로 분류한다. |
| `GatewayPayment` | 기존 값에 `cancellationPending`을 추가한다. PAID에 포함된 REQUESTED 취소가 있는지 표시한다. |
| `PaymentSettlement.confirmPaid(ChargePayment, GatewayPayment)` | 이 호출이 REJECTING으로 전이했을 때 true를 반환한다. |
| `PaymentService.confirm(ChargePayment)` / `recheck(ChargePayment, LocalDateTime, BooleanSupplier)` | 현재 관측을 적용하고 `Optional<GatewayPayment.Status>`를 반환한다. 재확인만 기존 REJECTING의 취소를 다시 시도한다. |
| `PaymentCompletionResponse` / `api/points.ts` | 기존 응답에 `rejectReason`을 더한다. 값은 LIMIT, MISMATCH, null이다. |
| `paymentResultMessage(result, hadSdkError)` | 기존 팝업 및 리다이렉트 경로가 쓰는 문구 선택에 REJECTED 이유별 문구를 더한다. |

## 범위 확인

- 기존 charge_payment의 취소 시각·횟수·이유 컬럼을 사용한다.
- 재확인에서 REJECTING을 먼저 고른다. 마지막 취소·재확인 중 최근 시각부터 1분, 다섯 번째 시도 뒤에는 1시간이 기준이다. 다섯 번째 시도까지 취소가 확인되지 않으면 ERROR를 남긴다.
- 확정의 기존 상태 순서 판정과 웹훅 서명을 유지한다. 회원이 신청하는 충전 취소와 포인트 보류는 #134에서 다룬다.
- 팝업에 기존 상태 알림 영역을 사용한다.

## 테스트 시나리오

### 정상

- [ ] [정상] `complete` — should cancel one of two paid charges competing for the last ten thousand points
- [ ] [정상] `cancel` — should request a full cancellation and classify the SDK cancellation statuses
- [ ] [정상] `cancel` — should recognize an already cancelled payment and classify remote HTTP errors

### 경계

- [ ] [경계] `recheck` — should complete a cancelled rejection at one minute without another cancellation
- [ ] [경계] `recheck` — should retry a paid rejection once and skip a pending cancellation
- [ ] [경계] `recheck` — should log five outstanding attempts and continue only after one hour
- [ ] [경계] `receive` — should accept repeat completions and webhooks without crediting or cancelling again

### 예외

- [ ] [예외] `complete` — should fully cancel a mismatched payment without a local amount guard
- [ ] [예외] `cancel` — should treat a timed out cancellation as unknown and stop waiting
- [ ] [예외] `PointChargeModal` — should show the cancellation-in-progress message without retrying when confirmation returns REJECTING
- [ ] [예외] `PointChargeModal` — should explain a cancelled charge rejected because of the balance limit
- [ ] [예외] `PointChargeModal` — should explain a cancelled charge rejected because the amount differed

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| should show the cancellation-in-progress message without retrying when confirmation returns REJECTING | `frontend/src/pages/confirmPointPayment.ts`, `frontend/src/components/PointChargeModal.test.tsx` | #131 |

## AC 대조

| AC | 확인 방법 | 시나리오 · 근거 |
| --- | --- | --- |
| 1. 990,000과 10,000 결제 두 건의 경합 | 테스트 | should cancel one of two paid charges competing for the last ten thousand points. Oracle 동시 실행에서 원장 1줄, 취소 1회, 취소 전 커밋을 본다. |
| 2. 5,000과 100의 불일치 | 테스트 | should fully cancel a mismatched payment without a local amount guard. 금액 제한 생략, 잔액 0, 원장 0줄과 MISMATCH ERROR를 본다. |
| 3. 타임아웃·502·REQUESTED 이후 CANCELLED | 테스트 | should request a full cancellation and classify the SDK cancellation statuses / should recognize an already cancelled payment and classify remote HTTP errors / should treat a timed out cancellation as unknown and stop waiting / should complete a cancelled rejection at one minute without another cancellation. |
| 4. 진행 중 취소가 없을 때 재시도 | 테스트 | should retry a paid rejection once and skip a pending cancellation. 시도 횟수와 진행 중 조회의 실제 호출 수를 확인한다. |
| 5. 409 PaymentAlreadyCancelledError | 테스트 | should recognize an already cancelled payment and classify remote HTTP errors / should fully cancel a mismatched payment without a local amount guard. SDK에서 SUCCEEDED로 해석하고 서비스가 REJECTED를 기록한다. |
| 6. 다섯 번 이후 ERROR와 시간당 재시도 | 테스트 | should log five outstanding attempts and continue only after one hour. 1시간 직전과 정각을 확인한다. |
| 7. 중복 완료 및 웹훅 | 테스트 | should accept repeat completions and webhooks without crediting or cancelling again. |
| 8. 취소 중·이유별 문구 | 테스트 | should show the cancellation-in-progress message without retrying when confirmation returns REJECTING / should explain a cancelled charge rejected because of the balance limit / should explain a cancelled charge rejected because the amount differed. |

## 놓치기 쉬운 위험

| 위험 | 처리 |
| --- | --- |
| 외부 요청 전에 REJECTING 또는 취소 시각·횟수가 커밋되지 않음 | 별도 DB 조회와 스프링 트랜잭션 활성 여부로 확인한다. |
| 결제 금액이 다를 때 취소에 내부 금액을 보내 실제 결제가 남음 | SDK 요청에서 amount를 생략하여 전액 취소하고, MISMATCH에서는 currentCancellableAmount도 생략한다. |
| 완료 또는 알림이 재전송되어 또 취소함 | REJECTING과 REJECTED에서 재전송을 받고 원장 및 요청 횟수를 확인한다. |
| SDK의 409 처리와 미확인 응답 분류 | 로컬 HTTP 응답으로 고정 SDK의 오류 매핑 경로를 검증한다. 실결제 및 실취소는 미검증이다. |
