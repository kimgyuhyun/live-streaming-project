# 이슈 #130 — 카카오페이로 결제하면 포인트가 들어온다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/130
> PRD: `docs/result/prd/donation.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

- PRD D1(보유 상한을 조건부 갱신으로 지킴)과 D3(계정과 포인트 증감 원장)은 보유 포인트와 `CHARGE` 기록을 같이 갱신한다.
- PRD D2(같은 요청을 요청 기록으로 판별)는 결제 시작의 `Idempotency-Key`(같은 요청임을 알리는 번호)에 적용한다. 결제 행과 201 응답을 같은 트랜잭션에서 저장한 뒤 사전 등록한다. 사전 등록에 실패하면 같은 키로 저장된 시작 응답을 재생하고 같은 결제 번호로 이어서 등록한다.
- PRD D5(결제 행 상태로 한 번만 충전)와 D6(공통 확정 함수)는 완료 요청을 `confirm(paymentId)`에 모은다. 서버는 트랜잭션 밖에서 포트원에 조회한다. 결제 상태, 포인트, 원장은 같은 짧은 트랜잭션에서 갱신한다.

### 백엔드

```java
enum PaymentMethod { KAKAOPAY, TOSSPAYMENTS, NICEPAYMENTS }
enum PaymentStatus { READY, FAILED, EXPIRED, CREDITED, CANCELLING, CANCELLED, REJECTING, REJECTED }
record ChargeOptionsResponse(List<PaymentMethod> methods, boolean freeCharge) {}
record StartPaymentRequest(long amount, PaymentMethod method) {}
record StartPaymentResponse(String paymentId, long amount, String orderName, String storeId, String channelKey) {}
record PaymentCompletionResponse(String paymentId, PaymentStatus status, long amount, long balance) {}

// PointController
ChargeOptionsResponse chargeOptions();
ResponseEntity<String> startPayment(String key, StartPaymentRequest request, LoginMember loginMember);
PaymentCompletionResponse completePayment(String paymentId, LoginMember loginMember);

// PaymentService
StartPaymentResponse start(long memberId, StartPaymentRequest request);
void ensureRegistered(String paymentId);
PaymentCompletionResponse complete(long memberId, String paymentId);
PaymentCompletionResponse confirm(String paymentId);

// PaymentGateway
void preRegister(String paymentId, long amount);
Optional<GatewayPayment> findPayment(String paymentId);
```

| 경로 | 요청 검증 | 응답 |
| --- | --- | --- |
| `GET /api/me/points/charge-options` | 로그인 | 200 `ChargeOptionsResponse`. API 비밀 값과 카카오페이 채널 키를 모두 설정하면 `methods`에 `KAKAOPAY`를 싣는다. `storeId`는 시작에서 검사한다. |
| `POST /api/me/points/payments` | 로그인, UUID `Idempotency-Key` 필수, 본문 `{amount, method}`. 금액은 1,000~100,000 사이 정수이며 1,000 단위다. | 201 `StartPaymentResponse`. 서버가 하이픈을 뺀 32자 UUID를 생성한다. READY이고 아직 사전 등록되지 않은 결제는 첫 요청과 응답 재생에서 모두 등록한다. |
| `POST /api/me/points/payments/{paymentId}/complete` | 로그인, 결제 번호와 회원의 소유권 확인. 본문과 멱등 키는 없다. | 200 `PaymentCompletionResponse`. 소유권 확인 뒤 포트원을 조회한다. 조회 결과가 없거나 실패하면 기존 상태를 반환한다. |

`GatewayPayment`(포트원 조회에서 확정에 쓰는 값)은 게이트웨이 결제 상태, 총액, 통화, 채널 종류, 상태 변경 시각(`Instant`)을 담는다. 404는 `Optional.empty()`로, 네트워크 오류와 시간 초과는 게이트웨이 실패로 반환한다. PAID만 지급 대상으로 보고 총액·KRW·TEST가 모두 일치해야 한다. 불일치는 `REJECTING/MISMATCH`, 확정 시 상한 초과는 `REJECTING/LIMIT`로 기록하고 ERROR 로그를 남긴다. 실패·취소된 외부 결제의 화면 완료는 D6의 상태 분류를 따른다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 시작 요청의 금액 또는 본문이 잘못됨 | `INVALID_INPUT` | 400 |
| 선택한 수단의 설정이나 결제창에 필요한 상점 ID가 없음 | `PAYMENT_METHOD_UNAVAILABLE` | 400 |
| 시작에 멱등 키가 없거나 UUID 형식이 아님 | `POINT_REQUEST_KEY_REQUIRED` | 400 |
| 시작 시 보유 포인트에 금액을 더하면 1,000,000을 넘음 | `POINT_BALANCE_LIMIT` | 409 |
| 같은 시작 요청을 처리 중 | `POINT_REQUEST_IN_PROGRESS` | 409 |
| 같은 키를 다른 내용으로 사용 | `POINT_REQUEST_KEY_REUSED` | 422 |
| 시작 요청의 횟수 제한을 넘음 | `POINT_RATE_LIMITED` | 429 |
| 외부 사전 등록 실패 또는 시간 초과 | `PAYMENT_GATEWAY_UNAVAILABLE` | 503 |
| 완료 요청의 결제 번호가 없거나 다른 회원 소유 | `PAYMENT_NOT_FOUND` | 404 |

### 프런트와 컴포넌트 Props

```ts
type PaymentMethod = 'KAKAOPAY' | 'TOSSPAYMENTS' | 'NICEPAYMENTS'
type PaymentStatus = 'READY' | 'FAILED' | 'EXPIRED' | 'CREDITED' | 'CANCELLING' | 'CANCELLED' | 'REJECTING' | 'REJECTED'
interface ChargeOptionsResponse { methods: PaymentMethod[]; freeCharge: boolean }
interface StartPaymentResponse {
  paymentId: string
  amount: number
  orderName: string
  storeId: string
  channelKey: string
}
interface PaymentCompletionResponse { paymentId: string; status: PaymentStatus; amount: number; balance: number }
function startPayment(amount: number, method: PaymentMethod, key: string): Promise<StartPaymentResponse>
function completePayment(paymentId: string): Promise<PaymentCompletionResponse>
function confirmPointPayment(
  paymentId: string, hadSdkError: boolean, onPending: () => void, signal?: AbortSignal,
): Promise<PaymentCompletionResponse>

