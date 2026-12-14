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
- [x] [경계] `cancelPayment` — should reject at 4900 available points and accept at 5100 for a 5000 point charge and expose the same decision in history
- [x] [경계] `receive` — should reconcile a released cancellation notified by a signed webhook one second before the end of the 24 hour window
- [x] [경계] `findCharges` — should disable cancellation exactly at the 168 hour cutoff using the same fixed timestamp for preparing credit time and requesting history
- [x] [경계] `findCharges` — should hide cancellation on a credited charge when another cancellation holds enough points to make available balance insufficient
- [x] [경계] `MyPointsPage` — should start the next fetch at 5000 milliseconds and keep the prior fetch count at 4999 milliseconds while cancellation is pending

### 예외

- [x] [예외] `cancelPayment` — should reject a 5000 point cancellation after a 1000 point donation without calling the gateway or moving points
- [x] [예외] `cancelPayment` — should reject another member's payment and a rejected payment without side effects
- [x] [예외] `cancelPayment` — should return cancelling on gateway timeout and prevent a donation from spending the held points
- [x] [예외] `receive` — should log an unsolicited cancellation for a credited payment without changing points or status
- [x] [예외] `receive` — should log a late cancellation with insufficient available points without taking points reserved for another cancellation
- [x] [예외] `cancelPayment` — should reject absent malformed and reused keys without reaching the gateway
- [x] [예외] `cancelPayment` — should accept a cancellation even when the ordinary point request limit is exhausted
- [x] [예외] `MyPointsPage` — should hide cancellation for a credited paid charge marked ineligible in history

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

**커버리지:** AC 12개와 별도 수동 확인 1개 / AC 대조까지 시나리오 33개 / 코드 리뷰 회귀 2개 / 미커버 0개 / 테스트 아닌 확인 2개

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

### AC 2·10·12 테스트 보강

- AC 2 — 실제 후원과 무료 충전으로 사용 가능 4,900P와 5,100P를 만든 뒤 충전 내역의 취소 가능 여부와 API의 409·200, 원장 금액과 게이트웨이 호출을 대조했다. 기존 조건부 보류가 충전액과 사용 가능한 포인트를 비교하므로 두 경계 모두 통과했다.
- AC 10 — 해제한 지 23시간 59분 59초 된 결제의 서명된 알림을 검증했다. 기존 알림 경로가 과거 취소 요청을 확인해 원장 한 줄을 쓰고 잔액과 보류를 0으로 확정했다. 24시간 제한은 예약 재확인 후보에 적용된다.
- AC 12 — Oracle에서 운영 내역 쿼리의 기준 시각만 고정해 168시간 직전·정각·이후를 검증했다. 다른 결제의 취소로 포인트를 묶은 뒤에는 장부 잔액이 충분해도 충전 완료 항목의 `cancellable`이 `false`였다. 화면에서 이 항목의 버튼 미노출과 4,999ms의 조회 1회, 5,000ms의 조회 2회를 확인했다.
- 운영 코드 수정 없이 보강한 6개 시나리오가 통과했다. `.env`가 없는 격리본에서 기부 백엔드·SDK 테스트 116개, Vitest 충전 내역 화면 테스트 16개가 통과했다. 방어 후 재실행은 동시 성공 0회, 취소만 15회, 후원만 85회, 잔액·원장·보류 불일치 0회였다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-14). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

`ed4e4b4`를 검증했다. 아래 Java 테스트 파일은 `backend/src/test/java/com/livestream/donation/`, Java 구현은 `backend/src/main/java/com/livestream/donation/`, Mapper XML은 `backend/src/main/resources/mapper/donation/` 기준이다.

### AC 1 — 카카오페이 5,000P 취소 성공과 포인트·원장·전액 환불

✅ 충족

- `PointPaymentIntegrationTest.java:793`에서 카카오페이 충전·완료·취소 API를 거쳐 200 `CANCELLED`, 보유 0, 원장 −5,000 한 줄과 원장 잔액 0, `held` 0, 5,000P 전액 게이트웨이 호출 한 번을 단언한다. 게이트웨이 호출 시점에 접수 커밋과 포인트 보류도 직접 읽는다.
- `PaymentSettlement.java:61`과 `:72`가 보류와 확정을 각각 트랜잭션으로 처리한다. `PortOneCancellationTest.java:67`은 고정 SDK가 로컬 HTTP 대역에 보내는 요청에서 부분 취소 금액을 생략하고 `currentCancellableAmount`에 5,000을 싣는 것을 확인한다.

### AC 2 — 1,000P를 후원한 뒤 5,000P 전액 취소 거절

⚠️ 부분 충족

- `PointPaymentIntegrationTest.java:948`에서 보유 4,000P의 409 `CHARGE_CANCEL_POINTS_USED`, 잔액·결제 상태·원장 유지와 게이트웨이 호출 0건을 확인한다. `PaymentSettlement.java:61`의 롤백과 `PointMapper.xml:109`의 조건부 보류가 이 결과를 만든다.
- `rg -n 'rejectsSpentCharge|4_900L|5_100L'` 결과에서 4,900P와 5,100P는 `PointPaymentIntegrationTest.java:1171`의 내역 테스트에서만 사용한다. 대조표에 명시한 취소 API의 인접 잔액 4,900P·5,100P 동작은 실행한 테스트로 확인되지 않는다. 정확히 5,000P는 AC 1의 API 성공 테스트에 있다.

### AC 3 — 168시간 정확히 만료, 1초 직전 접수

✅ 충족

