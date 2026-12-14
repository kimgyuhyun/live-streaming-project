# 이슈 #134 — 쓰지 않은 충전을 7일 안에 취소한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/134
> PRD: `docs/result/prd/donation.md`
> 상태: Green 완료

## 시그니처

### 관련 ADR

- D1·D3·D5에 따라 결제 행, 보유 계정 행 순서로 조건부 갱신한다. 원장에는 계정의 `balance`를 기록하고, 응답과 사용 가능 여부는 `balance - held`를 쓴다. 충전 상한에는 묶인 포인트도 센다.
- D2·D7에 따라 멱등 키(같은 요청임을 알리는 번호)로 취소 접수 결과를 저장한다. 포트원 호출은 접수와 포인트 묶기를 커밋한 뒤에 한다. 취소 응답에는 그 시점의 결제 상태를 싣는다.
- D6·D7에 따라 웹훅(결제가 바뀌면 포트원에서 보내는 요청)과 재확인은 같은 확정 흐름을 쓴다. 거절이면 포인트를 풀고, 결과를 모르면 묶어 둔다.
- D8에 따라 취소는 `charge_payment_id`와 연결되는 `CHARGE_CANCEL` 원장 행 한 줄을 남긴다. 결제와 원장의 주기 대조는 #135에서 한다.

### 타입

| 진입점 | 입력과 결과 |
| --- | --- |
| `PaymentController.cancelPayment(String key, String paymentId, LoginMember member)` | `ResponseEntity<?>`. `POST /api/me/points/payments/{paymentId}/cancel`. 본문 없이 `Idempotency-Key`를 받는다. 200의 본문은 `PaymentCancellationResponse(String paymentId, PaymentStatus status, long amount, long balance)`다. |
| `PaymentService.acceptCancellation(long memberId, String paymentId)` | `PaymentCancelAcceptance`. `CANCELLING`·`CANCELLED`를 접수 결과로 담는다. 이번에 처음 접수한 건만 첫 호출을 시도할 수 있게 결제 행에 기록한다. 만료 시각과 사용 가능한 포인트는 접수 트랜잭션에서 검증한다. |
| `PaymentService.cancelAfterAcceptance(long memberId, String paymentId)` | `PaymentCancellationResponse`. 호출할 차례를 확보한 요청만 포트원에 전액 취소를 보낸다. 접수 응답을 재생할 때도 현재 결제 상태와 쓸 수 있는 포인트를 읽는다. |
| `PaymentSettlement.finishCancellation(ChargePayment payment, OffsetDateTime gatewayChangedAt)` · `rejectCancellation(ChargePayment payment)` | `void`. 확정은 결제 상태 변경, 보유액과 묶인 금액 조정, 원장 기록을 한 트랜잭션에서 적용한다. 거절은 결제 상태 변경과 묶인 금액 해제를 함께 적용한다. |
| `PointMapper` · `ChargePaymentMapper` | 묶기·해제·상태 변경은 영향 행 수(`int`)를 반환한다. 확정 차감과 기존 `addToHold(HoldChange)`·`subtractFromHold(HoldChange)`는 반환 인수로 계정 ID와 원장용 `balance`를 받는다. `HoldChange`에 응답용 `availableBalance`를 둔다. `findHoldBalance(long memberId)`는 `Optional<Long>`으로 사용 가능 포인트를 읽는다. |
| `ChargeHistoryItem` | 현재 내역 항목에 `boolean cancellable`, `boolean cancelFailed`를 추가한다. TypeScript 쪽도 같은 필드를 받는다. |
| `cancelPayment(paymentId: string, key: string)` | `Promise<PaymentCancellationResponse>`. 기존 멱등 요청 재시도 함수로 본문 없이 보낸다. |

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 다른 회원의 결제, 없는 결제, 잘못된 결제 번호 형식 | `PAYMENT_NOT_FOUND` | 404 |
| 충전 완료 시각부터 168시간 이상 | `CHARGE_CANCEL_EXPIRED` | 409 |
| 쓸 수 있는 포인트가 충전액 미만 | `CHARGE_CANCEL_POINTS_USED` | 409 |
| `REJECTED` 등 취소 가능한 상태가 아님 | `CHARGE_CANCEL_NOT_ALLOWED` | 409 |
| 포트원의 확정 거절 | `CHARGE_CANCEL_REJECTED` | 409 |
| 키 누락 또는 UUID 형식 오류 | `POINT_REQUEST_KEY_REQUIRED` | 400 |
| 같은 키가 접수 처리 중 | `POINT_REQUEST_IN_PROGRESS` | 409, `Retry-After` |
| 같은 키로 다른 결제를 취소 | `POINT_REQUEST_KEY_REUSED` | 422 |

