# 이슈 #137 — 토스페이먼츠·나이스페이먼츠로도 충전하고 취소한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/137
> PRD: `docs/result/prd/donation.md`
> 상태: Green 완료

## 시그니처

### 관련 ADR

- D5의 결제 행에 수단과 하이픈 없는 결제 번호 32자를 저장한다. D6의 결제 확정과 D7의 전액 취소를 두 수단에도 적용하고, D8의 결제별 원장 대조 기준을 사용한다.
- 포트원 브라우저 SDK(브라우저에서 결제창을 호출하는 라이브러리) 버전은 `@portone/browser-sdk` 0.2.2다. [이슈의 공식 문서 확인 기록](https://github.com/kimgyuhyun/live-streaming-project/issues/137#issuecomment-7760285908)

### 타입

- `PaymentMethod`는 `KAKAOPAY`, `TOSSPAYMENTS`, `NICEPAYMENTS`다. 내부 `PaymentMethod.available(String apiSecret, Map<PaymentMethod, String> channelKeys): List<PaymentMethod>`는 이 순서로 공백이 아닌 키가 설정된 수단을 반환한다. API 비밀 값이 비어 있으면 빈 목록을 반환한다.
- `GET /api/me/points/charge-options`는 `{ methods: PaymentMethod[], freeCharge: boolean }`를 반환한다.
- `POST /api/me/points/payments`는 `Idempotency-Key`(같은 결제 요청을 식별하는 키)와 `{ amount: number, method: PaymentMethod }`를 받는다. `PaymentService.start(long memberId, StartPaymentRequest request): StartPaymentResponse`는 선택한 수단의 채널 키를 사용한다. HTTP 201 응답은 `{ paymentId: string, amount: number, orderName: string, storeId: string, channelKey: string }`이다.
- 완료·취소 계약은 기존 `POST /api/me/points/payments/{paymentId}/complete`와 `POST /api/me/points/payments/{paymentId}/cancel`을 따른다. 취소 요청은 `Idempotency-Key`를 받는다. 성공 응답은 HTTP 200과 결제 상태·금액·보유 포인트를 반환한다.
- 화면의 `ChargeMethod`는 `'FREE' | PaymentMethod`다. 내부 `openPayment(payment: StartPaymentResponse, method: PaymentMethod, signal: AbortSignal): Promise<boolean | null>`은 시작 응답의 채널 키와 선택한 수단에 맞는 `payMethod`를 사용한다. 카카오페이는 `EASY_PAY`, 신규 두 수단의 일반 카드 결제는 `CARD`다. 신규 수단의 PC 창은 SDK 기본 유형을 따르고 모바일은 리디렉션(결제 과정에서 페이지를 이동하고 복귀하는 방식)으로 `/me/points`에 돌아온다. 함수 결과는 결제창 오류 코드 유무 또는 리디렉션 시 `null`이다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 시작할 수 없는 결제수단 | `PAYMENT_METHOD_UNAVAILABLE` | 400 |

### 컴포넌트 Props

`PointChargeModal`은 기존 `balance: number`, `onClose: () => void`, `onCharged: (balance: number) => void`를 받는다.

### 이 이슈에서 만들지 않는 것

실결제, 부분 취소, 정기결제.

## 범위 확인

- 저장 구조 변경 없음. 기존 결제수단 값과 결제 행을 사용한다.
- 새 API 없음. 충전 방법 조회와 기존 결제 시작·완료·취소를 사용한다.
- 기존 포트원 설정을 읽는 `PointController`·`PaymentMethod`·`PaymentService`, `application.yml`·`compose.yml`·`.env.example`, 결제창 호출이 있는 `PointChargeModal.tsx`와 테스트가 범위다. 두 신규 설정 키 이름은 `PORTONE_TOSSPAYMENTS_CHANNEL_KEY`, `PORTONE_NICEPAYMENTS_CHANNEL_KEY`다.
- 실제 취소 응답이 D7 분류 표와 다르면 응답의 상태·오류 코드만 기록하고 진행을 멈춘다.

## 테스트 시나리오

### 정상

- [x] [정상] `chargeOptions` — should list KakaoPay then TossPayments then NicePayments when all three channel keys are configured
- [x] [정상] `startPayment` — should return 201 with the selected channel key and persist the selected method when starting a 5000 won payment with each new provider
- [x] [정상] `PointChargeModal` — should open the TossPayments card window with the returned channel key when the member selects TossPayments and submits
- [x] [정상] `PointChargeModal` — should open the NicePayments card window with the returned channel key when the member selects NicePayments and submits
- [x] [정상] `complete` — should record one 5000 point charge and one minus 5000 point cancellation per payment and restore the starting balance when each new provider is paid and then cancelled

### 경계

- [x] [경계] `chargeOptions` — should list only KakaoPay then NicePayments when the TossPayments channel key is empty
- [x] [경계] `PointChargeModal` — should show NicePayments and hide TossPayments when charge options exclude TossPayments
- [x] [경계] `PointChargeModal` — should show TossPayments and hide NicePayments when charge options exclude NicePayments

### 예외

신규 오류 없음. 시작에서 미설정 수단을 거절하는 기존 계약은 `PointPaymentIntegrationTest`에서 확인한다.

## 기존 구현으로 이미 동작하는 시나리오

없음. 결제 확정·취소 처리는 기존 구현을 지나지만 신규 수단으로 결제 시작부터 잇는 시나리오는 현재 결제 시작에서 거절된다.

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 키 셋이면 카카오페이·토스페이먼츠·나이스페이먼츠 순서, 토스페이먼츠 키가 비면 카카오페이·나이스페이먼츠 순서 | 테스트 | `chargeOptions`의 정상·경계 2개에서 응답 배열의 순서와 길이를 확인한다. 뺀 경계는 0개·1개 응답이며 기존 `PointPaymentIntegrationTest.java:225`와 `:235`가 확인한다. |
| 회원이 두 수단 각각으로 5,000원을 시작하면 201, 선택한 채널 키, 저장된 수단 | 테스트 | `startPayment`에서 수단별로 세 조건을 확인한다. 5,000원은 예시값이며 금액 한도의 경계는 기존 결제 테스트에 있다. |
| 두 수단을 골라 충전하면 각각의 채널 키와 결제 방식으로 결제창을 호출 | 테스트 | `PointChargeModal`의 정상 2개에서 각 수단을 선택해 제출하고, 선택값으로 시작을 요청하며 그 응답 키와 `CARD`로 결제창을 호출하는지 확인한다. |
| 키가 비어 있는 결제사는 팝업에 표시되지 않음 | 테스트 | `chargeOptions`의 경계에서 빈 키가 응답에서 빠지는지 확인한다. `PointChargeModal`의 경계 2개에서 한 신규 수단만 있는 응답마다 제공된 수단은 보이고 빠진 수단은 보이지 않는지 확인한다. |
| 두 수단의 5,000원 결제가 각각 PAID일 때 완료 후 취소하면 결제별 CHARGE +5,000과 CHARGE_CANCEL −5,000이 한 줄씩 생기고 보유 포인트 복구 | 테스트 | `complete`에서 회원의 시작 보유 포인트를 기록하고 두 수단 각각 시작·완료·취소 API를 호출한다. 포트원 가짜 응답은 `PAID`·`SUCCEEDED`를 사용한다. 완료 후 증가 및 취소 후 원래 보유 포인트, 결제별 원장 종류·부호·행 수를 확인한다. 5,000원은 예시값이며 취소 기한과 보유 포인트 경계는 기존 취소 테스트가 확인한다. |
| 로컬 도커에서 두 테스트 채널로 각각 1,000원 결제·취소 시 보유 포인트 복구, 포트원 콘솔에 결제·취소 표시 | 수동 확인 | `수동 확인 기록`. 자동 테스트는 SDK 호출과 서버의 처리를 확인한다. 결제사 화면, 포트원 실제 테스트 응답 및 콘솔 표시는 테스트 채널에서 확인한다. |

**커버리지** — AC 6개 / 시나리오 8개 / 미커버 0개 / 테스트 아닌 확인 1개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 같은 결제의 완료 또는 취소가 겹쳐 같은 종류의 원장 행이 중복됨 | 이미 막힘 | 충전 상태 선점과 원장 기록 `PaymentSettlement.java:36`, 취소 상태 선점 `PaymentSettlement.java:73`, 결제별 종류 유니크 색인 `V27__hold_points_for_charge_cancellation.sql:7` |
| 결제사가 응답하지 않거나 취소를 거절했을 때 포인트를 잘못 차감함 | 이미 막힘 | `PaymentService.java:210`의 D7 상태 분류. 새로운 취소 응답이 발견되면 범위 확인의 중단 조건을 적용한다. |
| 남의 결제를 완료하거나 취소함 | 이미 막힘 | `PaymentService.java:261`의 소유자 확인 |
| 키가 빈 수단으로 화면을 거치지 않고 결제 시작을 요청함 | 이미 막힘 | `PaymentService.java:50`의 시작 가용성 검사, `PointPaymentIntegrationTest.java:349`의 미설정 수단 직접 호출 테스트. 각 신규 수단도 해당 수단의 키로 가용성을 판단한다. |

## 수동 확인 기록

두 포트원 V2 신모듈의 일반 카드 테스트 채널과 격리된 로컬 도커 환경에서 진행한다. 각 수단을 골라 1,000원을 결제하고, 보유 포인트가 1,000 늘고 콘솔에 결제 건이 표시되는지 본다. 내 포인트의 충전 내역에서 해당 건을 전액 취소하고, 보유 포인트가 처음으로 돌아오고 콘솔에 취소가 표시되는지 본다. 나이스페이먼츠 테스트 환경은 일시 출금이 발생할 수 있다.

| 결제사 | 결과 | 근거 |
| --- | --- | --- |
| 토스페이먼츠 | 확인 안 함 | 로컬 채널 키 미설정. 프로젝트 계정의 콘솔에서 채널 생성과 결제·취소를 실행하지 않음. |
| 나이스페이먼츠 | 확인 안 함 | 로컬 채널 키 미설정. 프로젝트 계정의 콘솔에서 채널 생성과 결제·취소를 실행하지 않음. |

## Red 기록

- Gradle 종료 코드 1. 신규 4개 중 충전 방법 조회 2개는 응답이 카카오페이 한 개라 실패했다. 결제 시작 1개와 완료·취소 연동 1개는 신규 결제 시작에서 201 대신 400을 받아 실패했다.
- Vitest 종료 코드 1. 신규 4개는 결제 창 호출 및 빈 키 숨김의 전제로 필요한 신규 결제사 옵션이 화면에 없어 실패했다. 기존 21개는 통과했다.
- 새 stub 없음. 기존 HTTP 엔드포인트와 팝업이 컴파일되고 테스트가 해당 동작까지 도달했다.

### 기존 구현으로 통과

없음

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

- `should record one 5000 point charge and one minus 5000 point cancellation per payment and restore the starting balance when each new provider is paid and then cancelled` — 결제별 전체 행 수를 `CHARGE` 전용 집계에 기대던 단언을 전체 행 집계로 고쳤다. 종류별 건수와 금액 단언을 유지했다. 구현을 분리하고 재실행하니 신규 결제 시작이 201 대신 400을 반환해 실패했다.

## Green 기록

- 이슈 테스트 시나리오 8개 통과. `PointPaymentIntegrationTest` 65개, `PointChargeModal.test.tsx` 25개 통과.
- 인접 회귀 검사에서 후원 백엔드 패키지 345개, 프런트엔드 컴포넌트 108개 통과. TypeScript 검사와 `.env.example`을 사용하는 Compose 설정 검증 통과.
- 커버리지 명령 미설정. 포트원 실제 테스트 채널에서의 수동 확인은 위 기록과 같이 미실행.
