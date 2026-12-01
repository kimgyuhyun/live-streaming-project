# 이슈 #77 — 내 포인트에서 사용 내역과 충전 내역을 달별로 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/77
> PRD: `docs/result/prd/donation.md`
> 상태: 시나리오 승인

## 시그니처

PRD D3과 작은 결정의 원장·후원 기록을 읽는다. V10의 계정, V12의 후원자·채널 복합 색인을 사용한다. Oracle 컨테이너가 `SYSTIMESTAMP`로 생성한 UTC `TIMESTAMP`를 전제로 한국 시간 월의 시작과 다음 달 시작을 UTC로 변환한다.

```java
HistoryPage<ChargeHistoryItem> PointHistoryController.charges(LoginMember member, int year, int month, Long beforeId);
HistoryPage<DonationHistoryItem> PointHistoryController.donations(LoginMember member, int year, int month, Long beforeId);
record ChargeHistoryItem(long id, OffsetDateTime chargedAt, long amount, long balanceAfter) {}
record DonationHistoryItem(long id, OffsetDateTime donatedAt, long amount, long channelId, String channelName, String message) {}
record HistoryPage<T>(List<T> items, boolean hasMore) {}
record HistoryPeriod(LocalDateTime startAt, LocalDateTime endAt, Long beforeId) {}
Optional<Long> PointMapper.findHoldAccountId(long memberId);
List<ChargeHistoryItem> PointMapper.findCharges(long accountId, HistoryPeriod period);
List<DonationHistoryItem> DonationMapper.findSent(long memberId, HistoryPeriod period);
```

`GET /api/me/points/charges`와 `GET /api/me/points/donations`의 회원 ID는 인증 세션에서 가져온다. 잘못된 월 범위 또는 0 이하의 커서는 기존 `400 INVALID_INPUT`으로 돌려준다. 비로그인은 `401`이다. 커서는 같은 회원·내역·월의 마지막 행 ID를 사용한다. 그 범위에서 커서를 찾을 수 없으면 빈 페이지를 반환한다. 같은 시각에 여러 행이 있으면 ID 내림차순으로 순서를 고정한다. 커서에 해당하는 행의 시각과 ID를 기준으로 다음 페이지를 자른다. 이 순서를 쓰면 ID와 시각이 일치하지 않아도 같은 행이 반복되거나 빠지지 않는다.

```typescript
fetchChargeHistory(period: HistoryMonth, beforeId?: number, signal?: AbortSignal): Promise<HistoryPage<ChargeHistoryItem>>;
fetchDonationHistory(period: HistoryMonth, beforeId?: number, signal?: AbortSignal): Promise<HistoryPage<DonationHistoryItem>>;
```

`MyPointsPage`에는 새 Props가 없다. 연도 선택은 한국 시간 올해·작년으로 고정한다. 공통 월 범위와 페이지 응답, 후원 읽기 SQL의 공통 월·커서·정렬을 #78에서 쓸 수 있게 둔다.

충전 조회는 인증 회원의 보유 계정 ID를 유니크 색인으로 먼저 찾는다. 원장에는 계정 ID를 직접 바인딩해야 Oracle이 복합 색인으로 날짜 범위를 읽었다.

## 테스트 시나리오

### 정상

- [x] [정상] `charges` — should return only November charges with amounts and resulting balances in latest order
- [x] [정상] `charges` — should return only the authenticated member's charges from mixed accounts
- [x] [정상] `donations` — should return only sent donations with destination channels and messages for a streamer
- [x] [정상] `donations` — should return only the selected month and preserve an absent message
- [x] [정상] `MyPointsPage` — should show charge rows for the newly chosen month
- [x] [정상] `MyPointsPage` — should show sent donation details for the newly chosen year
- [x] [정상] `MyPointsPage` — should append the next twenty rows and hide load more after the last page
- [x] [정상] `MyPointsPage` — should refresh charge history after a successful charge

### 경계

- [x] [경계] `charges` — should place the second before December at the end of November in Korea
- [x] [경계] `charges` — should place Korean midnight and the next second only in December
- [x] [경계] `charges` — should return no more pages when there are nineteen charges
- [x] [경계] `charges` — should return no more pages when there are exactly twenty charges
- [x] [경계] `charges` — should return twenty of twenty-one charges and the last charge on the next page
- [x] [경계] `charges` — should continue from the saved cursor after a new charge arrives above it
- [x] [경계] `charges` — should page by timestamp and ID when insertion order differs from history order
- [x] [경계] `donations` — should resume after the last ID when twenty-one donations share the same timestamp
- [x] [경계] `MyPointsPage` — should show the charge empty message for an empty selected month
- [x] [경계] `MyPointsPage` — should show the usage empty message for an empty selected year and month
- [x] [경계] `MyPointsPage` — should start with the first page again when returning to a previously loaded month

