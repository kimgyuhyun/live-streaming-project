# 이슈 #131 — 결제하고 창을 닫아도 포인트가 들어온다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/131
> PRD: `docs/result/prd/donation.md`
> 상태: 보안 점검 완료

## 시그니처

### 관련 ADR

D5의 조건부 갱신과 원장 유니크(결제별 중복 행 금지)를 재사용한다. D6대로 웹훅(결제 상태가 바뀔 때 받는 요청)과 재확인 작업을 기존 결제 확정 경로에 연결한다. 조회는 DB 트랜잭션 밖에서 한다.

| 진입점 | 입력과 결과 |
| --- | --- |
| `PortOneWebhookController.receive(HttpServletRequest)` | `POST /api/webhooks/portone`. 인증 없이 원문과 PortOne 서명 헤더를 받는다. 검증된 결제 이벤트에서는 결제 번호를 사용한다. 처리 또는 무시한 이벤트는 200 |
| `PaymentService.confirm(String paymentId)` | `Optional<GatewayPayment.Status>`. 게이트웨이(결제사 조회를 맡는 어댑터) 404이면 empty, 실패나 알 수 없는 상태면 `PaymentGatewayException`. 화면 완료는 기존 응답 형식과 실패 처리 유지 |
| `ChargePaymentRechecker.recheck(LocalDateTime now)` | 반환값 없음. Oracle의 결제 시간 기준으로 대상을 고르고 Redis의 55초 잠금을 얻은 인스턴스가 조회한다. `recheck(LocalDateTime, LongSupplier)`는 회차 제한 시간을 단조 시계로 받는다. |
| `ChargePaymentMapper.findRecheckCandidates(LocalDateTime now)` | `List<RecheckCandidate>`. `RecheckCandidate`는 결제 번호와 생성 시각을 갖는다. |
| `ChargePaymentMapper.markRechecked(String paymentId, LocalDateTime checkedAt)` | 반환값 없음. 재확인 작업이 남긴 마지막 조회 시각을 갱신한다. |
| `ChargePaymentMapper.expireReady(String paymentId, LocalDateTime checkedAt)` | `int`. 현재 상태가 READY이고 마지막 조회 시각이 이 회차와 일치하는 행을 EXPIRED로 변경한다. |

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 서명·헤더·서명 시각 검증 실패 | WEBHOOK_SIGNATURE_INVALID | 400 |
| 게이트웨이 조회 실패·시간 초과·알 수 없는 상태 | PAYMENT_GATEWAY_UNAVAILABLE | 503 |
| 64 KiB를 넘는 본문 | | 413 |

## 범위 확인

- API: `POST /api/webhooks/portone` 한 경로. `SecurityConfig`와 `OriginValidationFilter`의 예외는 이 경로의 POST 하나에 둔다.
- 저장 구조: `charge-payment:recheck:lock` Redis 키와 `charge_payment(status, last_checked_at)` 색인을 추가한다. 기존 결제 테이블의 `last_checked_at`을 사용한다.
- 명시된 기존 파일 `SecurityConfig`, `OriginValidationFilter`, `infra/nginx/nginx.conf`, `NginxRateLimitTest`, `application.yml`, `compose.yml`, `.env.example`에 더해, AC에 필요한 접점인 `ErrorCode`, `PaymentService`, `ChargePaymentMapper`와 해당 XML을 수정한다.
- READY·FAILED·EXPIRED만 재확인한다. REJECTING은 #132, CANCELLING과 풀어 준 CREDITED는 #134에서 다룬다. 실제 테스트 결제와 웹훅 설정은 수동 확인으로 둔다.

## 테스트 시나리오

### 정상

- [x] [정상] `receive` — should credit a ready payment when a signed paid webhook arrives without completing on screen
- [x] [정상] `receive` — should leave points unchanged when the signed paid webhook lookup is ready
- [x] [정상] `receive` — should acknowledge unknown payment ids and non-payment events without a gateway lookup
- [x] [정상] `receive` — should credit an expired payment when a signed paid webhook arrives
- [x] [정상] `recheck` — should credit ready payments from two minutes old and skip younger payments
- [x] [정상] `recheck` — should expire ready payments from thirty minutes old when the gateway is ready or returns not found
- [x] [정상] `recheck` — should preserve pending and unavailable ready payments until twenty-four hours and log their expiry
- [x] [정상] `recheck` — should fail an externally cancelled payment and log the transition only once across rechecks
- [x] [정상] `recheck` — should credit expired and failed payments checked at least one hour ago within their first day

### 경계

- [x] [경계] `receive` — should credit only once when fifty completions and fifty webhooks race for the same payment
- [x] [경계] `receive` — should accept a signed webhook up to sixty-four kibibytes and reject a larger body
- [x] [경계] `recheck` — should let only one of two instances holding the same Redis lock round query the gateway
- [x] [경계] `recheck` — should query at most one hundred candidates in groups of ten with ready and least recently checked payments first
- [x] [경계] `recheck` — should stop starting new lookups when the round reaches forty-five seconds
- [x] [경계] `recheck` — should skip the gateway lookup when a latch holds the local payment read until the round clock reaches forty-five seconds
- [x] [경계] `recheck` — should keep the payment ready when a latch pauses the older READY recheck after marking it until its Redis lock expires and another recheck records PENDING
- [x] [경계] `nginx` — should accept fifty webhook posts within one second and still rate limit the general API from that IP

