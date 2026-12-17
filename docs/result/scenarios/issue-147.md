# 이슈 #147 — 검색 결과에서 방송 중인 방송을 시청자 수 순으로 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/147
> PRD: `docs/result/prd/viewer.md`
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

V2의 스냅샷(한 집계 회차의 순위와 시청자 수)을 읽는다. V3의 `LOWER`와 `INSTR`로 진행 중 방송의 채널 이름 또는 제목에서 검색어를 찾는다. 기본 제목은 확정 사양 4절의 `{채널 이름}의 방송`이다. V4에 따라 후보 ID와 시작 시각을 한 번 읽고, 판의 시청자 수로 정렬한 뒤 해당 페이지의 진행 중 상세만 한 번 읽는다. 후보가 없으면 상세 조회를 생략한다.

### 타입

- `BroadcastSearchController.searchBroadcasts(String q, String cursor): BroadcastSearchPage` — 공개 GET `/api/search/broadcasts`. 첫 요청에는 cursor(다음 묶음을 읽을 위치)를 생략한다.
- `BroadcastSearchService.searchBroadcasts(String q, String cursor): BroadcastSearchPage` — #146과 같은 공백 제거 및 2~30자 검증을 적용한다.
- `BroadcastSearchPage(Long snapshot, List<BroadcastListItem> items, boolean hasMore, String nextCursor)` — 살아 있는 판이 없으면 `snapshot`은 null이다. 더 볼 후보가 없으면 `nextCursor`는 null이다. 항목은 #41과 같은 타입이다.
- `BroadcastMapper.findLiveSearchCandidates(String q): List<BroadcastSearchCandidate>`, `BroadcastSearchCandidate(long broadcastId, LocalDateTime startedAt)` — 진행 중이며 조건에 일치하는 후보들이다. `findLiveSearchRows(List<Long> broadcastIds, String q)`는 해당 후보 중 진행 상태와 검색 조건이 여전히 맞는 방송의 상세를 읽는다.
- `ViewerSnapshot.isSearchSnapshotAlive(long snapshot): boolean`, `ViewerSnapshot.readSearchCounts(long snapshot, List<Long> broadcastIds): Map<Long, Long>` — 같은 판의 후보 시청자 수를 일괄 조회한다. 해시에 0으로 기록된 후보는 포함하며 판에 없는 후보는 제외한다.
- `fetchBroadcastSearch(q: string, cursor: string | null, signal?: AbortSignal): Promise<BroadcastSearchPage>` — `api/search.ts`. 응답 필드는 `snapshot: number | null`, `items: BroadcastItem[]`, `hasMore: boolean`, `nextCursor: string | null`이다.

판이 있으면 시청자 수 내림차순, 동률이면 V2 순위 집합 값의 사전 역순을 따른다. 서버가 판 번호, 시청자 수, V2 순위 집합 값을 커서로 만든다. 판이 없으면 시작 시각·방송 ID 오름차순으로 정렬하고 마지막 후보의 시작 시각과 ID를 커서에 담는다. 두 형식은 접두어로 구분한다. 클라이언트는 서버가 준 문자열을 그대로 넘긴다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 검색어 누락 또는 공백 제거 후 2~30자 밖, 빈 커서 또는 형식이 잘못된 커서 | `INVALID_INPUT` | 400 |
| Redis 연결 실패·시간 초과, 판의 일부 키만 존재, 일괄 조회 중 선택한 판이 만료됨 | 방송 검색 조회 실패 | 503 |

### 컴포넌트 Props

`SearchPage()`는 URL 검색어를 읽는다. 방송 묶음을 채널 묶음 위에 그리고, 기존 `LiveCard`에 `live`, `to`, `channelId`를 전달한다. `Header`의 기존 Props를 사용한다. 두 묶음은 개별 요청과 위치를 가지며 새 검색 제출 시 초기화한다. 방송 응답의 판이 바뀌면 방송 묶음을 교체한다.

### 이 이슈에서 만들지 않는 것

검색어별 저장, 집계 쓰기, 메인 목록·캐시 변경, 카테고리·태그·동영상 검색.

## 범위 확인

Redis는 기존 `viewers:current`와 판별 `rank`·`count`를 읽고, DB는 기존 방송·채널을 읽는다. 저장 구조는 그대로다. 공개 방송 검색 API와 전용 컨트롤러·서비스·타입·테스트를 추가한다. 기존 파일 변경은 이슈에 적힌 SecurityConfig, ViewerSnapshot, BroadcastMapper(인터페이스·XML), SearchPage(컴포넌트·CSS·테스트), api/search, Header에 해당한다.

`frontend/src/components/Header.test.tsx`도 승인된 범위에 포함한다. 기존 유효 제출 테스트는 채널 검색만 요청하는 동작을 단언한다. 방송과 채널 양쪽을 요청할 때 두 경로와 정규화된 검색어를 검증하도록 기대값을 갱신한다. 미제출·잘못된 입력의 호출 0회 단언은 유지한다.

## 테스트 시나리오

### 정상

- [x] [정상] `searchBroadcasts` — should serve anonymous broadcast search with a trimmed valid query when the first request omits the cursor
- [x] [정상] `findLiveSearchCandidates` — should return each active title or channel match once when the query differs in case and ended rows also match
- [x] [정상] `findLiveSearchCandidates` — should match the default broadcast title when the channel has no configured title
- [x] [정상] `findLiveSearchCandidates` — should treat percent and underscore as literal characters when the query contains SQL wildcard characters
- [x] [정상] `searchBroadcasts` — should return the only match with one candidate and one detail query when that broadcast ranks twenty first globally
- [x] [정상] `searchBroadcasts` — should use one batch of counts and preserve V2 order including zero viewers when ranks tie and a newer broadcast is absent from the snapshot
- [x] [정상] `searchBroadcasts` — should return just the last match from the original snapshot when the current snapshot changes before load more
- [x] [정상] `searchBroadcasts` — should restart from the first page of the current snapshot when the requested snapshot has expired
- [x] [정상] `searchBroadcasts` — should continue after the last start time and ID when no live snapshot exists across both requests
- [x] [정상] `searchBroadcasts` — should restart from the first ranked page when a snapshot appears after a fallback page
- [x] [정상] `SearchPage` — should show the broadcast card above channels and navigate to that channel when the card is clicked
- [x] [정상] `SearchPage` — should append the old snapshot continuation without fetching channels and load more channels without fetching broadcasts when the two controls are used
- [x] [정상] `SearchPage` — should replace only broadcasts when a load more response carries a different snapshot
- [x] [정상] `SearchPage` — should retain both result groups and retry only the same broadcast cursor when broadcast load more fails
- [x] [정상] `SearchPage` — should reset both positions and ignore late old responses when a new query is submitted after loading both groups
- [x] [정상] `Header` — should describe channel and broadcast search and submit the same normalized query to both endpoints when the viewer submits a valid search