- `PointPaymentIntegrationTest.java:823`, `:833`, `:839`가 고정 기준 시각으로 1초 직전·정각·1초 이후를 검사한다. `PaymentService.java:83`에서 운영 경로가 같은 시각 인자 경로를 사용하며, `ChargePaymentMapper.xml:139`의 엄격한 초과 비교와 `ErrorCode.java:33`의 409 매핑을 확인했다.

### AC 4 — 다른 회원 결제와 REJECTED 결제에는 부작용 없이 각각 404와 409

✅ 충족

- `PointPaymentIntegrationTest.java:957`과 `:1364`가 두 HTTP 응답 코드와 결제 상태·소유자 잔액·묶인 포인트·취소 원장·게이트웨이 호출을 확인한다. `PaymentService.java:261`에서 소유권을 먼저 확인하며, `:87`의 상태 검사와 `ErrorCode.java:31`·`:34`가 응답을 정한다.

### AC 5 — 방어 전 100회 경합의 동시 성공 횟수 기록

✅ 충족

- 확인 방법은 PR 본문이다. `issue-134.md:128`의 재현 기록에 100회 중 포트원 전액 취소와 후원이 함께 성공한 100회가 있다. 외부 취소 성공 뒤 로컬 취소 API는 100회 모두 잔액 부족이었다는 구분도 남아 있다. 이 수치는 기존 기록에서 확인했으며 방어 전 코드를 다시 실행하지 않았다.

### AC 6 — 방어 후 100회 경합에서 하나만 성공하고 잔액·원장·보류 일치

✅ 충족

- `PointPaymentIntegrationTest.java:857`에서 두 Spring 컨텍스트가 10,000P 취소와 10,000P 후원 HTTP 요청을 경합시킨다. 각 회차 상태와 취소 원장, 반환 잔액 0, `held` 0 및 원장 합과 장부 잔액 일치를 확인한다. `PointMapper.xml:97`·`:109`가 같은 계정 행의 사용 가능 잔액 조건을 사용하고 `PaymentSettlement.java:61`이 외부 호출 전에 묶는다.
- 기존 `issue-134.md:136` 기록은 동시 성공 0/100, 취소 단독 27회, 후원 단독 73회, 정합성 불일치 0회다. 독립 실행에서도 동시 성공과 불일치가 각각 0회였다. 성공 분포는 하단의 실행 기록에 남겼다.

### AC 7 — 서로 다른 키로 같은 결제 취소 100건이 모두 200, 환불과 원장 한 번

✅ 충족

- `PointPaymentIntegrationTest.java:899`는 각 호출에 새 키를 만들고 두 인스턴스의 100건 모두 200과 `CANCELLING` 또는 `CANCELLED`인지 확인한다. 최종 결제·원장·보류를 DB에서 확인하고 두 게이트웨이 호출을 합쳐 정확히 한 번으로 단언한다.
- `PaymentService.java:87`에서 기존 취소 상태를 반환하고 `:201`과 `ChargePaymentMapper.xml:147`에서 시도 횟수와 접수 시각으로 호출 차례를 고른다. 같은 키를 확정 뒤 재전송하는 별도 테스트(`PointPaymentIntegrationTest.java:810`)와 함께 확정 전후를 확인했다.

### AC 8 — 게이트웨이 거절과 같은 키 재전송은 409, 상한에서도 포인트 반환

✅ 충족

- `PointPaymentIntegrationTest.java:920`에서 게이트웨이 요청 진행 중 무료 충전 API로 장부 999,900P와 1,000,000P에 도달한다. 두 요청의 409 `CHARGE_CANCEL_REJECTED`, `CREDITED`, 원래 장부 금액만큼 사용 가능, `held` 0, 원장 변화 없음, 게이트웨이 한 번을 확인한다. 초과 충전 제한은 `:1196`으로 확인한다.
- `PaymentSettlement.java:99`와 `PointMapper.xml:114`는 묶인 금액만 풀고 `PaymentService.java:109`에서 같은 접수의 현재 거절을 반환한다. 확정 거절 SDK 매핑은 `PortOneCancellation.java:31` 및 `PortOneCancellationTest.java:67`에서 확인했다.

### AC 9 — 시간 초과 뒤 사용 불가와 취소 확정 또는 한 시간 뒤 ERROR

✅ 충족

- `PointPaymentIntegrationTest.java:974`가 200 `CANCELLING`, 보유 사용 불가, 보류 지속을 확인한다. `:1017`에서 재조회 후 한 건의 취소 원장과 해제를, `:1072`에서 한 시간 직전·정각 및 다음 한 시간 경계의 조회·ERROR·보류를 단언한다.
- `PortOneCancellation.java:38`의 시간 초과 분류는 `PortOneCancellationTest.java:119`로 확인했다. `PaymentService.java:124`·`:181`·`:218`과 `ChargePaymentMapper.xml:88`은 조회 결과에 따라 확정하거나 보류와 시간별 경고를 유지한다.

### AC 10 — 다섯 번 뒤 해제와 문구, 24시간 안에 늦은 취소 반영

⚠️ 부분 충족

- `PointPaymentIntegrationTest.java:1029`·`:1044`·`:1056`이 다섯 번째 시도, 진행 중 취소의 보류 유지, 요청 없음일 때 해제와 `cancelFailed`를 확인한다. `frontend/src/pages/MyPointsHistory.test.tsx:122`가 “취소하지 못했습니다”를 확인한다. `PointPaymentIntegrationTest.java:1094`는 시간별 재확인과 24시간 직전·정각·이후를, `:1120`·`:1143`은 서명된 알림과 사용 가능한 포인트 충분·부족을 다룬다.
- `rg -n 'cancel_failed_at|cancel_requested_at' ChargePaymentMapper.xml`에서 24시간 상한은 재확인 후보에만 보인다(`:95`). `PaymentService.java:181`의 서명된 결제 알림 경로는 `CREDITED`와 과거 요청 시각 존재만으로 늦은 취소를 확정한다. PRD D6(`donation.md:175`·`:190`)에 따라 24시간 후보 제한은 예약 재확인에 적용했다. `:1120`의 결제 알림 테스트는 해제 직후에만 실행되어, AC가 보장하는 기간 끝에 가까운 결제 알림도 처리하는지 직접 검증하지 않는다.