### 예외

- [x] [예외] `receive` — should reject wrong signatures missing headers and stale timestamps without querying the gateway
- [x] [예외] `receive` — should return service unavailable when the gateway lookup fails or reports an unknown status
- [x] [예외] `receive` — should leave session and origin checks in place outside the exact webhook post route

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `receive` — should leave session and origin checks in place outside the exact webhook post route | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:64`, `backend/src/main/java/com/livestream/common/security/OriginValidationFilter.java:45` | 기존 보안 설정 |

## AC 대조

| AC | 확인 방법 | 시나리오 · 근거 |
| --- | --- | --- |
| 1. 올바른 서명, 화면 완료 없이 지급 | 테스트 | should credit a ready payment when a signed paid webhook arrives without completing on screen |
| 2. 잘못된 서명·누락·5분 초과, 조회 안 함 | 테스트 | should reject wrong signatures missing headers and stale timestamps without querying the gateway. 서명 시간 허용치는 고정 버전 SDK에 위임한다. 정확히 300초 검사는 SDK 내부 시스템 시각에 영향을 받아 빼고 허용 직전과 초과를 확인한다. |
| 3. 본문 PAID, 조회 READY면 미지급 | 테스트 | should leave points unchanged when the signed paid webhook lookup is ready |
| 4. 모르는 결제·다른 이벤트 무시, 조회 실패 503 | 테스트 | should acknowledge unknown payment ids and non-payment events without a gateway lookup / should return service unavailable when the gateway lookup fails or reports an unknown status |
| 5. 완료 50 + 알림 50, 원장 1줄 | 테스트 | should credit only once when fifty completions and fifty webhooks race for the same payment |
| 6. 생성 2분 뒤 조회, 1분 결제 제외 | 테스트 | should credit ready payments from two minutes old and skip younger payments. 1분은 예시값이고 2분 직전·정각·직후를 확인한다. |
| 7. 30분 만료, 실패·대기 시 유지, 24시간 만료와 경보 | 테스트 | should expire ready payments from thirty minutes old when the gateway is ready or returns not found / should preserve pending and unavailable ready payments until twenty-four hours and log their expiry. 두 시간 기준 모두 직전·정각·직후를 확인한다. |
| 8. 외부 취소는 FAILED, 반복 조회에도 경보 1회 | 테스트 | should fail an externally cancelled payment and log the transition only once across rechecks |
| 9. 늦은 PAID는 웹훅·재확인 모두 지급 | 테스트 | should credit an expired payment when a signed paid webhook arrives / should credit expired and failed payments checked at least one hour ago within their first day. 재조회 1시간 및 생성 24시간 기준 직전·정각·직후를 확인한다. |
| 10. 인스턴스 둘 중 한 곳만 조회 | 테스트 | should let only one of two instances holding the same Redis lock round query the gateway |
| 11. 1초 내 웹훅 50개 통과, 일반 API 제한 유지 | 테스트 | should accept fifty webhook posts within one second and still rate limit the general API from that IP. 50개는 검증 목표 트래픽이고 일반 API는 기존 한도 초과를 같이 확인한다. |
| 수동. 포트원 테스트 결제 후 창을 닫아도 지급 | 수동 확인 | 아래 수동 확인 절에 절차와 상태 기록 |

**커버리지:** 자동 AC 11개 / 시나리오 20개(리뷰 재현 2개 포함) / 미커버 0개 / 수동 확인 1개.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 서명 검증 경로가 너무 넓게 공개되거나 본문을 제한 없이 읽음 | 시나리오 | 정확한 POST 경로 밖의 세션·출처 검사를 확인하고 64 KiB 직전·정각·초과를 검증한다. |
| 화면 완료와 웹훅이 동시에 같은 결제를 확정 | 시나리오 | 100개 경합에서 한 번만 지급하고 `#130`의 조건부 갱신과 원장 색인을 거친다. |
| 한 회차가 미처리 건을 과다 조회 | 시나리오 | 우선순위와 동시 조회 수, 회차 최대 100건, 45초 뒤 신규 조회 중단을 확인한다. |
| 게이트웨이의 미지원 상태를 정상 수신으로 처리 | 시나리오 | 웹훅은 503을 반환해 재전송을 받는다. |

## 수동 확인

포트원 콘솔의 테스트 웹훅을 ngrok 공개 주소의 `/api/webhooks/portone`로 연결한다. 테스트 결제를 마치고 창을 닫은 뒤 웹훅 응답과 포인트 잔액 및 원장을 확인한다. 실제 포트원 설정·결제·웹훅은 미검증이다.

## Red 기록

`gradlew.bat test --tests '*PortOneRecoveryIntegrationTest*' --tests '*NginxRateLimitTest*'` 종료 1. 전체 35개 중 신규 18개를 수집했다. 신규 중 17개는 미구현 응답·조회·nginx 제한 때문에 실패했고, 기존 구현에서 보호되는 경로 하나는 통과했다.

### 기존 구현으로 통과

