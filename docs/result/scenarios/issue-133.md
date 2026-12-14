# 이슈 #133 — 충전 내역에서 결제수단과 상태를 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/133
> PRD: `docs/result/prd/donation.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

D5의 결제 연결을 사용한다. `charge_payment_id`가 비어 있는 원장의 충전만 무료로 표시하고, 연결된 줄은 저장된 결제의 수단·상태·포트원 결제 번호를 읽는다. D8에 따라 자동 취소에는 원장 줄과 충전 후 잔액이 없다. PRD의 충전 내역 결정에 따라 원장 줄에는 원장 시각, 자동 취소에는 결제 시작 시각을 쓴다.

### 타입

- `GET /api/me/points/charges?year={year}&month={month}&cursor={cursor}`의 응답은 `HistoryPage<ChargeHistoryItem>`이다. 요청의 선택값인 커서(다음 페이지를 읽기 위한 마지막 항목의 식별자)는 `L-{원장 ID}` 또는 `P-{결제 행 ID}`다. 한 번에 20건을 반환하며, `hasMore`가 참이면 마지막 항목의 `id`를 다음 요청에 쓴다.
- `PointHistoryController.charges(LoginMember member, int year, int month, String cursor)`와 `PointHistoryService.charges(long memberId, HistoryPeriod period, HistoryPeriod.ChargeCursor cursor)`는 `HistoryPage<ChargeHistoryItem>`을 반환한다. `HistoryPeriod.ChargeCursor.parse(String)`는 입력이 생략되면 null, 유효한 입력이면 출처와 양의 정수 ID를 반환한다.
- `PointMapper.findCharges(long memberId, HistoryPeriod period, HistoryPeriod.ChargeCursor cursor)`는 같은 회원과 월 안의 기록을 시각 내림차순, L 우선, 출처별 숫자 ID 내림차순으로 최대 21건 반환한다.
- `ChargeHistoryItem(String id, OffsetDateTime chargedAt, long amount, Long balanceAfter, String paymentId, String method, String status)`. 무료 항목의 `paymentId`와 자동 취소 항목의 `balanceAfter`는 null이다. 수단은 `KAKAOPAY`·`TOSSPAYMENTS`·`NICEPAYMENTS`·`FREE`, 상태는 `CREDITED`·`CANCELLING`·`CANCELLED`·`REJECTING`·`REJECTED`다.
- 화면 API `fetchChargeHistory(period: HistoryMonth, cursor?: string, signal?: AbortSignal): Promise<HistoryPage<ChargeHistoryItem>>`에서 항목의 `id`는 문자열, `chargedAt`은 시각 문자열, `balanceAfter`는 `number | null`, `paymentId`는 `string | null`이다. `MyPointsPage`는 별도 Props를 받지 않는다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 커서가 비어 있거나 허용된 접두사와 양의 정수 ID 형식에 맞지 않음 | `INVALID_INPUT` | 400 |
| 커서의 항목이 해당 회원과 월의 조회 대상에 없음 | 빈 페이지 | 200 |

## 범위 확인

충전 내역 API·매퍼 조회·화면·내역 테스트와 결제 회원·시각·ID 색인을 다룬다. 사용 내역의 숫자 `beforeId`와 응답은 유지한다. 결제 상태 전환과 포인트 계정 갱신은 범위 밖이며, 취소 버튼과 `cancellable`·`cancelFailed`는 #134에서 한다. 실제 포트원 호출은 미검증이다.

## 테스트 시나리오

### 정상

- [x] [정상] `charges` — should return paid and free charges with their payment details when both were credited
- [x] [정상] `charges` — should show a rejected limit payment without a balance when it has no ledger entry
- [x] [정상] `charges` — should show both automatic cancellation states without balances when the member has no hold account
- [x] [정상] `charges` — should preserve the linked payment status and ledger balance when a credited charge is being cancelled or was cancelled
- [x] [정상] `MyPointsPage` — should show charge columns in order with Korean payment methods and statuses when the charge tab is opened

### 경계

- [x] [경계] `charges` — should return twenty items then one without gaps or duplicates when fifteen ledger charges and six automatic cancellations share a page boundary
- [x] [경계] `charges` — should use ledger and payment start times respectively when charges cross Korean midnight into December
- [x] [경계] `MyPointsPage` — should show a dash in the balance column when an automatic cancellation has no resulting balance

### 예외

- [x] [예외] `charges` — should return no items when payments are only ready expired or failed
- [x] [예외] `charges` — should return no items when a ledger or payment cursor belongs to another member
- [x] [예외] `charges` — should return invalid input when a cursor is malformed even without a hold account

### 검증 후 추가 (자동 메우기)

- [x] [경계] `charges` — should return an empty 200 page for well-formed cursors at ID 1, 9223372036854775806, and 9223372036854775807 when none identifies a charge for the requesting member

- 바로 통과: `acceptsValidCursorIdBoundaries` (`PointHistoryIntegrationTest`)

### 리뷰 후 추가

- [x] [예외] `MyPointsPage` — should show the rejected payment in the open charge history when mobile confirmation returns REJECTED after the first history response

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `charges` — should return no items when payments are only ready expired or failed | `backend/src/main/java/com/livestream/donation/PointHistoryService.java:18`의 보유 계정 조회와 `backend/src/main/resources/mapper/donation/PointMapper.xml:27`의 원장 조회는 원장 없는 결제를 반환하지 않는다. | #77 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 카카오페이 충전과 무료 충전 2건을 최근순으로 반환하고 구분·상태를 표시 | 테스트 | `return paid and free charges`. 5,000P·1,000P는 예시값이다. |
| 2. 상한으로 자동 취소된 결제의 상태와 빈 잔액 표시 | 테스트 | `show a rejected limit payment` 및 `show a dash in the balance column`. 포인트 상한 판정은 선행 이슈에서 처리한다. |
| 3. READY·EXPIRED·FAILED 제외 | 테스트 | `return no items when payments are only ready expired or failed`. |
| 4. 섞인 21건을 커서로 20건·1건씩 중복과 누락 없이 반환 | 테스트 | `return twenty items then one without gaps or duplicates`. 19건과 20건의 한 페이지 응답은 기존 통합 테스트에서 문자열 ID로 계속 확인한다. |
| 5. 한국 시간 월 경계 | 테스트 | `use ledger and payment start times respectively`. 자정 직전·정각·직후를 확인한다. |
| 6. 타 회원 커서 격리, 잘못된 커서에 400 INVALID_INPUT | 테스트 | `return no items when a ledger or payment cursor belongs to another member` 및 `return invalid input when a cursor is malformed`. |
| 7. 화면 열 순서와 네 결제수단 표기 | 테스트 | `show charge columns in order with Korean payment methods and statuses`. |

**커버리지:** AC 7개 / 시나리오 11개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 금액 불일치 자동 취소 시 보유 계정이 만들어지지 않음 | 시나리오 | `show both automatic cancellation states without balances`와 `return invalid input when a cursor is malformed`. |
| 회원 취소 상태에서 잔액이 현재 계정 잔액으로 덮임 | 시나리오 | `preserve the linked payment status and ledger balance`. |
| 같은 시각의 두 출처가 페이지 경계에서 빠짐 | 시나리오 | `return twenty items then one without gaps or duplicates`. |

## Red 기록

### 러너 결과

- 백엔드 종료 코드 1. 통합 테스트 24개 중 18개 실패. 추가 테스트 중 자동 취소 누락, 결제 연결 정보 누락, 문자열 ID 불일치, 계정이 없을 때 잘못된 커서의 200 응답, 타 회원 커서가 무시된 결과를 확인했다. 기존 테스트 10개는 충전 내역의 문자열 ID 계약과 맞지 않아 실패했다.
- 프론트엔드 종료 코드 1. 화면 테스트 10개 중 3개 실패. 새 열의 부재, null 잔액에 대한 렌더링 오류, 기존 페이지 테스트의 충전 포인트 열 위치 불일치를 확인했다.
- 시나리오 11개와 추가 테스트 11개가 일치한다. 기존 API와 화면에 도달해 새 계약의 차이를 관찰할 수 있어 stub을 만들 필요가 없었다.

### 기존 구현으로 통과

- `should return no items when payments are only ready expired or failed` — `backend/src/main/resources/mapper/donation/PointMapper.xml:27`의 원장 조회.

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## Green 기록

- Oracle 통합 테스트 24개 및 화면 테스트 10개 통과. 새 시나리오 11개를 모두 확인했다.
- 프론트엔드 타입 검사 오류 0개. 변경 범위의 프론트엔드 린트 오류 0개, 기존 결제 효과의 경고 2개.
- 하네스 커버리지 명령 미설정으로 커버리지는 미측정이다.
- 실제 포트원 호출은 미검증이다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-14). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 카카오페이 5,000P와 무료 1,000P 충전 두 건을 최근순으로 반환하고 수단과 상태를 표시한다

✅ 충족

- 테스트 `distinguishesPaidAndFreeCharges` (`backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:53`). 실제 결제 행과 원장 두 행을 저장하고, API의 항목 수와 순서 및 금액·시각·결제 번호·수단·상태를 항목별 전체 JSON으로 확인한다. 5,000P와 1,000P는 예시값이다.
- 구현 `findCharges` (`backend/src/main/resources/mapper/donation/PointMapper.xml:26`). 원장의 결제 연결이 비어 있으면 `FREE`와 `CREDITED`를 부여하고 연결된 행은 해당 회원의 결제 수단·상태를 읽는다. 원장 시각을 포함해 내역을 내림차순 정렬한다(`:54`).

### AC 2 — 상한 초과로 거절된 결제는 `REJECTED`로 표시하고 충전 후 보유 포인트는 비운다

✅ 충족

- 테스트 `includesRejectedLimitPayment` (`backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:73`)가 상한으로 거절된 결제만 저장하고 `P-` 항목의 `REJECTED`와 명시적인 `balanceAfter: null`을 확인한다. `should show a dash in the balance column when an automatic cancellation has no resulting balance` (`frontend/src/pages/MyPointsHistory.test.tsx:106`)는 `REJECTED` 응답을 받은 화면의 네 번째 셀을 `-`로 확인한다.
- 구현 `findCharges` (`backend/src/main/resources/mapper/donation/PointMapper.xml:38`)가 자동 취소 결제의 상태를 읽고 잔액으로 SQL `NULL`을 반환한다. `HistoryRow` (`frontend/src/pages/MyPointsPage.tsx:278`)가 null 잔액을 `-`로 그린다(`:285`).

### AC 3 — `READY`·`EXPIRED`·`FAILED` 결제만 있으면 내역을 비운다

✅ 충족

- Red에서 기존 구현으로 통과한 `excludesPaymentsThatDidNotComplete` (`backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:168`)를 확인했다. 보유 계정을 만든 뒤 같은 회원과 같은 달의 세 상태를 각각 실제 DB에 삽입한다. HTTP 200과 `items` 배열의 존재를 검사하는 헬퍼(`:450`, `:455`)를 거쳐 빈 배열임을 단언한다. 이 구성은 계정 부재로 인한 조회 생략과 응답 필드 누락을 배제한다. 같은 조회 경로의 `includesRejectedLimitPayment`(`:73`)는 원장 없는 결제가 실제 반환되는 사례를 검증한다.
- 구현 `findCharges` (`backend/src/main/resources/mapper/donation/PointMapper.xml:36`)에서 연결된 원장은 `CREDITED`·`CANCELLING`·`CANCELLED`, 자동 취소 결제는 `REJECTING`·`REJECTED`만 포함한다(`:40`).

### AC 4 — 섞인 21건을 커서로 20건과 1건씩 이어 읽으며 중복과 누락이 없다

✅ 충족

- 테스트 `pagesMixedRowsAcrossATimestampTie` (`backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:121`)가 원장 15건과 자동 취소 6건을 저장한다. `assertTwoChargePages`(`:402`)가 실제 첫 페이지의 마지막 ID를 다음 요청에 넘겨, 저장한 전체 ID가 두 페이지에 정확한 순서로 한 번씩 나오고 `hasMore`가 각각 참과 거짓임을 확인한다. 같은 시각에서 `L` 다음에 `P`로 넘어가는 경계와 `P` 커서도 검사한다(`:135`). 19·20건은 `returnsOnePageForNineteen`과 `returnsOnePageForTwenty`(`:264`, `:270`)가 한 페이지로 확인한다.
- 구현 `findCharges` (`backend/src/main/resources/mapper/donation/PointMapper.xml:46`)가 커서 뒤를 시각 내림차순, `L` 우선, 출처별 숫자 ID 내림차순으로 조회한다. `HistoryPage.from` (`backend/src/main/java/com/livestream/donation/HistoryPage.java:10`)이 최대 21건 중 20건을 반환하고 21번째 항목으로 `hasMore`를 판정한다. 화면은 마지막 항목 ID를 넘기고(`frontend/src/pages/MyPointsPage.tsx:94`), API 클라이언트는 `cursor` 쿼리로 전송한다(`frontend/src/api/pointHistory.ts:45`).

### AC 5 — 한국 시간으로 12월이 시작되기 전의 충전은 12월 내역에서 제외한다

✅ 충족

- 테스트 `choosesTheTimestampFromEachSource` (`backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:141`)가 자정 직전·정각·직후의 ID와 응답 시각을 실제 월별 조회로 확인한다. 연결 결제의 시작 시각과 원장 시각이 다른 사례 및 자동 취소의 시작 시각과 취소 완료 시각이 다른 사례를 구성했다. `includesKoreanMidnightInDecember`(`:251`)는 원장 단독으로도 자정 직전·정각·직후를 확인한다.
- 구현 `HistoryPeriod.of` (`backend/src/main/java/com/livestream/donation/HistoryPeriod.java:15`)가 한국 시간 월초를 UTC로 바꾼다. `findCharges`는 원장과 자동 취소 각각의 `created_at`에 월초 이상, 다음 월초 미만 조건을 적용한다(`backend/src/main/resources/mapper/donation/PointMapper.xml:35`, `:41`).

### AC 6 — 타 회원의 커서로 다른 회원의 내역을 볼 수 없고, 잘못된 형식은 400 `INVALID_INPUT`이다

⚠️ 부분 충족

- 테스트 `rejectsBothKindsOfForeignCursor` (`backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:180`)가 타 회원의 `L`과 `P` 커서를 각각 넣어서 빈 배열을 확인하고, 커서를 생략하면 로그인 회원의 자체 기록이 나오는지도 확인한다. `rejectsMalformedCursorsWithoutAnAccount`(`:194`)는 계정 없이도 빈 값, 잘못된 접두사, 0, 음수, 부호, 소수, `long` 범위 초과를 모두 HTTP 400 및 `INVALID_INPUT`으로 확인한다.
- 구현 `PointHistoryController.charges` (`backend/src/main/java/com/livestream/donation/PointHistoryController.java:20`)가 인증된 회원 ID를 사용한다. `findCharges` (`backend/src/main/resources/mapper/donation/PointMapper.xml:34`, `:40`, `:47`)가 회원과 월을 걸러 만든 내역에서만 커서 기준 행을 찾아 타 회원 커서에 빈 페이지를 반환한다. `HistoryPeriod.ChargeCursor.parse` (`backend/src/main/java/com/livestream/donation/HistoryPeriod.java:30`)가 양의 `long` ID 형식을 검증한다.
- 테스트 갭은 숫자 범위의 유효 쪽 경계다. 통합 테스트의 `:194–199`를 읽어 0과 최댓값 바로 다음은 400으로 확인했으나, 유효 최솟값 1과 `long` 최댓값 바로 아래와 최댓값이 형식 오류 없이 받아들여지는 단언은 없음을 확인했다. 통합 테스트·화면 테스트의 커서 관련 단언을 검색해도 해당 입력의 200 응답 확인은 없었다.

### AC 7 — 화면에 충전 내역 열 다섯 개와 네 가지 구분의 한국어 이름을 표시한다

✅ 충족

- 테스트 `should show charge columns in order with Korean payment methods and statuses when the charge tab is opened` (`frontend/src/pages/MyPointsHistory.test.tsx:80`)가 열 제목의 정확한 순서와 각 행의 구분·상태 셀을 DOM에서 확인한다. API 응답의 코드에서 카카오페이·토스페이먼츠·나이스페이먼츠·무료로 변환되는 동작을 확인한다.
- 구현 `MyPointsPage` (`frontend/src/pages/MyPointsPage.tsx:32`)가 열을 지정하고 표 헤더를 그린다(`:235`). `HistoryRow`(`:278`)가 결제 수단과 상태 코드를 한국어 표기로 바꾼다(`:39`, `:46`).

### 요약

AC 7개 중 — ✅ 6 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `charges` — should return an empty 200 page for well-formed cursors at ID 1, 9223372036854775806, and 9223372036854775807 when none identifies a charge for the requesting member

### 가짜 테스트 목록

발견한 항목 없음. Red 기록의 `Red에서 고친 테스트`는 `없음`으로 기록되어 있다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 지침과 산출물 형식 확인.
2. `Get-Content -Raw -Encoding UTF8 .claude/harness.json` 및 `Select-String -LiteralPath C:\tdd-harness\skills\test-scenarios\SKILL.md -Encoding UTF8 -Pattern '6. GitHub' -Context 0,58` → 시나리오 경로와 경계 기준 확인.
3. `git status --short --branch` 및 `git diff --name-only b4227459efdc67924c935011808276eea8c3a8a3..4c8d3af` → 작업 브랜치와 검토 범위 확인.
4. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-133.md` → AC 대조표와 Red·Green 기록 확인. `Select-String`에서 PRD의 독립 제목이 나오지 않아 `rg -n '충전 내역|결제 시작 시각' docs/result/prd/donation.md`로 충전 내역 표의 287행을 찾았다.
5. `rg -n 'void |test\(|it\(' backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java frontend/src/pages/MyPointsHistory.test.tsx` → 통합 테스트와 화면 테스트 이름 및 위치 확인.
6. `Get-Content -Encoding UTF8`로 `PointHistoryIntegrationTest.java`, `PointMapper.xml`을 줄 번호와 함께 읽음 → 실제 API 단언·커서 구현 확인. 출력에서 잘린 통합 테스트의 203–224행은 별도 명령으로 다시 읽었다.
7. `Get-Content -Encoding UTF8`로 `MyPointsHistory.test.tsx`, `MyPointsPage.tsx`, `PointHistoryController.java`, `PointHistoryService.java`, `HistoryPeriod.java`, `pointHistory.ts`, `docs/result/prd/donation.md`의 해당 줄을 읽음 → 화면·API 연결과 SQL 조회 계약 확인.
8. `Get-Content -Encoding UTF8`로 `HistoryPage.java`, `V22__create_charge_payment.sql`, `V10__create_point_account.sql`, `ChargeHistoryItem.java`를 읽음 → 페이지 크기, 원장과 결제 행의 ID 및 응답 타입 확인. `rg -n`으로 색인과 400 `INVALID_INPUT` 정의, PRD의 자동 취소 원장 규칙을 확인했다.
9. `git rev-parse --short HEAD`, `git check-attr text eol -- docs/result/scenarios/issue-133.md`, `git ls-files --eol docs/result/scenarios/issue-133.md` 및 `Select-String` → `4c8d3af`와 문서의 LF 줄 끝 및 기존 검증 절 부재 확인.
10. `rg -n '922337203685477580[678]|[LP]-1[^0-9]' backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java frontend/src/pages/MyPointsHistory.test.tsx` → 범위 초과 입력만 발견. ID 1과 최댓값 바로 아래와 최댓값의 200 단언 없음.