type PointChargeModalProps = { balance: number; onClose: () => void; onCharged: (balance: number) => void }
```

충전 팝업은 활성 결제수단과 무료 충전 항목을 보여 준다. SDK(결제창을 여는 포트원 라이브러리)에 서버에서 받은 시작 응답을 전달한다. 카카오페이의 `payMethod`는 `EASY_PAY`, PC는 `IFRAME`, 모바일은 `REDIRECTION`이다. 팝업과 모바일 복귀의 완료 규칙은 같다. 첫 완료 조회 뒤 SDK 오류 없이 READY면 안내를 띄우고 3초 간격으로 최대 5번 더 조회한다. 모바일 복귀는 주소에서 결제 파라미터를 지우고 결과를 보유 포인트 칸 위에 표시한다.

### 설정 및 사전 확인

- `.env.example`에는 빈 값으로 `PORTONE_API_SECRET=`, `PORTONE_STORE_ID=`, `PORTONE_KAKAOPAY_CHANNEL_KEY=`를 추가한다. 각각 서버 API 인증, 결제창 상점 식별, 카카오페이 채널에 쓰며 `compose.yml`과 `application.yml`에 연결한다. 세 항목이 비어도 앱은 시작한다.
- `EASY_PAY`, PC `IFRAME`, 모바일 `REDIRECTION`은 [포트원 V2 카카오페이 안내](https://developers.portone.io/opi/ko/integration/pg/v2/kakaopay?v=v2)에서 확인했다. [브라우저 SDK 요청 문서](https://developers.portone.io/sdk/ko/v2-sdk/payment-request?v=v2)는 `paymentId`를 가맹점 지정 문자열로 설명한다. 카카오페이 채널의 32자 결제 번호 수용 여부는 확인 안 함이다.
- [서버 SDK 0.24.2 소스](https://repo.maven.apache.org/maven2/io/portone/server-sdk/0.24.2/server-sdk-0.24.2-sources.jar)의 `PortOneClient.kt`, `payment/PaymentClient.kt`에서 Ktor 연결·요청·소켓 제한이 각각 60초임을 확인했다. 앱은 PRD에 따라 SDK Future(외부 호출의 비동기 결과)를 5초까지만 기다린다. 브라우저 SDK는 PRD의 0.2.2를 사용한다.

### 이 이슈에서 만들지 않는 것

웹훅과 재확인 작업 및 웹훅 비밀 값은 #131, 자동 취소 실행은 #132, 토스페이먼츠·나이스페이먼츠 결제창과 채널 키는 #137 범위다. 실제 카카오페이 테스트 채널 생성과 테스트 결제는 보류 상태다.

## 범위 확인

- 저장 구조는 `charge_payment`, `point_ledger.charge_payment_id`, `point_request.kind`의 `PAYMENT`·`CANCEL` 허용이다. 결제 원장 유니크 함수 색인(식의 결과로 결제당 원장 중복을 막는 인덱스)은 동시성 방어 전 재현을 마친 뒤 V23에 추가했다. 사용자 승인에 따라 포트원 상태 변경 시각을 저장하는 V24 마이그레이션을 추가했다.
- API는 결제 시작·완료와 `charge-options`의 `methods`다. 운영 변경은 이슈가 적은 기존 파일, `PointMapper.xml`의 원장 SQL과 의존성의 생성 잠금 파일을 포함한다. 결제에 필요한 새 서비스·타입·매퍼와 테스트는 도메인 패키지에 둔다. 기존 충전 팝업과 화면 스타일을 재사용한다.

## 테스트 시나리오

### 정상

- [x] [정상] `chargeOptions` — should offer only KAKAOPAY and preserve free charge when only the KakaoPay channel is configured
- [x] [정상] `startPayment` — should return a 32-character payment ID after registering 5000 won when a member starts a valid KakaoPay payment
- [x] [정상] `completePayment` — should credit the balance and link exactly one CHARGE entry when the gateway reports a matching paid transaction
- [x] [정상] `PointChargeModal` — should open KakaoPay with the started payment and close with the updated balance when confirmation credits the payment
- [x] [정상] `MyPointsPage` — should close the charge dialog and render the credited balance when KakaoPay completes within the popup
- [x] [정상] `MyPointsPage` — should remove payment query parameters and show the credited result above the balance when returning from mobile payment

### 경계

- [x] [경계] `chargeOptions` — should offer no payment methods when the PortOne API secret is absent despite a configured channel
- [x] [경계] `startPayment` — should start a payment when the charge amount is exactly the minimum or maximum
- [x] [경계] `startPayment` — should reject without creating a payment when the amount is adjacent to a limit but is not a valid charge
- [x] [경계] `startPayment` — should allow checkout when the projected balance is just below or equal to the hold limit
- [x] [경계] `startPayment` — should reject without creating a payment when the projected balance is just above the hold limit or 10000 is added to 995000
- [x] [경계] `startPayment` — should replay the same payment ID and register it after a retry when the first pre-registration fails with 503
- [x] [경계] `startPayment` — should replay the stored 201 without registering again when the payment is already registered
- [x] [경계] `completePayment` — should return CREDITED without a second ledger entry when the same member completes the payment again
- [x] [경계] `completePayment` — should return 200 to all 100 requests and credit 5000 exactly once when completion for one payment races across two app instances
- [x] [경계] `completePayment` — should credit the payment when the resulting balance is just below or equal to the hold limit
- [x] [경계] `completePayment` — should credit exactly one payment when two payments race for the remaining balance allowance
- [x] [경계] `chargePaymentLedger` — should reject a second paid CHARGE for the same payment when it is inserted directly in Oracle
- [x] [경계] `chargePaymentLedger` — should allow multiple free CHARGE entries when the payment reference is null
- [x] [경계] `PointChargeModal` — should offer free charging alongside KakaoPay when both are enabled
- [x] [경계] `PointChargeModal` — should show the pending message and keep the dialog open when the first confirmation is READY
- [x] [경계] `confirmPointPayment` — should show pending and retry at three-second intervals up to five more times when confirmation stays READY
- [x] [경계] `confirmPointPayment` — should finish without further requests when the fifth retry credits the payment
- [x] [경계] `MyPointsPage` — should show pending above the balance and refresh the balance when a mobile return is credited on retry

### 예외

- [x] [예외] `startPayment` — should reject without creating a payment when the amount is not a multiple of 1000
- [x] [예외] `startPayment` — should reject without creating a payment when the requested gateway method or required store configuration is unavailable
- [x] [예외] `startPayment` — should reject without creating a payment when the idempotency key is absent or not a UUID
- [x] [예외] `startPayment` — should reject without creating a second payment when a used key is sent with a different amount or method
- [x] [예외] `completePayment` — should record MISMATCH without crediting when the paid amount differs or the currency or channel mode does not match
- [x] [예외] `completePayment` — should record LIMIT without crediting when the balance rises above the allowance after payment starts
- [x] [예외] `completePayment` — should return READY without changing payment or points when the gateway reports READY or PENDING or returns no payment or fails
- [x] [예외] `completePayment` — should record FAILED without crediting when the gateway reports a failed or externally cancelled uncredited payment
- [x] [예외] `completePayment` — should return 404 without consulting the gateway when the payment belongs to a different member or is unknown
- [x] [예외] `PointChargeModal` — should show the failure message without retrying when the SDK returns an error code and confirmation is READY
- [x] [예외] `PointChargeModal` — should show the cancellation-in-progress message without retrying when confirmation returns REJECTING
- [x] [예외] `MyPointsPage` — should remove payment query parameters and show the failure message without retrying when the mobile return contains an error code

### 코드 리뷰 후 추가

- [x] [예외] `completePayment` — should leave the payment failed without crediting when an older paid lookup returns after a cancellation is confirmed
- [x] [정상] `completePayment` — should credit a failed payment when a new lookup reports a matching paid transaction
- [x] [경계] `PointChargeModal` — should keep checkout disabled when a successful payment is still unconfirmed after all five retries
- [x] [경계] `MyPointsPage` — should preserve the latest balance when an older mobile payment response arrives after another charge completes

### 재리뷰 후 추가

- [x] [예외] `PointChargeModal` — should keep the successful checkout locked when the confirmation HTTP response is lost
- [x] [경계] `MyPointsPage` — should keep the new dialog open and preserve the latest balance when a dismissed dialog completes late
- [x] [예외] `completePayment` — should retain the newer external cancellation when an older paid response reaches an already failed payment late
- [x] [경계] `completePayment` — should credit the newer paid result when the older failed result commits before the paid response resumes
- [x] [경계] `completePayment` — should require a strictly newer gateway timestamp when paid and failed observations have the same timestamp

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `chargeOptions` — should offer no payment methods when the PortOne API secret is absent despite a configured channel | `backend/src/main/java/com/livestream/donation/PointController.java:40`에서 항상 빈 배열을 반환한다. | #129 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 카카오페이 채널만 있음 → `[KAKAOPAY]`. API 비밀 값 없음 → `[]` | 테스트 | `chargeOptions`의 카카오페이 설정, 비밀 값 없음. 기존 `freeCharge` 반환도 확인한다. |
| 2. 5,000 카카오페이 시작 → 201, 32자 ID, 금액 5,000, READY 행, 5,000 사전 등록, 보유 유지 | 테스트 | 정상 `startPayment`에서 응답·저장 행·가짜 게이트웨이 호출·잔액 및 원장 불변을 확인한다. 5,000은 예시값이다. |
| 3. 999·1,500·100,001 → 400, 키 없는 수단 → 400, 995,000 + 10,000 → 409. 결제 행 없음 | 테스트 | `startPayment`의 금액 경계 999/1,000/1,001 및 99,999/100,000/100,001, 1,500 단위 오류, 사용 불가 수단, 시작 잔액 경계. 유효 금액 5,000에 대해 보유 994,900/995,000/995,100을 검사한다. 합계 경계에는 기존 충전·후원으로 도달 가능한 최소 변화 단위 100을 쓴다. |
| 4. 사전 등록 실패 503 → 같은 키 재전송 시 동일 ID로 201, 결제 행 하나 | 테스트 | `startPayment`의 실패 후 재등록 시나리오에서 503 코드와 첫 호출·재호출의 ID·등록 시각·행 수를 확인한다. 등록 성공 이후 재생의 호출 수는 별도 시나리오다. |
| 5. 포트원에서 5,000 PAID → 완료 200 CREDITED, 잔액 +5,000, 연결된 CHARGE 한 줄. 재호출해도 그대로 | 테스트 | `completePayment`의 정상 지급과 동일 결제 재호출. 5,000은 예시값이다. 뒤늦은 이전 조회가 취소를 덮지 않고 새 PAID 조회로 FAILED를 확정할 수 있는지, 포트원 시각이 같거나 1ns 더 최근일 때의 경계를 검사한다. |
| 6. 방어 전 동일 결제 완료 100건 동시 → 원장 줄 수·보유 포인트를 PR 본문에 기록 | PR 본문 | 아래 `## 방어 전후 재현`에 방어 전 코드와 실행 명령, 응답별 수, 원장 수·잔액을 기록한다. PR이 만들어질 때 본문 방어 전 칸으로 옮긴다. |
| 7. 방어 후 동일 결제 완료 100건 → 전부 200, 원장 한 줄, 잔액 +5,000. DB가 지급 중복 거절, 무료 충전 여러 줄 허용 | 테스트 | `completePayment`의 두 앱 100건 시나리오, `chargePaymentLedger`의 중복 INSERT 거절 및 결제 참조가 NULL인 무료 충전 복수 허용 시나리오. |
| 8. 금액 100·LIVE 채널·확정 시 한도 초과 → 지급 없음, REJECTING, MISMATCH/LIMIT, credited_at 없음 | 테스트 | `completePayment`의 불일치와 상한 시나리오에서 응답·DB 사유·시각·원장·잔액·ERROR 로그를 확인한다. 금액 일치의 양쪽 4,999/5,001과 이슈 예시 100을 확인한다. 5,000 일치는 AC5다. 보유 상한은 5,000 확정 전 보유 994,900/995,000/995,100을 검사한다. |
| 9. 게이트웨이 준비 중·404·조회 실패 → 200 READY, 변경 없음 | 테스트 | `completePayment`의 READY/PENDING·404·조회 실패 시나리오에서 결제 행과 원장·잔액이 유지되는지 확인한다. |
| 10. 다른 회원 결제 번호 → 404 PAYMENT_NOT_FOUND, 게이트웨이 호출 없음 | 테스트 | `completePayment`의 다른 회원·모르는 결제 번호 시나리오. |
| 11. 결제 팝업 성공 → 닫힘과 잔액 반영. SDK 오류 → 실패 문구. 늦음 → 확인 안내와 3초 간격 최대 5회 재확인 | 테스트 | `MyPointsPage`의 실제 유료 팝업 닫힘 및 갱신 잔액 렌더링, `PointChargeModal`의 성공·SDK 오류·대기 표시·재확인 소진 후 제출 차단, `confirmPointPayment`의 간격·횟수·마지막 재시도 성공 시나리오. 오류 문구는 “결제가 완료되지 않았습니다. 다시 시도해 주세요”, 확인 중 문구는 “결제를 확인하고 있습니다. 확인되면 포인트가 들어옵니다”다. |
| 12. 모바일 복귀 → 주소 정리, 같은 완료 규칙, 보유 포인트 위 결과. code → 실패 문구 | 테스트 | `MyPointsPage`의 모바일 즉시 성공·대기 후 성공·오류 복귀와 늦은 응답이 최신 잔액을 덮지 않는 시나리오. |
| 수동. 카카오페이 테스트 채널로 1,000 결제 → 잔액 +1,000, 포트원 콘솔의 같은 결제 번호 | 수동 확인 | 아래 `## 실제 카카오페이 테스트 결제`. 화면 자동 테스트는 결제창 SDK 응답을 목(테스트에서 사용하는 가짜 대체물)으로, 서버 자동 테스트는 `PaymentGateway`를 가짜로 바꾼다. |