- `should leave session and origin checks in place outside the exact webhook post route` — `SecurityConfig.java`와 `OriginValidationFilter.java`.

### 선언했지만 실패 (일반 Red로 처리)

없음.

### Red에서 고친 테스트

- 최초 실행은 중첩 테스트 사이 컨텍스트 종료로 공유 Redis 연결이 지연됐다. 이미 테스트마다 데이터를 정리하므로 `@DirtiesContext`를 제거했고, 요청 경합 테스트는 기존 결제 경합 테스트처럼 고정 스레드 풀을 사용했다. 다시 실행해 Redis 시간 초과 없이 위 기대 실패를 확인했다.

## Green 기록

- Oracle·Redis·nginx 컨테이너에서 `gradlew.bat test --tests '*PortOneRecoveryIntegrationTest*' --tests '*NginxRateLimitTest*'` 종료 0. 신규 시나리오 18개를 포함한 전체 35개 통과.
- 동시 화면 완료 50건과 웹훅 50건에서 HTTP 200 응답 100개, CHARGE 원장 1줄, 잔액 5,000P를 확인했다. 지급 보호는 #130의 조건부 갱신과 원장 유니크 색인을 재사용한다.
- Redis 잠금 실패 시에도 진행하도록 잠시 바꾸자 한 결제에 조회가 2번 발생해 잠금 테스트가 실패했다. 잠금을 복구한 뒤 전체 이슈 테스트에서 조회 1번을 확인했다.
- 재확인 후보 시각은 Oracle의 `SYSTIMESTAMP`를 결제 테이블의 `TIMESTAMP` 기준으로 읽는다. 전용 스케줄러는 기존 시청자 집계와 스레드를 공유하지 않는다.
- `docker compose --env-file .env.example config --quiet` 종료 0. 실제 결제·웹훅과 로컬 `.env` 설정은 미검증이다. 커버리지 명령은 설정되어 있지 않다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-13). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — READY 결제에 서명된 PAID 알림이 오면 완료 API 없이 200과 포인트 지급

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:133`에서 완료 API 호출 없이 서명한 POST를 보내고 200과 해당 결제 조회 1회를 단언한다. `:555`의 공통 단언은 Oracle의 `CREDITED`, 잔액 5,000P, 해당 결제의 `CHARGE` 1줄을 확인한다.
- 구현 `PortOneWebhookController.java:32`에서 원문 서명을 검증한 뒤 결제 ID를 넘긴다. `PaymentService.java:78`에서 조회 결과 `PAID`를 지급 처리로 보내고 `PaymentSettlement.java:24`에서 상태·잔액·원장을 갱신한다.

### AC 2 — 서명 오류·헤더 누락·만료 시 400과 WEBHOOK_SIGNATURE_INVALID, 조회 없음

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:234`에서 서명 후 본문 1바이트 변경, 서명 헤더 없이 전송, 301초 전 서명을 각각 400과 오류 코드로 확인한다(`:511`). 299초 전 서명만 200이고 총 조회는 1회라 거절된 세 건에는 조회가 없었다.
- 구현 `PortOneWebhookController.java:38`, `:52`는 검증을 조회에 앞서 실행하고 검증 예외를 매핑한다. `ErrorCode.java:34`는 이 코드를 400에 연결한다.
- 정확히 300초는 시나리오에 기록된 사유를 인정했다. 고정 버전 SDK 0.24.2의 `WebhookVerifier`는 헤더 세 값 중 하나라도 null이면 거절하고, `WebhookVerifier$Companion.verifyTimestamp`는 내부 시스템 시각에서 300초를 뺀 값보다 이전인 경우만 오래된 서명으로 거절한다. 정각을 제어할 시계 인자가 없으므로 통합 단언은 양옆에 두고 정각 포함 여부는 바이트코드에서 확인했다.

### AC 3 — PAID 알림이어도 실제 조회가 READY이면 200과 미지급

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:146`에서 `Transaction.Paid` 원문에 서명하되 게이트웨이 응답은 `READY`로 설정한다. 200, 조회 1회, `READY` 유지, 잔액과 `CHARGE` 행 0을 단언한다.
- 구현 `PortOneWebhookController.java:38`은 본문에서 ID를 가져오고 `PaymentService.java:82`는 게이트웨이 결과가 `READY`이면 지급을 수행하지 않는다.

### AC 4 — 모르는 결제와 결제가 아닌 이벤트는 200과 상태 유지, 조회 실패는 503

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:160`에서 형식이 맞는 미등록 ID, 형식이 다른 ID, 유효한 서명의 `Unrelated.Event`를 보내 모두 200인지 확인한다. 기존 결제의 상태와 잔액·원장은 유지되고 조회가 없다. `:250`에서는 게이트웨이 오류와 `UNKNOWN` 응답에 대해 503과 `PAYMENT_GATEWAY_UNAVAILABLE`, 상태 유지와 원장 0줄을 확인한다.
- 구현 `PaymentService.java:99`는 로컬 ID를 먼저 확인한다. `PortOneWebhookController.java:38`은 SDK가 읽은 `WebhookTransaction`만 처리하고 로컬 미등록은 200으로, 조회 오류는 503으로 매핑한다. 고정 SDK의 `WebhookBillingKey`도 `WebhookTransaction`과 별개의 인터페이스여서 같은 분기에 의해 무시된다.

