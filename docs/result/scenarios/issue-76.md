# 이슈 #76 — 충전·후원을 너무 자주 하면 잠시 막힌다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/76
> PRD: `docs/result/prd/donation.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

후원 PRD D2와 작은 결정에 따라 `PointRequestGuard.handle(PointRequestCommand, Supplier<?>) → StoredResponse`에서 선점을 마친 뒤 `PointRateLimiter.check(long memberId, String requestKey) → void`를 호출한다. 제한에 걸리면 `BusinessException(POINT_RATE_LIMITED)`을 던지고 기존 실패 저장 단계에서 429 응답을 저장한다. Redis 연결 실패나 응답 시간 초과에는 경고를 남기고 처리를 계속한다.

`PointRateLimiter`는 #66과 같은 Redis Lua(Redis 안에서 명령을 원자적으로 실행하는 스크립트), Redis `TIME`, 회원별 정렬 집합을 사용한다. `point:rate:{회원ID}`의 집합에 요청 키를 넣어 아직 시간 범위에 남은 처리권을 다시 얻어도 한 번만 센다. 충전과 후원의 기존 요청·응답 모양과 팝업 Props를 사용한다.

| 상황 | 에러 코드 | HTTP | 문구 |
| --- | --- | --- | --- |
| 직전 1분에 해당 회원이 새 요청 30건을 이미 보냈다 | `POINT_RATE_LIMITED` | 429 | 잠시 후 다시 시도해 주세요 |

## 테스트 시나리오

### 정상

- [x] [정상] `PointRequestGuard.handle` — should replay the first success when its key is retried after thirty other point requests fill the window
- [x] [정상] `PointRequestGuard.handle` — should allow another member to charge when one member is rate limited
- [x] [정상] `PointRequestGuard.handle` — should allow a charge and log a warning when Redis does not respond
- [x] [정상] `DonationModal` — should show 잠시 후 다시 시도해 주세요 in the donation popup when the server responds with POINT_RATE_LIMITED

### 경계

- [x] [경계] `PointRequestGuard.handle` — should reject the thirty-first request with POINT_RATE_LIMITED when twenty charges and ten donations have succeeded
- [x] [경계] `PointRequestGuard.handle` — should reject the thirty-first donation when twenty charges and ten donations have succeeded
- [x] [경계] `PointRequestGuard.handle` — should leave the balance and ledger unchanged when the thirty-first charge is rejected
- [x] [경계] `PointRequestGuard.handle` — should reject a new charge when the oldest of thirty requests is still within sixty seconds
- [x] [경계] `PointRequestGuard.handle` — should allow a charge at sixty point one seconds when the thirtieth request arrived at fifty seconds
- [x] [경계] `PointRequestGuard.handle` — should replay the first rate-limit response when its key is retried after the window clears
- [x] [경계] `PointRequestGuard.handle` — should count a taken-over request once when its key is still in a full window
- [x] [경계] `PointRequestGuard.handle` — should allow exactly thirty of forty concurrent charges from the same member across two servers
- [x] [경계] `PointRateLimiter.check` — should set a seventy-second expiry when it records a new request

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [정상] `PointRequestGuard.handle` — should replay the first success when its key is retried after thirty other point requests fill the window | `backend/src/main/java/com/livestream/donation/PointRequestGuard.java:25` | #74 |
| [정상] `DonationModal` — should show 잠시 후 다시 시도해 주세요 in the donation popup when the server responds with POINT_RATE_LIMITED | `frontend/src/components/DonationModal.tsx:177` | #73 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 직전 1분 30회 뒤 429·코드·문구를 반환하고 보유·원장을 유지한다 | 테스트 | 30회까지 201을 확인한 뒤 31번째의 HTTP·본문을 확인한다. 보유와 원장 줄 수·합은 따로 확인한다. 29번째는 준비 과정에서 201을 확인한다. |
| 2. 충전 20회와 후원 10회 뒤에는 어느 쪽이든 막힌다 | 테스트 | 같은 30회 각각에서 충전과 후원 31번째를 HTTP로 검증한다. |
| 3. t=0에 첫 번째, t=50초에 30번째일 때 t=60.1초에 통과한다 | 테스트 | Redis 시각으로 기록을 준비하고 60초 전 거절·60.1초 뒤 통과를 확인한다. 뺀 경계: 실행 환경의 Redis 시각에 딱 맞는 60초는 자동 테스트에서 고정할 수 없어, #66과 같은 배타적 삭제 상한을 코드로 확인한다. |
| 4. 한도를 채워도 처리된 키는 처음 결과를 재생한다 | 테스트 | 첫 요청 시각이 지난 뒤 다른 키 30개로 한도를 채우고 같은 키의 상태·본문을 대조한다. 최초 제한 응답도 시간이 지나 한도가 비어 있을 때 재생한다. 아직 시간 범위에 남은 키가 선점 만료 뒤 인계되면 집합을 늘리지 않고 진행한다. |
| 5. 방어 전후 두 서버의 동시 40건 결과를 비교하고 PR 본문에 남긴다 | 테스트 · 측정 기록 · PR 본문 | 두 Spring 애플리케이션 인스턴스의 충전 API 처리가 한 Oracle과 Redis를 공유한다. 같은 회원에 서로 다른 키로 동시에 충전한다. `## 방어 전 재현`의 제한 통과 수를 PR에 옮긴다. 총 40건의 승인·거절 수와 충전 원장을 대조한다. 40건은 비교 실험의 입력량이고 30건 판정의 앞뒤는 AC 1에서 확인한다. |
| 6. A가 막혀도 B는 충전할 수 있다 | 테스트 | A의 막힘을 먼저 확인하고 B의 충전 응답을 확인한다. |
| 7. Redis가 멈춰도 충전이 성공하고 경고를 남긴다 | 테스트 | 격리된 Redis를 일시 정지해 이미 인증된 요청의 충전 처리와 제한기 경고를 확인한다. |
| 8. 후원 팝업에 지정 문구를 보여 준다 | 테스트 | HTTP 429 본문을 받은 팝업의 경고와 열림 상태를 확인한다. |