### 컴포넌트 Props

`MyPointsPage()`는 기존 라우트 그대로 사용한다. 기존 `ConfirmModal`에 `title: string`, `children: ReactNode`, `confirmLabel: string`, `onConfirm: () => void`, `onClose: () => void`를 전달한다. 예를 들어 5,000P 충전은 “5,000포인트 충전을 취소할까요?”로 확인한다.

### 이 이슈에서 만들지 않는 것

부분 취소, 무료 충전 취소, 후원 되돌리기와 요청하지 않은 외부 취소의 자동 회수는 사양의 범위 밖이다. 결제·원장의 주기 대조는 #135, 결제수단 추가는 #137에서 다룬다.

## 범위 확인

- 새 마이그레이션에 `point_account.held NUMBER(19) DEFAULT 0 NOT NULL` 및 `CHECK (held >= 0 AND balance >= held)`를 둔다. `point_ledger.kind`는 `VARCHAR2(20)`으로 확장하고 `CHARGE_CANCEL`을 사용한다. 기존 결제·요청 기록 컬럼과 결제별 원장 유니크 색인을 재사용한다.
- 명시된 변경은 보유·충전 내역 SQL, `DonationService`, `PointService`, `PointRequestGuard`, `PointRequestCompleter`, #131 재확인 경로, `ChargeHistoryItem`, `api/points.ts`, `MyPointsPage.tsx`다.
- 취소 API와 트랜잭션 연결에 필요한 `PaymentController`, `PaymentService`, `PaymentSettlement`, `ChargePayment`, `ChargePaymentMapper.java`·`.xml`, `PointMapper.java`, `HoldChange`, `ErrorCode`, `api/pointHistory.ts`도 시그니처 승인 범위에 포함한다. 기존 후원 동시성 테스트는 그대로 실행한다.

## 테스트 시나리오

### 정상

- [x] [정상] `cancelPayment` — should return cancelled with zero available points one cancellation ledger entry and one full refund when cancelling a credited 5000 point charge
- [x] [정상] `cancelPayment` — should replay the current cancelled payment without a second refund when the accepted key is sent again after confirmation
- [x] [정상] `recheck` — should finalize a timed out cancellation without another refund when the gateway later reports cancelled
- [x] [정상] `receive` — should finalize a released cancellation when a signed webhook confirms it within twenty four hours and available points suffice
- [x] [정상] `MyPointsPage` — should ask for confirmation and show cancelled with the reduced balance when refund succeeds
- [x] [정상] `MyPointsPage` — should keep the charge unchanged when the member dismisses the confirmation

### 경계

- [x] [경계] `cancelPayment` — should accept a credited payment one second before the 168 hour deadline
- [x] [경계] `cancelPayment` — should reject a credited payment exactly at the 168 hour deadline
- [x] [경계] `cancelPayment` — should reject a credited payment one second after the 168 hour deadline
- [x] [경계] `cancelPayment` — should let only one request succeed in each of 100 cancellation and donation races and reconcile the ledger and held points
- [x] [경계] `cancelPayment` — should return 200 to all 100 distinct keys with one refund and one cancellation ledger entry for the same charge
- [x] [경계] `cancelPayment` — should restore available points at the account cap and replay the rejection without another gateway request
- [x] [경계] `recheck` — should send the fifth cancellation request and keep the hold when only four requests have been made
- [x] [경계] `recheck` — should release points and mark history as failed after five attempts when the payment stays paid without a pending cancellation
- [x] [경계] `recheck` — should keep points held without another refund while the gateway reports a requested cancellation even beyond five attempts
- [x] [경계] `recheck` — should retain the hold and log an error at one hour when gateway lookups keep failing
- [x] [경계] `recheck` — should reconcile a released cancellation at the hourly check within twenty four hours and skip the expired window
- [x] [경계] `findCharges` — should expose cancellation only for credited paid charges within 168 hours with enough available points
- [x] [경계] `balance` — should return available points for reads charges donations and completion while preserving raw balances in the ledger
- [x] [경계] `MyPointsPage` — should poll charge history every five seconds only while a cancellation is pending and show the released failure