### 경계

- [x] [경계] `searchBroadcasts` — should accept a two character query when edge whitespace is removed
- [x] [경계] `searchBroadcasts` — should accept a three character query when it is just above the minimum
- [x] [경계] `searchBroadcasts` — should accept a twenty nine character query when it is just below the maximum
- [x] [경계] `searchBroadcasts` — should accept a thirty character query when it reaches the maximum
- [x] [경계] `searchBroadcasts` — should return an empty page without a detail query when no candidate matches
- [x] [경계] `searchBroadcasts` — should return all nineteen matches with no next cursor when the candidate count is just below the page size
- [x] [경계] `searchBroadcasts` — should return all twenty matches with no next cursor when the candidate count equals the page size
- [x] [경계] `searchBroadcasts` — should keep the cursor of candidate twenty and return candidate twenty one on continuation when the first twenty end before details are read
- [x] [경계] `searchBroadcasts` — should restart in start time and ID order without viewer counts when the requested snapshot expires and no live snapshot remains
- [x] [경계] `searchBroadcasts` — should include broadcasts started after the current pointer was published when neither key of that snapshot exists
- [x] [경계] `SearchPage` — should keep broadcast load more and omit its empty message when the current page has no details but has a next cursor
- [x] [경계] `SearchPage` — should show an empty message only for the exhausted group when it has no accumulated items
- [x] [경계] `SearchPage` — should retain earlier cards without showing an empty message when the final broadcast page has no items

### 예외

- [x] [예외] `searchBroadcasts` — should return INVALID_INPUT when the query parameter is missing
- [x] [예외] `searchBroadcasts` — should return INVALID_INPUT when the query becomes blank after trimming
- [x] [예외] `searchBroadcasts` — should return INVALID_INPUT when the query has one character after trimming
- [x] [예외] `searchBroadcasts` — should return INVALID_INPUT when the query has thirty one characters after trimming
- [x] [예외] `searchBroadcasts` — should return INVALID_INPUT when a supplied cursor is empty
- [x] [예외] `searchBroadcasts` — should return INVALID_INPUT when a cursor uses an unknown format or invalid position fields
- [x] [예외] `searchBroadcasts` — should fail without a fallback read when the selected snapshot has a rank key but no count key
- [x] [예외] `searchBroadcasts` — should fail without a fallback read when the selected snapshot has a count key but no rank key
- [x] [예외] `searchBroadcasts` — should fail without a fallback read when the selected snapshot is gone during the batch read
- [x] [예외] `searchBroadcasts` — should return a search failure when Redis cannot connect
- [x] [예외] `searchBroadcasts` — should return a search failure when Redis times out

### AC 검증 후 추가

- [x] [경계] `searchBroadcasts` — should return HTTP 400 and INVALID_INPUT for a missing, blank, or thirty one character query
- [x] [정상] `readSearchCounts` — should batch counts by candidate ID and distinguish zero viewers from a missing candidate
- [x] [경계] `searchBroadcasts` — should continue fallback with a later broadcast whose ID precedes the last broadcast on the first page
- [x] [예외] `searchBroadcasts` — should return HTTP 503 without a database fallback when Redis fails during a ranked continuation

### 리뷰 후 추가

- [x] [동시성] `searchBroadcasts` — should omit the live broadcast when a latch pauses the search after candidate selection, the streamer commits a title that no longer matches, and detail lookup resumes

## 기존 구현으로 이미 동작하는 시나리오

AC 검증 후 추가한 네 시나리오는 Green에서 구현한 입력 오류 매핑, Redis 일괄 조회, 폴백 커서와 방송 더 보기의 오류 처리를 확인한다.

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 비로그인 접근, 채널 위 방송 카드와 이동, 잘못된 q 400 | 테스트 | 익명 첫 요청, 카드 순서·이동, 누락·공백·1자·31자 예외. 최소 경계는 1·2·3자, 최대 경계는 29·30·31자다. |
| 제목·채널 이름 부분 일치, 대소문자 무시, 중복·종료 제외, 기본 제목 | 테스트 | `findLiveSearchCandidates`의 일치·중복·종료 통합 조회와 기본 제목 조회. |
| 전역 21위만 일치 또는 0건, 각각 DB 2회와 1회 | 테스트 | 전역 21위 단독·후보 없음 서비스 시나리오에서 DB 호출 수 확인, 해당 묶음만 빈 상태 UI 확인. 전역 21위는 페이지 경계 바깥 일치 후보를 확인하는 예시값이다. |
| 동률·0명·판 이후 시작과 일괄 조회 | 테스트 | 후보 수 배치 호출 1회와 V2 순서, 정확히 0명 포함, 판에 없는 신규 방송 제외 확인. |
| 기존 판 21건과 현재 판 갱신, 두 더 보기 독립 | 테스트 | 원래 판의 나머지 1건 서비스 테스트와 양방향 요청 독립 UI 테스트. 후보 수 경계는 19·20·21건이다. |
| 앞 20건 종료 시 조회 추가나 빈 안내 없이 21번째로 이동 | 테스트 | 종료 후 상세 조회 횟수와 20번째 후보 커서, 후속 21번째 응답, 0건 상세와 더 보기 UI 테스트. |
| 요청 판 만료, 방송 첫 페이지 교체, 폴백 시작 순·ID 및 시청자 수 생략 | 테스트 | 살아 있는 이전 판, 만료 뒤 현재 판, 만료 뒤 폴백 및 둘 다 키가 없을 때의 서비스 테스트와 방송만 교체 UI 테스트. 키 존재 여부가 전이 조건이다. 살아 있는 상태, 조회 중 전이, 이미 사라진 상태를 제어하며 실제 경과 시간에 의존하지 않는다. |
| 판 없이 이어 읽기, 새 판이 생기면 교체 | 테스트 | 시각·ID 동률을 가로지르는 폴백 연속 요청과 새 판의 첫 묶음 서비스 테스트. 방송만 교체 UI 테스트는 null에서 판 번호로 전환할 때도 확인한다. |
| Redis 연결 실패·시간 초과, 재시도 시 목록과 같은 위치 | 테스트 | 두 Redis 실패의 HTTP 응답과 두 목록을 유지하면서 같은 방송 커서만 보내는 UI 테스트. |
| 새 검색 제출 때 두 위치 초기화, 늦은 응답 배제 | 테스트 | 양쪽 다음 묶음까지 표시한 뒤 이전 검색의 요청을 지연시키고 새 검색의 두 첫 요청 및 최종 화면을 확인한다. |

