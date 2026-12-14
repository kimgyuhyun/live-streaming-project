# 이슈 #132 — 포인트를 줄 수 없는 결제는 자동으로 전액 취소된다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/132
> PRD: `docs/result/prd/donation.md`
> 상태: Green 완료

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

- [x] [정상] `complete` — should cancel one of two paid charges competing for the last ten thousand points
- [x] [정상] `cancel` — should request a full cancellation and classify the SDK cancellation statuses
- [x] [정상] `cancel` — should recognize an already cancelled payment and classify remote HTTP errors

### 경계

- [x] [경계] `recheck` — should complete a cancelled rejection at one minute without another cancellation
- [x] [경계] `recheck` — should retry a paid rejection once and skip a pending cancellation
- [x] [경계] `recheck` — should log five outstanding attempts and continue only after one hour
- [x] [경계] `receive` — should accept repeat completions and webhooks without crediting or cancelling again

### 예외

- [x] [예외] `complete` — should fully cancel a mismatched payment without a local amount guard
- [x] [예외] `cancel` — should treat a timed out cancellation as unknown and stop waiting
- [x] [예외] `PointChargeModal` — should explain a cancelled charge rejected because of the balance limit
- [x] [예외] `PointChargeModal` — should explain a cancelled charge rejected because the amount differed

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `PointChargeModal` — should show the cancellation-in-progress message without retrying when confirmation returns REJECTING | `frontend/src/pages/confirmPointPayment.ts`, `frontend/src/components/PointChargeModal.test.tsx` | #131 |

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

## Red 기록

- 대상 파일에서 백엔드 58개 중 새 테스트 9개, 프런트엔드 21개 중 새 테스트 2개가 실패했다. 기존 테스트는 모두 통과했다.
- 990,000포인트에서 두 요청이 경합했을 때 지급 1건과 REJECTING 1건이 반환됐다. 기대한 REJECTED는 0건이었다. 불일치 결제도 REJECTING에 머물렀다. 취소 횟수는 첫 시도에서 기대 1 대비 0, 다섯 번째 시도에서 기대 5 대비 4였다.
- 완료 응답에 rejectReason이 없고 팝업에서 취소 이유 문구 2개를 찾을 수 없었다. 재확인은 REJECTING을 조회하지 않았다. SDK 취소 테스트는 `not implemented`에서 실패했다.
- 시나리오와 새 테스트 11개 일치, 수집 누락 0개.

### 기존 구현으로 통과

- `should show the cancellation-in-progress message without retrying when confirmation returns REJECTING` — `frontend/src/components/PointChargeModal.test.tsx`.

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

- 첫 Green 실행이 도달한 단언과 요청 데이터 세 곳을 Red에서 정정했다. 10,000 결제의 완료 응답이 5,000 전용 테스트 도우미를 쓰던 것을 10,000 직접 단언으로 바꿨다. SDK에 맞게 HTTP 오류 판별 문자열을 `PAYMENT_ALREADY_CANCELLED`·`PG_PROVIDER`로 맞추고, 취소 알림에 필수 `cancellationId`를 넣었다.
- Green 변경을 빼고 세 테스트를 다시 실행했다. 각각 REJECTED 응답 누락, `not implemented`, rejectReason 누락으로 실패했다.

## Green 기록

- 백엔드 대상 세 파일 58/58, 프런트엔드 대상 두 파일 23/23. 시나리오와 새 테스트 11개 일치, Green 테스트 변경 검사 통과.
- 990,000포인트에서 동시 확정한 두 건 중 CREDITED 1건, REJECTED 1건, CHARGE 1줄, 전액 취소 1회가 기록됐다. 가짜 게이트웨이에 들어왔을 때 Oracle의 별도 조회에서 REJECTING과 취소 시각·횟수를 읽었다.
- SDK 0.24.2의 컴파일 시그니처와 로컬 HTTP 요청을 확인했다. SDK가 인식하지 못한 HTTP 오류의 상태는 UnknownException 메시지에만 남아, 그 형식에서 408·429를 제외한 4xx를 요청 오류로 분류한다.
- 다섯 번째 취소 시도가 성공하지 않으면 ERROR를 남기고 다음 재확인부터 1시간 간격을 적용한다. 웹훅이 더 최근의 CANCELLED를 확인한 경우 즉시 REJECTED로 마무리한다.
- 실 포트원 결제·조회·취소, 전체 검증, 커버리지는 미실행이다. 설정의 커버리지 명령이 비어 있다.
