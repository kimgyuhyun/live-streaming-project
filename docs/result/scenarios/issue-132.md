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
- [x] [경계] `findPayment` — should detect a requested cancellation in a paid SDK lookup
- [x] [경계] `recheck` — should keep a newer cancelled observation when the older paid observation is processed late
- [x] [경계] `recheck` — should skip a committed cancellation attempt that a later round has superseded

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-14). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

검증 기준은 이슈 #132 본문과 Green 커밋 `94dda39`다. 원본 작업 트리와 로컬 `.env`는 유지하고, 커밋에서 뽑은 격리 사본으로 백엔드 기준선 및 변이 검사를 실행했다. Oracle·Redis Testcontainers, 가짜 게이트웨이, SDK에 연결한 루프백 HTTP 서버를 사용했다. 실제 포트원 결제·조회·취소는 미검증이다.

### AC 1 — 990,000 보유 중 10,000 결제 두 건을 동시 확정한다

✅ 충족

- 테스트는 `cancelsChargeAboveTheLimitAfterCommit` (`backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java:439`)이다. 동시 완료 응답이 CREDITED·REJECTED 각각 한 건, 잔액 1,000,000, 결제에 연결된 CHARGE 한 줄, 실패한 결제의 취소 요청 한 번임을 본다. 취소 시점의 별도 DB 조회에서 REJECTING, 시도 횟수 1, 취소 시작·요청 시각을 읽는다.
- `PaymentSettlement.confirmPaid` (`backend/src/main/java/com/livestream/donation/PaymentSettlement.java:25`)에서 확정하며, Oracle UPDATE가 상한을 판정한다 (`backend/src/main/resources/mapper/donation/PointMapper.xml:64`). `PaymentService.requestRejectionCancellation` (`backend/src/main/java/com/livestream/donation/PaymentService.java:131`)은 취소 시도 UPDATE 후 게이트웨이를 부른다.
- 상한 근처의 지원 값 999,900·1,000,000·1,000,100은 `creditsAtBalanceLimit`과 `rejectsHigherBalance` (`PointPaymentIntegrationTest.java:405`, `:507`)에 있다. 충전은 1,000, 후원은 100 단위여서 일반 경로로는 상한의 ±1에 도달하지 않는다 (`docs/result/spec-fixed.md:190`, `:220`).
- 변이 A에서 상한과 같은 값의 충전을 막자 동시 완료 상태 단언이 실패했다. 변이 B에서 상한을 1포인트 올리자 상한 대상 세 테스트는 통과했다.

### AC 2 — 시작 금액 5,000과 포트원 승인 100이 다르면 전액 취소한다

✅ 충족

- `fullyCancelsMismatchedPayment` (`backend/src/test/java/com/livestream/donation/PointPaymentIntegrationTest.java:474`)는 완료 응답과 저장 상태 REJECTED, 이유 MISMATCH, 잔액 및 CHARGE 0, ERROR를 확인한다. 가짜 게이트웨이의 요청은 해당 결제 한 건이며 잔여 취소액 조건은 null이다. `rejectsMismatches` (`PointPaymentIntegrationTest.java:492`)에는 4,999와 5,001이 있고 동일 금액으로 지급되는 경로는 `PointPaymentIntegrationTest.java:359`에 있다.
- `PaymentSettlement.java:30`에서 비교 및 ERROR를 처리한다. `PaymentService.java:136`에서 MISMATCH의 잔여 취소액 조건을 생략한다. SDK의 전액 취소에서 금액 및 잔여 취소액 조건이 빠진 요청은 `PortOneCancellation.java:26`과 `PortOneCancellationTest.java:89`에서 확인했다.
- 변이 A에서 비워야 할 잔여 취소액 조건에 내부 기록 금액을 넣자 가짜 게이트웨이 요청 단언이 실패했다.

### AC 3 — 취소 결과를 모르면 1분 뒤 CANCELLED 관측으로 마무리한다

⚠️ 부분 충족