### 예외

- [x] [예외] `charges` — should ignore a cursor that belongs to another member
- [x] [예외] `charges` — should return bad request for a month outside the calendar
- [x] [예외] `donations` — should require a signed-in member to read donation history
- [x] [예외] `MyPointsPage` — should show a fetch error instead of the empty message when history fails to load

## 기존 구현으로 이미 동작하는 시나리오

없음

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 11월 충전 3건과 충전 후 잔액 | 테스트 | `only November charges`에서 10월 1건을 배제하고 11월 3건의 정확한 순서·시각·두 금액을 확인. 뺀 경계는 2건·4건 고정 표본. 3건은 월과 항목을 설명하는 예시며 개수 제한 경계는 AC 3이 검증한다. |
| 2. 한국 자정의 월 분리 | 테스트 | `the second before December`, `Korean midnight and the next second`. 월 끝 직전, 자정과 자정 이후를 두 요청 사이에서 확인한다. |
| 3. 20개와 다음 페이지 | 테스트 | `nineteen charges`, `exactly twenty charges`, `twenty of twenty-one charges`에서 19·20·21건, 커서 이후 1건 및 `hasMore`를 확인한다. 동일한 시각과 역순 ID도 확인한다. |
| 4. 새 충전 뒤 이어 읽기 | 테스트 | `continue from the saved cursor`. 첫 요청 후 새 행을 넣고 두 페이지 ID가 기존 월 내역과 일치하는지 확인한다. |
| 5. 회원별 조회 | 테스트 | `authenticated member's charges`에서 다른 회원·적립·사용 행 제외, `cursor that belongs to another member`에서 다른 회원 커서 배제, 비로그인 조회 차단을 확인한다. |
| 6. 보낸 후원만 조회 | 테스트 | `only sent donations`에서 받은 후원을 제외하고 채널 ID·이름·메시지·금액·시각을 확인한다. 후원 월 필터와 빈 메시지도 검증한다. |
| 7. 원장 10만 줄 전후 실측 | PR 본문 | `## 색인 측정`의 격리 Oracle 실행 계획과 실측 시간을 PR 본문에 옮긴다. 계획/시간은 실행 환경에 따라 달라지므로 단언으로 고정하지 않는다. |
| 8. 연·월 변경 및 빈 상태 | 테스트 | `newly chosen month`, `newly chosen year`에서 선택 변경 후 표를 확인하고 `empty selected month`와 `empty selected year and month`에서 각 빈 상태를 확인한다. 실패와 빈 응답을 구분한다. |
| 9. 다음 내역 20개 이어 붙이기 | 테스트 | `append the next twenty rows`에서 20→40건과 커서 및 끝 버튼을 확인한다. 뺀 경계는 19·21건 전체 표 렌더링. 서버의 19·20·21건 경계는 AC 3, 화면의 추가 없음/있음은 AC 8과 9의 버튼 상태가 검증한다. |

**커버리지** AC 9개 / 시나리오 23개 / 미커버 0개 / PR 본문 확인 1개

## Red 기록

- 새 화면 테스트 8개가 내역 요청·행·더 보기·오류 표시가 없어 실패했다.
- 새 백엔드 테스트 15개를 실행했다. 충전 GET은 405, 후원 GET은 404여서 실패했다. 첫 실행에서 빈 메시지 fixture 2건은 Oracle JDBC가 NULL 매개변수 타입을 추론하다 실패해 테스트 준비의 `VARCHAR` 바인딩을 명시했다.
- 백엔드 전체 Red 744개 중 16개가 실패했다. 새 테스트 15개와 함께 기존 `ChatWebSocketIntegrationTest`의 봇 잠금 만료 테스트도 한 번 실패했다. 당시 새 조회 코드는 빌드에 없었다.

## 변이 확인

- 충전 SQL의 월 종료 조건과 커서 계정 조건을 빼자 한국 시간 월 경계 2개와 다른 회원 커서 차단 1개가 실패했다. 두 조건을 복구했다.
- 화면의 다음 페이지 커서를 제거하자 더 보기와 재선택 테스트 2개가 실패했다. 커서를 복구한 뒤 화면 집중 테스트 16개가 통과했다.

## Green 기록

- 백엔드 전체 744개, 프런트엔드 전체 251개가 통과했다. 새 테스트는 API·Oracle 통합 15개와 화면 8개다.
- 프런트엔드 린트와 프로덕션 빌드가 통과했다. 빌드에서 Vite의 번들 크기 경고가 나왔다.