**커버리지:** AC 10개 / 시나리오 45개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| Redis 응답의 빈 결과를 0명이나 살아 있는 판이 없는 상태로 해석한다 | 시나리오 | 순위·시청자 수 키 중 하나만 남거나 일괄 조회 중 만료되면 방송 요청이 실패하고 DB 폴백을 다시 읽지 않는지 확인한다. 키 하나만 남는 두 경우 모두 승인된 시그니처의 부분 판 실패 규칙을 적용한다. |
| 잘못된 커서가 새 첫 묶음이나 임의의 페이지로 해석된다 | 시나리오 | 빈 커서와 형식·위치 값 오류를 400으로 검사한다. 이슈 본문의 입력 결정이다. |
| Oracle 검색에서 `%`·`_`가 와일드카드로 적용된다 | 시나리오 | 두 문자 그대로 일치하는 후보를 확인한다. PRD V3의 부분 일치 계약이다. |
| 마지막 상세 페이지가 비었을 때 누적 카드가 있어도 빈 안내를 그린다 | 시나리오 | 이전 카드를 유지하고 해당 묶음의 빈 안내를 숨긴다. 이슈 본문의 빈 안내 결정이다. |

## Red 기록

- Gradle 종료 코드 1. 방송 검색 테스트 31개 모두 실패했다. 공개 API는 기대 200 대신 401이었고, 매퍼와 서비스는 `UnsupportedOperationException("not implemented")`으로 실패했다. 서비스 예외 테스트는 기대한 입력·조회 실패와 스텁 예외가 달라 실패했다.
- Vitest 종료 코드 1. 신규 테스트 9개가 방송 요청·묶음·카드 부재로 실패했고, 같은 파일의 기존 테스트 15개는 통과했다.
- `check-scenarios.mjs 147 main`은 시나리오 40개, 더한 테스트 40개, 양쪽 이름·개수 불일치 0을 보고했다.

### 기존 구현으로 통과

- `rejectsInvalidQueries` — `BroadcastSearchIntegrationTest.java`에서 누락·공백·31자의 HTTP 400을 확인했다.
- `mapsBatchResultsToCandidates` — `BroadcastSearchServiceTest.java`에서 한 번의 해시 조회와 양수·0·미등록 값의 ID 대응을 확인했다.
- `comparesStartTimeBeforeIdOnContinuation` — `BroadcastSearchServiceTest.java`에서 시작 시각이 늦고 ID가 작은 후보까지 이어 읽는 것을 확인했다.
- `handlesRankedContinuationFailure` — `BroadcastSearchServiceTest.java`에서 순위 커서로 더 볼 때 Redis 연결 실패·시간 초과 각각의 HTTP 503과 DB 폴백 부재를 확인했다.

AC 검증 후 추가한 네 시나리오의 7개 실행이 기존 단언과 함께 통과했다. 방송 검색 테스트 38개, Gradle 종료 코드 0. `check-scenarios.mjs 147 main`은 시나리오 44개와 추가 테스트 44개의 이름 및 개수 불일치 0을 보고했다.

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

- 익명 첫 요청 — 커밋된 Red로 돌아가 테스트 실행 동안 현재 판 포인터만 비우고 종료 시 복원하도록 준비했다. 기존 단언을 유지했고, 재실행에서도 응답 401이 기대한 200과 달라 실패했다.
- 기본 제목 검색 — 테스트 전용 채널 이름을 포함한 기본 제목을 검색어로 사용하도록 준비했다. 기존 단언을 유지했고, 재실행에서도 매퍼의 `UnsupportedOperationException("not implemented")`으로 실패했다.

### 코드 리뷰 결함 재현

- Oracle에서 후보가 한 건 조회된 직후 래치로 검색을 멈추고, 별도 트랜잭션에서 스트리머의 제목 변경을 커밋했다. 커밋 뒤 조회한 제목이 `음악`임을 확인한 후 상세 조회를 재개했다.
- 방송 검색 테스트 39개 중 새 재현 테스트 1개만 실패했다. 결과가 비어 있어야 하는데 제목 `음악`인 카드 한 건이 반환됐다. Gradle 종료 코드는 1이었다.

## Green 기록

- 이슈 파일만 실행했을 때 Gradle 31개, Vitest 24개가 통과했다. 두 러너의 종료 코드는 0이다.
- 인접 영역과 함께 실행했을 때 Vitest 442개가 통과했다. Gradle은 314개 중 3개 실패로 종료 코드 1을 반환했다.
- 방송 검색 통합 테스트의 익명 첫 요청은 빈 Redis를 전제로 했으나 공유 Redis의 판 19를 읽었다. 기본 제목 테스트는 공유 DB에 이미 일치하는 진행 중 방송이 있어 기대 ID 1개 대신 3개를 받았다.
- 기존 `ThumbnailRoundRedisTest`의 잠금 교체 테스트도 조건을 2초 이내 충족하지 못했다. 해당 메서드를 단독 재실행했을 때는 1개가 통과했다. 최초 시간 초과의 원인은 확인하지 않았다.
- 준비 데이터를 격리한 Red 커밋을 기준으로 Green을 다시 실행했다. 이슈 파일은 Gradle 31개, Vitest 24개 모두 통과했다. 동일 인접 회귀 묶음은 Gradle 314개, Vitest 442개 모두 통과했다.
- `check-scenarios.mjs 147 main`은 시나리오 40개와 추가 테스트 40개가 일치한다고 보고했다. `check-green-tests.mjs`는 종료 코드 0이었다. 하네스에 커버리지 명령이 없어 라인 커버리지는 측정하지 않았다.
- AC 보완 후 방송 검색 테스트 38개와 같은 `broadcast` 패키지의 전체 테스트 307개가 통과했다. `check-green-tests.mjs`의 종료 코드는 0이었다. 보완 과정에서 운영 코드는 변경하지 않았다.
- 리뷰 결함 수정 후 동일 재현에서 검색어와 일치하지 않는 카드가 1건에서 0건으로 줄었다. 방송 검색 테스트 39개와 같은 `broadcast` 패키지의 전체 테스트 308개가 통과했다. `check-green-tests.mjs`의 종료 코드는 0이었고, 시나리오와 추가 테스트 45개의 불일치는 0이었다.


---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-17). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

아래 Java 파일 이름은 `backend/src/{main,test}/java/com/livestream/broadcast/` 기준이다. 매퍼 XML은 `backend/src/main/resources/mapper/broadcast/`, SearchPage와 Header는 각각 `frontend/src/pages/`와 `frontend/src/components/` 기준이다. 테스트와 제품 코드를 읽어 판정했다. 테스트와 변이 검사는 이번 검증에서 실행하지 않았다.

### AC 1 — 비로그인 검색, 채널 위 방송 카드 및 이동, 잘못된 검색어는 400 INVALID_INPUT

