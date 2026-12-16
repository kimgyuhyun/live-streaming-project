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

두 결제사의 실제 테스트 결제·취소와 콘솔 확인은 채널 키 미설정으로 보류하기로 승인했다(2026-12-16).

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-16). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 세 채널 키가 있으면 카카오페이·토스페이먼츠·나이스페이먼츠 순서, 토스 키가 비면 카카오페이·나이스페이먼츠 순서

✅ 충족
- 테스트: `listsAllConfiguredChannels`, `omitsEmptyTossPaymentsChannel` (`PointPaymentIntegrationTest.java:225`, `:237`).
- 구현: `PointController.java:28–50`, `PaymentMethod.java:7–16`, `application.yml:49–51`, `compose.yml:17–19`.
- 근거: 테스트가 채널 키를 바꿔 실제 조회 엔드포인트를 호출하고 응답 배열의 값·순서·길이를 함께 단언한다. 컨트롤러는 설정값으로 맵을 구성하고 공백이 아닌 키의 수단을 enum 선언 순으로 반환한다. 1개 응답과 0개 응답은 기존 테스트 `:250`과 `:260`에도 있다.

### AC 2 — 회원이 두 신규 수단으로 각각 5,000원을 시작하면 201, 선택한 채널 키, 저장된 결제수단을 확인

✅ 충족
- 테스트: `startsWithSelectedProvider` (`PointPaymentIntegrationTest.java:275–285`).
- 구현: `PaymentController.java:29–39`, `PaymentService.java:52–72`, `ChargePaymentMapper.xml:7`.
- 근거: 두 수단에 각각 5,000원 시작 요청을 보내고 HTTP 201과 서로 다른 채널 키를 단언한다. 각 응답의 결제 ID로 DB 행을 읽어 `METHOD`를 비교한다. 서비스는 요청의 수단을 결제 행에 쓰고 같은 수단의 키를 응답에 넣는다. 5,000원은 예시값이며 기존 금액 경계 테스트는 `:310`과 `:320`에 있다.

### AC 3 — 팝업에서 두 신규 수단을 각각 선택해 제출하면 해당 채널 키와 결제 방식으로 결제창 호출

✅ 충족
- 테스트: 두 카드 결제창 테스트와 공통 단언 (`PointChargeModal.test.tsx:217–242`).
- 구현: `PointChargeModal.tsx:41–54`, `:96–103`, `:132–136`, `:219–225`.
- 근거: 테스트가 각 라디오 버튼을 직접 선택하고 제출해 시작 요청의 수단, SDK 호출 1회, 시작 응답에 넣은 서로 다른 채널 키와 고정 기대값 `CARD`를 단언한다. 컴포넌트는 선택 수단으로 시작 API를 부르고 응답 키와 선택 수단에 맞는 `payMethod`를 SDK에 전달한다.

### AC 4 — 채널 키가 빈 결제사는 팝업에 표시되지 않음

✅ 충족
- 테스트: 빈 토스 키의 조회 응답 (`PointPaymentIntegrationTest.java:237–245`), 토스·나이스 옵션의 부재를 각각 확인하는 화면 테스트 (`PointChargeModal.test.tsx:245–258`).
- 구현: `PaymentMethod.java:10–16`, `PointController.java:37–50`, `PointChargeModal.tsx:81–90`, `:219–225`.
- 근거: 서버는 같은 공백 판정을 모든 수단에 적용한다. 화면은 응답 목록만 순회한다. 화면 테스트는 각 응답에서 제공한 수단이 표시될 때까지 기다린 뒤 목록에서 빠진 수단이 보이지 않는지 확인한다.

### AC 5 — 신규 수단별 5,000원 결제를 PAID로 완료한 뒤 취소하면 결제별 원장 2행과 보유 포인트 복구