### AC 5 — 완료 요청 50건과 결제 알림 50건이 경합해도 CHARGE 1줄

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:187`은 100개 작업을 래치에 모았다가 동일 결제에 두 경로를 각각 50회 실행한다. 200 응답 100개와 해당 ID의 조회 100개를 단언하고 `:555`에서 상태·잔액 5,000P·해당 결제의 원장 1줄을 확인한다.
- 구현 `PaymentService.java:65`, `:78`에서 두 진입점이 같은 확정 로직을 탄다. `PaymentSettlement.java:37`과 `ChargePaymentMapper.xml:33`의 조건부 갱신에서 이긴 트랜잭션이 잔액·원장을 기록하고 `V23__unique_charge_payment_ledger.sql:2`도 결제·종류 중복을 막는다.
- 이번 Green 기록(`issue-131.md:120`)의 혼합 경합 100건을 기존 테스트 결과 XML에서 확인했다. `issue-130.md:304`의 선행 검증에서는 같은 지급 방어 두 장치를 제거했을 때 완료 경합이 중복 지급을 잡았다. 선행 기록은 완료·웹훅 혼합 경합의 변이 결과와 구별된다.

### AC 6 — 생성 2분이 지난 READY 결제는 재확인으로 지급하고 1분 결제는 조회하지 않음

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:283`은 60·119·120·121초 된 결제를 모두 가짜 게이트웨이 `PAID`로 준비한다. 120·121초 결제만 조회되어 `CREDITED`, 결제별 원장 1줄, 잔액 합계 10,000P가 되는 것을 확인한다.
- 구현 `ChargePaymentRecheckScheduler.java:31`은 분마다 재확인을 호출한다. `ChargePaymentMapper.xml:71`의 후보 쿼리가 2분을 포함하고 `ChargePaymentRechecker.java:63`에서 공통 확정 함수를 호출한다.

### AC 7 — 30분 이후 404·READY는 만료, 조회 실패·PENDING은 24시간까지 유지 후 만료와 ERROR

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:307`에서 조회 결과 없음과 `READY` 각각에 대해 30분 직전·정각·직후의 상태를 확인한다. `:332`에서 조회 실패·`PENDING` 각각에 대해 31분과 24시간 직전에는 `READY`와 ERROR 없음, 24시간 정각·직후에는 `EXPIRED`와 해당 ID의 ERROR 한 줄을 확인한다.
- 구현 `PortOnePaymentGateway.java:69`는 결제 조회의 404를 결과 없음으로 반환한다. `ChargePaymentRechecker.java:66`는 결과 없음을 `READY`, 조회 실패를 `UNKNOWN`으로 취급한다. `:74`의 두 시간 기준에 따라 `ChargePaymentMapper.xml:87`에서 `READY`만 만료시키고 장기 미해결 결제가 만료될 때 ERROR를 기록한다.

### AC 8 — 지급 전 외부 취소는 FAILED, 두 재확인에 ERROR 한 번

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:359`에서 첫 재확인 직후 `FAILED`를 단언한 뒤 1시간을 진행시켜 같은 결제를 실제로 두 번째 조회한다. 최종 `FAILED`, 해당 ID의 ERROR 정확히 한 줄, `CHARGE` 0줄을 확인한다.
- 구현 `PaymentService.java:84`가 조회의 `CANCELLED`를 상태 처리로 넘기고 `PaymentSettlement.java:57`은 `ChargePaymentMapper.xml:54`에서 실제 변경 행이 생긴 경우에만 지급 전 외부 취소 ERROR를 기록한다.