**커버리지:** AC 12개 + 수동 1개 / 시나리오 45개 / 검증 방법이 없는 AC 0개 / 테스트 아닌 확인 2개

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 같은 회원의 두 결제가 상한 확인을 동시에 지나간다 | 시나리오 | [경계] `completePayment` — should credit exactly one payment when two payments race for the remaining balance allowance |
| 통화가 다른 결제를 금액 숫자만 보고 처리한다 | 시나리오 | [예외] `completePayment` — should record MISMATCH without crediting when the paid amount differs or the currency or channel mode does not match |
| 같은 요청 키를 다른 금액이나 수단에 쓰면 이전 결제가 재생된다 | 시나리오 | [예외] `startPayment` — should reject without creating a second payment when a used key is sent with a different amount or method |
| 포트원에서 외부 취소된 미지급 결제가 대기 상태에 계속 노출된다 | 시나리오 | [예외] `completePayment` — should record FAILED without crediting when the gateway reports a failed or externally cancelled uncredited payment |
| 결제 직후 사용자가 브라우저를 닫거나 모바일 복귀를 잃는다 | 범위 밖 | #131 웹훅과 재확인 작업 |

## 방어 전후 재현

같은 Oracle 테스트 데이터베이스를 쓰는 두 Spring 앱에 동일 결제의 완료 요청을 50건씩 동시에 보낸다. 결제 게이트웨이 가짜는 5,000 KRW TEST PAID를 돌려준다. 같은 자동 테스트를 상태를 읽어 READY면 충전하는 방어 전 코드와 조건부 상태 UPDATE를 적용한 코드에서 각각 돌린다. 방어 전 실행에는 결제 원장 유니크 색인을 적용하지 않는다. 응답 상태별 수, 연결된 CHARGE 줄 수, 최종 잔액·원장 합, 실행 명령을 이 절에 기록하고 PR 작성 단계에서 본문의 방어 전후 표로 옮긴다.

| 항목 | 방어 전 | 방어 후 |
| --- | --- | --- |
| 동시 완료 요청 수 | 100 | 100 |
| HTTP 200 및 CREDITED 응답 | 100 | 100 |
| 같은 결제에 연결된 원장 CHARGE | 61 | 1 |
| 보유 포인트 | 305,000 | 5,000 |
| 결제에 연결된 원장 합 | 305,000 | 5,000 |

실행 명령은 `backend/gradlew.bat test --tests '*PointPaymentIntegrationTest*twoServersCreditOnce'`다. READY를 읽고 지급 가능하면 결제 행을 상태 조건 없이 UPDATE했다. V22까지만 적용하고, 테스트가 보유 포인트 5,000을 기대했으나 305,000으로 실패했음을 확인했다.

## 실제 카카오페이 테스트 결제

확인 절차는 로컬 환경에 포트원 V2 카카오페이 테스트 채널을 설정하고, 회원으로 1,000원을 결제한 뒤 보유 포인트 증가와 포트원 콘솔의 결제 번호를 대조하는 것이다. 채널 설정과 테스트 결제는 보류되어 수동 AC와 32자 결제 번호 수용 여부는 미검증이다.

## Red 기록

- 백엔드 Gradle 종료 1. 25개 중 24개 실패. 시작 경로가 아직 없어 기대 응답 대신 404를 반환했고, 카카오페이 설정을 켜도 기존 충전 방법은 빈 배열이었다.
- 프런트 Vitest 종료 1. 30개 중 추가한 10개 실패, 기존 20개 통과. 결제수단 선택·모바일 주소 정리·결과 표시 동작이 없었고, 완료 재조회 스텁은 `not implemented`를 던졌다.
- `check-scenarios.mjs 130 d003eaf`는 시나리오 35개, 추가 테스트 35개, 불일치 0을 보고했다.

### 기존 구현으로 통과

- `should offer no payment methods when the PortOne API secret is absent despite a configured channel` — `backend/src/main/java/com/livestream/donation/PointController.java:40`

### 선언했지만 실패

없음

### Red에서 고친 테스트

- 두 번째 테스트 앱의 MockMvc에 Redis 세션 필터를 넣어 기존 인증 쿠키를 복원했다. 비밀 값이 비어 있는 경우의 기존 동작이 401 대신 200과 빈 목록을 반환함을 확인했다.
- 재조회 테스트는 스텁이 돌려준 Promise에 테스트 시작 시점부터 거절 처리기를 달고, 타이머를 전진한 뒤 같은 Promise의 결과를 단언했다. 러너가 처리되지 않은 예외 없이 `not implemented`를 보고했다.

## Green 기록

- 백엔드 `gradlew.bat test --tests '*PointPaymentIntegrationTest*'` 25개 통과. 조건부 상태 갱신과 V23 원장 색인을 적용한 재현 수치는 위 표에 기록했다.
- 프런트 `npx vitest run PointChargeModal.test.tsx MyPointsPage.test.tsx confirmPointPayment.test.ts` 30개 통과. 신규 10개와 기존 20개를 실행했다. `npx tsc -b`도 통과했다.
- 서버 SDK 0.24.2의 Future 메서드는 `@JvmName` 설정으로 Java에서 `preRegisterPayment`와 `getPayment`로 호출한다. 첫 Java 컴파일에서 Kotlin 소스 이름을 사용한 오류를 고정 소스로 확인하고 바로잡았다.
- `check-scenarios.mjs 130 --collected 35`와 `check-green-tests.mjs` 통과. 프로젝트의 별도 코드 커버리지 명령은 비어 있다.


---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-13). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.
>
> 대상은 `d918dba`이며, 공식 이슈의 자동·문서 AC 12개와 별도 수동 확인 1개를 검증했다. 테스트명과 줄 번호에 쓰는 `PointPaymentIntegrationTest.java`는 `backend/src/test/java/com/livestream/donation/` 아래에 있다. 백엔드 구현 파일은 `backend/src/main/java/com/livestream/donation/` 또는 명시된 리소스 경로에 있다.

### AC 1 — 카카오페이 채널만 있으면 [KAKAOPAY], API 비밀 값이 비면 []

✅ 충족

- `PointPaymentIntegrationTest.java:145`, `PointPaymentIntegrationTest.java:155`는 같은 채널 설정에서 비밀 값 유무에 따른 배열의 길이와 내용을 실제 충전 방법 응답에서 확인한다.
- `PointController.java:34`, `PointController.java:43`, `PaymentMethod.java:8`에서 설정값을 바탕으로 반환하는 경로를 확인했다.

### AC 2 — 카카오페이 5,000원 시작에서 201, 32자 ID, READY, 사전 등록, 잔액 유지

✅ 충족

- `PointPaymentIntegrationTest.java:170`은 201, 32자 ID, 응답 금액 5,000, 실제 결제 행의 READY, 가짜 게이트웨이에 전달된 ID·금액, 등록 시간, 잔액 2,000 유지와 연결 원장 0줄을 확인한다.
- `PaymentService.java:36`에서 UUID를 만들고 `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:5`에서 READY 행을 저장한다. `PaymentController.java:35`과 `PaymentService.java:52`에서 저장 응답의 ID로 사전 등록한다. 5,000원은 예시값이다.
- 시작 응답 금액을 5,100으로 바꾼 변이를 금액 단언이 잡았다.

### AC 3 — 잘못된 금액·미설정 수단·시작 상한 초과를 거절하고 결제 행을 만들지 않음

✅ 충족

- `PointPaymentIntegrationTest.java:190`, `PointPaymentIntegrationTest.java:200`, `PointPaymentIntegrationTest.java:209`, `PointPaymentIntegrationTest.java:222`, `PointPaymentIntegrationTest.java:262`, `PointPaymentIntegrationTest.java:269`는 999/1,000/1,001, 99,999/100,000/100,001, 1,500, 미설정 수단, 보유 995,000 + 10,000을 확인한다. 잔액 경계는 현재 가능한 최소 변화 단위 100으로 1,000,000 직전·정확히·직후를 확인했다. 거절은 대상 상태·오류 코드, 0행, 등록 호출 0건을 확인한다.
- `PaymentService.java:36`에서 금액·수단·상한을 검증한 뒤 행을 생성한다.

### AC 4 — 사전 등록 503 뒤 같은 키로 같은 ID를 등록하고 201, 결제 행 하나

✅ 충족

- `PointPaymentIntegrationTest.java:232`는 첫 사전 등록 실패의 503과 오류 코드, READY 및 등록 시간 없음, 두 번째 요청의 동일 ID·201, 같은 ID로 5,000원 등록 호출 2건과 최종 행 1개를 확인한다.
- `PaymentController.java:33`, `PointRequestGuard.java:28`, `PointRequestCompleter.java:22`에서 결제 행과 201 응답을 저장하고, `PaymentService.java:52`에서 응답에 들어 있는 ID를 재등록한다.
- 외부 실패 직후 등록 완료 시각을 기록하도록 바꾼 변이는 아직 시각이 비어 있어야 한다는 단언에서 실패했다.

### AC 5 — 5,000원 PAID에서 200 CREDITED, 잔액 +5,000, 연결 CHARGE 1줄, 재호출 유지

✅ 충족

- `PointPaymentIntegrationTest.java:305`, `PointPaymentIntegrationTest.java:316`, `PointPaymentIntegrationTest.java:592`가 실제 HTTP 응답, DB 상태와 지급 시간, 잔액, 결제에 연결된 CHARGE 한 줄과 합계 5,000을 확인한다. 두 차례 200 CREDITED 뒤 원장 줄 수를 확인한다. 5,000원은 예시값이다.
- `PaymentService.java:80`이 조회한 PAID를 확정 서비스로 넘긴다. `PaymentSettlement.java:22`가 상태 선점, 잔액 갱신, 원장 삽입을 하나의 트랜잭션에서 처리한다.
- 연결 원장에 5,100을 적도록 바꾼 변이는 정상 지급·재호출 테스트 양쪽의 원장 금액 단언에서 실패했다.

### AC 6 — 동일 결제 완료 100건의 방어 전 원장 줄 수와 잔액을 PR 본문에 기록

✅ 충족

- 확인 방법은 PR 본문이다. `docs/result/scenarios/issue-130.md:186`의 근거 절에 실행 명령, 방어 전 설정, 100건 중 HTTP 200/CREDITED 100건, 연결 CHARGE 61줄, 잔액과 원장 합계 각 305,000이 들어 있다.
- 같은 조건으로 검증자가 독립 실행한 방어 전 수치는 HTTP 200/CREDITED 100건, 연결 CHARGE 21줄, 잔액과 원장 합계 각 105,000였다. 방어 후 100건·원장 1줄·잔액과 원장 합계 각 5,000을 확인했다. PR 작성 단계에 옮길 근거를 판정했다.