- `classifiesPaymentCancellation`, `classifiesHttpErrors`, `stopsAwaitingTimedOutCall` (`backend/src/test/java/com/livestream/donation/PortOneCancellationTest.java:66`, `:89`, `:118`)은 REQUESTED, 502, 시간 초과를 UNKNOWN으로 확인한다. `finishesUnknownCancellationFromLookup` (`backend/src/test/java/com/livestream/donation/PortOneRecoveryIntegrationTest.java:297`)은 UNKNOWN 직후 REJECTING, 59초에 조회 0회, 60초에 재취소 없이 REJECTED 및 누적 취소 요청 1회를 확인한다.
- `PortOneCancellation.java:26`, `PaymentService.java:104`, `ChargePaymentMapper.xml:71`이 응답 분류, 상태 전이, 유예 시간을 구현한다. 1분을 넘긴 첫 재확인으로 CANCELLED를 수습하는 시나리오는 없다.
- 변이 B에서 1분 유예를 0으로 바꾸자 59초 시점의 조회 0회 단언이 실패했다. 기준선과 경계 검색 결과는 아래 명령 목록에 있다.

### AC 4 — 재확인에서 PAID이며 진행 중인 취소가 없을 때만 재시도한다

⚠️ 부분 충족

- `retriesOnlyPaidWithoutCancellationInProgress` (`backend/src/test/java/com/livestream/donation/PortOneRecoveryIntegrationTest.java:324`)는 두 결제를 조회해 진행 중 취소가 없는 결제만 보내고 횟수를 1에서 2로 올리는지 본다.
- `PortOnePaymentGateway.java:63`은 SDK PAID 응답의 REQUESTED 취소 목록을 불리언으로 바꾼다. `PaymentService.java:121`은 이 값을 확인하고, `ChargePaymentMapper.xml:100`은 횟수를 올린다. 통합 테스트가 SDK 조회를 가짜 게이트웨이로 대체하고 불리언을 직접 넣으므로 목록을 읽는 운영 경로는 실행되지 않는다.
- 변이 A에서 서비스의 진행 중 차단 조건을 빼자 요청 횟수 단언이 실패했다. 변이 B에서 SDK PAID 조회가 취소 진행 중을 항상 false로 표시하게 해도 같은 테스트는 통과했다.

### AC 5 — 409 PaymentAlreadyCancelledError를 성공으로 처리한다

✅ 충족

- `classifiesHttpErrors` (`backend/src/test/java/com/livestream/donation/PortOneCancellationTest.java:89`)는 SDK에 로컬 HTTP 409와 PAYMENT_ALREADY_CANCELLED를 보내 SUCCEEDED를 단언한다. 코드 없는 409는 REQUEST_ERROR로 구별한다. `fullyCancelsMismatchedPayment` (`PointPaymentIntegrationTest.java:474`)는 SUCCEEDED를 받은 완료 요청의 REJECTED 응답과 Oracle 저장을 확인한다.
- `PortOneCancellation.java:50`이 SDK의 예외를 SUCCEEDED로 변환한다. `PaymentService.java:138`은 같은 결과를 받아 `ChargePaymentMapper.xml:113`의 조건부 갱신을 호출한다.
- 변이 A에서 해당 409를 UNKNOWN으로 분류하자 실제 SDK를 거친 응답 분류 단언이 실패했다.

### AC 6 — 다섯 번째 시도에도 미확정이면 ERROR를 남기고 한 시간 간격을 적용한다

⚠️ 부분 충족

- `slowsUnsuccessfulCancellationAfterFiveAttempts` (`backend/src/test/java/com/livestream/donation/PortOneRecoveryIntegrationTest.java:345`)는 4회에서 시작해 다섯 번째 실패 뒤 REJECTING과 ERROR를 확인한다. 59분 59초에는 조회·재시도가 없고, 정확히 1시간에 한 번 재시도해 누적 6회를 기록한다.
- `PaymentService.java:145`와 `ChargePaymentMapper.xml:71`이 5회 기준과 시간당 간격을 적용한다. 1시간을 넘긴 첫 재확인과 여섯 번째 시도 뒤 다음 1시간 간격은 직접 검증하지 않는다.
- 변이 A에서 ERROR 시작을 여섯 번째로 늦추자 ERROR 단언이 실패했다. 실행과 경계 검색 결과는 아래 명령 목록에 있다.

### AC 7 — 다시 온 완료·웹훅에 현재 상태를 답하고 중복 지급하지 않는다

⚠️ 부분 충족