### AC 9 — EXPIRED 결제의 늦은 PAID를 웹훅과 1시간 재확인 양쪽에서 지급

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:175`에서 서명된 웹훅으로 200과 `CREDITED`·잔액·원장을 확인한다. `:376`은 `EXPIRED` 및 `FAILED` 각각에서 마지막 확인 1시간 경계와 생성 24시간 경계의 직전·정각·직후를 확인한다. 지급 후보의 `CREDITED` 전환과 잔액 합계 30,000P를 단언한다.
- 구현 `ChargePaymentMapper.xml:75`가 생성 24시간 미만 및 마지막 확인 1시간 이상을 판정한다. 두 진입점은 `PaymentService.java:78`을 사용하며, `PaymentStatus.java:8`과 `PaymentSettlement.java:25`에서 `EXPIRED`를 확정할 수 있다.

### AC 10 — 동시에 재확인하는 인스턴스 중 Redis 잠금 소유자만 결제를 조회

✅ 충족

- 테스트 `PortOneRecoveryIntegrationTest.java:402`에서 재확인 객체 두 개와 서로 다른 `StringRedisTemplate`을 연결한다. 첫 조회를 일시 정지한 동안 실제 Redis 키에 TTL이 있는지 읽고 둘째 재확인이 끝날 때까지 기다린다. 결과는 게이트웨이 조회 정확히 1회와 지급 1회다. Redis는 실제 컨테이너이며 재확인 인스턴스 두 개는 같은 테스트 JVM에서 실행했다.
- 구현 `ChargePaymentRechecker.java:39`에서 공통 Redis 키의 `setIfAbsent` 성공이 후보 조회의 진입 조건이다. 잠금 획득 시 55초 TTL을 함께 저장한다.
- 기존 Green 기록(`issue-131.md:122`)에서 잠금 실패 뒤 진행하도록 바꾸면 두 번째 조회가 발생해 이 단언이 실패했다. 복구한 테스트의 성공을 결과 XML에서 확인했다.

### AC 11 — 한 IP가 1초에 웹훅 50건을 보내도 429 없음, 일반 API 제한 유지

✅ 충족

- 테스트 `NginxRateLimitTest.java:203`은 실제 입구 nginx에 같은 사용자 IP로 최대 1초인 curl 실행 안에서 웹훅 POST를 50건 보내고 응답 50개가 모두 200인지 확인한다. 같은 IP의 일반 API 요청 50개에는 429가 있어야 한다. `:126`이 50개 응답의 상태를 수집한다. 업스트림은 응답이 일정한 테스트 서버이며 요청 제한 판정은 실제 nginx에서 한다.
- 구현 `infra/nginx/nginx.conf:17`, `:86`, `:95`에서 웹훅 전용 50r/s·burst 100과 일반 API 10r/s·burst 40을 적용한다. 기준 브랜치와 설정을 비교해 일반 API 값이 유지되는 것을 확인했다.

### 수동 확인 — 실제 포트원 결제 직후 창을 닫아도 웹훅으로 지급

미검증. 사용자 요청에 따라 자동 AC 집계에서 분리했다. `issue-131.md:98`에 ngrok·포트원 테스트 웹훅 및 지급 확인 절차가 있다. `rg -n '^' docs/result/scenarios/issue-131.md`에서 절차와 미검증 상태를 확인했다. 실제 결제·외부 웹훅은 실행하지 않았다.

### 요약

자동 AC 11개 중 — ✅ 11 / ⚠️ 0 / ❌ 0. 수동 확인 1개 미검증.

검증에서 Gradle 테스트와 변이를 다시 실행하지 않았다. Green 결과 XML에서 실패·오류·건너뜀 없이 35개 통과를 확인했고, Red와 Redis 변이는 문서에 남은 실행 기록을 검토했다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

자동 AC에 추가 시나리오 제안 없음.

### 가짜 테스트 목록

없음. 가짜 게이트웨이로 외부 결과를 제어하고 HTTP 응답, Oracle 상태와 잔액·원장, Redis TTL과 조회 횟수, 실제 nginx 응답을 단언한다.

### 실행한 명령 목록

1. `Get-Content -LiteralPath C:\tdd-harness\agents\ac-verifier.md -Raw -Encoding UTF8`으로 판정 및 기록 규칙을 확인했다.
2. 병렬 읽기에서 `Get-Content -LiteralPath .claude/harness.json -Raw -Encoding UTF8`, `rg -n -A 23 -B 4`로 `test-scenarios/SKILL.md` 6절, `git status --short --branch`, `git log -5 --oneline`, `gh issue view 131`을 실행했다. 경로·경계 규칙·정리된 브랜치·Green `1228fa9`를 확인했다. 기본 샌드박스의 `gh`는 GitHub API 접속 실패로 종료 1이었다.
3. `gh issue view 131`을 샌드박스 밖에서 재시도해 자동 AC 11개와 수동 확인 1개를 읽었다. `rg -n '^' docs/result/scenarios/issue-131.md`, `git diff --name-status cfd7619..1228fa9`, `rg -n -A 80 -B 2 '#131' docs/result/issues.md`로 시나리오·Red/Green 기록·변경 파일·로컬 AC를 대조했다.
4. `rg -n '^'`로 `PortOneRecoveryIntegrationTest.java`, `ChargePaymentMapper.xml`을 읽고 `rg -n`으로 `NginxRateLimitTest.java` 및 `infra/nginx/nginx.conf`의 정확한 경로와 Spring 보안 예외를 찾았다. PowerShell의 중괄호 경로를 사용한 Java 구현 읽기 한 건은 종료 1이었다.
5. `rg -n '^' backend/src/main/java/com/livestream/donation`에 컨트롤러·재확인·스케줄러·서비스 파일 필터를 주어 구현을 읽었다. `rg -n -A 82 -B 10`으로 `donation.md`의 D6, `rg --files --no-ignore backend/build/test-results/test`로 두 테스트 클래스의 XML 다섯 파일을 찾았다.
6. `rg -n`으로 `PaymentSettlement.java`, 결제 원장 유니크 색인, 오류 매핑, nginx 전송 헬퍼와 설정, `PointPaymentIntegrationTest.java`의 가짜 게이트웨이를 확인했다. `Get-ChildItem`과 `Get-Content`로 기존 XML을 읽어 Receive 9개·Recheck 8개·nginx 18개가 실패·오류·건너뜀 0인 것을 확인했다. `rg -n`과 `Get-ChildItem`으로 SDK 버전 0.24.2와 캐시 jar를 찾았고, `git show --stat --oneline c28f21a`로 Red 커밋을 확인했다.
7. JDK 21 `jar.exe tf`와 `javap.exe -c -p`로 고정 SDK `WebhookVerifier` 및 `WebhookVerifier$Companion`을 열어 시각 비교 명령과 검증 흐름을 확인했다. 처음 사용한 jar 목록 정규식에서는 클래스가 출력되지 않아 이후 `Select-String`으로 다시 조회했다. `git diff`·`rg`를 섞은 PowerShell 호출은 중괄호 경로 구문 오류로 종료 1이라 명시적 파일 필터로 재시도했다.
8. `git diff cfd7619..1228fa9 -- infra/nginx/nginx.conf`와 `rg -n`으로 기존 API 제한 보존, `PaymentStatus`에서 `EXPIRED` 허용, PortOne 404 매핑, Spring의 POST 전용 예외를 확인했다.
9. `jar.exe tf`와 `javap.exe`에서 SDK의 `WebhookBillingKey`, `WebhookTransaction` 타입과 `WebhookVerifier`의 헤더 null 분기를 확인했다. `rg -n`으로 `PortOnePaymentGateway.java`의 실제 분류와 `NginxRateLimitTest.java`의 테스트용 업스트림, `issue-130.md`의 중복 지급 방어 검증을 읽었다.
10. `rg -n`으로 nginx 영역의 속도·버스트, V23 색인, 테스트의 스케줄러 설정, #131 Green 변이 기록을 확인했다. `git status --short --branch`에서 이 절을 붙이기 전 작업 트리가 깨끗한 것을 확인했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-13). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 재확인 Redis 잠금 키 `charge-payment:recheck:lock` — `backend/src/main/java/com/livestream/donation/ChargePaymentRechecker.java`
- ✅ `charge_payment(status, last_checked_at)` 색인 — `backend/src/main/resources/db/migration/V25__index_charge_payment_recheck.sql`
- ✅ `POST /api/webhooks/portone`과 이 경로의 200·400·413·503 응답 — `backend/src/main/java/com/livestream/donation/PortOneWebhookController.java`
- ✅ 웹훅 POST의 세션 예외 — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java`
- ✅ 웹훅 POST의 Origin 예외 — `backend/src/main/java/com/livestream/common/security/OriginValidationFilter.java`
- ✅ 웹훅 요청의 전용 한도와 본문 제한 — `infra/nginx/nginx.conf`
- ✅ 웹훅 한도 시나리오와 공용 전송 헬퍼의 선택적 타임아웃 추가 — `backend/src/test/java/com/livestream/channel/NginxRateLimitTest.java`
- ✅ 웹훅 서명 설정 연결 — `backend/src/main/resources/application.yml`, `compose.yml`, `.env.example`
- ❌ 목록 밖: 웹훅 서명 실패용 AC 2 오류 코드 추가 — `backend/src/main/java/com/livestream/common/error/ErrorCode.java`
- ❌ 목록 밖: AC 4·6·7에서 공통 확정 함수의 조회 결과와 실패를 받도록 조정 — `backend/src/main/java/com/livestream/donation/PaymentService.java`
- ❌ 목록 밖: AC 6·7·9의 후보 조회와 확인 시각·만료 갱신 추가 — `backend/src/main/java/com/livestream/donation/ChargePaymentMapper.java`
- ❌ 목록 밖: 같은 재확인 SQL 추가 — `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml`