### 예외

- [x] [예외] `cancelPayment` — should reject a 5000 point cancellation after a 1000 point donation without calling the gateway or moving points
- [x] [예외] `cancelPayment` — should reject another member's payment and a rejected payment without side effects
- [x] [예외] `cancelPayment` — should return cancelling on gateway timeout and prevent a donation from spending the held points
- [x] [예외] `receive` — should log an unsolicited cancellation for a credited payment without changing points or status
- [x] [예외] `receive` — should log a late cancellation with insufficient available points without taking points reserved for another cancellation
- [x] [예외] `cancelPayment` — should reject absent malformed and reused keys without reaching the gateway
- [x] [예외] `cancelPayment` — should accept a cancellation even when the ordinary point request limit is exhausted

## 기존 구현으로 이미 동작하는 시나리오

없음

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 카카오페이 5,000P 취소 시 200·`CANCELLED`·보유 0·원장 한 줄·포트원 한 번 | 테스트 | should return cancelled with zero available points one cancellation ledger entry and one full refund when cancelling a credited 5000 point charge. 포트원 요청에 전액과 일치하는 잔여 취소 금액을 전달하는지와 원장 금액 −5,000을 확인한다. |
| 2. 1,000P 후원 뒤 5,000P 취소 거절 | 테스트 | should reject a 5000 point cancellation after a 1000 point donation without calling the gateway or moving points. 1,000P는 예시값이다. 보유 4,900P·5,000P·5,100P에서 취소 API와 내역의 판정이 일치하는지 확인한다. 뺀 경계: 1P 차이는 충전·후원이 모두 100P 단위의 배수라 서비스의 정상 경로에서 만들 수 없다. |
| 3. 168시간 전과 이후 | 테스트 | should accept a credited payment one second before the 168 hour deadline / should reject a credited payment exactly at the 168 hour deadline / should reject a credited payment one second after the 168 hour deadline. 경계 테스트에서는 하나의 기준 시각으로 판정한다. |
| 4. 남의 결제 404, 자동 취소 완료 결제 409, 부작용 없음 | 테스트 | should reject another member's payment and a rejected payment without side effects. 결제 상태, 계정, 원장, 게이트웨이 호출을 확인한다. |
| 5. 포트원 먼저 취소했을 때 후원과 환불이 함께 성공한 회차 수 | PR 본문 | 아래 ‘동시성 재현 기록’의 방어 전 수치를 PR 본문으로 옮긴다. 정상 비즈니스 요청 두 개와 가짜 결제 게이트웨이를 사용하는 Oracle 통합 테스트에서 각각 10,000P로 100회 실행한다. |
| 6. 방어 후 100회 모두 하나만 성공·보유 0·원장 합 일치·`held` 0 | 테스트 | should let only one request succeed in each of 100 cancellation and donation races and reconcile the ledger and held points. 충전액과 후원액 10,000P를 고정하고 각 회차의 성공 수·계정·원장을 검증한다. |
| 7. 같은 결제, 서로 다른 키 100개 모두 200·원장 한 줄·포트원 한 번 | 테스트 | should return 200 to all 100 distinct keys with one refund and one cancellation ledger entry for the same charge. 완료 후 같은 키 재전송의 별도 시나리오로 현재 상태 재생도 확인한다. 100은 반복 건수다. |
| 8. 확정 거절 409 재생, `CREDITED` 복귀, 상한 예외 없음 | 테스트 | should restore available points at the account cap and replay the rejection without another gateway request. 보유 장부 값 999,900P와 1,000,000P에서 복원한다. 뺀 경계: 100P 미만 차이는 정상 경로에서 만들 수 없으며 상한을 넘은 장부는 기존 DB 제약이 막는다. 묶인 상태에서 상한을 넘기는 충전이 거절되는지는 보유 응답 시나리오에서 확인한다. |
| 9. 타임아웃 200 `CANCELLING`, 후원 사용 불가, 조회로 완료 또는 1시간 뒤 ERROR | 테스트 | should return cancelling on gateway timeout and prevent a donation from spending the held points / should finalize a timed out cancellation without another refund when the gateway later reports cancelled / should retain the hold and log an error at one hour when gateway lookups keep failing. 1시간 직전에는 ERROR가 없고, 정각과 이후의 다음 시간대 조회에서 ERROR와 보류를 확인한다. |
| 10. 5번 실패 판단, 포인트 해제 및 문구, 24시간 안 늦은 취소 수렴 | 테스트 | should send the fifth cancellation request and keep the hold when only four requests have been made / should release points and mark history as failed after five attempts when the payment stays paid without a pending cancellation / should keep points held without another refund while the gateway reports a requested cancellation even beyond five attempts / should reconcile a released cancellation at the hourly check within twenty four hours and skip the expired window / should finalize a released cancellation when a signed webhook confirms it within twenty four hours and available points suffice / should poll charge history every five seconds only while a cancellation is pending and show the released failure. 시간당 조회는 1시간 직전·정각·이후, 대상 기간은 24시간 직전·정각·이후를 확인한다. 5회 이후 대기 중 취소와 이미 해제된 상태에 중복 호출이 없는지도 확인한다. |
| 11. 요청한 적 없는 외부 취소는 유지하고 ERROR | 테스트 | should log an unsolicited cancellation for a credited payment without changing points or status. |
| 12. 조건을 모두 충족한 건만 취소 버튼, 무료 제외, 확인·상태 갱신·5초 폴링 | 테스트 | should expose cancellation only for credited paid charges within 168 hours with enough available points / should ask for confirmation and show cancelled with the reduced balance when refund succeeds / should keep the charge unchanged when the member dismisses the confirmation / should poll charge history every five seconds only while a cancellation is pending and show the released failure. 내역은 168시간 직전·정각·이후와 보유 4,900P·5,000P·5,100P를 확인한다. 화면은 5초 직전·정각·다음 주기와 취소 중 항목이 사라진 뒤 다음 주기를 본다. |
| 수동. 카카오페이 테스트 채널에서 콘솔에 실제 취소 확인 | 수동 확인 | 아래 ‘수동 확인 기록’에 절차와 결과를 남긴다. 자동 테스트는 가짜 게이트웨이의 요청 횟수와 결과만 검증한다. |