### AC 11 — 요청하지 않은 외부 취소는 포인트와 상태 유지, ERROR

✅ 충족

- `PointPaymentIntegrationTest.java:1132`가 서명된 웹훅, 추가 게이트웨이 조회, `CREDITED`와 보유 5,000P, 빈 취소 원장, 해당 결제 ERROR 1건을 확인한다. `PaymentSettlement.java:108`에서 요청 기록이 없는 외부 취소를 기록하고 결제와 계정을 유지한다.

### AC 12 — 취소 버튼 조건과 확인 창, 상태·포인트 갱신, 5초 주기

⚠️ 부분 충족

- `PointPaymentIntegrationTest.java:1164`에서 API의 잔액·만료·무료·상태 조건을 확인한다. `PointMapper.xml:35`가 세 조건의 교집합을 계산한다. `frontend/src/pages/MyPointsHistory.test.tsx:87`·`:111`·`:122`에서 버튼·확인 문구·확인 전 API 호출 없음·닫기·취소 상태·보유 포인트와 폴링 중단을 단언한다. `frontend/src/pages/MyPointsPage.tsx:77`·`:115`·`:269`·`:361`이 화면 경로다.
- `Get-Content -Encoding UTF8`으로 경계를 비교했을 때 프런트 테스트는 4,800ms에 호출 없음, 5,100ms 무렵에 호출 있음만 단언한다. 5,000ms 정각의 호출은 직접 확인하지 않는다. 백엔드 내역 테스트도 `PointPaymentIntegrationTest.java:1175`에서 준비 시각을 잡고 실제 내역 조회의 다른 SQL 시각과 비교하므로 만료 정각을 고정하지 않는다. 두 구현의 상수와 조건은 사양과 일치한다. 잔액 경계 준비의 `held`는 0이므로 장부상 충분하지만 다른 결제에 묶여 사용 가능 포인트가 부족한 충전 완료 항목은 이 테스트로 구분되지 않는다.

### 별도 수동 확인 — 포트원 카카오페이 테스트 채널 콘솔 상태

미검증. 사용자 지시에 따라 실제 채널 호출과 콘솔 확인을 생략했다. `issue-134.md:140`에 절차와 미확인 상태가 기재되어 있다. 자동 AC 12개 집계에는 포함하지 않았다.

### 요약

자동 AC 12개 중 — ✅ 9 / ⚠️ 3 / ❌ 0. 별도 수동 확인 1개 미검증.

### 추가 시나리오 제안

- [ ] [경계] `cancelPayment` — should reject at 4900 available points and accept at 5100 for a 5000 point charge and expose the same decision in history
- [ ] [경계] `receive` — should reconcile a released cancellation notified by a signed webhook one second before the end of the 24 hour window
- [ ] [경계] `findCharges` — should disable cancellation exactly at the 168 hour cutoff using the same fixed timestamp for preparing credit time and requesting history
- [ ] [경계] `findCharges` — should hide cancellation on a credited charge when another cancellation holds enough points to make available balance insufficient
- [ ] [경계] `MyPointsPage` — should start the next fetch at 5000 milliseconds and keep the prior fetch count at 4999 milliseconds while cancellation is pending

### 가짜 테스트

발견한 항목 없음. SDK 및 UI 외부 경계에 대역을 사용하면서 실제 서비스와 화면의 결과를 별도 단언한다. AC 2·10·12의 판정에 영향을 준 테스트 경계는 각 항목에 기록했다.

### 변이 검사

추적 파일을 임시 복제본에 풀고 원래 테스트는 그대로 실행했다. 테스트는 로컬 Oracle·Redis와 가짜 결제 게이트웨이를 사용했다. 변이 적용과 복원은 임시 복제본에서만 했다.

| AC | 변이 | 결과 |
| --- | --- | --- |
| 1 | 취소 원장의 `balance_after`를 100P 높임 | `refundsFullCharge` 실패. 기대 0, 실제 100 |
| 6·9 | 후원 조건에서 `held`를 제외하지 않음 | `refundRacesWithDonation`과 `timeoutProtectsHold` 실패. Oracle 보류 제약 위반으로 요구한 정상 409 경로를 벗어남 |
| 7 | 호출 차례를 확보한 요청이 게이트웨이에 두 번 전송 | `duplicateKeysAcrossInstances` 실패. 게이트웨이 실제 호출 2회 |
| 7 | 이미 확정된 결제를 재전송하면 게이트웨이 추가 호출 | `duplicateKeysAcrossInstances` 통과. `replayReadsCurrentStatus`는 실제 호출 2회로 실패. 동시 시작 시나리오 하나로는 확정 뒤 경로의 도달이 보장되지 않음 |
| 8 | 확정 거절 때 묶인 포인트 100P를 남김 | `restoresAtCap` 실패. 기대 999,900P, 실제 999,800P |
| 10 | 네 번째 시도 이후 조기 해제 | `makesFifthAttempt` 실패. 기대 시도 5회, 실제 4회 |
| 10 | 이미 해제된 결제의 늦은 취소 확정을 생략 | `settlesReleasedPayment`와 `checksReleasedPaymentHourly` 실패. 결제가 `CREDITED`로 남음 |