### AC 7 — 방어 후 동시 100건 모두 200, 한 번만 지급, Oracle 중복 거절과 무료 충전 복수 허용

✅ 충족

- `PointPaymentIntegrationTest.java:327`은 같은 Oracle을 공유하는 Spring 앱 두 개에 50건씩 보내고, 실제 실행에서 100건 모두 200 CREDITED, 연결 CHARGE 1줄, 잔액과 원장 합 각 5,000을 확인했다. `PointPaymentIntegrationTest.java:462`는 SQL의 중복 삽입을 이름이 일치하는 Oracle 유니크 색인이 거절함을 확인하고, `PointPaymentIntegrationTest.java:479`는 결제 참조 없는 무료 충전 2줄을 확인한다.
- `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:21`의 조건부 상태 갱신과 `PaymentSettlement.java:34`의 영향 행 수 확인이 지급을 한 번으로 제한한다. `backend/src/main/resources/db/migration/V23__unique_charge_payment_ledger.sql:2`의 함수 색인은 결제 참조가 있는 같은 종류의 원장만 제한한다.
- 임시 사본에서 지급 상태 조건과 V23 색인을 제거했다. 동시 100건 재현에서 21회 지급과 잔액 105,000을 잔액 단언이 잡았다. SQL 중복 삽입을 거절해야 하는 테스트는 실제로 예외가 나지 않아 실패했다. 무료 충전 2줄 테스트는 통과했다.

### AC 8 — 금액·채널 불일치 또는 확정 상한 초과에서 REJECTING, 사유 기록, 지급 없음

✅ 충족