TTL(키의 자동 삭제까지 남은 시간)은 Redis에서 확인한다.

**커버리지:** AC 8개 / 시나리오 13개 / 미커버 0개 / 테스트 아닌 확인 1개

## Red 기록

Oracle·Redis를 쓰는 백엔드 통합 테스트 12개를 한 번에 실행했다. 11개가 의도대로 실패했다. 한도 초과에는 429 대신 201이 왔고, 31번째 충전으로 원장과 보유가 늘었다. 시간 범위 청소와 TTL 적용, Redis 응답 지연 경고도 없었다. 제한을 붙이기 전에는 두 앱에서 보낸 40건 모두 승인됐다. 별도의 비원자적 제한을 적용한 측정값은 `## 방어 전 재현`에 남긴다.

전체 회귀는 백엔드 729개 중 이 이슈의 11개만 실패했고, 프런트엔드 243개는 모두 통과했다. 스텁은 제한기 호출 전까지 기존 동작을 유지하며, 단위 테스트 픽스처에는 새 생성자 인자만 연결했다.

### 기존 구현으로 통과

- `should replay the first success when its key is retried after thirty other point requests fill the window` — `backend/src/main/java/com/livestream/donation/PointRequestGuard.java:25`
- `should show 잠시 후 다시 시도해 주세요 in the donation popup when the server responds with POINT_RATE_LIMITED` — `frontend/src/components/DonationModal.tsx:177`

### 선언했지만 실패

없음

### Red에서 고친 테스트

없음

## 방어 전 재현

2026-12-01에 격리된 Testcontainers Oracle과 Redis로 측정했다. 독립 Spring 애플리케이션 컨텍스트 두 개를 띄우고 각각의 충전 컨트롤러에 이미 인증된 같은 회원의 새로운 요청 20건씩, 총 40건을 동시에 보냈다. 동시 충전 실험 전에 회원의 보유 잔액을 1,000포인트로 맞췄다.

방어 전 대조군에서는 빈 Redis 키에서 `ZCARD`로 개수를 읽고, 30개 미만일 때 별도 `ZADD`로 기록했다. 앱 두 개와 입력·동시 실행 방식은 방어 후 테스트와 같다.