### 실행한 명령

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` 및 `.claude/harness.json` 읽기 — 검증 절차와 시나리오 경로 확인.
2. `Get-Content -Encoding UTF8` 및 `Select-String -Encoding UTF8` — 시나리오의 AC 대조와 방어 기록, 하네스의 세 경계 기준, 후원 PRD D6·D7, 테스트·구현 본문을 대조.
3. `git status --short --branch`, `git log -7 --oneline`, `git diff --name-only 17f2b5f ed4e4b4` — 대상 브랜치·Green·변경 파일 확인.
4. 저장소 백엔드에서 JDK 21 `./gradlew test --tests '*PointPaymentIntegrationTest*' --tests '*PointHistoryIntegrationTest*' --console=plain` — 종료 0, 81개 통과. `rg`로 XML을 확인해 동시 성공 0회, 취소 단독 18회, 후원 단독 82회, 불일치 0회 기록. 첫 실행은 Spring이 루트 `.env`를 자동 로드할 수 있는 위치에서 수행했다. 격리 환경에서도 다시 확인했다.
5. `rg` 및 `Get-Content -Encoding UTF8`로 테스트 이름·단언과 운영 경로 확인 — `rg -n 'rejectsSpentCharge|4_900L|5_100L' .../PointPaymentIntegrationTest.java`는 취소 거절 테스트와 내역의 인접 잔액 테스트를 각각 반환. `cancel_failed_at` 검색은 재확인 SQL의 24시간 상한을 반환. 시간·포인트 화면 경계는 해당 테스트에 기재한 줄에서 확인.
6. `git archive ... ed4e4b4 backend`, `tar -xf`, 격리본 `gradlew.bat test` — 첫 실행 종료 1. 프로젝트의 `Test` 입력 `infra/nginx/nginx.conf`가 누락됐음을 별도 로그 읽기로 확인했다.
7. 프런트엔드에서 `npm.cmd test -- src/pages/MyPointsHistory.test.tsx` — 종료 0, 14개 통과.
8. 격리본에 `git archive ... ed4e4b4 infra`, `tar -xf`, `.env` 파일 부재 확인 뒤 JDK 21 `gradlew.bat test --console=plain --tests '*PointPaymentIntegrationTest*' --tests '*PointHistoryIntegrationTest*' --tests '*DonationIntegrationTest*'` — 종료 0, 108개 통과. 동시 성공 0회, 취소 단독 17회, 후원 단독 83회, 잔액·원장·보류 불일치 0회. 기존 후원 통합 테스트 27개도 포함한다.
9. JDK 21 `./gradlew test --tests '*PortOneCancellationTest*' --console=plain` — 종료 0, 로컬 HTTP 대역과 모의 타임아웃 테스트 4개 통과.
10. `git diff --exit-code 17f2b5f ed4e4b4 -- backend/src/test/java/com/livestream/donation/DonationIntegrationTest.java` 및 `git diff --check 17f2b5f ed4e4b4` — 모두 종료 0, 기존 후원 동시성 테스트 파일 차이와 공백 오류 없음.
11. 격리본의 `gradlew.bat test --console=plain --tests '*CancelPayment.refundsFullCharge' --tests '*CancelPayment.restoresAtCap' --tests '*RecheckCancellation.makesFifthAttempt'` — 원장·해제·시도 횟수 변이에서 3개 실패, 종료 1.
12. 격리본의 `gradlew.bat test --console=plain --tests '*CancelPayment.refundRacesWithDonation' --tests '*CancelPayment.timeoutProtectsHold'` — 후원 차감 변이에서 2개 실패, 종료 1.
13. 격리본의 `gradlew.bat test --console=plain --tests '*CancelPayment.duplicateKeysAcrossInstances' --tests '*ReceiveCancellation.settlesReleasedPayment' --tests '*RecheckCancellation.checksReleasedPaymentHourly'` — 확정 결제 재호출 변이는 통과. 늦은 취소 무시 변이에서 2개 실패, 종료 1.
14. 격리본의 `gradlew.bat test --console=plain --tests '*CancelPayment.duplicateKeysAcrossInstances' --tests '*CancelPayment.replayReadsCurrentStatus'` — 확정 결제 재호출 변이에서 동시 요청 테스트 통과, 확정 후 재전송 테스트 실패, 종료 1.
15. 격리본의 `gradlew.bat test --console=plain --tests '*CancelPayment.duplicateKeysAcrossInstances'` — 게이트웨이 중복 호출 변이에서 1개 실패, 종료 1. 임시 복제본 운영 소스를 원래대로 복원했다.

### 보강 후 재검증

> `harness:ac-verifier` 재검증 원문 (2026-12-14). 테스트 보강 커밋 `76de3ef`에서 AC 2·10·12를 확인했다.

#### AC 2 — 1,000P를 후원한 뒤 5,000P 전액 취소 거절

✅ 충족.

- `backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java:960`은 후원·무료 충전 API로 실제 사용 가능 잔액을 4,900P와 5,100P로 만든다. 4,900P에서는 내역의 취소 불가, 409 `CHARGE_CANCEL_POINTS_USED`, 잔액·원장·게이트웨이 불변을 확인한다. 5,100P에서는 내역의 취소 가능, 200 `CANCELLED`, 보유 100P, 취소 원장 한 줄과 전액 취소 호출 한 번을 확인한다. 정확히 5,000P는 같은 파일 `:796`의 성공 테스트가 확인한다.
- `backend/src/main/resources/mapper/donation/PointMapper.xml:35`·`:109`에서 내역과 API가 사용 가능액과 충전 금액을 비교한다. `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:61`은 보류를 확보할 수 없으면 접수를 롤백한다.

#### AC 10 — 다섯 번 뒤 해제와 문구, 24시간 안에 늦은 취소 반영

✅ 충족.

- `backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java:1153`은 DB 기준으로 제한에 1초 남도록 해제 시각을 준비하고 서명된 HTTP 알림을 보낸다. 응답 200과 `CANCELLED`, 취소 원장 한 줄, 사용 가능액과 `held` 0, 게이트웨이 재취소 없음까지 확인한다. 같은 파일 `:1115`가 예약 재확인의 시간별 조회와 24시간 직전·정각·이후를 각각 검증한다.
- `backend/src/main/java/com/livestream/donation/PortOneWebhookController.java:33`에서 서명 확인 후 `PaymentService.confirm()`을 호출한다. `backend/src/main/java/com/livestream/donation/PaymentService.java:181`은 이미 포인트를 풀어 준 결제도 과거 요청이 있으면 확정 경로로 보낸다. `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:95`의 24시간 조건은 예약 재확인 후보에 적용된다.

#### AC 12 — 취소 버튼 조건과 확인 창, 상태·포인트 갱신, 5초 주기

✅ 충족.

- `backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java:1230`은 MyBatis의 운영 SQL과 인자 바인딩을 사용하고 SQL 시계만 고정한다. Oracle 결과에서 168시간 1초 직전은 `true`, 정각과 1초 이후는 `false`로 확인한다. `:1253`은 실제 취소 접수와 후원 뒤 장부 9,900P 중 5,000P가 묶였을 때 다른 `CREDITED` 건의 취소 가능 여부가 `false`인지 내역 API에서 확인한다.
- `frontend/src/pages/MyPointsHistory.test.tsx:122`는 충전 완료 건에 취소 불가 응답을 주고 버튼 미노출을 확인한다. `:152`는 테스트 시계 4,999ms에서 조회 1회, 5,000ms에서 2회를 단언한다. 기존 `:87`·`:130`은 확인 창과 취소·잔액 변경, 다음 조회 및 폴링 중단을 확인한다. `backend/src/main/resources/mapper/donation/PointMapper.xml:35`의 만료·상태·잔액 조건과 `frontend/src/pages/MyPointsPage.tsx:115`·`:361`의 폴링·버튼 경로를 대조했다.

#### 재검증 요약

대상 AC 3개 중 ✅ 3 / ⚠️ 0 / ❌ 0. 최종 AC 12개 중 ✅ 12 / ⚠️ 0 / ❌ 0. 별도 수동 확인 1개 미검증.

추가 시나리오 제안 및 가짜 테스트 없음. Oracle 테스트는 영속 상태와 원장을 확인하고 화면 테스트는 조회 호출 수와 실제 렌더링 결과를 확인한다.

#### 실행한 명령

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md`, `Get-Content -Encoding UTF8 .claude/harness.json`, `Select-String -Encoding UTF8 C:/tdd-harness/skills/test-scenarios/SKILL.md -Pattern '② 판정'` — 검증 규칙·경로·경계 기준 확인.
2. `git status --short --branch`, `git show --stat --oneline 76de3ef`, `git diff --unified=1 ed4e4b4 76de3ef --`와 테스트 파일 두 개 — 대상 브랜치와 보강 변경 확인. 테스트만 두 파일이 바뀌었다.
3. `git archive -o <격리본>/tracked.tar 76de3ef backend infra`, `tar -xf`, 격리본의 `.env`·`../.env` 부재 검사 뒤 JDK 21 `gradlew.bat test --console=plain --tests '*PointPaymentIntegrationTest*' --tests '*PointHistoryIntegrationTest*' --tests '*DonationIntegrationTest*' --tests '*PortOneCancellationTest*'` — 종료 0, 116개 통과. 새 백엔드 테스트 4개는 XML에서 각각 실패 0건으로 확인했다. 24시간 직전 알림 테스트 전체는 0.307초였다. 방어 후 경합은 동시 성공 0/100, 취소 단독 27/100, 후원 단독 73/100, 잔액·원장·보류 불일치 0건이었다.
4. 프런트엔드에서 모드별 `.env` 파일 부재 검사 뒤 `npm.cmd test -- src/pages/MyPointsHistory.test.tsx` — 종료 0, 새 화면 테스트 2개를 포함해 16개 통과.
5. `rg -n`과 `Get-Content -Encoding UTF8` — 새 테스트 6개를 찾고 단언과 구현을 대조. 첫 웹훅 파일명 검색의 경로 오류는 패키지 검색으로 올바른 `PortOneWebhookController.java`를 찾아 확인했다.
6. `git diff --check` — 재검증 기록 추가 전후 종료 0.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-14). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 보류 금액·CHECK, 원장 종류 폭 확대와 결제별 원장 유니크 색인 재생성 — `backend/src/main/resources/db/migration/V27__hold_points_for_charge_cancellation.sql`
- ✅ 취소 API와 응답·접수 DTO — `backend/src/main/java/com/livestream/donation/PaymentController.java`, `PaymentCancelAcceptance.java`, `PaymentCancellationResponse.java`
- ✅ 취소 접수·확정·재확인과 결제 상태 갱신 — `backend/src/main/java/com/livestream/donation/PaymentService.java`, `PaymentSettlement.java`, `ChargePayment.java`, `ChargePaymentMapper.java`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml`
- ✅ 사용 가능액, 보류·해제·차감, 취소 원장과 내역 필드 — `backend/src/main/java/com/livestream/donation/PointMapper.java`, `HoldChange.java`, `ChargeHistoryItem.java`, `backend/src/main/resources/mapper/donation/PointMapper.xml`
- ✅ 충전·후원 응답의 사용 가능액, 충전 상한의 보류 포함 판정, 취소 오류 — `backend/src/main/java/com/livestream/donation/PointService.java`, `DonationService.java`, `backend/src/main/java/com/livestream/common/error/ErrorCode.java`
- ✅ 취소 멱등 기록의 횟수 제한 제외와 접수 성공 200 — `backend/src/main/java/com/livestream/donation/PointRequestGuard.java`, `PointRequestCompleter.java`
- ✅ 취소 호출·내역 응답 타입·확인 창·화면 상태 갱신 — `frontend/src/api/points.ts`, `frontend/src/api/pointHistory.ts`, `frontend/src/pages/MyPointsPage.tsx`
- ✅ 승인된 기존 엄격 JSON 계약 두 테스트에 새 필드만 추가 — `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java`
- ✅ 기존 결제·화면 테스트에 취소 시나리오와 승인된 AC 2·10·12 경계 추가 — `backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java`, `frontend/src/pages/MyPointsHistory.test.tsx`

### 🔴 1 — 조회에서 이미 확인한 환불을 보류 해제와 경합할 때 버린다

- 위치: `backend/src/main/java/com/livestream/donation/PaymentService.java:163`, `backend/src/main/java/com/livestream/donation/PaymentService.java:181`, `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:73`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:165`
- 상황: 5,000P 충전의 취소 요청이 다섯 번 기록됐다. 예약 재확인이 포트원에서 `PAID`·진행 중인 취소 없음 응답을 받아 해제를 준비하는 사이, 웹훅이 더 최근 `CANCELLED`를 확인하고 DB의 `CANCELLING`을 읽는다. 해제가 먼저 커밋되면 웹훅은 200으로 끝나고 결제는 `CREDITED`, 보유 5,000P, `held` 0, 취소 원장 0줄로 남는다. 추가 확인 전에 5,000P를 후원하면 이후 대조에서도 사용 가능액이 부족해 회수할 수 없다.
- 근거: `finishMemberCancellation`이 웹훅이 읽었던 `payment.status`와 일치하는 행만 갱신한다. 해제로 상태가 바뀌면 `finishCancellation`은 0행에서 반환하고, `confirmCancelled`도 이미 확보한 성공 관측을 현재 `CREDITED`에 적용할 기회를 잃는다. D6의 최신 관측 적용과 D7의 해제 뒤 회수는 같은 취소에서 관측과 저장 순서가 엇갈릴 때도 적용되어야 한다.
- 제안 시나리오: - [ ] [예외] `receive` — should settle a confirmed refund exactly once when a webhook is paused after reading CANCELLING until the fifth-attempt recheck releases the hold

