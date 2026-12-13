# 이슈 #131 — 결제하고 창을 닫아도 포인트가 들어온다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/131
> PRD: `docs/result/prd/donation.md`
> 상태: Green 완료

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
| `ChargePaymentMapper.expireReady(String paymentId)` | `int`. 현재 상태가 READY인 행만 EXPIRED로 변경한다. |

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

**커버리지:** 자동 AC 11개 / 시나리오 18개 / 미커버 0개 / 수동 확인 1개.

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