⚠️ 부분 충족
- 테스트 — `servesAnonymousSearch` (BroadcastSearchIntegrationTest.java:45), 서비스의 1·2·3자와 29·30·31자 및 누락·공백 검증 (BroadcastSearchServiceTest.java:145, 247, 332), 카드 순서·클릭·목적지 (SearchPage.test.tsx:205), 헤더 문구·정규화 요청 (Header.test.tsx:55).
- 구현 — 공개 GET (SecurityConfig.java:61, BroadcastSearchController.java:15), 채널 검색과 같은 길이·끝 공백 검사 (BroadcastSearchService.java:24, 41, ChannelSearchService.java:12), HTTP 매핑 (GlobalExceptionHandler.java:15, ErrorCode.java:8), 공통 LiveCard 재사용 (SearchPage.tsx:46, 52, 96, HomePage.tsx:62).
- 근거 — 비로그인 성공과 1자에 대한 HTTP 400·오류 코드를 단언한다. 누락·공백·31자는 서비스에서 BusinessException 코드까지 확인한다. 검증 명령 7과 10의 통합 테스트 출력에서 HTTP 오류 단언은 1자 요청 한 건이었다.

### AC 2 — 제목·채널명 대소문자 무시, 중복 및 종료 제외, 기본 제목 검색

✅ 충족
- 테스트 — `searchesActiveCandidates`, `matchesDefaultTitle` (BroadcastSearchIntegrationTest.java:74, 86).
- 구현 — `findLiveSearchCandidates` (BroadcastMapper.xml:24), 응답 기본 제목 조립 (BroadcastSearchService.java:124).
- 근거 — 실제 Oracle 매퍼에 대소문자를 바꾼 검색어를 넘겨 제목만·이름만·둘 다 일치하는 세 ID를 정확히 한 번씩 단언하고 종료된 ID를 제외한다. 제목을 생략한 별도 방송에서 해당 채널의 기본 제목 전체로 일치 여부를 확인한다.

### AC 3 — 전역 21위 단독 일치와 0건, DB 조회 각각 2회와 1회

✅ 충족
- 테스트 — `findsGlobalTail`, `skipsEmptyDetails` (BroadcastSearchServiceTest.java:53, 170), 두 독립 빈 안내 (SearchPage.test.tsx:330).
- 구현 — DB 후보 선조회 (BroadcastSearchService.java:49), 후보 한정 판 조회 (BroadcastSearchService.java:71), 상세 한 번 조회 (BroadcastSearchService.java:108), 빈 안내 (SearchPage.tsx:69, 111).
- 근거 — 서비스 단위 테스트는 전역 순위 목록을 읽지 않고 일치 후보 ID 21을 첫 요청에 반환하는 경로에서 후보·상세 각 1회, 일치 없음에서 후보 1회와 상세 0회를 단언한다. 전역 21위는 시나리오 대조표의 예시값이다. UI는 방송과 채널을 번갈아 비워 안내가 해당 묶음에만 나타나는지 확인한다.

### AC 4 — 한 판의 후보 시청자 수 일괄 조회, V2 동률·0명 순서, 신규 방송 제외

⚠️ 부분 충족
- 테스트 — `ranksCandidates` (BroadcastSearchServiceTest.java:65), 배치 도중 만료 실패 (BroadcastSearchServiceTest.java:298).
- 구현 — 후보 순서와 필터 (BroadcastSearchService.java:28, 71), 배치 해시 읽기와 위치 대응 (ViewerSnapshot.java:232), V2의 동일 rankMember (ViewerSnapshot.java:138, 249, 273).
- 근거 — 서비스 테스트가 전체 후보를 넘겨 조회 포트를 한 번 호출하고, 정수 시청자 수와 순서가 고정 기대값과 일치하는지 확인한다. 0명과 판에 없는 후보도 구별한다. 검증 명령 5, 6, 10에서 성공 테스트는 ViewerSnapshot을 목으로 대체했다. 실제 배치 경로를 타는 만료 테스트는 성공 시 해시 결과의 0과 누락 구분 및 후보 ID 대응을 확인하지 않는다.

### AC 5 — 현재 판이 갱신돼도 기존 판의 마지막 한 건, 두 더 보기 독립

✅ 충족
- 테스트 — `continuesOriginalRank`, `returnsNineteen`, `returnsTwenty` (BroadcastSearchServiceTest.java:81, 179, 185), 양방향 독립 요청 (SearchPage.test.tsx:217).
- 구현 — 이전 판 우선 선택 및 같은 판 위치 적용 (BroadcastSearchService.java:56, 64, 79), 묶음별 쿼리와 버튼 (SearchPage.tsx:12, 21, 89, 125).
- 근거 — 20건 뒤 현재 판을 갱신하고 판 7에서 21번째 ID만 반환하며 다음 커서가 null인지 확인한다. 19·20 후보 테스트가 끝 경계를 덮는다. UI는 버튼을 순서대로 눌러 기존 방송 카드와 새 방송 카드를 함께 확인하고 채널 및 방송의 전체 요청 URL을 각각 단언한다.

### AC 6 — 상세 전에 첫 20건 종료, 추가 조회와 빈 안내 없이 21번째 방송으로 이어 읽기

✅ 충족
- 테스트 — `keepsCursorWhenAllFirstDetailsEnd` (BroadcastSearchServiceTest.java:191), 빈 상세 페이지의 더 보기 (SearchPage.test.tsx:321).
- 구현 — 상세 조회 전 후보 21번째와 커서 확정 (BroadcastSearchService.java:79, 83), 현재 진행 중 상세만 조회 (BroadcastMapper.xml:34), 빈 안내와 더 보기 조건 (SearchPage.tsx:69, 84).
- 근거 — 첫 상세 호출이 0건이어도 추가 상세 조회 없이 hasMore가 true이고, 커서로 다음 요청을 보내면 21번째 ID만 남는다. 두 요청의 후보·상세 각 2회와 UI 빈 안내 부재를 단언한다.

### AC 7 — 이전 판 만료 시 새 판의 첫 페이지로 방송만 교체, 판이 없으면 시작 순 폴백

✅ 충족
- 테스트 — `restartsOnCurrentRank`, `fallsBackAfterExpiry`, `treatsPointerWithoutKeysAsNoSnapshot`, `rejectsExpiryDuringBatch` (BroadcastSearchServiceTest.java:98, 214, 233, 298), 판 변경 시 교체 (SearchPage.test.tsx:238).
- 구현 — 판 선택과 이전 위치 폐기 (BroadcastSearchService.java:53, 64), 시각·ID 비교와 시청자 수 없는 상세 (BroadcastSearchService.java:30, 92, 105), 두 키 및 배치 후 판 생존 확인 (ViewerSnapshot.java:223, 232), 방송에서 새 판 구간만 표시 (SearchPage.tsx:32).
- 근거 — 기존 판이 살아 있는 AC 5와 함께, 만료된 판에 새 판이 있는 경우 및 없는 경우를 덮는다. 폴백은 더 이른 시각의 ID 11을 같은 시각의 ID 2·9보다 먼저 반환하고 시청자 수가 모두 null인지 확인한다. UI는 이전 방송을 제거하면서 채널 목록과 최초 채널 요청 횟수를 보존한다. 키 생존 경계는 실제 시간을 기다리는 대신 읽기 전·도중·후의 키 상태를 설정한다.