- `neverCreditsRetryOfRejectedCharge` (`backend/src/test/java/com/livestream/donation/PortOneRecoveryIntegrationTest.java:114`)는 두 상태에서 재전송된 완료 응답의 상태를 확인한다. 결제 알림은 HTTP 200만 확인한다. 잔액 0, CHARGE 0줄, 기존 취소 1회가 유지된다.
- `PaymentService.complete` (`backend/src/main/java/com/livestream/donation/PaymentService.java:72`)는 현재 상태를 다시 읽어 답한다. `PaymentSettlement.java:26`은 이미 거절 상태인 결제의 지급을 막는다. `PortOneWebhookController.receive` (`backend/src/main/java/com/livestream/donation/PortOneWebhookController.java:33`, `:49`)는 성공 시 본문 없는 200을 보내며 결제 상태는 응답에 포함하지 않는다. 이슈 문장의 '지금 상태를 답한다'는 두 진입점에 적용했다.
- 변이 B에서 일반 완료 요청도 이미 REJECTING인 결제를 다시 취소할 수 있게 하자 취소 요청 한 번 단언이 실패했다.

### AC 8 — 팝업에 취소 중과 두 가지 취소 이유의 문구를 표시한다

✅ 충족

- `backend/src/main/java/com/livestream/donation/PaymentService.java:151`이 저장된 이유를 완료 응답으로 돌려준다. `frontend/src/pages/confirmPointPayment.ts:42`에서 상태 및 이유에 해당하는 문구를 고르고 `frontend/src/components/PointChargeModal.tsx:105`, `:251`의 알림 영역에 보여 준다.
- `frontend/src/components/PointChargeModal.test.tsx:138`, `:150`, `:162`에서 요청 후 세 한국어 문구를 정확히 확인한다. 취소 진행 중에는 시간을 진행시켜 완료 재호출도 없음을 확인했다. 팝업 파일 테스트 21/21.

### 요약

AC 8개 중 — ✅ 4 / ⚠️ 4 / ❌ 0

### 추가 시나리오 제안

- [ ] [경계] `recheck` — 마지막 취소 후 61초에 처음 재확인하여 CANCELLED를 받으면 취소 요청을 추가하지 않고 REJECTED를 기록한다.
- [ ] [경계] `recheck` — 로컬 포트원 HTTP 서버가 PAID와 REQUESTED 취소를 함께 응답할 때 실제 SDK 조회를 거쳐 재취소 및 시도 횟수 증가가 없는지 확인한다. 같은 응답의 취소 목록을 비우면 취소 1회와 횟수 +1을 확인한다.
- [ ] [경계] `recheck` — 다섯 번째 실패 후 1시간 1초에 첫 재확인을 해도 한 번 시도한다. 여섯 번째 실패 직후 1시간 미만에는 건너뛰며, 다음 1시간 경계에서 계속 시도하는 것을 확인한다.
- [ ] [경계] `receive` — REJECTING 및 REJECTED 결제의 서명된 중복 알림에 두 현재 상태가 응답으로 돌아오는지 확인한다. 본문 없는 200이 의도한 웹훅 계약이면 이슈의 현재 상태 응답 조건을 완료 API에만 적용한다고 명시한다.

### 가짜 테스트 및 선택 사항

- 해당 AC를 단독으로 맡은 가짜 테스트는 발견하지 않았다.
- (선택) `PortOneRecoveryIntegrationTest.java:354`의 ERROR 단언은 결제별 ERROR 행에서 `attempt`와 숫자 `5`를 각각 찾는다. 로그 끝의 시도 횟수를 직접 검사하면 결제 ID에 우연히 포함된 5와 구별된다.

### 실행한 명령 목록