- `PointPaymentIntegrationTest.java:380`, `PointPaymentIntegrationTest.java:395`, `PointPaymentIntegrationTest.java:604`가 100·4,999·5,001, LIVE, 비 KRW, 확정 시 1,000,100을 사용해 REJECTING, MISMATCH/LIMIT, 지급 시각 없음, 잔액과 원장 불변, ERROR 로그를 확인한다. 정상 5,000 일치는 AC 5에서, 확정 잔액 999,900/1,000,000은 `PointPaymentIntegrationTest.java:346`에서, 서로 다른 결제의 상한 경쟁은 `:363`에서 확인한다.
- `PaymentSettlement.java:27`, `PaymentSettlement.java:42`, `backend/src/main/resources/mapper/donation/PointMapper.xml:58`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:26`에 금액·통화·채널 비교, 상한 갱신과 거절 사유·시각 처리가 있다.
- 금액 비교를 제거하면 불일치 응답이 CREDITED가 되어 실패했다. 애플리케이션 갱신 상한을 100P 올리면 Oracle의 잔액 제약 오류가 HTTP 200 REJECTING을 깨뜨려 실패했다.

### AC 9 — 게이트웨이 READY·404·조회 오류에서 200 READY와 상태 유지

✅ 충족

- `PointPaymentIntegrationTest.java:408`은 READY, PENDING, 가짜 게이트웨이의 조회 없음과 조회 실패를 각각 입력한다. 200 READY, DB 결제 행 동일, 기존 잔액 7,000, 원장 0줄과 조회 횟수를 확인한다.
- `PaymentService.java:64`와 `:80`에서 조회 오류·빈 결과·대기 상태는 기존 상태를 재조회해 반환한다. `PortOnePaymentGateway.java:74`는 실제 SDK의 결제 없음 오류를 빈 조회 결과로 매핑한다. 실서비스 어댑터 확인은 코드 검토다.

### AC 10 — 타 회원 결제 완료 요청은 404 PAYMENT_NOT_FOUND, 게이트웨이 호출 없음

✅ 충족

- `PointPaymentIntegrationTest.java:444`가 다른 회원의 실제 결제 ID와 없는 ID에 대해 404와 오류 코드, 조회 0건을 확인한다.
- `PaymentService.java:64`는 결제의 회원 ID를 먼저 확인한 뒤 포트원 확정을 진행한다.

### AC 11 — 카카오페이 완료 팝업 닫힘·잔액 반영, SDK 오류 문구, 3초 간격 최대 5회 확인

⚠️ 부분 충족

- `frontend/src/components/PointChargeModal.test.tsx:44`가 SDK 인자와 완료 요청, 성공 콜백의 새 잔액 17,000을 확인한다. SDK 오류와 대기 문구는 같은 파일 `:76`, `:87`에서 단언한다. `frontend/src/pages/confirmPointPayment.test.ts:17`, `:39`가 2,999/3,000ms, 최대 다섯 번 추가 조회, 마지막 조회의 성공과 이후 요청 없음을 단언한다.
- `frontend/src/components/PointChargeModal.tsx:87`이 카카오페이 성공 후 `onCharged`를 실제로 호출한다. `frontend/src/pages/MyPointsPage.tsx:131`의 페이지 콜백은 잔액 캐시를 갱신하면서 팝업을 닫는다.
- `rg -n`으로 세 프런트 테스트의 단언을 검색하고 본문을 읽었다. 카카오페이 테스트의 팝업이 사라지는 이유는 테스트의 `cleanup()` 호출이다. 페이지의 실제 닫힘과 잔액 렌더링을 확인하는 `frontend/src/pages/MyPointsPage.test.tsx:150`은 무료 충전 모의 API 경로만 사용한다. 카카오페이 경로에서 두 UI 결과까지 확인하는 테스트가 빠졌다. 해당 세 파일은 Vitest에서 전체 30개 통과했다.

### AC 12 — 모바일 복귀 URL 정리, 동일 완료 규칙, 잔액 위 결과, code 오류 문구

✅ 충족

- `frontend/src/pages/MyPointsPage.test.tsx:71`, `:81`, `:94`에서 화면 주소의 `paymentId`·오류 매개변수 제거, 완료 호출, 대기·성공·실패 문구가 잔액 카드 앞에 렌더링됨, 재시도 후 잔액 갱신, 오류의 1회 호출을 확인한다. 공용 함수의 경계 검증은 `frontend/src/pages/confirmPointPayment.test.ts:17`, `:39`다.
- `frontend/src/pages/MyPointsPage.tsx:89`가 모바일 반환 매개변수를 제거하고 `:100`에서 팝업과 같은 모듈로 완료한다. `:155`에서 결과를 잔액 카드 위에 표시한다. SDK 오류 코드가 있고 서버가 READY·FAILED를 보고할 때 실패 문구를 보여 주는 D6 규칙과 일치한다.

### 별도 수동 확인 — 실제 카카오페이 테스트 채널에서 1,000원 결제 및 동일 결제 ID

❌ 미검증

- `docs/result/scenarios/issue-130.md:200`에 설정·결제·대조 절차와 보류 상태가 있다. 실 결제를 요청하지 않은 승인 범위에 따라 포인트 +1,000, 콘솔의 동일 결제 번호, 카카오페이 채널의 32자 ID 실제 수용은 후속 수동 확인이다.
- `rg -n`으로 확인 절 위치를 찾고 `Get-Content`로 실행 결과 없이 보류 사실이 기록됐음을 확인했다.

### 요약

- 본문 AC 12개 중 ✅ 11 / ⚠️ 1 / ❌ 0.
- 별도 수동 확인 1개 미검증.
- 독립 실행에서 백엔드 통합 테스트 25개와 프런트 테스트 30개가 통과했다. AC 2·4·5·7·8 변이는 임시 사본에서 실행했다.

### 추가 시나리오 제안

- [ ] [정상] `MyPointsPage` — 카카오페이 START·SDK·CREDITED 응답을 모의하고 실제 내 포인트 화면에서 카카오페이로 5,000원을 결제한다. 화면의 충전 팝업이 닫히고 잔액이 12,000P에서 17,000P로 바뀌는지 단언한다.
- [ ] [수동] 로컬 Docker와 카카오페이 테스트 채널에서 32자 ID로 1,000원을 결제한다. 완료 전후 잔액 차이, 화면과 포트원 콘솔의 결제 번호 일치, 채널에서의 ID 수용 결과를 기록한다.

### 가짜 테스트

- `frontend/src/components/PointChargeModal.test.tsx:46`, `:65`의 팝업 제거 단언은 성공 콜백 목에서 호출한 `cleanup()`의 효과를 관찰한다. SDK 인자와 `onCharged(17_000)`의 단언은 유효하다. 팝업 닫힘과 새 잔액 렌더링은 실제 페이지가 콜백을 처리하는 테스트로 확인한다.

### 실행한 명령

1. `Get-Content -LiteralPath C:/tdd-harness/agents/ac-verifier.md`, `Get-Content -LiteralPath .claude/harness.json`, `git status --short --branch`, `git log -1 --oneline`, `git diff --name-only d003eaf..d918dba`로 검증 절차·구성·작업 브랜치·Green HEAD·변경 범위를 확인했다.
2. `Get-Content -LiteralPath docs/result/scenarios/issue-130.md`, `Select-String -LiteralPath C:/tdd-harness/skills/test-scenarios/SKILL.md -Pattern "6\. GitHub" -Context 0,38`, `gh issue view 130`으로 AC 대조표·경계 기준·공식 AC 12개와 별도 수동 확인을 확인했다.
3. 백엔드에서 `JAVA_HOME`을 Liberica 21.0.7로 지정해 `gradlew.bat test --rerun-tasks --tests "*PointPaymentIntegrationTest*"`를 실행했다. 종료 0, XML 기준 통합 테스트 25개 통과. `rg -n "testsuite|\[defect-repro\]" backend/build/test-results/test -g "*PointPaymentIntegrationTest*.xml"`이 동시 요청 100개 중 200/CREDITED 100개, CHARGE 1줄, 잔액 및 원장 합 각 5,000을 확인했다.
4. `rg -n`으로 `PointPaymentIntegrationTest.java`, `PaymentService.java`, `PaymentSettlement.java`, `PaymentController.java`, `PointController.java`, `PaymentMethod.java`, `PointRequestGuard.java`, `PointRequestCompleter.java`, `PortOnePaymentGateway.java`, `ChargePaymentMapper.xml`, `PointMapper.xml`, `V23__unique_charge_payment_ledger.sql`의 구현과 단언을 검색했다. PowerShell에서 경로를 명시해 재검색했으며, 일부 파일은 `Get-Content -LiteralPath`로 전체 테스트 본문 및 주변 코드를 확인했다.
5. 프런트에서 `npx.cmd vitest run PointChargeModal.test.tsx MyPointsPage.test.tsx confirmPointPayment.test.ts`를 실행했다. 종료 0, 3개 파일·30개 통과. `rg -n`과 `Get-Content -LiteralPath`로 세 테스트와 대응하는 팝업·내 포인트 페이지·공용 재시도 함수 및 `docs/result/prd/donation.md`의 D6를 확인했다.
6. `Get-Content -LiteralPath C:/dev-standards/skills/defect-repro/SKILL.md`, `Get-Content -LiteralPath C:/dev-standards/standards/ARCHITECTURE.md`로 동시·멱등 재현을 대조했다. `git archive --format=tar --output=<임시 사본>/green-backend.tar d918dba backend infra`와 `tar.exe -xf <임시 사본>/green-backend.tar -C <임시 사본>`으로 검증용 사본을 만들었다. 샌드박스 TEMP의 사본이 권한 상승 프로세스에서 보이지 않아 별도 쓰기 가능 경로에 다시 만들었다.
7. 임시 사본에서 응답 금액·사전 등록 실패 처리·원장 금액·불일치 검사·상한을 변이하고 `gradlew.bat test --console=plain --tests "*PointPaymentIntegrationTest*startsAndRegisters" --tests "*PointPaymentIntegrationTest*retriesRegistration" --tests "*PointPaymentIntegrationTest*creditsPaidTransaction" --tests "*PointPaymentIntegrationTest*repeatedCompletion" --tests "*PointPaymentIntegrationTest*rejectsMismatches" --tests "*PointPaymentIntegrationTest*rejectsHigherBalance"`를 실행했다. 종료 1, 6개가 의도한 회귀로 실패했다.
8. 사본을 복구한 뒤 그 사본의 조건부 상태 갱신과 유니크 색인을 제거하고 `gradlew.bat test --console=plain --tests "*PointPaymentIntegrationTest*twoServersCreditOnce" --tests "*PointPaymentIntegrationTest*databaseRejectsDuplicatePaidCharge" --tests "*PointPaymentIntegrationTest*databaseAllowsFreeCharges"`를 실행했다. 종료 1, 동시 중복 지급과 SQL 중복 차단 테스트 2개 실패, 무료 충전 테스트 1개 통과. 사본의 5개 변이 파일을 복구하고 `git rev-parse d918dba:backend/<경로>`와 `git hash-object --no-filters <사본 경로>`가 각각 일치함을 확인했다.
9. `git status --short`와 `git diff --check`로 시나리오 문서의 검증 절과 호출자가 별도로 추가한 프런트 테스트 변경을 확인했다. 공백 오류는 없었다.


---

## AC 검증 (재검증 2026-12-13)

> `harness:ac-verifier` 출력 원문 (2026-12-13). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 11 — 카카오페이 결제 완료 시 팝업 닫힘과 잔액 반영, SDK 오류 문구, 확인 지연 시 안내와 3초 간격 최대 5회 재확인

✅ 충족

- **결제 성공.** `frontend/src/pages/MyPointsPage.test.tsx:74`는 실제 `MyPointsPage`와 그 안의 충전 팝업을 렌더링한다. 보유 12,000P와 열린 팝업을 확인하고, 카카오페이를 선택해 5,000원을 충전한 뒤 팝업이 사라지고 보유 포인트 칸에 17,000P가 표시되는지 단언한다. API와 SDK 응답을 모의하고 결제 시작, SDK 실행, 같은 결제 ID로 완료 요청이 이어지는지 확인한다. `frontend/src/components/PointChargeModal.tsx:91`에서 결제 완료 상태가 `CREDITED`일 때 새 잔액을 `onCharged`로 전달한다. `frontend/src/pages/MyPointsPage.tsx:131`의 콜백이 잔액 캐시를 갱신하고 팝업을 닫으며 `:158`에서 잔액을 렌더링한다.
- **SDK 오류.** `frontend/src/components/PointChargeModal.test.tsx:87`은 SDK가 오류 코드를 반환하고 완료 조회가 `READY`일 때 “결제가 완료되지 않았습니다. 다시 시도해 주세요”가 표시되고, 15초가 지나도 완료 요청은 한 번이며 팝업이 열려 있음을 단언한다. `frontend/src/components/PointChargeModal.tsx:49`가 SDK 오류 코드를 판별한다. `frontend/src/pages/confirmPointPayment.ts:29`의 첫 조회 뒤 오류 코드가 있으면 즉시 반환하고, `:42`의 문구 선택 함수는 PRD D6의 `READY`·`FAILED` 조건에서 실패 문구를 반환한다.
- **확인 지연.** `frontend/src/components/PointChargeModal.test.tsx:76`에서 첫 조회가 `READY`일 때 “결제를 확인하고 있습니다. 확인되면 포인트가 들어옵니다”가 표시되고 팝업이 열려 있는지 단언한다. `frontend/src/pages/confirmPointPayment.test.ts:17`은 각 회차에서 2,999ms에 기존 호출 수를 유지하고 3,000ms에 한 번씩 늘며 첫 조회 뒤 다섯 번에서 끝나는지 확인한다. 여섯 번째 재확인 시각까지 진행해도 호출이 추가되지 않는다. 같은 파일 `:39`는 다섯 번째 재확인에서 들어온 `CREDITED`를 반환하고 후속 호출이 없는지 확인한다. 화면은 `frontend/src/components/PointChargeModal.tsx:95`에서 공용 함수의 대기 콜백을 연결하고 `:240`에서 안내를 표시한다. `frontend/src/pages/confirmPointPayment.ts:7`의 간격과 상한을 `:33`의 반복문에서 적용한다.

### 요약

AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0. 검증 HEAD `0acb794`의 프런트 테스트 3개 파일에서 31개가 통과했다.

### 추가 시나리오 제안

없음.

### 가짜 테스트

- `frontend/src/components/PointChargeModal.test.tsx:46`의 목 콜백이 호출하는 `cleanup()`이 `:65`의 팝업 제거 단언을 충족한다. 이 단언에는 제품의 팝업 닫힘에 대한 증거 가치가 없다. `frontend/src/pages/MyPointsPage.test.tsx:89`에서 실제 페이지의 팝업 닫힘과 잔액 갱신을 확인했다. 기존 컴포넌트 테스트의 SDK 인자와 성공 콜백 값 단언은 유효하다.

### 실행한 명령

1. `Get-Content -LiteralPath C:/tdd-harness/agents/ac-verifier.md`와 `Get-Content -LiteralPath .claude/harness.json`으로 검증 절차와 시나리오 경로를 확인했다.
2. `gh issue view 130`으로 공식 AC 11의 성공·오류·지연 조건을 확인했다. `rg -n`으로 시나리오 문서의 대조표 171행과 첫 판정, 하네스 `test-scenarios/SKILL.md`의 178행 경계 기준을 확인했다.
3. `git status --short --branch`, `git rev-parse --short HEAD`, `git show --stat --oneline 0acb794`로 깨끗한 작업 트리와 브랜치 `feat/donation/issue-130`, 검증 HEAD `0acb794`를 확인했다.
4. `rg --files frontend/src`와 `git show --format= -- frontend/src/pages/MyPointsPage.test.tsx`로 관련 파일과 신규 카카오페이 시나리오를 확인했다. `rg -n -A 34 -B 2 'D6' docs/result/prd/donation.md`로 화면의 오류 및 재확인 규칙을 확인했다.
5. 프런트에서 `npx.cmd vitest run PointChargeModal.test.tsx MyPointsPage.test.tsx confirmPointPayment.test.ts`를 실행했다. 종료 코드 0, 3개 파일·31개 통과.
6. `rg -n`과 `Select-Object`로 세 테스트 본문과 대응하는 실제 페이지·팝업·재확인 함수의 근거 줄을 확인했다. `Get-Content -LiteralPath docs/result/scenarios/issue-130.md -Tail 60`으로 이전 판정과 추가 시나리오 제안을 확인했다.

나머지 AC는 첫 검증 판정을 유지한다.


---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-13). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

검토 기준은 `feat/donation/issue-130`의 `0acb794`와 기준 커밋 `d003eaf`다.

### 범위 대조

- ✅ 결제 행, 원장 참조, 결제·취소 요청 종류 — `V22__create_charge_payment.sql`, `PointRequestKind.java`
- ✅ 방어 전 재현 뒤 별도 마이그레이션으로 결제 원장 함수 색인 추가 — `V23__unique_charge_payment_ledger.sql`
- ✅ 결제 시작·완료 API와 충전 방법 응답 — `PaymentController.java`, `PointController.java`
- ✅ 결제 오류 코드와 결제 충전 원장 쓰기 — `ErrorCode.java`, `PointMapper.java`, `PointMapper.xml`
- ✅ PRD에 지정된 서버·브라우저 SDK 및 잠금 파일 — `backend/build.gradle.kts`, `backend/gradle.lockfile`, `frontend/package.json`, `frontend/package-lock.json`
- ✅ 합의한 포트원 설정 키 세 개와 설정 연결 — `.env.example`, `compose.yml`, `application.yml`
- ✅ 프런트 결제 API, 충전 팝업, 모바일 복귀와 공통 완료 확인 — `frontend/src/api/points.ts`, `PointChargeModal.tsx`, `MyPointsPage.tsx`, `confirmPointPayment.ts`
- ✅ 기존 테스트는 목과 페이지 렌더 도우미를 확장하고 기존 단언을 유지 — `PointChargeModal.test.tsx`, `MyPointsPage.test.tsx`

목록에 있으나 바뀌지 않음:
- `DonationModal.tsx`는 수정 없이 기존 `PointChargeModal`을 통해 결제 흐름에 진입한다.

### 🔴 1 — 늦은 PAID 조회가 외부 취소된 결제에 포인트를 넣는다

- 위치: `backend/src/main/java/com/livestream/donation/PaymentService.java:80`, `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:23`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:21`
- 상황: 같은 5,000원 결제의 완료 요청 A가 로컬 `READY`와 포트원 `PAID`를 읽고 늦어진다. 외부 취소 뒤 요청 B가 `CANCELLED`를 읽어 `FAILED`를 커밋한다. A가 이어서 실행되면 이미 취소된 결제가 `CREDITED`로 바뀌고 잔액과 원장에 5,000포인트가 들어간다.
- 근거: A는 포트원 조회 전에 읽은 상태로 지급 가능 여부를 판별한다. `claimCredit`은 A가 확인한 상태에서 바뀌었는지 비교하지 않고 `FAILED`도 선점한다. B가 저장한 외부 취소와 같은 번호로 새 결제가 성공한 경우를 구분하지 못한다. D6에서 아직 지급하지 않은 외부 취소는 `FAILED`로 마무리한다.
- 제안 시나리오: - [ ] [예외] `completePayment` — should preserve the external cancellation and write no charge entry when a latch holds the first PAID lookup until a second confirmation has committed CANCELLED as FAILED