### 🔴 2 — 취소 접수 직후 내역 조회가 한 번 실패하면 화면의 취소 상태 추적이 시작되지 않는다

- 위치: `frontend/src/pages/MyPointsPage.tsx:115`, `frontend/src/pages/MyPointsPage.tsx:211`, `frontend/src/pages/MyPointsPage.tsx:233`
- 상황: 화면에 취소 가능한 `CREDITED` 행만 있는 상태에서 취소 API가 200 `CANCELLING`과 줄어든 보유액을 돌려준다. 직후 내역 조회만 일시적으로 실패하면, 같은 화면에서 보유액은 줄었지만 해당 행은 계속 “충전 완료”와 활성 취소 버튼을 보인다. 서버에서 환불이 끝나도 화면에 머무는 동안 다음 조회가 예약되지 않는다.
- 근거: `handleCancel`이 응답의 보유액만 적용하고 상태는 후속 내역 조회에 맡긴다. 후속 조회는 `retry: false`이며, 조회 주기와 “취소 중” 안내는 캐시된 내역에 `CANCELLING` 행이 있어야 시작한다. 접수 응답까지 받은 상태에서 단일 조회 오류가 D7의 상태 추적을 끊는다.
- 제안 시나리오: - [ ] [예외] `MyPointsPage` — should keep polling charge history when the cancellation endpoint returns CANCELLING and the first history refresh fails