```powershell
$env:JAVA_HOME="$HOME/.jdks/liberica-21.0.7"
.\gradlew.bat test --tests '*PointRequestIntegrationTest*RateLimit.limitsAcrossServers'
```

| 항목 | 방어 전 | 방어 후 |
| --- | ---: | ---: |
| 충전 시도 | 40 | 40 |
| 201 승인 | 40 | 30 |
| 429 제한 | 0 | 10 |
| 새 충전 원장 줄 | 40 | 30 |
| 최종 보유 포인트 | 41,000 | 31,000 |

통합 테스트가 보고한 기대값은 승인 30건, 제한 10건이었다. 분리 실행한 대조군에서 실제 승인 40건으로 실패했다. PR 본문의 방어 전 수치로 위 값을 사용한다.

## Green 기록

- `PointRequestIntegrationTest`와 `PointRequestGuardTest` 45개가 실행됐고 모두 통과했다. Redis를 일시 정지했을 때의 충전은 201을 반환했고, 보유 1,000포인트와 `QueryTimeoutException` 경고를 확인했다. 이 검증은 로그인 세션을 확인한 뒤 충전 처리 단계에서 Redis가 응답하지 않는 상황이다.
- 백엔드 전체 첫 실행은 729개 중 728개가 통과했다. 기존 `NginxChannelCacheTest.returnsFreshAnswerAfterOneSecond`에서 새 본문을 기대했으나 이전 본문이 반환됐다. 관련 테스트와 Nginx 설정의 `main` 대비 차이는 없다. #76 시나리오는 모두 통과했다.
- 코드 변경 없이 백엔드 전체를 재실행해 729개 전부 통과했다. 건너뛴 테스트는 0개였다.
- 프런트엔드 전체 243개가 통과했다.
- 하네스의 줄 커버리지 명령은 설정되어 있지 않다.

---

## AC 검증

> `harness:ac-verifier` 독립 검증 원문 (2026-12-01, `f6d1fec`).

### AC 1 — 직전 1분에 30회 처리했을 때 31번째는 지정된 429를 반환하며 보유·원장을 유지한다

✅ 충족

- 테스트는 30번째까지 201을 확인한 뒤 31번째 충전의 상태·코드·문구를 확인한다. 별도 테스트는 31번째 충전 이후 보유, 원장 합, 충전 원장 줄 수가 30,000·30,000·30인지 실제 Oracle에서 조회한다. `PointRequestIntegrationTest.java:525`, `:597`, `:620`
- 구현은 Redis의 30회 판정 뒤 429를 생성하고 포인트 거래를 실행하기 전에 실패 결과를 저장한다. `PointRateLimiter.java:22`, `:30`, `:52`, `PointRequestGuard.java:41`, `ErrorCode.java:39`
- 대조 결과는 제한기를 호출하기 전 Red에서 HTTP·잔액/원장 테스트가 함께 실패했고, 적용 뒤 12개 통합 테스트가 전부 통과했다. `backend/build/issue-76-red.log:19`, `:28`, `TEST-com.livestream.donation.PointRequestIntegrationTest$RateLimit.xml:2`

### AC 2 — 충전 20회와 후원 10회 뒤에는 두 API 모두 31번째 요청을 제한한다

✅ 충족

- 각각 독립된 회원으로 충전 20회와 후원 10회가 실제로 성공한 뒤, 31번째를 충전 또는 후원으로 보내 429와 `POINT_RATE_LIMITED`를 단언한다. `PointRequestIntegrationTest.java:525`, `:597`, `:609`
- 두 API는 같은 `PointRequestGuard.handle`을 사용하고, Redis 키는 요청 종류와 무관하게 회원 ID로 정한다. 제한기가 연결되기 전에는 두 테스트 모두 실패했다. `PointController.java:38`, `DonationController.java:34`, `PointRateLimiter.java:45`, `backend/build/issue-76-red.log:19`, `:40`

### AC 3 — t=0초의 첫 요청과 t=50초의 30번째 요청 뒤 t=60.1초의 새 요청을 허용한다

✅ 충족