✅ 충족
- 테스트: `creditsAndCancelsEachNewProvider` (`PointPaymentIntegrationTest.java:436–460`, 취소 원장 조회 `:1551–1555)).
- 구현: `PaymentController.java:42–54`, `PaymentService.java:87–104`, `:160`, `:184`, `:224–225`, `PaymentSettlement.java:41–57`, `:73–97`.
- 근거: 포트원 경계에서 `PAID`와 `SUCCEEDED`를 공급하고 두 수단 각각에 시작·완료·취소 HTTP 요청을 보낸다. 회원의 응답 보유 포인트 2,000 → 7,000 → 2,000, 최종 DB 보유 포인트 2,000, 각 결제 ID의 `CHARGE` +5,000 한 줄과 `CHARGE_CANCEL` −5,000 한 줄, 해당 ID의 전체 원장 2건을 단언한다. 공통 확정·취소 경로는 상태 선점 뒤 해당 금액을 계정에 반영하고 같은 결제 ID로 원장을 남긴다.
- 변이 검사: 전체 원장 건수 기대값을 2에서 3으로 바꾸자 목표 테스트 1개가 `:459`에서 `expected: 3 / but was: 2`로 실패했다. 테스트 파일을 원복하고 전체 결제 통합 테스트 65개를 다시 실행해 통과했다.

### AC 6 — 두 포트원 테스트 채널에서 각각 1,000원 결제·취소, 보유 포인트 복구 및 콘솔 표시 확인

⚠️ 부분 충족
- 근거: `수동 확인 기록`(`:89–96`)에 절차와 두 결제사의 미실행 사유가 있다. 로컬 테스트 채널 키가 모두 비어 있어 테스트 채널 결제창, 포트원 취소 응답, 콘솔 결제·취소 표시는 확인 안 함.
- 확인 명령: `rg -n '^## (수동 확인 기록|AC 검증)' docs/result/scenarios/issue-137.md`가 `89:## 수동 확인 기록`을 반환했다. UTF-8 본문에서 두 결제사 모두 `확인 안 함`을 확인했다.

### 요약

AC 6개 중 ✅ 5 / ⚠️ 1 / ❌ 0. 자동 AC 5개 충족. 수동 AC는 채널 키 미설정으로 실행 보류.

### 추가 시나리오 제안

- [ ] [수동] 두 포트원 V2 일반 카드 테스트 채널을 사용할 수 있을 때, 결제사별로 1,000원 충전과 전액 취소를 수행하고 보유 포인트 변화와 콘솔의 결제·취소 표시를 각각 기록한다.

### 가짜 테스트

AC를 맡은 테스트에서 발견하지 않았다. 팝업 테스트는 SDK 호출의 입력을 검증하고, 서버 테스트는 가짜 게이트웨이 응답 이후의 HTTP 결과와 DB 상태를 검증한다.

### 실행한 명령

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` 및 `Get-Content -Encoding UTF8 docs/result/scenarios/issue-137.md` — 검증 절차, AC 대조표와 수동 기록 확인.
2. `git status --short --branch`, `git diff --name-only main...HEAD`, `git rev-parse --short HEAD` — 변경 없는 이슈 브랜치, 변경 파일 10개, Green `dce2368` 확인.
3. `rg` 및 `Get-Content -Encoding UTF8` — 시나리오 작성 규칙의 ②, 하네스의 테스트 명령, 변경 테스트와 구현의 주요 경로, PRD D7·D8, 환경 설정 연결 확인.
4. `docker compose ps` — 샌드박스에서 Docker 엔진 파이프 접근 거부. 아래 Gradle 검사는 Docker에 접근 가능한 실행으로 수행.
5. `backend/gradlew.bat test --tests '*PointPaymentIntegrationTest*creditsAndCancelsEachNewProvider' --console=plain` (JDK 21) — 원장 건수 기대값을 변이한 목표 테스트 1개 실패, 종료 코드 1. 테스트 보고서의 실패 위치와 기대값·실제값 확인 후 원복.
6. `npm test -- --run src/components/PointChargeModal.test.tsx` — 프런트엔드에서 Gradle 검사와 병렬 실행, 25개 통과.
7. `backend/gradlew.bat test --tests '*PointPaymentIntegrationTest*' --console=plain` (JDK 21) — 원복 후 빌드 성공. `rg -n -m 1 '^<testsuite' backend/build/test-results/test -g '*PointPaymentIntegrationTest*.xml'` 결과 합계 65개, 실패·오류·건너뜀 0개.
8. `git diff --exit-code -- backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java` — 차이 없음, 종료 코드 0.
9. `rg -n '^## (수동 확인 기록|AC 검증)' docs/result/scenarios/issue-137.md` — 기존 수동 기록 89행 확인.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-16). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 신규 두 결제수단을 기존 충전 방법 조회 응답에 추가 — `backend/src/main/java/com/livestream/donation/PointController.java`, `backend/src/main/java/com/livestream/donation/PaymentMethod.java`
- ✅ 결제 시작 시 선택한 수단의 채널 키 사용 — `backend/src/main/java/com/livestream/donation/PaymentService.java`
- ✅ 신규 채널 키 두 개의 설정 연결 — `.env.example`, `compose.yml`, `backend/src/main/resources/application.yml`
- ✅ 충전 팝업의 수단 선택과 일반 카드 결제창 호출 — `frontend/src/components/PointChargeModal.tsx`
- ✅ 기존 테스트 파일에 신규 수단 시나리오 추가 — `backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java`, `frontend/src/components/PointChargeModal.test.tsx`

저장 구조와 새 API가 추가되지 않았다. 기존 테스트 파일 두 곳의 diff에는 추가 줄만 있다. 트래픽 경로·장치 변경은 발견하지 않았다.

### 정확성 및 트랜잭션 확인

- 조회는 열거형 순서를 따르고 공백 키를 제외한다. 시작은 선택한 수단의 가용성과 상점 ID를 검사한 뒤 기존 매퍼에 그 수단을 전달하고 같은 수단의 채널 키를 응답한다. 금액과 결제수단을 함께 기록하는 기존 요청 지문도 유지된다. 근거는 `PaymentMethod.java:10`, `PaymentService.java:59`, `StartPaymentRequest.java:18`, `ChargePaymentMapper.xml:5`다.
- 신규 두 수단의 결제창 요청은 서버에서 받은 채널 키와 `CARD`를 쓰고, 모바일 복귀 주소를 전달한다. PC 창 유형의 생략은 설치된 브라우저 SDK 0.2.2 타입과 일치한다. [포트원 토스페이먼츠 V2 연동 가이드](https://developers.portone.io/opi/ko/integration/pg/v2/tosspayments), [포트원 나이스정보통신 V2 연동 가이드](https://developers.portone.io/opi/ko/integration/pg/v2/nice-v2)
- D5~D8의 공통 경로를 두 신규 수단도 탄다. 완료와 취소는 소유자를 확인한다. 결제 행 조건부 갱신, 포인트 변경, 원장 기록의 트랜잭션 경계와 결제별 원장 유니크 색인은 그대로 적용된다. 취소 거절은 포인트 보류를 해제하고 결과 미확정은 재확인에 맡긴다. 근거는 `PaymentService.java:88`, `PaymentService.java:224`, `PaymentService.java:275`, `PaymentSettlement.java:26`, `PaymentSettlement.java:62`, `PaymentSettlement.java:73`, `V27__hold_points_for_charge_cancellation.sql:7`이다.

### 🟡 1 — 조회와 결제 시작이 결제수단별 채널 설정을 각각 조립한다

- 위치 — `backend/src/main/java/com/livestream/donation/PointController.java:28`, `backend/src/main/java/com/livestream/donation/PaymentService.java:41`
- 근거 — 새 채널 키와 열거값의 연결이 두 생성자에 동일하게 들어갔다. 현재 값은 일치한다. 새 수단을 추가할 때 한쪽 연결이 빠지면 조회에 표시된 수단과 시작 시 허용하는 수단이 달라질 수 있다. `docs/conventions.md`의 백엔드 패키지 규칙은 컨트롤러에 HTTP 입출력, 서비스에 규칙을 둔다.
- 바꿀 방향 — 결제수단별 채널 키 연결을 결제 서비스에 두고 조회 컨트롤러는 서비스에서 가용 수단 목록을 받는다. 조회와 시작의 기존 응답 조건을 유지한다.

**요약** — `🔴 0 / 🟡 1 / ⚪ 0 · 범위 ❌ 0`

**판단하지 않은 것**

- 두 결제사의 실채널 사용 가능 여부와 D7에 대한 실제 취소 응답은 확인 안 함. 로컬 채널 키가 없어 보류한 수동 AC에 해당한다. 실제 응답이 나오면 그때 중단 조건을 대조할 수 있다.
- AC 충족은 앞 절의 판정을 따른다. 비밀값·의존성 취약점은 보안 점검 범위다.

**실행한 명령 목록**

1. `Get-Content -Raw -Encoding UTF8 C:/tdd-harness/agents/code-reviewer.md`와 `Get-Content -Raw -Encoding UTF8 .claude/harness.json` — 리뷰 절차와 운영·생성 파일 범위 확인.
2. `git status --short --branch`, `git rev-parse --short HEAD`, `git diff main...HEAD --stat` — 이슈 브랜치 Green `dce2368`, 변경 파일 10개, AC 검증 기록이 추가된 시나리오 작업본 확인.
3. `rg -n '^## ' docs/result/scenarios/issue-137.md`, `rg -n '^## |^### ' docs/result/prd/donation.md`, `rg -n '^## |^### ' docs/conventions.md`와 `Get-Content -Encoding UTF8`의 절별 읽기 — 시그니처, 위험, D5~D8, 결제 충전 결정과 트래픽·계층 규칙 확인.
4. `git diff main...HEAD -- <운영 파일 경로>` — 자바 세 곳, 충전 팝업과 설정 세 곳의 변경 확인. `git diff --diff-filter=M --unified=0 main...HEAD -- backend/src/test frontend/src/components/PointChargeModal.test.tsx` — 기존 테스트의 삭제나 기대값 변경 없음. `rg -n '^## |^### ' docs/design.md`와 `Get-Content -Encoding UTF8 docs/design.md`로 화면 규칙 대조.
5. 포트원 공식 문서 검색과 본문 확인 — 두 PG의 V2 일반 카드 호출, 토스페이먼츠 결제 번호와 창 설정, 브라우저 요청의 PC·모바일 창 설정 확인.
6. `git diff --name-status main...HEAD`, `git diff --check main...HEAD` — 새 저장 구조·API 구현 파일이나 의존성 변경이 없고 커밋 차이의 공백 오류 없음.
7. `rg -n` 및 `Get-Content -Encoding UTF8` — 운영 호출부와 공통 완료·취소 경로, 매퍼·DB 제약, 고정 SDK 0.2.2의 요청 타입, 시나리오 문서 하단 확인. 컨트롤러 경로를 처음 잘못 지정한 검색은 `PaymentController.java`를 찾아 확인했다.

테스트와 결제·취소 호출은 실행하지 않았다.

## 리팩터

- `PaymentMethod`, `PaymentService`, `PointController`, `PointChargeModal`에서 중복, 네이밍, 책임, 복잡도, 컨벤션을 점검했다. 가용성 규칙은 `PaymentMethod.available`을 함께 쓰고 채널 키 연결만 두 생성자에 있다. 현 시점에 서비스 의존성을 추가할 실익이 작아 구조 변경을 제안하지 않는다.
- 기준선은 독립 AC 검증에서 원장 테스트 변이 원복 후 통과한 결제 통합 테스트 65개와 팝업 테스트 25개다.

## 보안 점검

- 🔴 즉시 수정 필요 0건, 🟡 권장 수정 0건. Gradle의 `compileJava`·`compileTestJava`와 프런트엔드 `tsc -b`가 통과했다. `npm audit`과 Trivy 0.70.0 감사 명령은 종료 코드 0이었고, Trivy는 예외 적용 후 `gradle.lockfile`에서 0건을 보고했다.
- ⚪ 기존 예외 6건. `backend/.trivyignore.yaml`의 2027-03-10 재검토 대상이며, XSLT 뷰·SSE 뷰 프래그먼트·HTML 바인딩 오류 렌더링·Log4j JSON 직렬화 경로 부재와 Testcontainers 전용 의존성 범위가 수용 근거다.
- 포트원 신규 키는 `.env.example`에서 빈 값이며 서버 설정에 연결된다. 브라우저에는 결제창에 필요한 채널 키를 시작 응답으로 전달한다. 브랜치에서 `.env` 파일 추적, 비밀값의 클라이언트 공개 접두사, 자격증명·결제 요청의 신규 로그는 발견하지 않았다.
- 결제 시작은 기존 회원 인증과 입력 검증을 지나 선택한 수단의 가용성과 금액을 검사한다. 완료와 취소는 결제 소유자를 확인하고, 포인트와 원장 반영은 기존 상태 선점과 트랜잭션을 사용한다. 실제 PG 응답의 D7 분류 대조는 수동 확인에 남았다.
- 전체 검증에서 백엔드 1,139개와 프런트엔드 426개 테스트가 통과했다. 프런트엔드 린트는 `OverlayTtsPage.tsx`와 `MyPointsPage.tsx`에서 경고 3건을, Vite 빌드는 번들 크기 경고 1건을 출력했다. perf lint 위반은 0건이다. Playwright 설정이 없어 E2E는 실행하지 않았다.
- 전체 검증: {verify} 통과, 코드 지문 33f817436931a47f02a5a569a33f03c61e7c38db

## 🟡 처리

- 코드 리뷰 🟡 1: 버림 — 조회와 결제 시작은 `PaymentMethod.available`의 가용성 판정을 공유한다. 채널 키 연결 두 곳을 합치는 구조 변경은 이번 이슈에서 생략하고 지적을 종결하기로 승인했다(2026-12-16).