### 🟡 1 — 응답용 잔액 필드의 누락을 원장 잔액으로 처리한다

- 위치 / 근거 / 방향: `backend/src/main/java/com/livestream/donation/HoldChange.java:42`. D7은 원장에 쓰는 총잔액과 응답에 쓰는 사용 가능액을 구분한다. 현재 성공하는 충전·후원 갱신 SQL은 두 출력을 함께 채운다. 응답용 getter가 총잔액으로 돌아가는 분기를 없애면 두 값을 명시적으로 유지할 수 있다.

**요약** — `🔴 2 / 🟡 1 / ⚪ 0 · 범위 ❌ 0`

### 리뷰 회귀 시나리오

- [x] [예외] `receive` — should settle a confirmed refund exactly once when a webhook is paused after reading CANCELLING until the fifth-attempt recheck releases the hold
- [x] [예외] `MyPointsPage` — should keep polling charge history when the cancellation endpoint returns CANCELLING and the first history refresh fails

### 결함 처리 기록

회귀 테스트 `660dcb5`, 운영 수정 `ead3732`. Oracle 테스트는 서로 다른 두 스레드로 재확인의 `PAID` 조회와 서명된 알림의 `CANCELLED` 조회를 겹치게 한다. 알림이 `CANCELLING`을 읽은 뒤 재확인이 `CREDITED`와 `held` 0을 커밋했는지 확인하고 알림의 확정 트랜잭션을 재개한다.

| 측정 항목 | 수정 전 | 수정 후 |
| --- | --- | --- |
| 환불 확인 뒤 결제 상태, 사용 가능 포인트, `held`, 취소 원장 | `CREDITED`, 5,000P, 0P, 0줄 | `CANCELLED`, 0P, 0P, −5,000P 1줄 |
| 취소 접수 후 내역 조회 한 번 실패, 다음 주기까지 내역 호출 | 2회, 재조회 없음 | 3회, 취소 완료 표시 후 재조회 중단 |