- 실제 Redis 시각을 기준으로 두 시점을 구성한다. 첫 기록의 나이가 57초인 경우 429를 확인하고, 60.1초인 경우 201에 더해 첫 기록이 빠지고 새 요청 키가 들어간 정렬 집합의 크기 30을 확인한다. `PointRequestIntegrationTest.java:505`, `:634`, `:643`
- Redis `TIME`과 배타적 상한으로 60,000ms보다 오래된 기록을 지운다. 실시간 테스트에서 실행 시각을 정확히 60,000ms로 고정하기 어려운 점은 배타적 상한을 직접 읽어 확인했다. 새 기록이 생길 때 70초 만료도 실제 Redis에서 검증한다. `PointRateLimiter.java:22`, `:25`, `:27`, `:32`, `PointRequestIntegrationTest.java:731`

### AC 4 — 한도를 채워도 완료된 키의 첫 결과를 재생한다

✅ 충족

- 성공 키와 겹치지 않는 다른 요청 30건을 Redis에 넣고 같은 키의 응답 상태와 본문을 처음과 비교한다. 최초 429도 창을 비운 뒤 그대로 재생하는지 확인한다. 처리권 인계 테스트는 집계 시각을 유지하고 다음 새 요청은 제한하는지 확인한다. `PointRequestIntegrationTest.java:549`, `:656`, `:673`
- Oracle의 완료 응답은 제한기 호출 전 반환된다. 처리권을 다시 얻은 키가 정렬 집합에 남아 있으면 점수와 개수를 유지한다. `PointRequestClaimer.java:42`, `PointRequestGuard.java:28`, `:41`, `PointRateLimiter.java:29`
- 격리 복제본에서 제한기 호출을 재생 반환보다 앞에 두었더니, 실제로 201과 첫 본문을 기대하는 재생 테스트가 429와 제한 문구를 받아 실패했다. 원래 순서의 결과는 Green XML의 동일 테스트에서 확인했다.

### AC 5 — 방어 전후 두 앱의 동시 40건 결과를 비교하고 PR에 기록한다

✅ 충족

- 같은 Oracle과 Redis를 사용하는 두 Spring 애플리케이션 컨텍스트에서 새 키 40개를 20개씩 나눠 이미 인증된 충전 컨트롤러에 동시에 보낸다. 201·429 수, 새 원장 줄, 최종 보유를 검증한다. `PointRequestIntegrationTest.java:534`, `:691`, `:721`
- 비원자적 대조군은 40건 승인, 0건 제한, 원장 40줄, 보유 41,000이었다. 그 실행의 동시성 단언 실패는 `backend/build/issue-76-baseline.log:19`와 일치한다. Green 실행은 30건 승인, 10건 제한, 원장 30줄, 보유 31,000을 XML에 남겼다. Lua가 개수 판정과 추가를 하나의 Redis 실행에 묶는다. `PointRateLimiter.java:20`, `:25`, `:30`, `TEST-com.livestream.donation.PointRequestIntegrationTest$RateLimit.xml:103`
- PR에 옮길 명령과 수치는 이 문서의 `## 방어 전 재현` 표에서 확인했다.

### AC 6 — A가 제한 중이어도 B는 충전할 수 있다

✅ 충족

- 회원 A의 정렬 집합을 30개로 채운 뒤 A는 429, B는 201인지 실제 HTTP 처리에서 확인한다. Redis 키에 회원 ID를 사용한다. `PointRequestIntegrationTest.java:564`, `PointRateLimiter.java:18`, `:45`

### AC 7 — 횟수 제한에 사용하는 Redis가 응답하지 않아도 충전하고 경고를 남긴다

✅ 충족

- 격리된 Redis 컨테이너를 일시 정지한 상태에서 인증 주체를 받은 충전 컨트롤러가 201을 반환하고 Oracle 보유에 1,000포인트를 기록하며 WARN을 남기는지 확인한다. XML에는 `QueryTimeoutException`에 대한 실제 경고가 있다. `PointRequestIntegrationTest.java:576`, `TEST-com.livestream.donation.PointRequestIntegrationTest$RateLimit.xml:56`
- 연결 실패나 응답 시간 초과를 처리한 제한기는 경고 후 업무 처리로 돌아간다. PRD의 제한기 장애 시 동작을 인증 이후의 충전 처리에서 확인했다. 기존 세션 인증도 Redis 가용성에 의존한다. `PointRateLimiter.java:42`, `PointRequestGuard.java:41`, `docs/result/prd/donation.md:132`, `backend/src/main/resources/application.yml:18`