백엔드 명령은 모두 JDK 21을 지정하고 격리 사본의 `backend`에서 실행했다. 아래 Gradle 필터는 기존 테스트 메서드에만 적용했다.

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차와 기록 방식 확인.
2. `Get-Content -Raw -Encoding UTF8 .claude/harness.json` 및 같은 방식으로 `docs/result/scenarios/issue-132.md` 읽기 → 대상 경로, 실행기, 8개 AC 대조표 확인. 이슈는 전달받은 본문 사용.
3. `git status --short --branch`, `git log -6 --oneline`, `git diff 5f5f10259 --name-only`, `rg -n -A 34 'GitHub 이슈의 AC와 대조한다' C:/tdd-harness/skills/test-scenarios/SKILL.md` → 깨끗한 이슈 브랜치와 Green 커밋, 변경 파일 20개 및 경계 기준 확인.
4. `git diff 5f5f10259 -- backend/src/main frontend/src/api/points.ts frontend/src/pages/confirmPointPayment.ts`, `Get-Content -Encoding UTF8 docs/result/prd/donation.md`의 D5~D7, `rg -n -i 'should cancel one|should fully cancel|should complete a cancelled|should retry a paid|should log five|should accept repeat|should request a full|should recognize an already|should treat a timed|should show the cancellation-in-progress|should explain a cancelled' backend/src/test frontend/src` → 명명된 12개 시나리오를 찾고 해당 파일의 본문과 구현을 확인.
5. `Get-Content -Encoding UTF8`로 빌드 대상 세 테스트 파일과 팝업 테스트의 해당 절 읽기 → 잔액, 원장, HTTP·취소 횟수, 시간과 화면 단언 확인. `rg`에 사용한 PowerShell 파일명 와일드카드는 종료 코드 1을 반환해 실제 경로 및 `-g` 필터로 다시 검색했다.
6. `npm test -- --run src/components/PointChargeModal.test.tsx` → 테스트 21개 통과.
7. `git archive --format=tar -o <격리경로>/backend.tar HEAD backend`와 `tar -xf <격리경로>/backend.tar -C <격리경로>` → 격리 사본 생성. 첫 사본은 샌드박스 밖 경로에서 보이지 않아 양쪽에서 보이는 전용 경로에 같은 방식으로 다시 만들었다.
8. `gradlew.bat test --console=plain`에 `--tests`를 붙여 `cancelsChargeAboveTheLimitAfterCommit`, `fullyCancelsMismatchedPayment`, `classifiesPaymentCancellation`, `classifiesHttpErrors`, `stopsAwaitingTimedOutCall`, `finishesUnknownCancellationFromLookup`, `retriesOnlyPaidWithoutCancellationInProgress`, `slowsUnsuccessfulCancellationAfterFiveAttempts`, `neverCreditsRetryOfRejectedCharge` 메서드를 지정했다. 첫 시도는 Gradle 입력 `infra/nginx/nginx.conf`가 없어 종료했다. `git archive --format=tar -o <격리경로>/infra.tar HEAD infra`와 `tar -xf <격리경로>/infra.tar -C <격리경로>`로 해당 입력을 복사하고 같은 명령을 다시 실행해 9개 통과. Redis 종료 중 재연결 경고가 있었고 테스트는 성공했다.
9. `Get-Content -Encoding UTF8`로 `PortOneWebhookController.java`, `ChargePaymentRechecker.java`, 원장 집계 SQL 읽기 → 본문 없는 200, 재확인 진입점, 결제에 연결된 CHARGE 집계 확인.
10. 격리 사본에서 `Get-Content -Raw -Encoding UTF8`과 UTF-8 `WriteAllText`로 변이 A 적용 후 `gradlew.bat test --console=plain`에 `--tests`로 `cancelsChargeAboveTheLimitAfterCommit`, `fullyCancelsMismatchedPayment`, `retriesOnlyPaidWithoutCancellationInProgress`, `classifiesHttpErrors`, `slowsUnsuccessfulCancellationAfterFiveAttempts` 지정 → 5/5 의도한 단언에서 실패.
11. `rg -n -g '*Test.java' 'PortOnePaymentGateway|RequestedPaymentCancellation|cancellationPending|1_000_001|999_999|creditsBelow|balance allowance|statusCode\(\)' backend/src/test/java/com/livestream/donation` → 검색에서 SDK 조회용 테스트를 찾지 못했다. `rg -n '59\)|61\)|plusHours\(1\)' backend/src/test/java/com/livestream/donation`의 시간 경계 검색과 대상 본문 대조에서 REJECTING의 59초·60초, 59분 59초·정각은 확인했고 경과 직후 실행은 찾지 못했다.
12. `tar -xf ../backend.tar -C .. backend/src/main`으로 격리 사본의 운영 소스를 복원한 뒤 같은 방법으로 변이 B 적용. `gradlew.bat test --console=plain`에 `--tests`로 `finishesUnknownCancellationFromLookup`, `neverCreditsRetryOfRejectedCharge`, `retriesOnlyPaidWithoutCancellationInProgress`, `cancelsChargeAboveTheLimitAfterCommit`, `creditsAtBalanceLimit`, `rejectsHigherBalance` 지정 → 6개 중 2개가 의도한 단언에서 실패. SDK 진행 중 표시 변이는 통과했고, 지원 단위보다 작은 1포인트 상한 변이에서도 상한 테스트 세 개가 통과했다.
13. `rg -n 'CHARGE_UNIT|amount %|DONATION.*UNIT|class DonationService|amount.*MIN' backend/src/main/java/com/livestream/donation`, `rg -n '포인트를 받|포인트를 주|포인트.*100|100.*포인트|HOLD.*잔액' docs/result/prd/donation.md docs/result/spec-fixed.md backend/src/main/resources/db/migration` → 보유 포인트 변경의 지원 단위 확인. `rg -n`으로 팝업 메시지 렌더링, 응답상태·취소 매퍼의 근거 줄을 확인했다.