- 환불 확정의 조건부 갱신이 0행이면 결제 행을 한 번 잠가 최신 상태로 같은 환불 관측을 적용한다. 확정 전 보류 해제가 선행됐으면 사용 가능한 포인트에서 차감한다. 동일한 알림을 추가로 보내도 취소 원장과 게이트웨이 취소 호출은 각각 한 번이다.
- 화면은 취소 API의 접수 응답을 충전 내역에 반영하고 기존 주기 재조회를 사용한다. 첫 조회가 실패해도 처리 중 상태와 버튼 미노출이 유지된다. 프런트 대역의 잔액 응답을 취소 결과와 맞췄고 조회 완료 뒤 렌더링을 반영하도록 가짜 시계를 1ms 더 진행했다.
- Red에서는 백엔드 1개가 `CREDITED`가 남아 실패했고, 프런트 1개가 재조회 횟수 3 대신 2로 실패했다. 수정 뒤 `.env`가 없는 격리본에서 백엔드 117개, Vitest 화면 17개, TypeScript 검사 통과.

### 판단하지 않은 것

- 기존 AC 충족은 앞선 독립 검증의 판정을 사용했다. 코드 리뷰는 추가 경합과 실패 경로를 정적으로 분석했다.
- 포트원 카카오페이 콘솔 수동 확인은 사용자 요청에 따라 미검증이다.
- 변경 밖인 기존 재확인 스케줄러·웹훅·게이트웨이 구현은 새 코드가 호출되는 경로를 확인하는 데만 사용했다. 비밀값·의존성 취약점은 별도 보안 점검 범위다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:/tdd-harness/agents/code-reviewer.md`, `Get-Content -Raw -Encoding UTF8 .claude/harness.json` — 리뷰 절차, 운영 코드 경로, 제외 경로 확인.
2. `git status --short --branch`, `git log -4 --oneline`, `git rev-parse --short main`, `git rev-parse --short HEAD`, `git diff 17f2b5f...feat/donation/issue-134 --stat`, `git diff --name-status 17f2b5f...HEAD`, `git diff --numstat 17f2b5f...HEAD` — 기준 `17f2b5f`, 대상 `76de3ef`, 변경 파일 25개와 기존 AC 검증 기록의 작업 트리 변경 확인.
3. `rg -n '^#{1,4} '`와 `Get-Content -Encoding UTF8` — PRD D1~D8, 시나리오 시그니처·위험·검증 요약, 컨벤션의 트래픽·계층·마이그레이션, 디자인 공통 부품 및 확정 사양의 취소 절을 확인했다. D2·D5 구간은 출력이 잘려 다시 읽었다.
4. `Get-Content -Encoding UTF8`, 운영 파일별 `git diff --unified=2`·`--unified=3`, `rg -n`, `rg --files` — 승인된 운영 변경 전체와 관련 호출·DDL을 읽어 조건부 갱신, 커밋 경계, 화면의 요청 실패 경로를 대조했다. 재확인 및 프런트 재시도 파일명의 첫 조회 오류는 실제 파일명을 찾아 다시 확인했다.
5. `git diff --diff-filter=M --unified=1 17f2b5f...HEAD` 및 내역 계약 파일의 `git diff --unified=2` — 기존 기대값 변경은 승인된 JSON 필드 추가였고, 다른 기존 테스트 변경은 가져오기·대역 확장과 시나리오 추가였다.
6. `git diff --check 17f2b5f...HEAD` — 종료 0. `rg -n '^## 코드 리뷰' docs/result/scenarios/issue-134.md` — 기존 코드 리뷰 절 없음. 파일 바이트의 줄바꿈 확인 결과 LF.

### 결함 수정 재리뷰

> `harness:code-reviewer` 재리뷰 원문 (2026-12-14). `76de3ef` 이후 회귀 테스트 `660dcb5`와 운영 수정 `ead3732`를 검토했다.

#### 범위 대조

- ✅ 취소 확정의 조건부 갱신 경합 복구 — `backend/src/main/java/com/livestream/donation/PaymentSettlement.java`, `backend/src/main/java/com/livestream/donation/ChargePaymentMapper.java`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml`
- ✅ 취소 API 응답을 내역에 반영하고 기존 5초 재조회 유지 — `frontend/src/pages/MyPointsPage.tsx`
- ✅ 두 리뷰 결함의 테스트 추가, 기존 기대값 유지 — `backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java`, `frontend/src/pages/MyPointsHistory.test.tsx`

#### 기존 🔴 판정

- **🔴 1 해소.** `PaymentSettlement.java:73`의 첫 갱신이 0행이면 결제 행을 `FOR UPDATE WAIT 3`으로 다시 읽고 같은 환불 관측을 적용한다. 포인트 해제가 먼저 커밋된 `CREDITED` 결제는 사용 가능액에서 차감한다. 이미 `CANCELLED`면 결제·포인트·원장을 다시 갱신하지 않는다. 기존 취소 요청과 포트원 시각 조건을 유지하며, 결제 행 다음에 보유 계정을 갱신하고 같은 트랜잭션에 원장을 쓴다. 포인트가 부족하면 확정 갱신도 롤백된다. `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:21`, `:169`, `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:84`
- **🔴 2 해소.** `MyPointsPage.tsx:212`에서 받은 취소 상태를 해당 회원의 충전 내역 캐시에 반영한 뒤 서버 내역을 다시 읽는다. 첫 조회가 실패해도 캐시의 `CANCELLING`이 5초 재조회를 유지한다. 서버 내역에서 진행 중인 건이 사라지면 주기가 끝나고, 이미 `CANCELLED`인 행을 늦은 접수 응답이 되돌리지 않는다. `frontend/src/pages/MyPointsPage.tsx:115`, `:216`