### AC 8 — 판 없는 21건은 마지막 시각·ID 다음부터, 새 판이 생기면 첫 페이지로 교체

⚠️ 부분 충족
- 테스트 — `continuesFallback`, `switchesFromFallbackToRank` (BroadcastSearchServiceTest.java:116, 131), null 판에서 새 판으로 방송만 교체 (SearchPage.test.tsx:251).
- 구현 — 시각·ID 커서 필터 및 직렬화 (BroadcastSearchService.java:30, 92, 145), 새 판이 선택되면 첫 순위 탐색 (BroadcastSearchService.java:53, 56).
- 근거 — 현재 21건 테스트는 같은 시각의 ID 경계를 확인한다. 검증 명령 5와 6의 출력에서 `twentyOne`이 모든 후보에 같은 START를 넣는 것을 확인했다. 따라서 후속 조회가 시작 시각을 무시하고 ID만 사용해도 이 테스트의 마지막 한 건은 같다. 새 판으로의 교체는 서버와 UI 양쪽에 단언이 있다.

### AC 9 — Redis 연결 실패·시간 초과, 두 목록 보존 및 같은 방송 위치 재시도

⚠️ 부분 충족
- 테스트 — `handlesConnectionError`, `handlesTimeout` (BroadcastSearchServiceTest.java:312, 320), 재시도 중 두 목록 보존과 URL 일치 (SearchPage.test.tsx:261).
- 구현 — Redis 오류 공통 처리 (BroadcastSearchService.java:46, 59), 요청한 판 우선 조회 (BroadcastSearchService.java:64), 방송 더 보기 전용 재시도 (SearchPage.tsx:71, 77).
- 근거 — UI는 더 보기의 HTTP 503 이후 기존 방송·채널을 보존하고 같은 방송 커서를 다시 보내며 채널 요청은 한 번뿐인지 단언한다. 검증 명령 6과 10의 출력에서 서버의 두 Redis 예외 테스트는 현재 포인터 조회와 null 커서만 사용한다. 이전 판이 담긴 커서로 판 검사 또는 일괄 조회 중 실패하는 경로에서 두 Redis 예외가 503으로 이어지는지는 직접 단언하지 않는다.

### AC 10 — 새 검색어에서 두 위치 초기화, 늦은 이전 응답 배제

✅ 충족
- 테스트 — 두 묶음에서 더 보기 성공 뒤 양쪽 후속 응답을 지연시키는 테스트 (SearchPage.test.tsx:282).
- 구현 — 요청 묶음별 검색어·탐색 키, 첫 방송 커서 null 및 첫 채널 오프셋 0 (SearchPage.tsx:9, 12, 21), 요청 취소 신호 전달 (api/search.ts:23 및 SearchPage.tsx:14, 23).
- 근거 — 이전 검색이 방송 커서와 채널 오프셋을 실제로 사용했는지, 새 검색의 두 URL이 각 초기 위치인지, 지연 응답을 해소한 뒤 화면에 새 방송·채널만 남는지 확인한다.

### 요약

AC 10개 중 — ✅ 6 / ⚠️ 4 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] AC 1 `searchBroadcasts` — 비로그인 GET에서 q 누락·공백·31자를 각각 요청하면 HTTP 400과 응답의 `INVALID_INPUT`을 반환한다.
- [ ] [정상] AC 4 `readSearchCounts` — 같은 판의 키에서 순서가 섞인 후보 ID들을 한 번의 해시 다중 조회로 읽고, 양수·0·미등록 값을 해당 ID에 정확히 대응시키며 미등록 ID만 제외한다.
- [ ] [경계] AC 8 `searchBroadcasts` — 폴백 20번째보다 나중에 시작한 방송의 ID가 20번째보다 작을 때, 같은 판 없는 상태의 후속 요청은 해당 방송만 반환한다.
- [ ] [예외] AC 9 `searchBroadcasts` — 첫 페이지에서 받은 순위 커서로 더 볼 때 Redis 연결 실패와 시간 초과를 각각 일으켜 HTTP 503을 확인하고, 요청 중 DB 폴백이 없는지 확인한다.

### 가짜 테스트 목록

확인한 AC 증거에서 가짜 테스트는 발견하지 않았다.

### 실행한 명령 목록

아래의 파일 읽기는 `Get-Content -Encoding UTF8`에 행 번호 출력과 범위 제한을 적용했다.

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 기준, 경계 검토, 문서 기록 형식을 확인했다.
2. `rg -n '^## |^### ' docs/result/scenarios/issue-147.md`, 하네스 `test-scenarios/SKILL.md`의 6절·② 검색, `git status --short --branch`, `git diff --name-only main` → 브랜치와 변경 파일, 시나리오 절 및 경계 지침을 확인했다.
3. 시나리오 문서 100행 이후 읽기 → AC 대조표와 Green의 기존 실행 기록을 확인했다.
4. `rg -n`으로 Search·ViewerSnapshot·BroadcastMapper·SecurityConfig·Header의 테스트·구현 식별자 검색 → 근거 파일 및 위치를 찾았다. 가운데가 잘린 서비스 테스트 부분은 5와 6의 범위 읽기로 확인했다.
5. BroadcastSearchService.java 전체와 BroadcastSearchServiceTest.java 49–171행 읽기 → 검색 및 두 커서 경로, 전역 후보와 순위·폴백 테스트 단언을 확인했다.
6. BroadcastSearchServiceTest.java 172행 이후와 ViewerSnapshot.java 160–280행 읽기 → 길이·판 전이·Redis 오류 단언, 두 키와 일괄 읽기 구현을 확인했다.
7. SearchPage.test.tsx 204행 이후와 BroadcastSearchIntegrationTest.java 39–110행 읽기 → UI 독립 동작과 익명 HTTP·Oracle 테스트의 단언을 확인했다.
8. SearchPage.tsx 전체, BroadcastMapper.xml 1–78행 읽기 및 `rg -n`으로 viewer PRD와 관련 채널·오류·홈 파일 검색 → UI 및 SQL 경로, PRD와 기존 진입점과의 연결을 확인했다.
9. GlobalExceptionHandler.java 전체와 BroadcastSearchServiceTest.java 1–48행 읽기 → 오류 응답 매핑과 서비스 테스트의 목 범위를 확인했다.
10. `rg -n`으로 방송 테스트의 `findsGlobalTail|readSearchCounts|rejectsMissingQuery|rejectsBlankQuery|rejectsTooLong|handlesConnectionError|handlesTimeout|continuesFallback|doesNotExist` 등과 API 함수를 검색 → 서비스 테스트와 HTTP 단언 위치를 대조했다.
11. `rg -n`으로 헤더 문구·기존 AC 검증 절 검색 및 ViewerSnapshot.java 126–152행 읽기 → 헤더 테스트, 이전 검증 절 부재, 0을 포함하는 집계 저장 경로를 확인했다.