## 색인 측정

별도 Oracle Free 23.26.4 컨테이너에 기존 마이그레이션을 적용했다. V10·V12의 대상 색인 두 개만 초기 DDL에서 제외하고, 색인 없이 측정한 뒤 각각 추가했다. 원장과 후원 각 10만 행, 보유 계정 200개, 채널 40개를 넣고 통계를 갱신했다. 보유 계정 ID와 후원자 회원 ID는 1이며 2026년 11월 한국 시간의 첫 페이지 21행을 매번 가져왔다. 같은 쿼리의 첫 실행을 제외하고 다섯 번 실행한 `V$SQL.ELAPSED_TIME` 차이의 중앙값이다. HTTP와 보유 계정 ID 확인 시간은 포함하지 않았다. 실제 실행 계획은 `DBMS_XPLAN.DISPLAY_CURSOR`의 `ALLSTATS LAST`로 확인했다.

| 쿼리 | 색인 추가 전 → 후 | 중앙값 | 논리 읽기 | 스캔 작업 |
| --- | --- | --- | --- | --- |
| 월별 충전 | `POINT_LEDGER TABLE ACCESS FULL` 및 `SORT ORDER BY STOPKEY` → `IDX_POINT_LEDGER_ACCOUNT INDEX RANGE SCAN DESCENDING` | 2.572 → 0.199 ms | 625 → 32 buffers | 전체 100,000행(필터 통과 130행) → 색인 엔트리 28개 |
| 월별 보낸 후원 | `DONATION TABLE ACCESS FULL` 및 `SORT ORDER BY STOPKEY` → `IDX_DONATION_DONOR INDEX RANGE SCAN DESCENDING` | 2.961 → 0.254 ms | 823 → 51 buffers | 전체 100,000행(필터 통과 173행) → 색인 엔트리 21개 |

실행 계획 해시는 충전 1559077480 → 3848329469, 후원 1896898510 → 3277538381이다. Oracle에서 저장 시각과 세션·DB 시간대가 UTC임을 확인했다. #78의 받은 후원 조회는 V12의 채널 복합 색인과 `HistoryPeriod`, `HistoryPage`, `DonationMapper.xml`의 `historyWindow`를 쓸 수 있다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01).

### AC 1 — 10월 한 건을 제외하고 11월 충전 세 건을 최신순으로 읽는다

✅ 충족

- 테스트는 10월 한 건과 11월 세 건을 Oracle에 적재하고, 응답 ID 세 개의 정확한 순서와 금액·충전 후 잔액을 확인한다. `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:52`
- 조회는 해당 계정의 `CHARGE` 행을 월 범위로 제한하고 기록 시각·ID의 내림차순으로 정렬한다. 금액과 당시 잔액을 각 원장 행에서 직접 읽는다. 세 건은 월 필터를 확인하는 표본이며 페이지 개수의 19·20·21 경계는 AC 3에서 확인했다. `backend/src/main/resources/mapper/donation/PointMapper.xml:13`

### AC 2 — 한국 시간 자정 앞뒤의 충전은 해당 월에만 속한다

✅ 충족

- 테스트는 한국 시간 11월 30일 23:59:59, 12월 1일 00:00:00, 00:00:01을 Oracle에 적재한다. 11월 조회는 직전 행만, 12월 조회는 자정과 이후 행만 반환하는지 확인한다. `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:87`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:98`
- `HistoryPeriod`는 서울 시간 월초 두 시점을 UTC로 변환하고, SQL은 시작 시각을 포함하고 다음 달 시작 시각을 제외한다. `backend/src/main/java/com/livestream/donation/HistoryPeriod.java:14`, `backend/src/main/resources/mapper/donation/PointMapper.xml:21`

### AC 3 — 21건을 20건과 1건으로 나누고 각 페이지의 hasMore를 반환한다

✅ 충족

- 19건과 20건에 다음 페이지가 없음을 검증한다. 21건에서는 첫 20건의 정확한 ID와 `hasMore: true`, 마지막 ID를 커서로 사용한 두 번째 페이지의 한 건과 `hasMore: false`를 확인한다. `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:111`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:133`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:250`
- SQL은 21건까지 읽고 `HistoryPage`가 앞의 20건과 다음 페이지 존재 여부를 반환한다. 동일 시각의 21건은 ID로 구분되며, 기록 시각과 삽입 순서가 엇갈리는 충전도 별도로 검증한다. `backend/src/main/resources/mapper/donation/PointMapper.xml:27`, `backend/src/main/java/com/livestream/donation/HistoryPage.java:10`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:155`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:223`

### AC 4 — 첫 페이지 이후 새 충전이 생겨도 기존 행을 빠뜨리거나 반복하지 않는다

✅ 충족

- 첫 페이지를 읽은 뒤 더 최근 시각의 행을 실제로 추가한다. 두 페이지의 ID를 처음 기대한 21개 순서와 대조한다. `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:142`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:250`
- 마지막 행의 시각과 ID를 조회하고 해당 행보다 뒤에 정렬되는 행을 읽는다. 새로 추가된 위쪽 행은 후속 페이지에 들어오지 않는다. `backend/src/main/resources/mapper/donation/PointMapper.xml:16`