### 구현자 보완 시나리오

- [경계] 재확인은 마지막 요청 후 59·60·61초 경계를 확인한다. 60·61초에 CANCELLED를 보면 다시 취소하지 않고 REJECTED로 마친다.
- [경계] SDK 조회가 PAID와 REQUESTED 취소를 함께 읽으면 진행 중으로 표시한다. 취소 목록이 비어 있거나 FAILED만 있으면 진행 중으로 표시하지 않는다.
- [경계] 다섯 번째 실패 이후 첫 재확인이 1시간 정각 또는 1초 뒤에 도착하면 한 번 요청한다. 여섯 번째 실패 뒤에도 1시간이 지나야 다음 요청을 보낸다.
- [경계] 서명된 중복 웹훅은 현재 REJECTING·REJECTED 상태를 응답하며 포인트와 취소 횟수는 최초 처리 기록을 유지한다.


---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-14). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 기존 `charge_payment` 취소 열과 조건부 갱신 재사용, 마이그레이션 변경 없음 — `ChargePayment.java`, `ChargePaymentMapper.java`, `ChargePaymentMapper.xml`
- ✅ 전액 취소 및 결과 분류, 조회에서 진행 중인 취소 확인 — `PaymentGateway.java`, `PortOnePaymentGateway.java`, `GatewayPayment.java`, `PortOneCancellation.java`, `PaymentCancellationResult.java`
- ✅ 확정 후 취소 및 재확인에서 재시도 — `PaymentService.java`, `PaymentSettlement.java`, `ChargePaymentRechecker.java`
- ✅ 완료 응답에 `rejectReason` 추가 — `PaymentCompletionResponse.java`, `PaymentRejectReason.java`, `frontend/src/api/points.ts`
- ✅ 기존 테스트 기대값 유지, 시나리오 추가 — `PointPaymentIntegrationTest.java`, `PortOneRecoveryIntegrationTest.java`, `PointChargeModal.test.tsx`
- ❌ 목록 밖: 기존 웹훅 성공 응답에 거절 상태 JSON 추가. AC 7에 대응하며 이슈의 API·기존 파일 목록에는 없다 — `backend/src/main/java/com/livestream/donation/PortOneWebhookController.java`
- ❌ 목록 밖: 팝업과 모바일 복귀가 함께 쓰는 문구 함수 변경. 시나리오 시그니처에는 있으며 이슈의 기존 파일 목록에는 없다 — `frontend/src/pages/confirmPointPayment.ts`

목록에 있으나 바뀌지 않음:

- `frontend/src/components/PointChargeModal.tsx`. 기존 호출부가 공용 문구 함수의 결과를 그대로 표시한다.

### 🔴 1 — 늦게 도착한 PAID와 취소 반영이 겹치면 더 최근 CANCELLED를 잃는다

- 위치: `backend/src/main/java/com/livestream/donation/PaymentService.java:106`, `backend/src/main/java/com/livestream/donation/PaymentSettlement.java:68`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:41`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:113`
- 상황: READY인 금액 불일치 결제의 오래된 PAID 조회 응답이 지연된다. 그사이 새 CANCELLED를 조회한 웹훅의 `finishRejection`이 READY에서 0행을 반환한다. 지연된 PAID가 그 틈에 REJECTING을 커밋하고, 취소 요청은 결과 모름으로 끝난다. 웹훅이 이어서 실행돼도 CANCELLED가 저장되지 않는다. 더 최근 취소를 확인한 웹훅이 REJECTING을 답하고 이미 취소된 결제에 취소 요청도 한 번 보낸다.
- 근거: CANCELLED는 REJECTING만 대상으로 하는 갱신과 확정 전 상태만 대상으로 하는 갱신으로 나뉜다. 두 호출 사이에는 잠금과 트랜잭션이 없다. 뒤쪽 갱신과 FAILED 관측 갱신은 모두 REJECTING에서 0행이다. D5·D6은 조회와 쓰기 순서가 엇갈려도 가장 최근 포트원 상태가 효력을 가져야 한다.
- 제안 시나리오: - [ ] [경계] `receive` — should persist the newer cancellation when latches release an older paid lookup after the newer cancelled lookup's first update returns without changing the ready payment