목록에 있으나 바뀌지 않음:
- 없음.

❌ 4건은 GitHub 이슈 `## 건드리는 것`의 기존 파일 열거에 빠진 파일이다. 시나리오 `## 범위 확인`은 네 파일을 AC의 직접 접점으로 명시한다. `WEBHOOK_SIGNATURE_INVALID`는 새 웹훅의 AC 2에 명시된 응답이다. 공통 `confirm`의 반환값 변경은 새 호출자에게 조회 결과를 전달한다. 기존 완료 API는 소유자 검사 뒤 성공·조회 실패 모두 현재 상태로 응답하며, 변경된 내부 시그니처의 호출자는 같은 도메인의 웹훅과 재확인이다. 매퍼와 XML은 기존 `created_at`·`last_checked_at`을 이용해 승인된 상태만 조회·갱신한다. 사용자 API의 기존 계약, 결제 상태 범위, D5·D6 결정에 추가 변경이 없다. 새 저장 구조는 명시된 Redis 키와 색인이다. 기존 nginx 테스트의 기대값 변경도 없다.

### 🔴 1 — DB 조회가 지연되면 45초 뒤 새 포트원 조회가 시작된다

- 위치: `backend/src/main/java/com/livestream/donation/ChargePaymentRechecker.java:53`, `backend/src/main/java/com/livestream/donation/PaymentService.java:78`
- 상황: 재확인 작업자가 44초에 남은 시간 검사를 통과했지만 Oracle 결제 행을 읽다가 지연되어 45초 뒤 돌아오면 포트원 조회를 새로 시작한다. 지연이 55초 잠금 만료와 다음 분 회차까지 걸치면 다른 인스턴스가 잠금을 얻고 같은 결제를 조회하는 동안 이전 작업자도 조회할 수 있다.
- 근거: 작업자에서 회차 시간을 확인한 뒤 `confirmation.confirm(id)`에 들어가면 `requirePayment`가 매퍼로 결제를 먼저 읽는다. `gateway.findPayment`는 이 DB 읽기 다음에 별도 시간 검사 없이 호출된다. 45초 뒤 새 건을 집지 않는 D6의 한도만으로 실제 외부 조회의 시작을 막지 못한다.
- 제안 시나리오: - [ ] [경계] `recheck` — should skip the gateway lookup when a latch holds the local payment read until the round clock reaches forty-five seconds