### AC 5 — 로그인한 회원은 자기 내역만 읽는다

✅ 충족

- 테스트는 다른 회원의 충전, 자기 사용 원장, 자기 적립 원장과 자기 충전을 함께 준비하고 자기 충전의 ID만 반환되는지 확인한다. 다른 회원의 커서는 빈 응답이 되고, 후원 조회는 비로그인 401도 확인한다. `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:72`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:166`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:243`
- 두 컨트롤러가 인증 주체 ID로 소유 범위를 결정한다. 충전은 해당 회원의 보유 계정 ID로 원장을 제한하고, 후원은 보낸 회원 ID로 제한한다. 두 커서 조인도 각 소유 범위를 적용한다. `backend/src/main/java/com/livestream/donation/PointHistoryController.java:20`, `backend/src/main/resources/mapper/donation/PointMapper.xml:9`, `backend/src/main/resources/mapper/donation/DonationMapper.xml:24`

### AC 6 — 보낸 후원만 채널 이름과 메시지와 함께 나온다

✅ 충족

- 같은 스트리머에게 보낸 후원과 받은 후원을 준비하고 보낸 행의 ID만 반환되는지 확인한다. 보낸 행의 채널 ID·이름, 메시지, 시각, 금액을 단언한다. 다른 달과 메시지 없음도 확인한다. `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:189`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:209`
- SQL은 `donation.donor_member_id`를 기준으로 조회하며 대상 채널 이름을 조인하고 원래 후원 메시지를 반환한다. 화면은 사용내용에 ‘후원’을 표시한다. `backend/src/main/resources/mapper/donation/DonationMapper.xml:24`, `frontend/src/pages/MyPointsPage.tsx:255`

### AC 7 — 10만 행에서 두 색인의 추가 전후 실행 계획과 실측 시간이 있다

✅ 충족

- 격리 Oracle 적재 로그에서 원장 100,000행과 후원 100,000행을 확인했다. 첫 실행을 제외한 다섯 회 측정에서 충전 중앙값은 2.572 → 0.199 ms, 후원은 2.961 → 0.254 ms다. 원본의 네 실행 계획에서 전체 스캔이 각 기존 복합 색인의 내림차순 범위 스캔으로 바뀌는 것을 확인했다. 시나리오의 측정 요약과 PR용 본문에 해당 증거가 있다. `docs/result/scenarios/issue-77.md:104`, `backend/build/issue77-bench/final-prepare.log:114`, `backend/build/issue77-bench/pr-measurement.md:10`
- 두 색인은 V10·V12에 있으며 해당 조회가 사용한다. V12의 채널 복합 색인, 공통 월 경계와 후원 페이지 SQL도 #78에서 재사용할 수 있다. `backend/src/main/resources/db/migration/V10__create_point_account.sql:28`, `backend/src/main/resources/db/migration/V12__create_donation.sql:23`, `backend/src/main/resources/mapper/donation/DonationMapper.xml:13`

### AC 8 — 선택한 연·월의 행을 표시하고 두 탭의 빈 안내를 구분한다

✅ 충족

- 화면 테스트는 충전 월과 사용 연도를 각각 바꾼 뒤 결과 행과 요청 연·월을 확인한다. 결과가 없을 때 각 탭의 정확한 안내 문구 및 더 보기 숨김을 검증한다. 이미 읽었던 달로 돌아오면 이전 후속 페이지가 표시되지 않는다. `frontend/src/pages/MyPointsHistory.test.tsx:64`, `frontend/src/pages/MyPointsHistory.test.tsx:80`, `frontend/src/pages/MyPointsHistory.test.tsx:137`, `frontend/src/pages/MyPointsHistory.test.tsx:160`
- 화면은 탭·회원·연·월별 쿼리를 사용하고 연·월을 바꾸면 커서 없이 첫 페이지를 요청한다. 성공한 빈 응답에 해당 탭의 안내를 사용한다. `frontend/src/pages/MyPointsPage.tsx:68`, `frontend/src/pages/MyPointsPage.tsx:82`, `frontend/src/pages/MyPointsPage.tsx:112`, `frontend/src/pages/MyPointsPage.tsx:210`

### AC 9 — 더 보기를 누르면 다음 20건이 기존 행 아래에 붙는다

✅ 충족

- 첫 20행을 확인하고 버튼을 누른 뒤 40행의 순서, 요청 커서, 마지막 페이지의 버튼 제거를 확인한다. 19·20·21건 API 경계와 두 탭의 빈 상태 테스트가 페이지 크기 및 버튼이 필요 없는 경우를 보완한다. `frontend/src/pages/MyPointsHistory.test.tsx:102`, `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:111`, `frontend/src/pages/MyPointsHistory.test.tsx:137`
- 화면은 `hasMore`가 있을 때만 마지막 ID를 다음 커서로 쓰고, 받은 페이지의 순서대로 행을 합친다. 클릭은 후속 페이지만 요청한다. `frontend/src/pages/MyPointsPage.tsx:90`, `frontend/src/pages/MyPointsPage.tsx:120`, `frontend/src/pages/MyPointsPage.tsx:224`

### 요약

AC 9개 중 ✅ 9 / ⚠️ 0 / ❌ 0.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. (선택) 11월 충전 응답 테스트는 세 행의 ID와 잔액을 전부, 충전 금액과 시각은 첫 행에서 확인한다. 나머지 두 행의 금액과 시각도 개별 단언하면 회귀 진단이 더 구체적이다. `backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java:63`

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/ac-verifier.md`로 검증 절차를 확인했다.
2. `gh issue view 77 --json title,body,state`에서 열린 이슈의 AC 9개를 확인했다.
3. `Get-Content -Raw .claude/harness.json,docs/result/scenarios/issue-77.md`, `git status --short --branch`, `git rev-parse --short HEAD`로 범위와 Green 커밋 `3782e45`를 확인했다. `node C:/tdd-harness/scripts/check-scenarios.mjs 77 main...feat/donation/issue-77`에서 23개가 일치했다.
4. `rg -n -A18 '@DisplayName\("should' backend/src/test/java/com/livestream/donation/PointHistoryIntegrationTest.java`, `rg -n -A22 '^  it\(' frontend/src/pages/MyPointsHistory.test.tsx`로 fixture, 요청, 단언을 읽었다.
5. `rg -n '.'`으로 백엔드 내역 클래스와 화면·API 구현, `rg -n -A22 'id="findHoldAccountId"|id="historyWindow"' backend/src/main/resources/mapper/donation`으로 조회와 소유 조건을 확인했다. 마이그레이션에서 기존 세 색인을 찾았다.
6. `rg -n -C2 '^EXECUTIONS|^PLAN_|^WARMUP_BASE|DB_TIMEZONE|SESSION_TIME' backend/build/issue77-bench -g 'final*log'` 및 적재 행 수·계획·PR 본문 검색으로 측정 원본과 표를 대조했다.
7. `rg -n 'BUILD SUCCESSFUL|Tests  ' backend/build/issue77-green-back.log backend/build/issue77-green-front.log`로 Green 실행 로그를 읽었다. 독립 검증 중 테스트를 다시 실행하지 않았다.

## 리팩터링

월 경계와 페이지 응답은 공통화했고, 보유 원장과 후원 쿼리는 각 소유 조건을 드러낸다. 화면은 탭·회원·연·월을 쿼리 키로 사용하고, API 요청과 행 표시를 분리했다. Green 변경 범위에서 추가 리팩터링 대상은 없었다.

## 보안 점검

- 즉시 수정 및 권장 수정 항목 0건. `gradlew compileJava compileTestJava`와 `npx tsc -b`가 통과했고 `npm audit --json` 결과는 0건이었다.
- 두 GET은 기존 Spring Security 인증을 거친다. 서버의 로그인 회원 ID에서 보유 계정 또는 후원자를 결정한다. 커서에 쓴 행에도 같은 소유 범위와 월 조건을 적용한다. Oracle 통합 테스트로 회원 간 분리, 다른 회원 커서 차단, 비로그인 거부를 확인했다.
- 쿼리 입력은 MyBatis 매개변수로 바인딩한다. 화면은 후원 메시지와 채널 이름을 React 텍스트로 표시한다. 변경 경로와 Git diff에서 비밀값 패턴, 클라이언트 비밀값 노출, 개인정보 로그 및 `.env` 변경이 발견되지 않았다.