### 🔴 2 — 늦게 깨어난 작업이 재시도 직후 취소 요청을 한 번 더 보낸다

- 위치: `backend/src/main/java/com/livestream/donation/PaymentService.java:119`, `backend/src/main/java/com/livestream/donation/PaymentService.java:132`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:100`
- 상황: 시도 4회의 REJECTING 결제에서 작업자 A가 5회차를 기록하고 커밋한 직후 포트원 호출 전에 멈춘다. 1시간 뒤 다른 인스턴스의 작업자 B는 PAID이며 진행 중인 취소가 없음을 보고 6회차를 보내고 REQUESTED를 받는다. 직후 A가 깨어나 5회차 예약으로 실제 취소 요청을 보낸다. 시간당 한 번이어야 할 외부 요청이 연달아 두 번 전송되고, 두 번째 요청 시점에는 이미 진행 중인 취소가 있다.
- 근거: `recordCancellationAttempt`의 이전 횟수·상태·시각 조건은 시도 예약에만 적용된다. 한 번 예약한 호출은 Redis 잠금과 재확인 시간 한도가 지나고 다른 작업이 같은 결제를 다시 예약해도 `gateway.cancelPayment`까지 진행한다. 중복 요청 전송은 코드에서 확인했다. 중복 환불 여부는 확인하지 않았다.
- 제안 시나리오: - [ ] [경계] `recheck` — should avoid sending a superseded cancellation attempt when a latch pauses attempt five after its commit and another worker sends attempt six an hour later before the latch is released

### 🟡 1 — 다섯 번 기준이 서비스와 SQL에 따로 있다

- 위치: `backend/src/main/java/com/livestream/donation/PaymentService.java:21`, `backend/src/main/java/com/livestream/donation/PaymentService.java:147`, `backend/src/main/resources/mapper/donation/ChargePaymentMapper.xml:71`
- 같은 정책값이 Java의 ERROR 기준과 SQL의 재시도 간격 기준에 각각 들어 있다. 하나를 조정하면 경보와 시간당 재시도 전환이 달라진다. 둘에서 같은 정책값을 쓰도록 정리할 수 있다.

**요약** — `🔴 2 / 🟡 1 / ⚪ 0 · 범위 ❌ 2`

**판단하지 않은 것**

- AC별 시험 충족 여부는 앞 단계의 검증 범위다. 새 테스트 파일은 범위 대조에서 운영 코드로 세지 않았다.
- 비밀값·취약점·개인정보는 보안 점검 범위다. 회원이 요청하는 충전 취소와 포인트 보류는 #134 범위다.
- 코드와 고정 SDK 바이너리를 읽어 판정했다. 제안한 동시 실행 시나리오는 실행하지 않았다. 포트원 실호출도 하지 않았다.

**실행한 명령 목록**

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md`와 `Get-Content -Raw -Encoding UTF8 .claude/harness.json`으로 리뷰 절차와 리뷰 대상 경로를 확인했다.
2. `git status --short --branch`, `git diff 5f5f10259 --stat`, `git diff 5f5f10259 --name-status`로 브랜치와 미커밋 보완을 포함한 변경을 확인했다. `rg -n '^#{2,4} '`으로 시나리오·PRD·컨벤션 절을 찾았다. `git diff --diff-filter=M 5f5f10259`에서 기존 테스트의 변경을 확인했다.
3. `Get-Content -Encoding UTF8`으로 시나리오의 시그니처·위험, donation D1·D5·D6·D7·결제 결정, 트래픽·계층 규칙을 읽었다. `git diff 5f5f10259`으로 대상별 운영 변경을 확인했다. 테스트의 0줄 문맥 diff에서 기존 기대값 삭제·수정이 없음을 확인했다.
4. `Get-Content -Encoding UTF8`으로 결제 서비스·확정·재확인·웹훅·매퍼·포트원 어댑터·UI 호출부를 줄 번호와 함께 읽었다. `rg -n`으로 호출 관계, 기존 마이그레이션, 포트원 SDK 고정 버전과 시나리오의 기존 리뷰 절 유무를 확인했다. `git diff --check 5f5f10259`에서 운영 파일 공백 오류가 없었다. 마이그레이션·nginx·의존성 파일·팝업 파일로 제한한 `git diff --name-status`는 출력이 없었다.
5. 로컬 Gradle 캐시의 `server-sdk-0.24.2.jar`에 `jar tf`와 `javap`를 실행해 취소 예외 타입과 Java 호출 시그니처를 확인했다. 마지막 `git diff --name-status`와 `git diff --diff-filter=M --numstat`로 범위를 재확인했다. 기존 테스트 3개는 모두 삭제 0줄이었다.