### 🔴 2 — 잠금 만료 뒤 이전 회차의 READY 응답이 더 최근 PENDING 결제를 만료시킨다

- 위치: `backend/src/main/java/com/livestream/donation/ChargePaymentRechecker.java:68`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:82`
- 상황: 30분이 지난 결제에서 회차 A가 `READY`를 조회하고 확인 시각을 갱신한 뒤 만료 직전에 지연된다. A의 Redis 잠금 TTL이 끝난 뒤 회차 B가 같은 결제의 더 최근 `PENDING`을 조회하고 확인 시각을 갱신한다. B는 `READY`를 유지하지만, A가 재개되면 앞선 READY 관측으로 `EXPIRED`를 저장한다. 이후 웹훅을 놓친 `PAID`는 다음 분의 READY 재확인에서도 빠진다.
- 근거: 확인 시각 갱신의 조건은 이전 회차가 더 최근 시각을 덮는 것을 막는다. 만료 갱신은 별도 SQL이며 `status = 'READY'`만 검사해서 더 최근 관측 후에도 실행된다. A가 확인 시각을 쓰기 전에 멈춘 경우에도 그 갱신의 0행 결과를 무시하므로 만료할 수 있다.
- 제안 시나리오: - [ ] [경계] `recheck` — should keep the payment ready when a latch pauses the older READY recheck after marking it until its Redis lock expires and another recheck records PENDING

### ⚪ 1 — 회차의 기준 시각을 마지막 조회 시각으로 기록한다

- 위치: `backend/src/main/java/com/livestream/donation/ChargePaymentRechecker.java:72`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:77`
- 근거: `now`는 스케줄러에서 회차가 시작되기 전에 한 번 읽는다. 예를 들어 첫 회차의 40초에 조회한 `FAILED` 결제가 다음 시간 회차의 첫 그룹에 들면 59분 20초 만에 다시 조회할 수 있다. D5의 마지막 조회 시각과 D6의 1시간 간격에 어긋난다. 이 간격 차이가 원장이나 사용자 응답에 영향을 주는 경로는 확인하지 못했다.

- **요약** — `🔴 2 / 🟡 0 / ⚪ 1 · 범위 ❌ 4`
- **판단하지 않은 것** — 자동 AC 충족 여부와 신규 테스트는 AC 검증의 대상이다. 기존 변경 테스트는 기대값 변경만 대조했다. 비밀·의존성·로그의 개인정보는 보안 점검 대상이다. 범위 밖 상태 처리·자동 취소는 후속 이슈가 다룬다. 사용자 요청에 따라 실제 포트원 테스트 결제와 외부 웹훅은 미검증이다. 운영 코드를 수정하거나 테스트를 실행하지 않았다.

### 실행한 명령 목록

1. `Get-Content`로 `C:\tdd-harness\agents\code-reviewer.md`와 `.claude/harness.json`을 읽어 범위·판정·기록 규칙을 확인했다.
2. `git status --short --branch`, `git rev-parse HEAD`, `git diff cfd76195...HEAD --stat`, `git diff cfd76195...HEAD --name-status`로 브랜치 `feat/donation/issue-131`, Green `1228fa9` 및 변경 18개 파일을 확인했다. 시나리오에 기존 AC 검증이 작업 트리 변경으로 있었다. `rg -n`과 `Get-Content`로 시나리오·이슈·PRD·컨벤션 제목 및 기존 AC 검증 절을 읽었다.
3. `gh issue view 131 --json body --jq .body`를 샌드박스 밖에서 읽어 이슈의 파일 열거·AC·PRD 경로를 확인했다. `rg -n -A`로 로컬 #131 본문·PRD D5/D6와 결제의 작은 결정·컨벤션을 대조했다.
4. `git diff cfd76195...HEAD -- backend/src/main`, `git diff --diff-filter=M cfd76195...HEAD -- backend/src/test`, `git diff cfd76195...HEAD -- .env.example compose.yml infra/nginx/nginx.conf`로 운영 변경과 기존 테스트 수정 부분을 읽었다. 기존 nginx 단언 변경은 없었다.
5. `rg -n`으로 `PaymentService`, `PaymentSettlement`, `PortOnePaymentGateway`, `PaymentStatus`, `ChargePaymentMapper.xml`의 결제 순서와 트랜잭션, Origin·보안 설정과 nginx 입구를 확인했다. V22/V24 와일드카드를 경로에 직접 넘긴 검색은 Windows에서 오류였으며 V22는 명시적 경로로, V24는 마이그레이션 폴더 검색으로 확인했다.
6. `rg -n`으로 스케줄러와 고정 버전, 매퍼의 만료 조건과 `confirm` 호출자, #130의 기존 결제 경계, 오류 매핑과 시나리오 기록을 읽었다. 일부 정규식은 해당 파일에서 일치 없음으로 종료했다. `git diff --check cfd76195...HEAD`는 오류 없이 끝났다.
7. `rg -n`과 `git status --short --branch`로 주요 근거 줄과 AC 검증 절을 재확인했다. 기존 문서 바이트를 보존한 채 코드 리뷰 절을 붙이고 이전 바이트가 같은지 확인했다.

