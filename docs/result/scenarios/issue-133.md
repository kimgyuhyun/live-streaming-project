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

- [ ] [경계] `charges` — should return an empty 200 page for well-formed cursors at ID 1, 9223372036854775806, and 9223372036854775807 when none identifies a charge for the requesting member

- 바로 통과: `acceptsValidCursorIdBoundaries` (`PointHistoryIntegrationTest`)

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
