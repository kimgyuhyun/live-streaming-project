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

`GatewayPayment`(포트원 조회에서 확정에 쓰는 값)은 게이트웨이 결제 상태, 총액, 통화, 채널 종류를 담는다. 404는 `Optional.empty()`로, 네트워크 오류와 시간 초과는 게이트웨이 실패로 반환한다. PAID만 지급 대상으로 보고 총액·KRW·TEST가 모두 일치해야 한다. 불일치는 `REJECTING/MISMATCH`, 확정 시 상한 초과는 `REJECTING/LIMIT`로 기록하고 ERROR 로그를 남긴다. 실패·취소된 외부 결제의 화면 완료는 D6의 상태 분류를 따른다.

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

- 저장 구조는 `charge_payment`, `point_ledger.charge_payment_id`, `point_request.kind`의 `PAYMENT`·`CANCEL` 허용이다. 결제 원장 유니크 함수 색인(식의 결과로 결제당 원장 중복을 막는 인덱스)은 동시성 방어 전 재현을 마친 뒤 다음 번호의 마이그레이션으로 추가한다.
- API는 결제 시작·완료와 `charge-options`의 `methods`다. 운영 변경은 이슈가 적은 기존 파일, `PointMapper.xml`의 원장 SQL과 의존성의 생성 잠금 파일을 포함한다. 결제에 필요한 새 서비스·타입·매퍼와 테스트는 도메인 패키지에 둔다. 기존 충전 팝업과 화면 스타일을 재사용한다.

## 테스트 시나리오

### 정상

- [x] [정상] `chargeOptions` — should offer only KAKAOPAY and preserve free charge when only the KakaoPay channel is configured
- [x] [정상] `startPayment` — should return a 32-character payment ID after registering 5000 won when a member starts a valid KakaoPay payment
- [x] [정상] `completePayment` — should credit the balance and link exactly one CHARGE entry when the gateway reports a matching paid transaction
- [x] [정상] `PointChargeModal` — should open KakaoPay with the started payment and close with the updated balance when confirmation credits the payment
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
| 5. 포트원에서 5,000 PAID → 완료 200 CREDITED, 잔액 +5,000, 연결된 CHARGE 한 줄. 재호출해도 그대로 | 테스트 | `completePayment`의 정상 지급과 동일 결제 재호출. 5,000은 예시값이다. |
| 6. 방어 전 동일 결제 완료 100건 동시 → 원장 줄 수·보유 포인트를 PR 본문에 기록 | PR 본문 | 아래 `## 방어 전후 재현`에 방어 전 코드와 실행 명령, 응답별 수, 원장 수·잔액을 기록한다. PR이 만들어질 때 본문 방어 전 칸으로 옮긴다. |
| 7. 방어 후 동일 결제 완료 100건 → 전부 200, 원장 한 줄, 잔액 +5,000. DB가 지급 중복 거절, 무료 충전 여러 줄 허용 | 테스트 | `completePayment`의 두 앱 100건 시나리오, `chargePaymentLedger`의 중복 INSERT 거절 및 결제 참조가 NULL인 무료 충전 복수 허용 시나리오. |
| 8. 금액 100·LIVE 채널·확정 시 한도 초과 → 지급 없음, REJECTING, MISMATCH/LIMIT, credited_at 없음 | 테스트 | `completePayment`의 불일치와 상한 시나리오에서 응답·DB 사유·시각·원장·잔액·ERROR 로그를 확인한다. 금액 일치의 양쪽 4,999/5,001과 이슈 예시 100을 확인한다. 5,000 일치는 AC5다. 보유 상한은 5,000 확정 전 보유 994,900/995,000/995,100을 검사한다. |
| 9. 게이트웨이 준비 중·404·조회 실패 → 200 READY, 변경 없음 | 테스트 | `completePayment`의 READY/PENDING·404·조회 실패 시나리오에서 결제 행과 원장·잔액이 유지되는지 확인한다. |
| 10. 다른 회원 결제 번호 → 404 PAYMENT_NOT_FOUND, 게이트웨이 호출 없음 | 테스트 | `completePayment`의 다른 회원·모르는 결제 번호 시나리오. |
| 11. 결제 팝업 성공 → 닫힘과 잔액 반영. SDK 오류 → 실패 문구. 늦음 → 확인 안내와 3초 간격 최대 5회 재확인 | 테스트 | `PointChargeModal`의 성공·SDK 오류·대기 표시와 `confirmPointPayment`의 간격·횟수·마지막 재시도 성공 시나리오. 오류 문구는 “결제가 완료되지 않았습니다. 다시 시도해 주세요”, 확인 중 문구는 “결제를 확인하고 있습니다. 확인되면 포인트가 들어옵니다”다. |
| 12. 모바일 복귀 → 주소 정리, 같은 완료 규칙, 보유 포인트 위 결과. code → 실패 문구 | 테스트 | `MyPointsPage`의 모바일 즉시 성공·대기 후 성공·오류 복귀 시나리오. |
| 수동. 카카오페이 테스트 채널로 1,000 결제 → 잔액 +1,000, 포트원 콘솔의 같은 결제 번호 | 수동 확인 | 아래 `## 실제 카카오페이 테스트 결제`. 화면 자동 테스트는 결제창 SDK 응답을 목(테스트에서 사용하는 가짜 대체물)으로, 서버 자동 테스트는 `PaymentGateway`를 가짜로 바꾼다. |

**커버리지:** AC 12개 + 수동 1개 / 시나리오 35개 / 검증 방법이 없는 AC 0개 / 테스트 아닌 확인 2개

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