**커버리지:** AC 12개와 별도 수동 확인 1개 / 시나리오 27개 / 미커버 0개 / 테스트 아닌 확인 2개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 늦게 도착한 취소가 다른 결제에 묶인 포인트를 차감한다 | 시나리오 | [예외] `receive` — should log a late cancellation with insufficient available points without taking points reserved for another cancellation |
| 재전송이 한 번 더 포트원에 가거나 다른 결제의 응답을 재생한다 | 시나리오 | [정상] `cancelPayment` — should replay the current cancelled payment without a second refund when the accepted key is sent again after confirmation / [예외] `cancelPayment` — should reject absent malformed and reused keys without reaching the gateway |
| 한쪽은 묶인 포인트를 써 버리고 다른 쪽은 원장에 응답용 값을 기록한다 | 시나리오 | [경계] `balance` — should return available points for reads charges donations and completion while preserving raw balances in the ledger |
| 원래 충전·후원 횟수 제한이 환불 접수까지 거절한다 | 시나리오 | [예외] `cancelPayment` — should accept a cancellation even when the ordinary point request limit is exhausted |

AC 밖 시나리오는 D2·D7과 이슈의 응답·횟수 제한 요구에서 온다. 확인 창을 닫을 때 요청이 나가지 않는 경우는 사용자 동의가 필요한 취소 화면의 동작이다.