### AC 8 — 후원 팝업에 지정된 제한 문구를 표시한다

✅ 충족

- 후원 API가 429를 반환하도록 설정하고 후원 버튼을 누른다. 렌더링된 경고의 텍스트와 그 경고가 열린 후원 팝업 안에 있는지를 단언한다. API 클라이언트는 실패 상태에서 응답 본문을 오류에 담고, 팝업은 오류 본문의 문구를 렌더링한다. `DonationModal.test.tsx:216`, `api/client.ts:36`, `DonationModal.tsx:175`
- 팝업의 기존 구현으로 Red에서 통과한 것은 정상이다. 이번 독립 실행에서도 해당 파일 14개가 통과했다.

### 요약

AC 8개 중 ✅ 8 / ⚠️ 0 / ❌ 0.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. Red에서 통과한 재생과 팝업 시나리오는 각각 상태·본문과 열린 팝업 안의 경고를 단언한다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md`, `Get-Content .claude/harness.json`으로 독립 검증 절차와 경로를 확인했다.
2. `gh issue view 76 --json body,title`로 공식 AC 8개를 확인했다.
3. `git status --short --branch`, `git rev-parse --short HEAD`, `Get-Content docs/result/scenarios/issue-76.md`로 작업 브랜치, 기준 커밋, 시나리오를 확인했다.
4. `git archive --format zip f6d1fec`와 `Expand-Archive`로 테스트 변이용 격리 복제본을 만들었다.
5. `rg -n`으로 백엔드 컨트롤러·제한기·재생 및 저장 흐름·테스트, 채팅 #66의 Lua, 후원 팝업·API 오류 처리, PRD·Redis 세션 설정을 확인했다. `Get-Content`로 통합 테스트의 준비와 단언을 확인했다.
6. `rg -n -g 'issue-76-*.log'`와 Gradle 테스트 XML의 `testsuite`·`RATE_RACE`·경고 행을 확인했다. Red 실패·비원자적 대조군 실패·Green 12개 통과와 30/10건 수치를 대조했다.
7. `node C:/tdd-harness/scripts/check-scenarios.mjs 76 main...feat/donation/issue-76`에서 시나리오 13개와 테스트 13개가 일치했다.
8. `npm test -- src/components/DonationModal.test.tsx -t POINT_RATE_LIMITED`에서 컴포넌트 테스트 14개가 통과했다.
9. 격리 복제본에서 검사 순서를 바꾼 뒤 지정된 JDK로 `.\gradlew.bat test --tests '*PointRequestIntegrationTest*RateLimit.replaysSuccessAtLimit' --console=plain`을 실행했다. 실행된 재생 테스트가 기대 201, 실제 429의 이유로 실패했다.

## 리팩터링

`PointRateLimiter`는 Redis 판정과 장애 대응을 담당한다. `PointRequestGuard`는 선점, 재생, 제한 호출, 기존 처리·실패 저장의 순서를 관리한다. `ErrorCode`에 429 문구가 정의되어 있다. 변경 범위에서 추가 리팩터링 대상을 찾지 못했다.

## 보안 점검

- Java와 TypeScript 타입 검사 오류는 0건이다. 프런트엔드 `npm audit --json`은 알려진 의존성 취약점 0건을 보고했다.
- 제한 키는 인증된 회원 ID에서 만들고, 검증된 요청 키는 Lua 인자로 전달한다. 실패 본문에는 오류 코드와 사용자 문구가 들어간다. Redis 경고에는 예외의 클래스명만 남긴다.
- 변경된 파일과 소스의 시크릿 패턴을 점검했고 노출 항목을 발견하지 않았다.

즉시 수정 0건, 권장 수정 0건, 무시 가능 0건.