**요약** — 기존 🔴 2건 해소 · 신규 `🔴 0 / 🟡 0 / ⚪ 0 · 범위 ❌ 0`.

#### 판단하지 않은 것

- 기존 🟡 1건의 처리 결정은 작업 agent에게 맡긴다.
- 정적 재리뷰를 수행했다. 테스트 결과는 바로 위 결함 처리 기록을 참고했다. 포트원 콘솔 수동 확인은 미검증이다.

#### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8`로 리뷰 지침과 `.claude/harness.json`을 읽었다.
2. `git status --short --branch`, `git log -4 --oneline`, `git diff 17f2b5f...HEAD --stat`, `git diff 76de3ef..ead3732 --name-status`, `git diff --check 76de3ef..ead3732` — 대상 `ead3732`, 수정 파일 6개, 공백 검사 종료 0.
3. `rg -n '^#{1,4} ' docs/result/scenarios/issue-134.md` 및 `Get-Content -Encoding UTF8` — 기존 리뷰와 결함 처리 기록, PRD D6·D7, 컨벤션을 확인했다.
4. `git diff 76de3ef..ead3732 -- <운영 파일>`을 파일별로 실행하고 `Get-Content -Encoding UTF8`로 갱신·잠금·차감·캐시 반영의 호출 순서를 대조했다. `git diff --numstat --diff-filter=M 76de3ef..ead3732 -- backend/src/test frontend/src/pages/MyPointsHistory.test.tsx` — 두 테스트 파일 모두 추가만 있고 삭제는 0줄이다.

## 리팩터

- 변경한 운영 파일에서 중복, 이름과 책임, 복잡도, 컨벤션을 확인했다. 동작을 유지하면서 이번 단계에 고칠 항목은 0개다.
- 코드 리뷰 🟡 1의 대체 분기는 `PointServiceTest`와 `DonationServiceTest`가 `setBalance`만 설정하는 기존 매퍼 대역에서 사용한다. 운영의 성공 경로에서는 `PointMapper.xml`이 두 잔액을 따로 채운다. 분기를 없애려면 대역을 실제 반환 계약에 맞추는 테스트 변경도 필요하므로 후속 장부에 등록했다.
- 기준선은 결함 수정 뒤 백엔드 117개, 화면 17개 및 TypeScript 통과 결과다.

## 보안 점검

- 🔴 즉시 수정 0건. `.env`가 없는 격리본의 `gradlew compileJava compileTestJava` 및 `npx tsc -b` 통과. 취소 경로의 회원 인증, `Origin`·`Referer` 검증, 세션 쿠키의 `HttpOnly`·`SameSite=Lax`, 소유권과 결제 ID·멱등 키 형식, 웹훅 서명 검증을 방어적으로 확인했다. 결제 오류는 표준 JSON 처리로 전달되고 추가 오류 로그는 결제 ID와 사유만 남긴다.
- 🟡 권장 수정 0건. 운영 코드의 비밀값 패턴과 클라이언트 노출 접두사, 변경 파일 목록의 환경 파일 이름을 점검했다. 실제 로컬 `.env` 파일에는 접근하지 않았다.
- ⚪ 기존 Trivy 예외 6건. `backend/.trivyignore.yaml`의 만료일은 모두 2027-03-10이다. 예외는 운영에서 사용하지 않는 렌더링·직렬화 경로와 테스트 전용 Commons Compress에 근거한다. 새 예외는 추가하지 않았다.
- 의존성 감사. Trivy 0.70.0의 `gradle.lockfile`과 네트워크를 끈 `package-lock.json` 스캔은 모두 종료 0, 보고된 취약점 0건이다. 샌드박스의 첫 npm 레지스트리 요청은 DNS 오류로 끝났고, 외부 전송 승인 전 Docker 재시도는 자동 검토에서 거부됐다. 승인 후 격리본의 `package.json`과 `package-lock.json`만 읽기 전용으로 마운트한 Docker에서 `npm audit --registry=https://registry.npmjs.org/`를 실행해 종료 0, 취약점 0건을 확인했다.
- 포트원 카카오페이 테스트 채널 콘솔은 사용자 요청에 따라 미검증이다.
- `.env`가 없는 격리본의 전체 Gradle 빌드에서 테스트 1,123개가 통과했다. 프런트엔드 lint 초기 실행은 Git 무시 경로에서 대상 파일을 찾지 못했다. Git 작업 트리 밖에 같은 검증본을 복사한 뒤 `npm run lint`, `npm run build`, `npm test` 및 `perf-guard.mjs lint`가 통과했다. Vitest 44개 파일에서 422개 테스트가 통과했고 perf lint 위반은 0건이다. 기존 React effect 경고 3건과 Vite 청크 크기 경고가 남았다.
- 전체 실행의 취소·후원 경합 100회에서 동시 성공 0회, 취소만 12회, 후원만 88회, 잔액·원장·보류 문제 0회였다. 확정 알림·보류 해제 경합의 최종 결제는 `CANCELLED`, 사용 가능·보류 포인트는 각각 0P, 취소 원장은 1줄이다.

전체 검증: `Gradle build` / `npm run lint` / `npm run build` / `npm test` / `perf-guard.mjs lint` 통과, 코드 지문 `05770ed136df820a770a11d8656af697217640fe`

## 🟡 처리

- 코드 리뷰 🟡 1: 장부