## 동시성 재현 기록

사양 재현 기준 7의 방어 전·후는 독립 트랜잭션과 운영 마이그레이션을 사용하는 Testcontainers Oracle에서 확인한다. 두 Spring 컨텍스트가 DB와 테스트용 게이트웨이를 공유하고 같은 회차의 후원 요청과 취소 요청을 각각 처리한다. 방어 전에는 포트원 성공을 먼저 처리하는 테스트 구성으로 가짜 게이트웨이의 전액 취소 성공과 후원 성공이 함께 발생한 횟수를 센다. 취소 HTTP 상태도 기록해 외부 취소 성공과 구분한다. 방어 뒤에는 같은 금액과 경합을 반복해 100회 모두 한 요청만 성공하고 포인트 계정과 원장이 일치하는지 확인한다.

| 항목 | 방어 전 | 방어 후 |
| --- | --- | --- |
| 반복 회차 | 100 | 100 |
| 포트원 전액 취소와 후원이 둘 다 성공한 회차 | 100 | 0 |
| 하나만 성공한 회차 및 잔액·원장 불일치 | 하나만 성공 0, 잔액·원장 불일치 0 | 하나만 성공 100(취소 27, 후원 73), 잔액·원장 불일치 0 |

방어 전에는 외부 성공 뒤 로컬 차감이 100회 모두 잔액 부족으로 거절됐다. 테스트용 경로를 제거한 다음 운영 경로를 구현했다.

## 수동 확인 기록

로컬 도커 앱과 포트원 카카오페이 테스트 채널에서 5,000P를 충전한다. 내 포인트의 충전 내역에서 취소를 확인한 뒤 포트원 콘솔에서 같은 결제가 취소됐는지 확인한다. 실제 포트원 호출 및 콘솔 결과는 미확인이다.

## Red 기록

- Gradle 종료 1 — 56개 중 새 테스트 23개 실패, 기존 32개와 새 회귀 테스트 1개 통과.
- Vitest 종료 1 — 14개 중 새 테스트 3개 실패, 기존 11개 통과.
- 하네스 대조 — 시나리오 27개, 새 테스트 27개, 불일치 0개.

### 기존 구현으로 통과

- `should log an unsolicited cancellation for a credited payment without changing points or status` — `PaymentSettlement.markFailed`가 이미 요청하지 않은 취소에 ERROR를 남기고 결제 상태와 포인트를 유지한다. 사전 선언 없이 Red에서 기존 동작임을 확인한 뒤, 승인받아 회귀 테스트로 유지했다.

### 선언했지만 실패

없음

### Red에서 고친 테스트

- 취소 웹훅의 SDK 필수 필드 `timestamp`, `transactionId`, `storeId`, `cancellationId`를 준비 데이터에 추가했다. 수정 뒤 서명된 웹훅이 200으로 처리되고 실제 결제 조회와 ERROR 단언까지 도달했다.

## Green 기록

- Oracle 마이그레이션은 원장 종류의 길이를 변경하기 전에 Oracle의 함수 기반 유니크 색인을 제거하고 길이 변경 뒤 같은 식으로 복원한다. 일차 실행에서 Oracle이 이 색인 때문에 길이 변경을 거부했고, 순서 수정 뒤 새 테스트 스키마에서 적용됐다.
- 후원 백엔드 테스트 325개와 화면·API 프런트엔드 테스트 311개, TypeScript 타입 검사 통과. 새 시나리오 27개 및 사양 재현 기준 1~4의 기존 테스트를 포함한다.
- 기존 충전 내역의 엄격한 JSON 계약 테스트 2개에는 승인받아 `cancellable: false`와 `cancelFailed: false`만 추가했다(`35ebb57`). 기존 기대값과 비교 방식은 유지했다.
- 커버리지 명령은 미설정이다. 전체 저장소 검증은 후속 단계에서 실행한다.