이번 단계는 소스와 테스트 단언을 대조했다. 테스트 재실행과 변이 검사는 미실행이다.

---

## AC 검증 (재검증 2026-12-14)

> `harness:ac-verifier` 출력 원문 (2026-12-14). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 6 — 타 회원의 커서로 다른 회원의 내역을 볼 수 없고, 잘못된 형식은 400 `INVALID_INPUT`이다

✅ 충족

- `rejectsBothKindsOfForeignCursor` (`backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:180`)는 로그인 회원과 타 회원의 실데이터를 삽입하고, 타 회원의 원장·결제 커서를 각각 보내 HTTP 200과 빈 배열을 확인한다. 커서를 빼면 로그인 회원의 기록만 반환되는 것도 확인한다.
- `rejectsMalformedCursorsWithoutAnAccount` (같은 파일 194행)는 보유 계정이 없는 회원으로 빈 문자열, 잘못된 접두사, 0, 음수, 부호, 소수, `9223372036854775808` 등을 전송하고 각각 400과 응답 코드 `INVALID_INPUT`을 확인한다.
- 자동 메우기로 추가된 `acceptsValidCursorIdBoundaries` (같은 파일 205행)는 11월의 실제 결제 기록으로 조회 경로가 동작함을 확인한 뒤, 해당 회원의 기록이 없는 12월에 `L-`과 `P-` 각각에 ID 1, 9223372036854775806, 9223372036854775807을 넣는다. 여섯 요청 모두 `chargePage` (467행)에서 HTTP 200, `chargeIds` (472행)에서 실제 `items` 배열의 존재를 검사하고, 빈 배열과 불리언 `hasMore: false`를 단언한다. 유효 최솟값과 최댓값 바로 아래 및 최댓값을 형식 오류로 처리하면 실패한다. ID 0과 최댓값 바로 다음을 거절하는 기존 단언과 함께 첫 판정의 경계 갭을 메운다.
- `PointHistoryController.charges` (`backend/src/main/java/com/livestream/donation/PointHistoryController.java:20`)는 인증 회원 ID를 사용하고 조회 전에 커서를 파싱한다. `HistoryPeriod.ChargeCursor.parse` (`backend/src/main/java/com/livestream/donation/HistoryPeriod.java:30`)가 접두사와 양의 `long` 범위를 확인한다. `GlobalExceptionHandler.handleBusiness` (`backend/src/main/java/com/livestream/common/error/GlobalExceptionHandler.java:15`)가 오류의 상태와 코드를 응답한다. `PointHistoryService.charges` (`backend/src/main/java/com/livestream/donation/PointHistoryService.java:16`)가 호출하는 `findCharges` (`backend/src/main/resources/mapper/donation/PointMapper.xml:26`)는 회원과 월을 제한한 원장 및 결제 행(34–41행)에서만 커서 행을 찾는다(47행).