### 보완 후 재검증

> `harness:ac-verifier` 재검증 원문 (2026-12-17). 보완 커밋 `15301bd`와 네 가지 추가 시나리오를 검토했다. 테스트 본문과 구현을 읽어 판정했다. 이번 검증에서 테스트와 변이 검사는 실행하지 않았다.

Java 파일 경로는 `backend/src/{main,test}/java/com/livestream/broadcast/` 기준이다. 화면 테스트는 `frontend/src/pages/SearchPage.test.tsx`다.

#### AC 1 — 비로그인 접근, 카드 배치·이동, 잘못된 검색어 응답

✅ 충족

- 테스트 — `servesAnonymousSearch`와 `rejectsInvalidQueries` (BroadcastSearchIntegrationTest.java:49, 76), 입력 길이 경계 (BroadcastSearchServiceTest.java:177, 183, 189, 195, 290, 296), 카드 순서 및 이동 (SearchPage.test.tsx:205).
- 구현 — 공개 GET (SecurityConfig.java:61), 검색어 검증 (BroadcastSearchService.java:41), HTTP 오류 매핑 (GlobalExceptionHandler.java:15), 공통 LiveCard (SearchPage.tsx:96).
- 근거 — 기존 비로그인 성공 및 1자 오류에 더해 익명 GET에서 q 누락·공백·31자를 각각 요청하고 HTTP 400과 본문 `INVALID_INPUT`을 함께 단언한다.

#### AC 2 — 제목·채널명 일치, 중복·종료 제외, 기본 제목

✅ 충족 유지

- 근거 — 기존 Oracle 통합 테스트와 매퍼의 근거를 유지한다 (BroadcastSearchIntegrationTest.java의 `searchesActiveCandidates`·`matchesDefaultTitle`, BroadcastMapper.xml:24). 보완 커밋은 이 테스트와 매퍼를 변경하지 않았다.

#### AC 3 — 전역 21위 단독 일치와 0건, 조회 횟수

✅ 충족 유지

- 근거 — 후보·상세 횟수는 `findsGlobalTail`·`skipsEmptyDetails`가 확인하고, 독립 빈 안내는 화면 테스트가 확인한다 (BroadcastSearchService.java:49, 108, SearchPage.test.tsx:330). 기존 근거에 동작 변경이 없다.

#### AC 4 — 후보 시청자 수 일괄 조회, 동률·0명 순서, 신규 방송 제외

✅ 충족

- 테스트 — `mapsBatchResultsToCandidates`, `ranksCandidates` (BroadcastSearchServiceTest.java:385, 77).
- 구현 — 실제 후보 단위 `multiGet`과 값 대응 (ViewerSnapshot.java:232), 카운트 보유 후보 필터와 V2 순서 비교 (BroadcastSearchService.java:28, 71).
- 근거 — 실제 ViewerSnapshot에 후보 순서 42·8·19를 넣고 Redis 해시 다중 조회가 한 번인지 확인한다. 조회 응답 `0`·누락·`23`이 정확히 42→0과 19→23에 대응하는지 단언한다. 기존 서비스 테스트가 0명 포함, 동률 순서, 판에 없는 신규 방송 제외를 확인한다.

#### AC 5 — 원래 판 마지막 한 건, 두 더 보기 독립

✅ 충족 유지

- 근거 — `continuesOriginalRank`·`returnsNineteen`·`returnsTwenty`의 19·20·21건 경계와 원래 판 선택 (BroadcastSearchService.java:56, 64), 화면에서 양방향 조회 독립 (SearchPage.test.tsx:217)을 기존 판정 근거로 유지한다.

#### AC 6 — 첫 20건 종료 후 추가 조회·빈 안내 없이 이어 읽기

✅ 충족 유지

- 근거 — `keepsCursorWhenAllFirstDetailsEnd`의 조회 횟수와 21번째 응답 단언, 상세를 읽기 전 후보 위치 확정 (BroadcastSearchService.java:79, 83), 빈 안내 부재와 더 보기 유지 (SearchPage.test.tsx:321)의 기존 근거를 유지한다.

#### AC 7 — 만료된 판 교체, 판이 없으면 시각·ID 폴백

✅ 충족 유지

- 근거 — `restartsOnCurrentRank`·`fallsBackAfterExpiry`·`treatsPointerWithoutKeysAsNoSnapshot`·`rejectsExpiryDuringBatch`의 판 전이 검증과 구현 (BroadcastSearchService.java:53, 64, 92, ViewerSnapshot.java:223, 232), 방송만 화면에서 교체하는 테스트 (SearchPage.test.tsx:238)의 기존 근거를 유지한다.

#### AC 8 — 폴백 시각·ID 이어 읽기, 새 판이 생기면 교체

✅ 충족

- 테스트 — `continuesFallback`, `comparesStartTimeBeforeIdOnContinuation`, `switchesFromFallbackToRank` (BroadcastSearchServiceTest.java:128, 143, 162), null 판에서 방송만 바꾸는 화면 테스트 (SearchPage.test.tsx:251).
- 구현 — 시작 시각을 먼저, 같은 시각에서 ID를 비교하고 첫 묶음의 마지막 후보 위치로 이어 읽는다 (BroadcastSearchService.java:30, 92). 판이 생기면 그 판의 첫 위치부터 조회한다 (BroadcastSearchService.java:53, 56).
- 근거 — 기존 테스트는 같은 시각의 ID 경계를 확인한다. 새 테스트는 첫 20건의 끝이 ID 21이고 그보다 늦은 방송의 ID가 1일 때, 실제 반환받은 커서로 이어 읽어 ID 1만 남는지 단언한다.

#### AC 9 — Redis 연결 실패·시간 초과 후 두 목록 유지와 같은 위치 재시도

✅ 충족

- 테스트 — `handlesRankedContinuationFailure`, `redisReadFailures` (BroadcastSearchServiceTest.java:360, 402), 동일 방송 커서 재시도 (SearchPage.test.tsx:261).
- 구현 — 원래 판 선택 및 순위 묶음 읽기에서 두 Redis 오류를 503으로 응답한다 (BroadcastSearchService.java:46, 59, 64, 71). 화면은 해당 방송 묶음의 다음 요청만 재시도한다 (SearchPage.tsx:71, 77).
- 근거 — 첫 조회에서 받은 순위 커서를 컨트롤러에 보내고 해당 판의 배치 읽기에 연결 실패와 시간 초과를 각각 적용한다. 두 경우 모두 HTTP 503, 후보 조회 1회, 추가 DB 접근 0회를 단언한다. 기존 화면 테스트에서 두 목록이 남고 같은 방송 위치만 재요청하는 것을 확인한다.