### 🔴 2 — 확인 중인 결제에서 충전 버튼을 다시 누르면 새 카카오페이 결제가 열린다

- 위치: `frontend/src/components/PointChargeModal.tsx:91`, `frontend/src/components/PointChargeModal.tsx:103`, `frontend/src/components/PointChargeModal.tsx:113`
- 상황: 카카오페이 SDK가 성공한 뒤 첫 조회와 다섯 번의 후속 조회가 모두 `READY`면 팝업은 결제를 확인하고 있다고 안내한다. 같은 금액의 충전 버튼을 다시 누르면 진행 중인 결제의 확인을 이어가는 대신 새 결제 번호로 카카오페이 창을 띄운다. 사용자가 결제를 한 번 더 승인하면 별도 결제 두 건이 발생할 수 있다.
- 근거: 201을 받는 즉시 요청 키를 지운다. 폴링이 `READY`로 끝나면 mutation은 `null` 성공으로 종료되고 버튼이 다시 열린다. 기존 결제 번호를 이어서 확인할 상태나 분기가 없다. 사양 8절 ‘같은 요청’은 응답을 기다리는 동안 다시 누르는 동작을 같은 요청으로 처리한다.
- 제안 시나리오: - [ ] [경계] `PointChargeModal` — should continue confirming the existing payment without starting another checkout when fake timers exhaust five READY retries and the member clicks charge again

### 🔴 3 — 모바일 복귀의 느린 응답이 더 최근에 충전한 잔액을 되돌린다

- 위치: `frontend/src/pages/MyPointsPage.tsx:103`, `frontend/src/pages/MyPointsPage.tsx:131`
- 상황: 모바일 복귀 결제 A의 지급 응답(17,000P)이 늦게 도착한다. 그 사이 같은 페이지의 다른 충전 B가 끝나서 22,000P를 보여 준다. 이후 A의 응답이 도착하면 화면 잔액이 17,000P로 되돌아간다. 서버의 실제 잔액은 22,000P다.
- 근거: 모바일 복귀 확인 중에도 충전하기 버튼이 동작한다. 팝업 성공 경로와 복귀 효과가 모두 `['points']` 캐시에 응답의 잔액을 쓰고, 복귀 효과는 응답 순서나 더 최근 갱신 여부를 확인하지 않는다. `cancelQueries`는 잔액 조회만 취소하므로 이미 반영된 충전 B의 잔액을 보호하지 못한다.
- 제안 시나리오: - [ ] [경계] `MyPointsPage` — should keep the latest balance when a deferred mobile confirmation response resolves after the page has rendered a newer popup charge balance

### 🟡 1 — 지급 가능한 출발 상태를 열거형과 SQL이 각각 정의한다

- 위치는 `PaymentStatus.java:6`과 `ChargePaymentMapper.xml:21`이다. D5는 허용 상태 변경을 한 곳에 모은다. 지금은 `READY`·`FAILED`·`EXPIRED`가 `canCredit`, `claimCredit`, `rejectMismatch`에 반복된다. 원자적인 SQL 상태 조건을 유지하면서 두 갱신이 같은 상태 정의를 쓰게 한다.

### ⚪ 1 — 런타임 잠금에서 Ktor의 미사용 보조 함수가 호출할 메서드를 찾을 수 없다

- 위치는 `backend/gradle.lockfile:26`과 `:91`이다. PortOne 0.24.2에서 들어온 Ktor 3.0.3의 `clientDispatcher`는 coroutines 1.8.1에 없는 `limitedParallelism$default` 시그니처를 참조한다. 확인한 바이트코드에서 PortOne은 OkHttp 엔진을 생성하고 엔진 기본 디스패처는 `Dispatchers.getIO()`를 직접 부른다. 잠금 파일의 캐시 JAR 24개에서 해당 보조 함수로 들어가는 외부 호출을 찾지 못했다. 현재 결제 경로의 실패를 뒷받침하는 근거는 확보하지 못했다.

**요약** — `🔴 3 / 🟡 1 / ⚪ 1 · 범위 ❌ 0`

**판단하지 않은 것**