### 리뷰 결함 테스트 시나리오

- [경계] READY의 더 최근 CANCELLED를 반영하는 동안 더 오래된 PAID를 처리해도 최종 상태와 관측 시각은 CANCELLED에 따른다.
- [경계] 다섯 번째 취소 시도 커밋 직후 작업을 멈추고 여섯 번째 시도 요청이 끝난 다음 재개하면 게이트웨이 취소 호출은 한 번이다.

### 결함 처리

- 🔴 1 — 최신 CANCELLED 관측이 누락되는 경합을 재현하고, 취소 반영 순서를 수정했다.
- 🔴 2 — 대체된 취소 시도가 다시 요청하는 경합을 재현하고, 요청 직전에 최신 시도 번호를 확인한다.

### 구현자 이견

웹훅은 AC 7을 적용해 서명을 검증한 결제 알림의 REJECTING·REJECTED만 상태를 응답한다. 팝업의 이유별 문구는 모바일 복귀와 공유하는 기존 함수에 적용했다.

### 보완 검증

- 웹훅 AC 보완에서 Red는 백엔드 25개 중 상태 JSON 단언 1개가 실패했다. 60·61초와 1시간 정각·1초 이후 및 다음 시간당 재확인 경계는 통과했다.
- 리뷰 Red는 Oracle·Redis와 로컬 SDK를 사용하는 6개 중 동시성 2개가 실패했다. CANCELLED 관측이 누락돼 REJECTING에 머물렀고, 여섯 번째 시도 뒤 다시 깨어난 작업이 취소를 보내 요청이 2회였다.
- 확정 가능한 상태에 CANCELLED 관측을 먼저 적용하고, 이어서 새로 REJECTING이 된 결제를 마무리한다. 취소 요청 직전에는 여전히 REJECTING이며 기록한 시도 번호가 최신인지 재확인한다. 수정 후 결제 대상 63개가 통과했다. SDK 0.24.2의 루프백 PAID 조회는 취소 목록 없음·FAILED·REQUESTED를 모두 검증했다.
- 외부 호출 직전의 상태 재확인과 실제 네트워크 송신 사이에 프로세스가 중단되는 경우까지 원자적으로 보장하려면 포트원에서 검사하는 요청 순서 보장이 필요하다. 실제 포트원 동작은 미검증이다.
- 리팩토링 점검은 변경 파일 내 중복, 이름, 책임, 복잡도와 컨벤션을 대조했다. 취소 시도 기준의 Java·SQL 중복은 후속 장부에 남겼다.

## 보안 점검

- 🔴 발견 없음. 변경된 웹훅의 서명 검증, 초과 본문 차단, 503 응답과 결제 소유권 검사 경로를 확인했다. 거절 웹훅 응답은 상태 한 필드만 담는다. 브랜치 변경에 환경 파일·비밀값·개인정보 로그가 추가되지 않았다.
- 🟡 발견 없음. 프런트엔드 타입 검사 통과.
- ⚪ Trivy 0.70.0에서 최신 DB로 백엔드 잠금 파일을 검사했다. 기존 예외 6건의 재검토 기한은 2027-03-10이며, 예외 적용 후 취약점 0건이다. 이 이슈는 잠금 파일을 변경하지 않았다.
- 프런트엔드 의존성 감사 명령은 npm 레지스트리 DNS 조회 실패(ENOTFOUND)로 결과를 받지 못했다.
- 실 포트원 결제·조회·취소와 E2E는 미실행이다.

전체 검증: `verify` 통과, 코드 지문 d8a5de2aca69d605c52b4f27d1eb4b4f0f2fe7b2

- Gradle 빌드와 Oracle·Redis 테스트 1,084개, 프런트엔드 린트·빌드와 테스트 413개, perf lint가 통과했다.

## 🟡 처리

- 코드 리뷰 🟡 1: 장부