#### AC 10 — 새 검색에서 두 위치 초기화와 지연 응답 배제

✅ 충족 유지

- 근거 — 두 묶음을 읽은 뒤 새 검색을 제출하고 늦은 기존 응답을 해소해도 새 결과만 보이는 화면 테스트 (SearchPage.test.tsx:282)와 검색어별 요청 키·초기 위치 (SearchPage.tsx:9, 12, 21)의 기존 근거를 유지한다.

#### 요약

AC 10개 중 — ✅ 10 / ⚠️ 0 / ❌ 0

#### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

#### 가짜 테스트 목록

검토한 보완 테스트에서 발견하지 않았다. 실제 HTTP 진입 응답, ViewerSnapshot의 결과 및 해시 호출, 실제 서비스가 반환한 커서의 다음 페이지를 단언한다.

#### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 기준과 기록 형식을 확인했다.
2. `rg -n`으로 시나리오 문서의 절 및 하네스 test-scenarios 문서 6절의 ②를 검색하고, `git status --short --branch`와 `git show --stat --oneline 15301bd` 실행 → 작업 브랜치와 보완 범위, 경계 기준을 확인했다.
3. 시나리오 문서 96–123행을 `Get-Content -Encoding UTF8`로 읽음 → 추가 시나리오 네 개와 AC 대조표를 확인했다.
4. 시나리오 문서 170행 이후를 같은 방식으로 읽음 → 기존 열 개 판정과 네 갭을 확인했다.
5. `git show --format= 15301bd -- '*.java'` 및 `rg -n`으로 검증 절과 방송 구현 관련 식별자 검색 → 보완 테스트의 실제 단언과 대응하는 구현 경로를 확인했다.
6. BroadcastSearchService.java 1–115행, ViewerSnapshot.java 223–261행을 `Get-Content -Encoding UTF8`로 읽고 `rg -n`으로 보완 테스트 줄 번호를 검색했다. `git diff --name-status 15301bd`, `git log -4 --oneline`, 헤더 테스트의 보완 커밋 변경 범위를 확인했다 → 현재 코드가 보완 커밋과 같고 미커밋 차이는 시나리오 문서뿐이었다.
7. PowerShell에서 테스트 검색의 중괄호 파일 경로가 파싱되지 않아, `rg -n`의 `-g 'BroadcastSearch*Test.java'` 옵션으로 다시 검색했다 → 기존 검색어 길이 경계 및 Redis 오류 테스트 줄을 확인했다.
8. `rg -n`으로 SearchPage 테스트 위치를 확인하고 `git diff --name-only main -- frontend/src/components/Header.test.tsx`, `git diff --check` 실행 → 화면 시나리오 위치와 기존 승인 범위 헤더 테스트, 당시 문서 diff를 확인했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-17). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 저장 구조 유지, 기존 판의 순위·시청자 수 읽기 — `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java`
- ✅ 비로그인 공개 GET과 방송 검색 응답 — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchController.java`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchPage.java`
- ✅ 검색 후보 조회와 페이지 구성 — `backend/src/main/java/com/livestream/broadcast/BroadcastMapper.java`, `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchCandidate.java`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java`
- ✅ 검색 조회와 카드 표시, 헤더 안내 — `frontend/src/api/search.ts`, `frontend/src/pages/SearchPage.tsx`, `frontend/src/pages/SearchPage.module.css`, `frontend/src/components/Header.tsx`
- ✅ 채널 조회의 URL·호출 순서 단언을 채널 요청에 적용하고 두 묶음의 독립 요청 단언 추가 — `frontend/src/pages/SearchPage.test.tsx`
- ✅ 승인된 헤더 테스트 범위에서 유효 제출 시 두 경로를 확인하고 미제출·잘못된 입력의 0회 단언 유지 — `frontend/src/components/Header.test.tsx`

목록에 있으나 바뀌지 않음:

- 기존 `LiveCard`는 `SearchPage.tsx`에서 재사용한다.

### 🔴 1 — 검색 도중 제목이 바뀌면 검색어가 없는 방송 카드가 표시된다

- 위치: `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:24`, `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:34`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:112`
- 상황: 제목만 ‘게임’과 일치하는 진행 중 방송을 후보로 읽은 직후 송출자가 스튜디오에서 제목을 ‘음악’으로 바꿔 저장한다. 방송은 계속 진행 중이다. 상세 조회가 새 제목을 읽어 ‘게임’ 검색에 제목과 채널 이름 모두 ‘게임’을 포함하지 않는 카드를 반환한다.
- 근거: 후보 SQL에만 V3의 제목·채널명 조건이 있다. 상세 SQL은 후보 ID와 진행 여부만 확인한 뒤 최신 `c.title`을 가져오며 서비스는 받은 상세를 그대로 카드에 넣는다. 방송 중 제목 저장은 `frontend/src/pages/StudioBroadcastPage.tsx:267`에서 호출되고 `backend/src/main/java/com/livestream/channel/ChannelService.java:51`에서 반영된다. 확정 사양 9절은 방송 묶음에서 제목 또는 채널 이름에 검색어가 들어간 방송을 표시하도록 정한다.
- 제안 시나리오:
  - [ ] [동시성] `searchBroadcasts` — should omit the live broadcast when a latch pauses the search after candidate selection, the streamer commits a title that no longer matches, and detail lookup resumes

### 🟡 1 — 두 검색 서비스가 같은 검색어 검증 규칙을 각각 구현한다

- 위치: `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:24`, `backend/src/main/java/com/livestream/channel/ChannelSearchService.java:12`
- ADR viewer V3 및 #50 화면과 조회 규칙은 두 API에 같은 공백 제거와 2~30자 제약을 둔다. 정규식과 길이 단언을 복제해 이후 한쪽만 바뀔 수 있다. 범위를 승인받아 검색어 정규화·검증을 공유하는 방향을 검토한다.

### 🟡 2 — 방송 카드 응답 조립이 메인 목록과 검색에 복제됐다

- 위치: `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:121`, `backend/src/main/java/com/livestream/broadcast/BroadcastListService.java:70`
- 카테고리, 태그, 기본 제목을 조립하는 코드가 같다. V4의 검색과 V2의 메인 목록이 공통 `BroadcastListItem`을 반환하므로 카드 필드의 기본값을 한 곳에서 유지할 수 있다. 메인 목록 파일을 건드리는 경우 범위를 승인받는다.

### ⚪ 1 — 순위 커서의 역순 시작 시각에 숫자 범위 검사가 빠져 있다