- AC 충족과 테스트 신뢰도는 독립 AC 검증 절의 범위다. 기존 테스트는 기대값 변경 여부만 대조했다.
- 웹훅과 재확인(#131), 실제 자동 취소(#132), 추가 결제 채널(#137)은 후속 이슈다. 결제 직후 창을 닫아 화면 완료 요청이 누락되는 경우도 #131에서 다룬다.
- 카카오페이 실제 테스트 결제, 채널의 32자 ID 수용, 외부 SDK 호출 결과는 승인 범위에서 보류됐다. 이번 리뷰에서 확인한 SDK 근거는 공식 문서와 잠긴 로컬 패키지다. [카카오페이 연동 안내](https://developers.portone.io/opi/ko/integration/pg/v2/kakaopay?v=v2), [포트원 결제 API](https://developers.portone.io/api/rest-v2/payment?v=v2)
- 의존성 취약점과 비밀값·개인정보는 보안 점검 범위다. 테스트 실행과 커밋은 이 리뷰에서 수행하지 않았다.

**실행한 명령 목록**

1. `Get-Content -Raw -Encoding UTF8 -LiteralPath C:/tdd-harness/agents/code-reviewer.md`와 `Get-Content -Raw -Encoding UTF8 -LiteralPath .claude/harness.json`으로 리뷰 절차와 운영 코드·시나리오 경로를 확인했다.
2. `git status --short --branch`, `git rev-parse --short HEAD`, `git diff d003eaf...HEAD --stat`, `git diff --name-status d003eaf...HEAD`로 작업 브랜치, 기준 코드와 38개 파일을 확인했다. 작업 트리에는 독립 AC 검증 기록을 담은 시나리오 변경이 있었다.
3. `rg -n '^#{1,4} ' docs/result/scenarios/issue-130.md docs/result/prd/donation.md docs/conventions.md`로 필요한 절의 위치를 찾았다. `gh issue view 130 --json title,body,url`로 이슈의 명시 범위를 확인했다. 이슈에 별도 멈춤 조건 절이 없어 컨벤션의 ‘트래픽 경로와 장치’도 대조했다.
4. `rg -n '^' … | Select-Object …`로 시나리오의 시그니처·위험, PRD D2·D5·D6 및 결제 결정, 코드 컨벤션과 확정 사양 8절을 읽었다. `git diff d003eaf...HEAD -- backend/src/main .env.example compose.yml backend/build.gradle.kts frontend/package.json`과 운영 프런트 파일별 `git diff`로 조건부 UPDATE·원장·설정·화면 변경을 확인했다.
5. `git diff --diff-filter=M --unified=0 d003eaf...HEAD -- ':(glob)**/*Test.java' ':(glob)**/*.test.ts' ':(glob)**/*.test.tsx'`의 기존 파일 삭제 줄을 대조했다. 두 파일에서 목·import·렌더 도우미가 바뀌었고 기존 기대값을 바꾼 줄은 없었다.
6. `rg -n '^' …`로 포트원 어댑터·확정 서비스·결제 매퍼·팝업·포인트 페이지·요청 키의 정확한 줄과 호출 흐름을 확인했다. `rg -n`의 일부 탐색 경로가 존재하지 않아 실제 파일에 대한 검색으로 근거를 확인했다.
7. 웹 검색으로 공식 카카오페이 문서의 `EASY_PAY`와 창 유형, 결제 API의 사전 등록 응답 정의를 확인했다. `rg --files`, `Get-Content`, JDK 21의 `jar tf`와 `javap`으로 로컬 브라우저 SDK 선언, PortOne 0.24.2의 Future 응답 타입 및 KRW·TEST 매핑을 확인했다.
8. `git diff --unified=0 d003eaf...HEAD -- frontend/package-lock.json backend/gradle.lockfile`과 `Get-Content`로 잠금 버전과 SDK POM을 대조했다. JDK 21 `jdeps --multi-release 21 --missing-deps`에서 누락 클래스 출력은 없었다. Python으로 바이트코드를 읽으려 했으나 WindowsApps의 실행 별칭 오류로 시작되지 않았다. `node -`에 읽기 전용 스크립트를 전달해 잠긴 JAR의 메서드 참조를 대조하고 `javap -c -p`로 Ktor의 미해결 호출과 OkHttp 엔진의 디스패처를 확인했다.
9. `git log --oneline --no-decorate d003eaf..HEAD`, `git rev-parse --short HEAD`, `Get-Content -Tail 12`, `rg -n '^## 코드 리뷰'`로 리뷰 기준이 유지됐고 새 코드 리뷰 절을 붙일 수 있음을 확인했다.

## 코드 리뷰 수정 및 재현

| 결함 | 수정 전 | 수정 후 |
| --- | --- | --- |
| 취소 확인보다 먼저 시작한 PAID 조회가 늦게 도착 | READY를 읽은 첫 요청을 가짜 게이트웨이에서 멈추고, 두 번째 요청이 CANCELLED를 확인해 FAILED를 커밋한 뒤 첫 요청을 이어 갔다. 첫 요청이 CREDITED를 반환했고 보유 5,000P와 원장 한 줄을 남겨 실패했다. | 지급과 불일치 상태 갱신은 포트원 조회 전에 확인한 로컬 상태를 SQL의 조건으로 사용한다. 같은 요청 순서에서 FAILED, 보유 0P, 원장 0줄이었다. FAILED를 본 뒤 새 조회에서 PAID를 받으면 5,000P를 지급한다. |
| 확인 중 같은 팝업에서 충전 다시 제출 | SDK 성공과 READY 응답 6회 뒤 버튼이 다시 활성화되어 결제 시작 API가 두 번 호출됐다. | 상태가 READY로 남은 팝업은 금액·수단 수정과 충전 제출을 막는다. 같은 입력 순서에서 시작 API와 SDK 호출 각 한 번만 확인했다. |
| 늦은 모바일 복귀가 최신 잔액을 덮음 | 오래된 17,000P 응답을 새로운 22,000P 충전 뒤에 풀자 화면이 17,000P로 되돌아갔다. | 새 충전 결과가 적용됐으면 이전 요청의 잔액 응답을 쓰지 않고 서버에서 잔액을 다시 읽는다. 같은 테스트에서 22,000P를 유지했다. |

- 수정 전 Oracle 명령 `gradlew.bat test --tests '*PointPaymentIntegrationTest*olderPaidLookupDoesNotOverwriteCancellation' --tests '*PointPaymentIntegrationTest*freshPaidLookupCanCreditFailedPayment'`에서 이전 조회 테스트만 실패했다. 팝업과 모바일 회귀는 각각 `npx vitest run PointChargeModal.test.tsx --testNamePattern 'should keep checkout disabled'`, `npx vitest run MyPointsPage.test.tsx --testNamePattern 'should preserve the latest balance'`에서 실패했다.
- 수정 후 백엔드 `gradlew.bat test --tests '*PointPaymentIntegrationTest*'` 27개와 프런트 `npx vitest run PointChargeModal.test.tsx MyPointsPage.test.tsx confirmPointPayment.test.ts MyPointsHistory.test.tsx DonationModal.test.tsx` 55개가 통과했다. 두 앱의 동일 결제 완료 100건도 200이 100개, 원장 1줄, 보유 5,000P였다.

---

## 코드 리뷰 (재리뷰 2026-12-13)

> `harness:code-reviewer` 출력 원문 (2026-12-13). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

검토 기준은 `feat/donation/issue-130`의 `c3b63de`다. 전체 범위는 `d003eaf`, 이전 리뷰 이후의 수정은 `0acb794`와 대조했다.

### 범위 대조

- ✅ 결제 행, 원장 참조, 결제·취소 요청 종류와 별도 원장 유니크 함수 색인 — `V22__create_charge_payment.sql`, `V23__unique_charge_payment_ledger.sql`, `PointRequestKind.java`
- ✅ 결제 시작·완료 API, 충전 방법의 `methods`, 결제 오류 코드 — `PaymentController.java`, `PointController.java`, `ErrorCode.java`
- ✅ 결제 상태 갱신·포인트 지급·연결 원장 — `PaymentService.java`, `PaymentSettlement.java`, `PaymentStatus.java`, `ChargePaymentMapper.java`, `ChargePaymentMapper.xml`, `PointMapper.java`, `PointMapper.xml`
- ✅ PRD 지정 서버·브라우저 SDK와 잠금 파일 — `backend/build.gradle.kts`, `backend/gradle.lockfile`, `frontend/package.json`, `frontend/package-lock.json`
- ✅ 승인한 빈 환경 설정 세 개와 설정 연결 — `.env.example`, `compose.yml`, `application.yml`
- ✅ 카카오페이 결제창과 모바일 복귀에서 공통 완료 확인 — `frontend/src/api/points.ts`, `PointChargeModal.tsx`, `MyPointsPage.tsx`, `confirmPointPayment.ts`
- ✅ 기존 테스트의 import·목·렌더 도우미를 확장하고 기존 단언을 유지 — `PointChargeModal.test.tsx`, `MyPointsPage.test.tsx`

목록에 있으나 바뀌지 않음:
- `DonationModal.tsx`

### 이전 리뷰 재확인

| 항목 | 확인한 수정 |
| --- | --- |
| 🔴 1 | `READY`를 읽기 시작한 요청이 돌아오기 전에 다른 요청이 외부 취소를 `FAILED`로 커밋하면 지급과 불일치 저장이 모두 0행이 된다. 시작 상태가 `FAILED`인 경우와 PAID가 더 최신인 경우는 아래 🔴 1·2에서 다룬다. |
| 🔴 2 | SDK가 성공하고 첫 조회와 후속 5회가 모두 `READY`로 끝나면, 같은 팝업에서 재제출과 금액·수단 변경을 막는다. 완료 API가 응답을 주지 못하면 아래 🔴 3의 경로가 남는다. |
| 🔴 3 | 같은 팝업의 더 최신 충전 결과가 먼저 반영됐으면 이전 모바일 복귀 응답을 캐시에 쓰지 않고 잔액을 다시 읽는다. 팝업을 닫고 다시 열었을 때의 응답 경합은 아래 🔴 4에서 다룬다. |
| 🟡 1 | 지급과 불일치 처리의 출발 상태 목록은 `PaymentStatus.canCredit()`에 모였다. 두 SQL은 포트원 조회 전에 읽은 상태와 일치하는 행만 갱신한다. |

시나리오에 기록된 수정 후 실행 결과는 백엔드 27개와 프런트 55개 통과다. 두 앱에서 같은 결제 완료 100건은 HTTP 200 100개, 원장 한 줄, 보유 5,000P로 기록됐다. 재리뷰는 운영 코드와 그 기록을 대조했다.

### 🔴 1 — 이미 FAILED인 결제는 외부 취소를 확인한 뒤에도 늦은 PAID가 지급한다

- 위치 `backend/src/main/java/com/livestream/donation/PaymentService.java:80`, `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:24`, `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:53`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:37`
- 5,000원 결제가 한 번 실패해 로컬에 `FAILED`로 저장된다. D5가 허용한 같은 번호로 다시 결제해 포트원이 `PAID`를 반환하지만 요청 A가 지연된다. 외부 취소 뒤 요청 B가 `CANCELLED`를 확인하고 `FAILED`로 응답한다. A가 이어지면 이미 외부 취소된 결제에 5,000P와 원장 한 줄이 생긴다.
- B의 `markFailed`는 `READY`·`EXPIRED`만 갱신한다. A는 조회 전 상태 `FAILED`가 여전히 일치하므로 `claimCredit` 1행을 얻는다. 조회 전후 상태를 비교하는 수정은 상태가 그대로인 동안 취소를 확인한 순서를 구별할 수 없다.
- 제안 시나리오: - [ ] [예외] `completePayment` — should keep the balance and ledger unchanged when a latch holds a paid lookup that started from FAILED until a later cancellation lookup returns

### 🔴 2 — 늦은 FAILED 저장이 최신 PAID를 버려 재시도 결제가 미지급 상태로 끝난다

- 위치 `backend/src/main/java/com/livestream/donation/PaymentService.java:80`, `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:34`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:22`, `frontend/src/pages/confirmPointPayment.ts:31`
- 로컬이 `READY`인 5,000원 결제의 첫 시도가 포트원에서 실패한다. 요청 A가 그 `FAILED`를 관측하고 지연된다. 같은 번호로 다시 결제에 성공해 요청 B가 로컬 `READY`를 읽고 새 `PAID`를 받는다. A를 먼저 풀어 로컬 `FAILED`를 커밋하고 B를 풀면, B의 완료 요청도 `FAILED`로 끝나고 보유 0P와 원장 0줄이 남는다.
- B의 지급 조건은 조회 전 `READY`라 0행이다. `PaymentService`는 그 상태를 다시 읽어 반환하고 화면은 `FAILED`에서 폴링을 끝낸다. 이전의 지급 SQL은 `FAILED`도 받아 이 순서에서 최신 결제를 지급했다. #130의 일반 화면 흐름에는 이후 완료 요청을 보내는 단계가 없다.
- 제안 시나리오: - [ ] [예외] `completePayment` — should credit a successful retry once when latches hold the older FAILED lookup and newer PAID lookup after both read READY and release FAILED first

### 🔴 3 — 결제 성공 뒤 완료 응답이 끊기면 같은 팝업에서 새 카카오페이 결제가 열린다

- 위치 `frontend/src/components/PointChargeModal.tsx:92`, `frontend/src/components/PointChargeModal.tsx:111`, `frontend/src/components/PointChargeModal.tsx:117`, `frontend/src/api/points.ts:57`
- SDK가 성공한 5,000원 결제의 완료 요청을 서버가 처리한 뒤 브라우저가 응답을 받기 전에 연결이 끊긴다. 팝업은 다시 시도하라는 문구를 보이며 충전 버튼을 연다. 사용자가 같은 팝업에서 같은 금액으로 다시 누르면 다른 결제 번호로 카카오페이가 열리고, 다시 승인하면 별도 결제 두 건이 생긴다.
- 시작 201을 받으면 요청 키를 비운다. 완료 API 예외는 `onError`로 전파되어 확인 중 안내와 잠금의 근거를 지운다. 결제 번호도 mutation 안에만 있어 다음 제출에서 기존 결제의 완료를 이어 가지 못한다. 확정 사양 8절의 같은 요청 규칙에 따르면 응답을 기다리는 중에 다시 누르는 것은 같은 요청이다.
- 제안 시나리오: - [ ] [예외] `PointChargeModal` — should keep the existing payment when checkout succeeds, the completion request rejects with a network error, and the member submits again in the same dialog

### 🔴 4 — 닫힌 팝업의 늦은 무료 충전 응답이 최신 잔액을 덮고 새 팝업을 닫는다

- 위치 `frontend/src/pages/MyPointsPage.tsx:91`, `frontend/src/pages/MyPointsPage.tsx:147`, `frontend/src/pages/MyPointsPage.tsx:181`, `frontend/src/components/PointChargeModal.tsx:86`, `frontend/src/components/PointChargeModal.tsx:108`, `frontend/src/components/PointChargeModal.tsx:150`
- 모바일로 복귀한 페이지에서 결제 완료를 기다리는 동안 무료 충전을 시작한다. 서버가 무료 충전 후 17,000P를 반환하지만 그 응답을 지연시키고 사용자가 팝업을 닫는다. 모바일 결제가 22,000P를 반환해 화면에 반영된 다음 사용자가 충전 팝업을 다시 연다. 이제 17,000P 응답이 도착하면 잔액이 17,000P로 돌아가고 방금 연 팝업도 닫힌다.
- 무료 충전은 팝업을 닫을 때 중단하는 결제 확인 컨트롤러를 사용하지 않는다. 잠긴 TanStack Query 5.106.1에서 화면이 언마운트돼도 `useMutation` 옵션의 `onSuccess`가 실행된다. 이전 콜백의 `handleCharged`는 이전 팝업이 열린 시점의 값 대신 공유 `dialogRevision.current`를 읽는다. 그 값은 새 팝업을 열면서 현재 값으로 바뀌었으므로 오래된 결과가 캐시 쓰기 조건을 통과한다.
- 제안 시나리오: - [ ] [경계] `MyPointsPage` — should keep the newer mobile balance and leave the new dialog open when a deferred free-charge response arrives after its original dialog closes and another dialog opens

**요약** — `🔴 4 / 🟡 0 / ⚪ 0 · 범위 ❌ 0`

**판단하지 않은 것**

- AC 충족과 신규 테스트 구현은 독립 AC 검증 범위다. 수정 전후 실행 수치는 시나리오의 기록으로 확인했다.
- 웹훅·재확인(#131), 실제 자동 취소(#132), 추가 채널(#137)은 후속 이슈다. 브라우저를 떠나 완료 요청이 누락되는 경우도 #131 범위다.
- 실제 카카오페이 테스트 결제와 채널의 32자 번호 수용은 미검증이다. 이번 리뷰에서 테스트나 결제망 호출을 실행하지 않았다.
- 취약점과 비밀값·개인정보는 보안 점검 범위다. SDK 잠금 파일 변경은 이번 재리뷰 구간에 없으며, 이전 리뷰의 Ktor 기록도 그대로 둔다.

**실행한 명령 목록**

1. `Get-Content -LiteralPath … -Encoding UTF8`로 하네스 리뷰 지침과 `.claude/harness.json`의 범위·기록 경로를 읽었다.
2. `git diff d003eaf...HEAD --stat`, `git rev-parse --short HEAD`, `git branch --show-current`, `git status --short`, `git diff 0acb794..HEAD --name-status`로 전체 38개 파일과 이전 리뷰 이후 9개 파일을 확인했다. 작업 트리는 비어 있었고 검토한 HEAD는 `c3b63de`였다.
3. `rg -n`으로 문서의 제목과 #130을 찾았다. `Get-Command gh`와 `git remote -v`로 CLI와 저장소를 확인한 뒤 `gh issue view 130 --json number,title,body,url`로 명시 범위와 PRD를 읽었다. 별도 멈춤 조건 절은 없었다.
4. `Get-Content -LiteralPath … -Encoding UTF8`로 시나리오의 시그니처·위험·재현·이전 리뷰, 로컬 이슈·PRD·컨벤션의 해당 절을 읽었다. `git diff --no-ext-diff --unified=12 0acb794..HEAD -- backend/src/main frontend/src/components/PointChargeModal.tsx frontend/src/pages/MyPointsPage.tsx`로 운영 코드의 재리뷰 구간을 확인했다.
5. `git diff --no-ext-diff --diff-filter=M --unified=0 d003eaf...HEAD -- frontend/src/components/PointChargeModal.test.tsx frontend/src/pages/MyPointsPage.test.tsx` 및 테스트 전체 글롭의 동일 diff에서 기존 테스트 삭제 줄을 대조했다. 삭제 줄은 import·목·렌더 도우미에 해당했다.
6. `rg -n`과 파일별 diff로 결제 어댑터·확정 서비스·매퍼·마이그레이션·설정·프런트 상태 처리·요청 키의 호출 흐름을 확인했다. Bash 실행은 접근 거부로 끝나 PowerShell에서 다시 읽었다.
7. `git log --oneline 0acb794..HEAD`, `git diff --check 0acb794..HEAD`, `git diff --name-status d003eaf...HEAD`, `git diff --no-ext-diff --stat 0acb794..HEAD`로 재리뷰 커밋, 공백 오류 여부와 전체 범위를 확인했다.
8. `rg -n`과 `Get-Content`로 로컬 `@tanstack/query-core` 버전과 mutation·observer 소스를 대조했다. observer 제거가 이미 시작한 mutation의 옵션 콜백을 막는 경로는 없었다.
9. `Get-Content -Tail 12`, `rg -n '^## 코드 리뷰'`, `git status --short --branch`, `git rev-parse --short HEAD`로 문서 끝과 리뷰 기준을 확인했다. `[IO.File]::ReadAllText`로 LF 줄바꿈을 확인했다.

## 재리뷰 수정과 남은 판단

- SDK가 성공한 후 완료 HTTP 응답을 잃어도 확인 중으로 표시하고 같은 팝업에서 새 결제의 제출을 막는다. 수정 전 테스트에서는 확인 중 문구가 없었고 지금은 문구와 제출 잠금을 확인한다.
- 충전 팝업을 열 당시의 잔액 갱신 번호를 팝업별로 저장한다. 닫힌 팝업의 늦은 응답이 새 팝업을 닫지 않고, 더 최근 충전과 겹치면 서버 잔액을 다시 읽는다. 수정 전 늦은 응답이 새 팝업을 닫고 22,000P를 17,000P로 바꿨으며, 수정 후 팝업과 22,000P가 유지됐다.
- 해당 두 테스트만 실행한 수정 전 Vitest에서 두 개가 실패했다. 수정 후 `npx vitest run PointChargeModal.test.tsx MyPointsPage.test.tsx confirmPointPayment.test.ts MyPointsHistory.test.tsx DonationModal.test.tsx`에서 57개가 통과했다.
- 재리뷰 🔴 1·2는 응답 도착 순서와 포트원의 상태 변경 순서가 다른 경우였다. 이미 FAILED인 결제를 외부 취소한 뒤 늦은 PAID가 지급할 수 있었고, 더 오래된 FAILED 관측의 저장이 더 최근의 PAID 처리를 막을 수 있었다. 관측 시각 컬럼과 PRD 변경 승인을 받은 뒤 아래 규칙으로 해결했다.

### 관측 시각 결정

PRD D5·D6에 포트원 상태 변경 시각을 기준으로 상태 순서를 판별하는 규칙을 추가한다. `charge_payment.gateway_status_changed_at`은 새 마이그레이션에서 추가한다. 미기록 행은 첫 관측을 받고, 같은 시각은 이미 기록한 상태를 유지한다. 더 최근에 확인된 외부 취소가 FAILED를 유지하더라도 그 시각을 저장해 오래된 PAID를 막는다. 기존 `last_checked_at`은 재확인에 쓰인다.

| 상태 경합 | 수정 전 | 수정 후 |
| --- | --- | --- |
| 이미 FAILED, 더 최근의 외부 취소가 먼저 처리됨 | 늦은 PAID가 CREDITED, 보유 5,000P, 원장 1줄 | FAILED, 보유 0P, 원장 0줄, 더 최근 취소 시각 저장 |
| 더 오래된 실패가 먼저 커밋되고 더 최근 PAID가 뒤따름 | FAILED, 보유 0P, 원장 0줄 | CREDITED, 보유 5,000P, 원장 1줄, 더 최근 PAID 시각 저장 |
| FAILED와 PAID의 상태 변경 시각이 같음 | PAID가 CREDITED가 됨 | 기존 FAILED와 그 시각을 유지한다. 1ns 뒤의 PAID를 다시 확인하면 지급하고 Oracle에서 정확한 시각을 읽는다. |

- 가짜 게이트웨이가 첫 응답을 잡은 뒤 래치(요청의 실행 순서를 고정하는 동기화 도구)로 기다리게 하고, 두 번째 요청을 실제 Oracle에서 커밋한 다음 첫 응답을 처리했다. 수정 전 `gradlew.bat test --tests '*PointPaymentIntegrationTest*retainsTimeOfCancellationWhileAlreadyFailed' --tests '*PointPaymentIntegrationTest*doesNotDiscardNewerPaidResponse' --tests '*PointPaymentIntegrationTest*keepsExistingStateOnEqualTime'`에서 세 건 모두 기대 상태와 달라 실패했다.
- 수정 후 `gradlew.bat test --tests '*PointPaymentIntegrationTest*' --tests '*PointRequestIntegrationTest*'`에서 결제 30개와 기존 포인트 요청 40개가 통과했다. 두 앱에 동시에 보낸 100건 모두 200으로 끝났고 원장은 1줄, 잔액은 5,000P였다. 이전 전체 검증의 Oracle 세션 부족을 줄이기 위해 경합이 끝나면 이 테스트가 사용한 Hikari 연결을 반납한다.

## 리팩터

지급 후보 상태를 `PaymentStatus.CONFIRMABLE`에서 정의해 지급·불일치·실패 갱신이 같은 상태 집합을 사용한다. 이미 검증한 이 변경으로 코드 리뷰 🟡 1을 해소했다. 추가 구조 변경 없이 보안 점검으로 넘어갔다.

## 보안 점검

- 🔴 즉시 수정 0개. Gradle `compileJava compileTestJava`와 TypeScript `tsc -b`가 통과했다. `npm audit`와 잠금 파일의 Trivy 0.70.0 감사에서 각각 취약점 0개를 보고했다. 운영 소스의 하드코딩된 비밀과 포트원 비밀의 클라이언트 노출 접두사 후보는 0개였다.
- 🟡 권장 보안 수정 0개.
- ⚪ 기존 Trivy 대장의 예외 6개는 재검토 기한 전이다. 테스트의 가짜 API 비밀 값은 테스트 설정에만 있다. `.env.example`에 빈 포트원 키 3개를 추가했으며 `docker compose --env-file .env.example config --quiet`가 통과했다.
- 잠금 파일과 같은 클래스패스의 PortOne 0.24.2 SDK를 임시 가짜 HTTP 서버에 연결했다. 사전 등록 5,000 KRW 직렬화, 조회 404 처리, PAID 총액·통화·채널·`statusChangedAt`의 9자리 소수 정밀도를 확인했다. 실제 카카오페이 결제 및 32자 결제 ID 수용 여부는 미검증이다.
- 최종 백엔드 전체 검증은 1,050개 중 1개가 실패했다. 앞선 전체 실행에서 ORA-12516이 난 `PointRequestIntegrationTest` 두 건은 최종 실행에서 통과했다. 최종 실패는 변경 범위 밖의 `LoginAttemptLimiterTest` — `should report about 15 minutes remaining when an ip is blocked right after its 20th failure`다. 단언은 `Expecting actual: 901L to be between: [891L, 900L]`였다. 해당 클래스만 재실행하니 14개가 모두 통과했다.
- 프런트 전체 린트·빌드와 테스트 44개 파일·411개, `perf-guard lint`가 통과했다. 린트는 기존 `OverlayTtsPage.tsx` 1건과 `MyPointsPage.tsx`의 효과 안 상태 갱신 2건을 경고로 남겼다. 전체 검증을 한 번에 통과하지 않아 코드 지문은 남기지 않았다.

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