### 요약

재검증 대상 AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

발견한 항목 없음. Red 기록의 기존 구현 통과 항목은 AC 3에 해당한다. Red에서 고친 테스트는 없다. 자동 메우기의 바로 통과 항목은 API 응답을 직접 단언한다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차와 기록 형식 확인.
2. `Get-Content -Encoding UTF8 .claude/harness.json` 및 `Select-String -Path C:\tdd-harness\skills\test-scenarios\SKILL.md -Encoding UTF8 -Pattern '6\. GitHub 이슈의 AC와 대조한다' -Context 0,34` → 시나리오 경로, 테스트 명령, 경계 조건 판정 기준 확인.
3. `git status --short --branch`, `git rev-parse HEAD`, `git show --stat --oneline HEAD` → 작업 브랜치와 검토 HEAD `3cc79fc` 확인.
4. `rg -n`으로 시나리오 문서의 Red·검증 절, PRD의 충전 내역 행, 백엔드의 커서 테스트와 구현 위치를 찾았다. `Get-Content -Encoding UTF8`로 `issue-133.md`, `donation.md`, `PointHistoryIntegrationTest.java`, `PointHistoryController.java`, `PointHistoryService.java`, `HistoryPeriod.java`, `PointMapper.xml`, `GlobalExceptionHandler.java`의 해당 범위를 읽었다.
5. `Test-Path`로 Liberica JDK 21 실행 파일을, `Get-Command docker`로 Docker 실행 파일을 확인했다. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/TestcontainersConfiguration.java`로 테스트 DB 및 Redis 연결 구성을 확인했다. `git ls-files --eol docs/result/scenarios/issue-133.md`로 문서의 LF 줄 끝을 확인했다.
6. `backend`에서 JDK 21로 `gradlew.bat test --tests 'com.livestream.donation.PointHistoryIntegrationTest*'` 실행 → 종료 0, 테스트 이미 최신 상태. 같은 명령에 `--rerun-tasks`를 추가해 재실행 → 종료 0, `BUILD SUCCESSFUL`.
7. `rg -n --glob 'TEST-*PointHistoryIntegrationTest*.xml'`으로 테스트 결과의 테스트 묶음과 AC 6의 세 표시명을 확인했다. Oracle 통합 테스트는 충전 21개와 후원 4개가 모두 통과했다(실패·오류·건너뜀 0).

변이 검사와 실제 포트원 호출은 미실행이다.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-14). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ `charge_payment(member_id, created_at, id)` 색인 — `backend/src/main/resources/db/migration/V26__index_charge_payment_history.sql`
- ✅ `GET /api/me/points/charges`의 `cursor`, `L-`·`P-` 문자열 ID, `paymentId`·`method`·`status` 및 원장 없는 결제의 빈 잔액 — `backend/src/main/java/com/livestream/donation/PointHistoryController.java`, `backend/src/main/java/com/livestream/donation/ChargeHistoryItem.java`
- ✅ 충전 기간·커서 파싱, 서비스 및 매퍼 조회 — `backend/src/main/java/com/livestream/donation/HistoryPeriod.java`, `backend/src/main/java/com/livestream/donation/PointHistoryService.java`, `backend/src/main/java/com/livestream/donation/PointMapper.java`, `backend/src/main/resources/mapper/donation/PointMapper.xml`의 `findCharges`
- ✅ 충전 요청 파라미터와 화면 열 및 표기 — `frontend/src/api/pointHistory.ts`, `frontend/src/pages/MyPointsPage.tsx`
- ✅ 기존 백엔드 내역 테스트의 기대값 변경은 충전 ID와 커서 전환에 해당 — `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java`
- ✅ 기존 화면 내역 테스트의 기대값 변경은 충전 커서와 새 열 위치에 해당 — `frontend/src/pages/MyPointsHistory.test.tsx`

목록에 있으나 바뀌지 않음:
- `backend/src/main/java/com/livestream/donation/HistoryPage.java`의 기존 페이지 크기와 `hasMore` 계산을 재사용한다.

운영 코드 diff에서 결제 상태 쓰기, `addToHold`, `subtractFromHold`, 사용 내역의 `beforeId` 변경은 발견하지 못했다.

### 🔴 1 — 열린 충전 내역에 방금 자동 취소된 결제가 나타나지 않는다

- 위치: `frontend/src/pages/MyPointsPage.tsx:137`
- 상황: 모바일 결제에서 돌아온 회원이 결제 완료 응답을 기다리는 동안 이번 달 충전 내역을 연다. 첫 내역 응답이 도착한 뒤 결제가 `REJECTED`로 확정되면 화면 위 안내에는 취소가 표시되지만, 열린 표에는 해당 결제가 추가되지 않는다.
- 근거: 충전 내역 쿼리는 회원·탭·기간을 키로 삼는다(94–104행). 모바일 완료 처리에서 `CREDITED`일 때만 이 쿼리를 무효화하고, `REJECTING`·`REJECTED`일 때는 안내 문구만 갱신한다(136–142행). 이 두 상태에 도달하면 매퍼가 새 충전 내역 행을 반환한다(`PointMapper.xml:38`). 데스크톱 팝업에서 충전 내역을 먼저 연 경우에도 팝업이 자동 취소 결과를 받으면 `onCharged`를 호출하지 않고, 팝업 닫기는 내역을 갱신하지 않는다(`PointChargeModal.tsx:108`, `MyPointsPage.tsx:162`).
- 재현 순서: 모바일 완료 응답을 보류하고 충전 탭의 첫 조회가 끝날 때까지 기다린다. 다음 내역 응답에 `REJECTED` 행을 준비한 뒤, 보류한 완료 응답을 `REJECTED`로 풀고 탭을 그대로 둔다. 취소 결과 안내와 같은 결제의 `취소됨` 행을 함께 단언하면 현재 동작에서는 행 단언이 실패한다.
- 제안 시나리오:
  - [ ] [예외] `MyPointsPage` — should show the rejected payment in the open charge history when mobile confirmation returns REJECTED after the first history response

### 🟡 1 — 충전 조회가 통합되면서 이전 보유 계정 조회가 미사용 상태로 남는다

- 위치: `backend/src/main/java/com/livestream/donation/PointMapper.java:16`, `backend/src/main/resources/mapper/donation/PointMapper.xml:22`
- 근거와 방향: `PointHistoryService.charges`의 기존 호출이 제거돼 `findHoldAccountId` 참조는 선언과 SQL 정의만 남았다. `PointMapper.xml`의 이슈 범위가 `findCharges`이므로 미사용 매퍼 정리는 범위 결정 후 한다.

### 요약

**🔴 1 / 🟡 1 / ⚪ 0 · 범위 ❌ 0**

### 판단하지 않은 것

- 진행 중인 취소가 보일 때의 5초 주기 갱신, 직접 취소 버튼 및 `cancellable`·`cancelFailed`는 #134에서 확인한다. 위 결함은 화면이 완료 API에서 자동 취소 결과를 직접 받은 시점의 갱신이다.
- AC 충족 여부는 AC 검증 단계, 비밀값·의존성·로그는 보안 점검 단계에서 확인한다.
- 테스트, Oracle 실행 계획, 실제 포트원 호출은 실행하지 않았다. 이번 판정은 diff와 관련 코드 경로를 읽은 결과다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md`, `Get-Content -Encoding UTF8 .claude/harness.json`으로 리뷰 절차, 경로, 대상 글롭을 확인했다.
2. `git status --short --branch`, `git rev-parse HEAD`, `git diff b4227459efdc67924c935011808276eea8c3a8a3...HEAD --stat`·`--name-status`로 이슈 브랜치와 HEAD `3cc79fc`, 변경 파일 12개를 확인했다.
3. `rg -n '^#{2,4} '` 및 `Get-Content -Encoding UTF8`로 시나리오, 결제 PRD, 컨벤션의 관련 절을 읽었다. `docs/design.md`의 화면 스타일 규칙과 `docs/result/issues.md`의 #133·#134 본문을 읽어 후속 이슈의 5초 갱신 범위를 확인했다.
4. `git diff b4227459efdc67924c935011808276eea8c3a8a3...HEAD`에 운영 코드 경로를 지정해 API, 매퍼, 색인, 화면 변경을 확인했다. `Get-Content -Encoding UTF8`로 `PointMapper.xml`, `PointMapper.java`, `HistoryPage.java`, `V22__create_charge_payment.sql`, `MyPointsPage.tsx`, `MyPointsPage.module.css`의 관련 코드를 읽었다. `git diff --check b4227459efdc67924c935011808276eea8c3a8a3...HEAD`는 출력 없이 종료했다.
5. `git diff --diff-filter=M`에 기존 테스트 경로를 지정해 바뀐 기대값을 확인했다. 백엔드의 ID·커서와 화면의 커서·열 위치 변경이 이슈의 예외에 해당한다.
6. `rg -n`과 `Get-Content -Encoding UTF8`로 `MyPointsPage.tsx`, `PointChargeModal.tsx`, `confirmPointPayment.ts`의 자동 취소 응답 경로 및 현재 모바일 결제 테스트의 지연 응답 방식을 확인했다. `rg -n 'findHoldAccountId' . --glob '!docs/**' --glob '!**/build/**' --glob '!**/node_modules/**'` 결과는 매퍼 선언과 SQL 정의 두 곳이었다.
7. `Get-Date -Format yyyy-MM-dd`, `git ls-files --eol docs/result/scenarios/issue-133.md`, `rg -n '^## 코드 리뷰' docs/result/scenarios/issue-133.md`로 날짜, LF 줄 끝, 기존 리뷰 절이 없는 것을 확인했다.