- 위치: `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:27`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:136`
- 서버가 만든 역순 시각은 Java `long` 범위다. 입력 검사는 역순 시각 부분의 19자리 형태만 확인하므로 `Long.MAX_VALUE`보다 큰 19자리 수를 직접 넣으면 `INVALID_INPUT` 대신 그 값을 페이지 위치로 사용한다. 정상 클라이언트에 전달된 커서에서는 생기지 않고 저장 상태에도 영향이 없다.

**요약** — `🔴 1 / 🟡 2 / ⚪ 1 · 범위 ❌ 0`

**판단하지 않은 것**

- AC 충족과 테스트의 재실행은 선행 AC 검증 단계가 맡았다. 이 리뷰의 지적은 정적 코드 판독 결과다.
- 비밀값·의존성 취약점·로그 개인정보는 하네스 보안 점검 단계에서 담당한다.

**실행한 명령 목록**

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md`로 리뷰 기준과 산출물 형식을 확인했다.
2. `git status --short --branch`, `git diff main...HEAD --stat`, `git diff main...HEAD --name-status`로 브랜치와 전체 변경 범위를 확인했다. `rg -n '^## '`로 시나리오·PRD·컨벤션의 절을 찾고, `Get-Content -Encoding UTF8 .claude/harness.json`의 해당 키에서 소스 및 생성 파일 범위를 확인했다.
3. `Get-Content -Encoding UTF8`로 시나리오 7–38행과 124–132행, 뷰어 PRD 25–141행, 컨벤션 5–94행을 읽어 시그니처, 위험, V1–V4, 트래픽과 계층 규칙을 대조했다.
4. 같은 방식으로 `BroadcastSearchService.java`, `SearchPage.tsx`, `ViewerSnapshot.java`, `BroadcastMapper.xml`을 줄 번호와 함께 읽어 후보·상세 조회, 커서, Redis 읽기, 화면 교체·재시도 흐름을 확인했다.
5. `git diff -U4 main...HEAD`로 매퍼 인터페이스, 검색 DTO·컨트롤러, 보안 설정을 읽고, `git diff -U5 main...HEAD`로 검색 API·헤더·스타일을 읽었다. `rg -n`으로 기존 채널 제목 수정, 프론트 쿼리 설정, 예외 매핑 및 디자인 문서 절을 찾았다.
6. `Get-Content -Encoding UTF8`로 디자인 문서 38–76행과 `ChannelSearchService.java`를 읽었다. `git diff --diff-filter=M -U3 main...HEAD`로 기존 프론트 테스트 두 파일의 단언 변경을 확인하고, 해당 diff의 중간 잘린 부분을 `Select-String`으로 다시 확인했다. `git log -6 --oneline`과 `git diff --numstat`으로 보완 커밋 및 변경량을 확인했다.
7. `rg -n`으로 `BroadcastListService.java`의 카드 조립, `ChannelMapper.xml`의 제목 변경 SQL, 기존 방송 DDL과 확정 사양의 검색 규칙을 확인했다. `Get-Content -Encoding UTF8`로 메인 카드 그리드, 제목 저장 컴포넌트와 `ChannelService.java`의 관련 범위를 읽고 `rg -n`으로 초기화 스타일과 `LiveCard` 제목 표시를 확인했다.
8. `git diff --check main...HEAD`는 출력 없이 종료했고, `git diff main...HEAD --name-only -- backend/src/main/resources/db/migration .github nginx compose.yml`의 변경 목록은 비어 있었다. `rg -n`으로 기존 코드 리뷰 절을 찾고, 문서 끝과 작업 상태를 확인한 뒤 이 절을 붙였다.

### 결함 처리

- 🔴 1 — 고침: Oracle에서 후보 조회, 제목 변경 커밋, 상세 조회 재개 순서를 확인하고 실패를 재현했다. 방송 검색의 상세 SQL에 후보 조회와 동일한 제목·채널명 조건을 적용했다. 같은 재현 테스트가 통과했다.

## 리팩터

- 고친 것 — `SearchPage.tsx`의 채널 조회 상태와 화면 항목을 `channelResult`, `channelItems`로 명명했다. API 응답의 `items` 필드는 유지했다.
- 손대지 않은 것 — 🟡 1 검색어 검증 공유와 🟡 2 카드 응답 조립 공유는 두 사용처의 중복이다. 각각 채널 검색 서비스와 메인 방송 목록 서비스가 이슈 변경 범위 밖이다.
- 테스트 — 기준선은 결함 수정 뒤 방송 검색 39개와 방송 패키지 308개 통과였다. 이름 변경 뒤 방송 검색 백엔드 39개와 `SearchPage.test.tsx`·`Header.test.tsx` 24개가 통과했다.

## 보안 점검

- 🔴 즉시 수정 필요 0건. Gradle `compileJava compileTestJava`와 프런트엔드 `tsc -b`가 통과했다. `npm audit` 및 Trivy 0.70.0의 `gradle.lockfile` 감사에서 예외 적용 후 취약점 0건을 보고했다.
- 🟡 권장 수정 0건. 공개 경로는 `SecurityConfig.java:61`의 방송 검색 GET이다. `BroadcastSearchService.java:41`에서 검색어 길이와 커서를 검증하고, `BroadcastMapper.xml:24`에서 검색어를 SQL 파라미터로 바인딩한다. Redis 예외는 `BroadcastSearchService.java:60`에서 이유 문자열 없는 503으로 처리한다. 운영 소스 비밀값 패턴 검색과 브랜치의 `.env` 변경 검사는 일치 0건이었다. 변경한 소스에 브라우저 공개 환경변수, 신규 로그 또는 HTML 직접 삽입이 없었다.
- ⚪ `backend/.trivyignore.yaml`의 기존 예외 6건을 적용했다. Spring MVC·Web의 HTML/XSLT/SSE 뷰 경로 3건, 사용하지 않는 Log4j JSON 직렬화 경로 1건, 테스트 의존성 `commons-compress` 2건이다. 대장에 기록된 재검토일은 2027-03-10이다. 이 이슈에서는 의존성, 인증 쿠키, 뷰 렌더링·로깅 경로를 변경하지 않았다.

- 전체 빌드와 테스트에서 백엔드 1,184개, 프런트엔드 446개가 통과했다. Oxlint는 `OverlayTtsPage.tsx`와 `MyPointsPage.tsx`에서 경고 3개를 기록했고 Vite는 번들 크기 경고를 기록했다. 측정 규칙 검사 위반은 0건이었다.
- 전체 검증: {verify} 통과, 코드 지문 b6a56a6e047521e868f09e9c77b88a2cc50fcdcd

## 🟡 처리

- 코드 리뷰 🟡 1: 장부
- 코드 리뷰 🟡 2: 장부