## 코드 리뷰 결함 수정

- 조회 시한. Oracle 행을 읽은 뒤 45초 경계를 다시 검사한다. Red에서는 그 경계를 넘긴 뒤에도 조회가 1회 발생했고 Green에서는 0회였다.
- 만료 경합. Oracle의 만료 UPDATE가 대상 행의 상태와 마지막 조회 시각을 한 번에 확인한다. 두 회차 사이 Redis TTL을 테스트에서 즉시 만료시켰다. Red에서는 더 최근 PENDING 관측 뒤 이전 회차의 갱신으로 EXPIRED가 됐고 Green에서는 최신 조회 시각, READY와 빈 원장을 확인했다.
- `gradlew.bat test --tests '*PortOneRecoveryIntegrationTest*' --tests '*NginxRateLimitTest*'` 종료 0. 리뷰 재현 2개를 포함해 37개 통과.

## 리팩터

- `ChargePaymentRechecker.java`의 만료 처리에서 UPDATE 여부와 ERROR 경보 여부를 각각 읽을 수 있게 정리했다. 기준선과 정리 후 Oracle·Redis·nginx 관련 테스트는 각각 37개 통과했다.
- 조회 시각 ⚪ 의견은 회차 시각으로 시간 경계를 계산하는 현재 구현과 검증 기록을 유지한다.

## 보안 점검

- 타입 검사. Gradle `compileJava compileTestJava` 및 프런트 `npx tsc -b` 모두 종료 0.
- 의존성 감사. `npm audit` 0건, Trivy 0.70.0의 `gradle.lockfile` 감사 결과 0건(기존 예외 적용). 의존성 및 잠금 파일은 기준 브랜치와 같다.
- ⚪ `backend/.trivyignore.yaml`의 기존 예외 6건은 모두 재검토 기한 안에 있다. Spring과 Log4j에서 해당 렌더링이나 직렬화 경로를 사용하지 않는 근거와 Testcontainers 전용 의존 경로가 대장에 있다.
- ⚪ 통합 테스트의 서명 비밀값은 가짜 게이트웨이와 SDK 서명 검사에 쓰는 고정 테스트 값이다. 운영 키는 서버 설정과 Compose를 통해 전달하고 `.env.example`에는 빈 항목만 있다. 운영 소스의 시크릿 패턴, 클라이언트 접두사, 커밋 대상의 실제 `.env`를 검사했다.
- POST 한 경로에서 세션·Origin 예외를 사용한다. 게이트웨이 조회 전 SDK 서명을 검증하고 본문을 서버와 nginx에서 64 KiB로 제한한다. 웹훅의 400과 503은 공용 JSON 오류 응답을 사용한다. 재확인 로그에는 내부 결제 번호와 오류 유형을 기록한다.
- 🔴 0건, 🟡 0건. 외부 포트원 결제와 웹훅은 미검증이다.

### 전체 검증 환경 복구

- 첫 `gradlew.bat build`에서 #131 통합 테스트 19개가 Spring 컨텍스트 시작 단계에서 실패했다. 첫 실패는 Flyway의 Oracle 연결 오류였고 후속 실패는 Spring의 컨텍스트 재시도 한도에서 나왔다. 테스트 전용 Oracle 리스너의 `TNS-12516`과 `v$resource_limit`의 프로세스 최대 사용량 198/200을 확인했다. 이후 테스트도 공유 Redis에 연결하지 못해 첫 실행을 종료했다.
- 기존 결제 테스트와 동일한 Spring 설정과 가짜 게이트웨이로 연결 풀을 공유한다. 가짜는 기존 기본 조회를 유지하고 재확인에 필요한 실패·대기 제어를 초기화한다. 테스트 이름, 기대값과 단언은 수정하지 않았다.
- 결제 완료·포인트 요청·복구·nginx 테스트를 함께 실행해 107개가 통과했다. 경합 직후 공유 풀은 최소 2개 설정에서 유휴 연결 9개를 유지했다.
- 다음 전체 실행은 1,070개 중 1개가 실패했다. 경합 요청과 HTTP 단언은 끝났지만, 유휴 연결을 강제로 반납한 직후 잔액·원장 단언을 위한 Oracle 연결을 다시 얻지 못해 `CannotGetJdbcConnectionException`이 발생했다. 공유 풀 재사용은 유지하고 해당 테스트의 강제 연결 반납을 제거했다.

### 최종 전체 검증

- Gradle `build` 성공. 백엔드 테스트 1,070개 통과, 실패·오류·건너뜀 0개.
- 프런트엔드 `npm run lint`, `npm run build`, `npm test` 성공. 44개 파일의 테스트 411개 통과. `perf-guard.mjs lint` 위반 0건.

전체 검증: `verify` 통과, 코드 지문 61ee7e1cf831e0d58f89d0c46060d6f6ab37fc51