### 결함 처리

- 🔴 1 수정 — 첫 충전 내역이 표시된 뒤 모바일 완료 응답을 풀었을 때 취소 안내는 나왔지만 취소 행 조회가 실패했다. 자동 취소 응답에서 충전 내역을 다시 조회하도록 바꾼 뒤 내역·모바일 결제 화면 테스트 25개가 통과했다. 데스크톱 팝업 경로는 재현 시나리오가 없어 미검증이다.

## 리팩터

- 시그니처, 쿼리, 화면에서 중복과 복잡도를 검토했다. 이번 이슈에서 추가로 정리할 항목은 없었다.
- `findHoldAccountId`의 호출이 사라졌음을 확인했다. 이 이슈에서 허용한 `PointMapper.xml` 변경은 `findCharges`이므로 미사용 쿼리 정리는 장부에 남겼다.
- 기준선은 Oracle 내역 통합 테스트 25개와 내역·모바일 결제 화면 테스트 25개 통과다. 추가 코드 변경이 없어 영향 테스트를 다시 돌리지 않았다.

## 보안 점검

- 스캔 생략 — security-scope: 해당 파일 없음
- 최초 전체 검증은 백엔드 테스트 1,094개 중 `PortOneRecoveryIntegrationTest`의 4개가 실패해 중단됐다. 내역 테스트가 만든 `REJECTING` 결제 한 건이 공유 DB에 남아 재확인 대상에 포함됐다.
- 해당 내역 테스트의 트랜잭션을 롤백하도록 바꾼 뒤 `PointHistoryIntegrationTest`와 `PortOneRecoveryIntegrationTest`를 함께 돌렸다. 통합 테스트 52개가 모두 통과했다.
- 프론트엔드 린트, 타입 검사와 빌드, 전체 프론트엔드 테스트 416개, perf lint가 통과했다. 기존 린트 경고 3개와 번들 크기 경고가 출력됐다.
- 수정 후 백엔드 전체 스위트는 PR 단계 검증 대상이다. 이번 단계에서 전체 검증이 한 번에 통과하지 않아 코드 지문은 기록하지 않았다.
- 실제 포트원 호출은 미검증이다.

## 🟡 처리

- 코드 리뷰 🟡 1: 장부
