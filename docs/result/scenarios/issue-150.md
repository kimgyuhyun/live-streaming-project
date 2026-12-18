# 이슈 #150 — 헤더에서 태그로 방송을 찾고 전체 방송에서 카테고리와 태그로 거른다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/150
> PRD: `docs/result/prd/viewer.md`
> 담당: 미확인
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- V3·V4·V5에 따라 헤더는 채널 이름·제목 부분 일치 또는 태그 완전 일치로 방송을 찾는다. 후보와 상세가 같은 조건을 쓴다. 태그는 EXISTS(일치하는 행이 있는지 확인하는 SQL 조건)로 검사한다. 채널은 이름만 찾는다.
- V2의 판(같은 집계 회차의 시청자 수와 순위)을 V4처럼 읽는다. V5는 진행 중인 방송 중 선택 카테고리와 모든 태그에 맞는 후보만 조회한다. 판에 없는 후보는 제외하고 0명은 포함한다. 인원 내림차순, 동수면 V2 순위 값 내림차순이다.
- 커서(직전 페이지에서 고른 마지막 후보 위치)에 정규화한 필터와 판 번호·시청자 수·순위 값을 담는다. 판이 없으면 인원을 숨기고 시작 시각과 방송 ID 오름차순으로 두 값을 담는다. 판 만료·복구 시 첫 페이지로 교체한다. 21번째가 있으면 상세에서 모두 빠져도 20번째 후보 다음부터 잇는다. 최대 20개의 상세를 한 번에 읽고 보충하지 않는다.

### 타입

```java
// com.livestream.channel.ChannelSearchService
ChannelSearchPage searchChannels(String q, int offset)

// com.livestream.broadcast.BroadcastSearchService
BroadcastSearchPage searchBroadcasts(String q, String cursor)
BroadcastSearchPage exploreBroadcasts(BroadcastExploreRequest request)

// BroadcastExploreController
BroadcastSearchPage explore(@RequestParam MultiValueMap<String, String> params)

record BroadcastExploreRequest(String categoryId, List<String> tags, String sort, String cursor) {}
record BroadcastExploreFilter(Long categoryId, List<String> tags, String sort) {}

// BroadcastMapper
List<BroadcastSearchCandidate> findLiveExploreCandidates(BroadcastExploreFilter filter)
List<BroadcastListRow> findLiveExploreRows(List<Long> broadcastIds, BroadcastExploreFilter filter)
```

- 공개 GET `/api/search/channels`, `/api/search/broadcasts`의 q는 앞뒤 공백을 뺀 1~30자다. 응답과 기존 페이지 요청 형식은 유지한다.
- 공개 GET `/api/broadcasts/explore`는 양의 정수 categoryId 하나(생략하면 전체), 반복 가능한 tag, sort(기본 VIEWERS_DESC), cursor(생략하면 첫 페이지)를 받는다. MultiValueMap(키마다 여러 값을 보존하는 자료형)으로 반복을 검사한다. 태그는 앞뒤 공백을 뺀 완성형 한글·영문·숫자 1~15자다. 소문자로 바꾸고 중복 제거 후 정렬해 최대 5개다.
- 응답은 기존 BroadcastSearchPage(snapshot, items, hasMore, nextCursor)다. 없는 양의 카테고리 ID는 200과 빈 목록이다.

```ts
// api/search.ts
isValidSearchQuery(query: string): boolean
const SEARCH_QUERY_GUIDANCE = '검색어를 1~30자로 입력해 주세요.'

// api/broadcasts.ts
type BroadcastExploreRequest = {
  categoryId?: number
  tags: string[]
  sort?: 'VIEWERS_DESC'
  cursor?: string | null
}
fetchBroadcastExplore(request: BroadcastExploreRequest, signal?: AbortSignal): Promise<BroadcastSearchPage>
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 검색어 누락·공백·30자 초과 | BusinessException(INVALID_INPUT) | 400 |
| explore 필터 없음, 단일 매개변수 반복, 잘못된 값·커서 형식·다른 조건의 커서 | BusinessException(INVALID_INPUT) | 400 |
| 방송 조회 Redis 연결 실패·시간 초과 | ResponseStatusException | 503 |

### 컴포넌트 Props (화면 부품에 전달하는 값)

```ts
LivesPage(): ReactElement
LiveCard(props: {
  live: LiveCardData
  to?: string
  channelId?: number
  onTagClick?: (tag: string) => void
}): ReactElement
```

전체 방송에서만 태그 버튼을 채널 링크와 분리한다. 필터가 없으면 fetchBroadcasts, 카테고리 목록은 fetchCategories로 독립 조회한다. 조건 변경 시 이전 응답은 무시하고 더 보기 실패 시 카드와 커서를 유지한다.

### 이 이슈에서 만들지 않는 것

시청자역순·최신순은 #151에서 다룬다. 전체 방송 제목 검색, 복수 카테고리, 입력 중 자동 검색, 동영상 검색, 조건별 판 저장, 신규 부하 측정은 제외한다.

## 범위 확인

| 구분 | 이슈와 대조 |
| --- | --- |
| 저장 구조 | 기존 채널·태그와 V2 판만 읽는다. 새 색인·마이그레이션·캐시 변경 없음 |
| API | 두 공개 검색의 조건 변경과 공개 explore 추가 |
| 기존 파일 | ChannelSearchService.java, BroadcastSearchService.java, BroadcastMapper.java·XML, SecurityConfig.java, api/search.ts, api/broadcasts.ts, LivesPage.tsx, LiveCard.tsx, 관련 스타일·테스트(헤더·검색 결과 포함) |
| 신규 | BroadcastExploreController, BroadcastExploreRequest, BroadcastExploreFilter와 관련 테스트 |

---

## 테스트 시나리오

### 정상

- [x] [정상] `search` — should return each title name or exact tag match once and only named channels when searching 롤 including overlapping matches and a 롤토체스 decoy
- [x] [정상] `searchBroadcasts` — should find a LoL tag alone when searching lol
- [x] [정상] `LivesPage` — should use the default list including uncategorized cards on entry and reset when switching from all to one category and back
- [x] [정상] `explore` — should return only live broadcasts in the selected category when a guest requests category one or two alone
- [x] [정상] `LivesPage` — should filter games by 롤 on Enter and 솔랭 on card click without navigation then remove each tag when using the filters and navigate on card body click
- [x] [정상] `explore` — should return only games with both exact tags ignoring case when category and two tags are combined
- [x] [정상] `fetchBroadcastExplore` — should send repeated tag values and the selected category sort and cursor when requesting more
- [x] [정상] `LivesPage` — should restart with twenty new cards and ignore late pages when category or tags change during load more
- [x] [정상] `explore` — should continue from the same position when tag order case duplicates or explicit default sort change

### 경계

- [x] [경계] `Header` — should search both groups as a guest when submitting one trimmed character
- [x] [경계] `Header` — should search both groups as a guest when submitting two trimmed characters
- [x] [경계] `Header` — should search both groups as a guest when submitting twenty nine trimmed characters
- [x] [경계] `Header` — should search both groups as a guest when submitting thirty trimmed characters
- [x] [경계] `search` — should accept both public searches when one character remains after trimming including nonbreaking spaces
- [x] [경계] `search` — should accept both public searches when two characters remain after trimming
- [x] [경계] `search` — should accept both public searches when twenty nine characters remain after trimming
- [x] [경계] `search` — should accept both public searches when thirty characters remain after trimming
- [x] [경계] `searchBroadcasts` — should drop the tag only match and keep the title match once when both lose the matching tag before details
- [x] [경계] `LivesPage` — should accept 1 selected tags when the trimmed tag length is one
- [x] [경계] `LivesPage` — should accept 2 selected tags when the trimmed tag length is two
- [x] [경계] `LivesPage` — should accept 3 selected tags when the trimmed tag length is fourteen
- [x] [경계] `LivesPage` — should accept 4 selected tags when the trimmed tag length is fifteen
- [x] [경계] `LivesPage` — should preserve five selections without duplicates when adding a fifth tag then a case variant
- [x] [경계] `explore` — should accept 1 selected tags when the trimmed tag length is one
- [x] [경계] `explore` — should accept 2 selected tags when the trimmed tag length is two
- [x] [경계] `explore` — should accept 3 selected tags when the trimmed tag length is fourteen
- [x] [경계] `explore` — should accept 4 selected tags when the trimmed tag length is fifteen
- [x] [경계] `explore` — should accept five distinct tags when a sixth raw tag differs only by case
- [x] [경계] `exploreBroadcasts` — should return only global rank twenty one with two database reads and one count batch when it alone matches
- [x] [경계] `exploreBroadcasts` — should return the sole globally ranked twenty-first matching broadcast from an actual snapshot when the top twenty live broadcasts fail the filter, with one candidate query, one detail query and one count batch
- [x] [경계] `exploreBroadcasts` — should return no items after one database read without count lookup when nothing matches
- [x] [경계] `LivesPage` — should show the single matching card then an empty notice when changing from one result to no matches
- [x] [경계] `exploreBroadcasts` — should return nineteen cards without continuation when nineteen candidates match
- [x] [경계] `exploreBroadcasts` — should return twenty cards without continuation when twenty candidates match
- [x] [경계] `exploreBroadcasts` — should read counts together and continue after twenty without refilling when the first twenty of twenty one end or lose tags before details
- [x] [경계] `LivesPage` — should skip the empty notice then append only the last card and hide load more when the first page loses every detail
- [x] [경계] `explore` — should return 200 with no items when positive category ID does not exist
- [x] [경계] `exploreBroadcasts` — should keep zero counts and rank ties in snapshot order when a new broadcast is absent from the snapshot
- [x] [경계] `exploreBroadcasts` — should hide counts and continue by start time and numeric ID when no snapshot exists
- [x] [경계] `exploreBroadcasts` — should restart from the first page when a snapshot expires or recovers
- [x] [경계] `LivesPage` — should replace accumulated cards when the snapshot changes during pagination

### 예외

- [x] [예외] `Header` — should block navigation and both requests with one to thirty guidance when submitting whitespace or thirty one characters
- [x] [예외] `search` — should return 400 INVALID_INPUT from both searches when q is missing blank or thirty one characters
- [x] [예외] `LivesPage` — should keep broadcasts and tag filtering usable and retry only categories when category loading fails
- [x] [예외] `LivesPage` — should explain each rejection and preserve selections when adding blank special jamo sixteen character or sixth distinct tags
- [x] [예외] `explore` — should return 400 INVALID_INPUT when a tag is blank special jamo sixteen characters or a sixth distinct value
- [x] [예외] `LivesPage` — should retry the same filters when the first request fails
- [x] [예외] `LivesPage` — should preserve cards and retry the same cursor when filtered load more fails
- [x] [예외] `explore` — should return 400 INVALID_INPUT when no filter accompanies implicit or explicit viewer order
- [x] [예외] `explore` — should return 400 INVALID_INPUT when categoryId sort or cursor repeats even identically
- [x] [예외] `explore` — should return 400 INVALID_INPUT when category is blank negative zero fractional nonnumeric or overflowing
- [x] [예외] `explore` — should return 400 INVALID_INPUT when sort is empty unsupported or reserved for later
- [x] [예외] `explore` — should return 400 INVALID_INPUT when a cursor is empty malformed or from another category or tag set
- [x] [예외] `exploreBroadcasts` — should return 503 when Redis disconnects or times out

태그 길이 1·2·14·15자는 한글·영문·숫자를 섞어 네 번째까지 누적한다. 공백·16자는 각각 하한 직전·상한 직후다. 후보 21개 중 앞 20개는 일부 종료하고 나머지는 태그가 바뀌는 조건으로 검증한다.

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `Header` — should search both groups as a guest when submitting two trimmed characters | frontend/src/components/Header.tsx:67-75, frontend/src/api/search.ts:31-32, frontend/src/pages/SearchPage.tsx:10-23 | #146·#147 |
| [경계] `Header` — should search both groups as a guest when submitting twenty nine trimmed characters | frontend/src/components/Header.tsx:67-75, frontend/src/api/search.ts:31-32, frontend/src/pages/SearchPage.tsx:10-23 | #146·#147 |
| [경계] `Header` — should search both groups as a guest when submitting thirty trimmed characters | frontend/src/components/Header.tsx:67-75, frontend/src/api/search.ts:31-32, frontend/src/pages/SearchPage.tsx:10-23 | #146·#147 |
| [경계] `search` — should accept both public searches when two characters remain after trimming | backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29, backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49 | #146·#147 |
| [경계] `search` — should accept both public searches when twenty nine characters remain after trimming | backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29, backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49 | #146·#147 |
| [경계] `search` — should accept both public searches when thirty characters remain after trimming | backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29, backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49 | #146·#147 |
| [예외] `search` — should return 400 INVALID_INPUT from both searches when q is missing blank or thirty one characters | backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29, backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49 | #146·#147 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1 비로그인 검색 길이와 안내·400 | 테스트 | [경계] `Header` — should search both groups as a guest when submitting one trimmed character<br>[경계] `Header` — should search both groups as a guest when submitting two trimmed characters<br>[경계] `Header` — should search both groups as a guest when submitting twenty nine trimmed characters<br>[경계] `Header` — should search both groups as a guest when submitting thirty trimmed characters<br>[예외] `Header` — should block navigation and both requests with one to thirty guidance when submitting whitespace or thirty one characters<br>[경계] `search` — should accept both public searches when one character remains after trimming including nonbreaking spaces<br>[경계] `search` — should accept both public searches when two characters remain after trimming<br>[경계] `search` — should accept both public searches when twenty nine characters remain after trimming<br>[경계] `search` — should accept both public searches when thirty characters remain after trimming<br>[예외] `search` — should return 400 INVALID_INPUT from both searches when q is missing blank or thirty one characters |
| 2 방송 합집합·중복 제거와 채널 이름 한정 | 테스트 | [정상] `search` — should return each title name or exact tag match once and only named channels when searching 롤 including overlapping matches and a 롤토체스 decoy<br>[정상] `searchBroadcasts` — should find a LoL tag alone when searching lol |
| 3 상세 전 태그 제거 | 테스트 | [경계] `searchBroadcasts` — should drop the tag only match and keep the title match once when both lose the matching tag before details |
| 4 카테고리·전체와 독립 재시도 | 테스트 | [정상] `LivesPage` — should use the default list including uncategorized cards on entry and reset when switching from all to one category and back<br>[정상] `explore` — should return only live broadcasts in the selected category when a guest requests category one or two alone<br>[예외] `LivesPage` — should keep broadcasts and tag filtering usable and retry only categories when category loading fails |
| 5 입력·카드 태그 조합과 해제·이동 | 테스트 | [정상] `LivesPage` — should filter games by 롤 on Enter and 솔랭 on card click without navigation then remove each tag when using the filters and navigate on card body click<br>[정상] `explore` — should return only games with both exact tags ignoring case when category and two tags are combined<br>[정상] `fetchBroadcastExplore` — should send repeated tag values and the selected category sort and cursor when requesting more |
| 6 태그 유효성·중복·선택 보존과 400 | 테스트 | [경계] `LivesPage` — should accept 1 selected tags when the trimmed tag length is one<br>[경계] `LivesPage` — should accept 2 selected tags when the trimmed tag length is two<br>[경계] `LivesPage` — should accept 3 selected tags when the trimmed tag length is fourteen<br>[경계] `LivesPage` — should accept 4 selected tags when the trimmed tag length is fifteen<br>[경계] `LivesPage` — should preserve five selections without duplicates when adding a fifth tag then a case variant<br>[예외] `LivesPage` — should explain each rejection and preserve selections when adding blank special jamo sixteen character or sixth distinct tags<br>[경계] `explore` — should accept 1 selected tags when the trimmed tag length is one<br>[경계] `explore` — should accept 2 selected tags when the trimmed tag length is two<br>[경계] `explore` — should accept 3 selected tags when the trimmed tag length is fourteen<br>[경계] `explore` — should accept 4 selected tags when the trimmed tag length is fifteen<br>[경계] `explore` — should accept five distinct tags when a sixth raw tag differs only by case<br>[예외] `explore` — should return 400 INVALID_INPUT when a tag is blank special jamo sixteen characters or a sixth distinct value |
| 7 전역 21위(예시값)·빈 결과와 조회 횟수 | 테스트 | [경계] `exploreBroadcasts` — should return only global rank twenty one with two database reads and one count batch when it alone matches<br>[경계] `exploreBroadcasts` — should return the sole globally ranked twenty-first matching broadcast from an actual snapshot when the top twenty live broadcasts fail the filter, with one candidate query, one detail query and one count batch<br>[경계] `exploreBroadcasts` — should return no items after one database read without count lookup when nothing matches<br>[경계] `LivesPage` — should show the single matching card then an empty notice when changing from one result to no matches |
| 8 상세 탈락과 더 보기 | 테스트 | [경계] `exploreBroadcasts` — should return nineteen cards without continuation when nineteen candidates match<br>[경계] `exploreBroadcasts` — should return twenty cards without continuation when twenty candidates match<br>[경계] `exploreBroadcasts` — should read counts together and continue after twenty without refilling when the first twenty of twenty one end or lose tags before details<br>[경계] `LivesPage` — should skip the empty notice then append only the last card and hide load more when the first page loses every detail |
| 9 조건 전환·실패와 재시도 | 테스트 | [정상] `LivesPage` — should restart with twenty new cards and ignore late pages when category or tags change during load more<br>[예외] `LivesPage` — should retry the same filters when the first request fails<br>[예외] `LivesPage` — should preserve cards and retry the same cursor when filtered load more fails |
| 10 공개 explore 입력·커서 검증 | 테스트 | [예외] `explore` — should return 400 INVALID_INPUT when no filter accompanies implicit or explicit viewer order<br>[예외] `explore` — should return 400 INVALID_INPUT when categoryId sort or cursor repeats even identically<br>[예외] `explore` — should return 400 INVALID_INPUT when category is blank negative zero fractional nonnumeric or overflowing<br>[경계] `explore` — should return 200 with no items when positive category ID does not exist<br>[예외] `explore` — should return 400 INVALID_INPUT when sort is empty unsupported or reserved for later<br>[예외] `explore` — should return 400 INVALID_INPUT when a cursor is empty malformed or from another category or tag set<br>[정상] `explore` — should continue from the same position when tag order case duplicates or explicit default sort change |
|  PRD V5 추가 검증 | 테스트 | [경계] `exploreBroadcasts` — should keep zero counts and rank ties in snapshot order when a new broadcast is absent from the snapshot<br>[경계] `exploreBroadcasts` — should hide counts and continue by start time and numeric ID when no snapshot exists<br>[경계] `exploreBroadcasts` — should restart from the first page when a snapshot expires or recovers<br>[경계] `LivesPage` — should replace accumulated cards when the snapshot changes during pagination<br>[예외] `exploreBroadcasts` — should return 503 when Redis disconnects or times out |

**커버리지:** AC 10개 / 시나리오 54개 / 미커버 0개 / 테스트 아닌 확인 0개

뺀 경계 없음. 검색어 0·1·2 및 29·30·31자, 태그 0·1·2 및 14·15·16자와 4·5·6개, 후보 19·20·21개, 카테고리 ID 0·1·2를 확인한다. V5 추가 검증은 판이 바뀌거나 사라질 때의 누락·중복과 조회 장애를 막기 위해 AC 보강을 제안하는 항목이다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 0명과 미집계 혼동·동점 누락 | 시나리오 | [경계] `exploreBroadcasts` — should keep zero counts and rank ties in snapshot order when a new broadcast is absent from the snapshot |
| 판이 없을 때 숫자 ID 순서 오류 | 시나리오 | [경계] `exploreBroadcasts` — should hide counts and continue by start time and numeric ID when no snapshot exists |
| 만료·복구 후 이전 위치로 건너뜀 | 시나리오 | [경계] `exploreBroadcasts` — should restart from the first page when a snapshot expires or recovers |
| 다른 판의 카드 중복 | 시나리오 | [경계] `LivesPage` — should replace accumulated cards when the snapshot changes during pagination |
| 통신 장애를 빈 결과로 표시 | 시나리오 | [예외] `exploreBroadcasts` — should return 503 when Redis disconnects or times out |

## Red 기록

### 기존 구현으로 통과

- `should search both groups as a guest when submitting two trimmed characters` — `frontend/src/components/Header.tsx:67-75`, `frontend/src/api/search.ts:31-32`, `frontend/src/pages/SearchPage.tsx:10-23`
- `should search both groups as a guest when submitting twenty nine trimmed characters` — `frontend/src/components/Header.tsx:67-75`, `frontend/src/api/search.ts:31-32`, `frontend/src/pages/SearchPage.tsx:10-23`
- `should search both groups as a guest when submitting thirty trimmed characters` — `frontend/src/components/Header.tsx:67-75`, `frontend/src/api/search.ts:31-32`, `frontend/src/pages/SearchPage.tsx:10-23`
- `should accept both public searches when two characters remain after trimming` — `backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49`
- `should accept both public searches when twenty nine characters remain after trimming` — `backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49`
- `should accept both public searches when thirty characters remain after trimming` — `backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49`
- `should return 400 INVALID_INPUT from both searches when q is missing blank or thirty one characters` — `backend/src/main/java/com/livestream/channel/ChannelSearchService.java:24-29`, `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:42-49`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

### Gradle 종료 코드 1

75개 중 실패 31개. 새 시나리오 28개가 한 글자 거부·태그 누락·비로그인 접근 거부·서비스 미구현으로 실패했다. 기존 3개는 한 글자 거부를 허용으로 바꾼 검색 API·서비스 테스트다.

- should accept both public searches when one character remains after trimming including nonbreaking spaces
- should return each title name or exact tag match once and only named channels when searching 롤 including overlapping matches and a 롤토체스 decoy
- should find a LoL tag alone when searching lol
- should drop the tag only match and keep the title match once when both lose the matching tag before details
- should return only live broadcasts in the selected category when a guest requests category one or two alone
- should return only games with both exact tags ignoring case when category and two tags are combined
- should accept 1 selected tags when the trimmed tag length is one
- should accept 2 selected tags when the trimmed tag length is two
- should accept 3 selected tags when the trimmed tag length is fourteen
- should accept 4 selected tags when the trimmed tag length is fifteen
- should accept five distinct tags when a sixth raw tag differs only by case
- should return 400 INVALID_INPUT when a tag is blank special jamo sixteen characters or a sixth distinct value
- should return only global rank twenty one with two database reads and one count batch when it alone matches
- should return no items after one database read without count lookup when nothing matches
- should return nineteen cards without continuation when nineteen candidates match
- should return twenty cards without continuation when twenty candidates match
- should read counts together and continue after twenty without refilling when the first twenty of twenty one end or lose tags before details
- should return 400 INVALID_INPUT when no filter accompanies implicit or explicit viewer order
- should return 400 INVALID_INPUT when categoryId sort or cursor repeats even identically
- should return 400 INVALID_INPUT when category is blank negative zero fractional nonnumeric or overflowing
- should return 200 with no items when positive category ID does not exist
- should return 400 INVALID_INPUT when sort is empty unsupported or reserved for later
- should return 400 INVALID_INPUT when a cursor is empty malformed or from another category or tag set
- should continue from the same position when tag order case duplicates or explicit default sort change
- should keep zero counts and rank ties in snapshot order when a new broadcast is absent from the snapshot
- should hide counts and continue by start time and numeric ID when no snapshot exists
- should restart from the first page when a snapshot expires or recovers
- should return 503 when Redis disconnects or times out

### Vitest 종료 코드 1

46개 중 실패 20개. 새 시나리오 18개가 검색 길이·필터 부재·API 미구현으로 실패했다. 기존 2개는 헤더와 검색 결과 화면의 길이 안내를 1~30자로 바꾼 테스트다.

- should search both groups as a guest when submitting one trimmed character
- should block navigation and both requests with one to thirty guidance when submitting whitespace or thirty one characters
- should use the default list including uncategorized cards on entry and reset when switching from all to one category and back
- should keep broadcasts and tag filtering usable and retry only categories when category loading fails
- should filter games by 롤 on Enter and 솔랭 on card click without navigation then remove each tag when using the filters and navigate on card body click
- should send repeated tag values and the selected category sort and cursor when requesting more
- should accept 1 selected tags when the trimmed tag length is one
- should accept 2 selected tags when the trimmed tag length is two
- should accept 3 selected tags when the trimmed tag length is fourteen
- should accept 4 selected tags when the trimmed tag length is fifteen
- should preserve five selections without duplicates when adding a fifth tag then a case variant
- should explain each rejection and preserve selections when adding blank special jamo sixteen character or sixth distinct tags
- should show the single matching card then an empty notice when changing from one result to no matches
- should skip the empty notice then append only the last card and hide load more when the first page loses every detail
- should restart with twenty new cards and ignore late pages when category or tags change during load more
- should retry the same filters when the first request fails
- should preserve cards and retry the same cursor when filtered load more fails
- should replace accumulated cards when the snapshot changes during pagination

check-scenarios.mjs 대조 결과 시나리오 53개, 더한 테스트 53개, 불일치 0개.


## Green 기록

- 같은 영역의 통합 테스트를 함께 실행했을 때 Redis 판 19에 새 방송이 없어 Explore 테스트 10개가 실패했다. Explore 테스트마다 현재 판 번호를 임시 보관하고 종료 시 복원하도록 격리했다. 기존 단언은 유지했다.
- 기본 목록과 필터 조회의 공통 응답 타입에 선택적 nextCursor를 명시해 타입 검사에서 발견된 unknown 추론을 해결했다.
- 시나리오 53개 전부 수집·통과. 같은 영역의 Gradle 611개, Vitest 463개 통과. 커버리지 명령은 미설정이다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-18). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 비로그인 검색 길이와 안내·400

✅ 충족
- 테스트: Header.test.tsx:67-102, BroadcastSearchIntegrationTest.java:82-126
- 구현: Header.tsx:67-75, api/search.ts:31-32, SearchPage.tsx:10-28, ChannelSearchService.java:23-29, BroadcastSearchService.java:92-97, SecurityConfig.java:61.
- 근거: 비로그인 헤더에서 1·2·29·30자를 제출해 실제 검색 URL 두 개를 확인한다. 공백 및 31자는 안내·위치 유지·요청 없음까지 단언한다. MVC에서 두 공개 경로의 유효 길이와 누락·공백·31자 INVALID_INPUT을 확인한다.

### AC 2 — 제목·이름·정확한 태그 합집합, 채널 묶음 이름 한정

✅ 충족
- 테스트: BroadcastSearchIntegrationTest.java:129-153 (matchOnce, englishTag).
- 구현: BroadcastMapper.xml:24-35,77-80, ChannelMapper.xml:77-80.
- 근거: 각각 제목·이름·태그·모든 조건에 해당하는 방송을 한 번씩 확인하며 롤토체스 태그 후보는 제외한다. 채널 응답에서 이름 일치·제목/태그 단독 일치 제외를 확인한다. SQL은 태그 조인 대신 EXISTS와 정확한 LOWER 비교를 써 중복 없이 일치 여부를 판단한다.

### AC 3 — 상세 조회 전에 태그 제거

✅ 충족
- 테스트: BroadcastSearchIntegrationTest.java:155-170 (recheckTag).
- 구현: BroadcastMapper.xml:24-35,77-80, BroadcastSearchService.java:100-120,169-180.
- 근거: 실제 후보 조회를 위임한 뒤 두 방송의 DB 태그를 제거한다. 상세 SQL에서 같은 OR 조건을 재검사해 태그 단독 후보 제외·제목 일치 후보 1건 유지까지 확인한다.

### AC 4 — 카테고리·전체 전환과 카테고리 독립 재시도

✅ 충족
- 테스트: LivesPage.test.tsx:108-134, BroadcastSearchIntegrationTest.java:223-237.
- 구현: LivesPage.tsx:26-61,99-113, BroadcastMapper.xml:38-53.
- 근거: 첫 진입과 전체 복귀 시 기존 목록 API 호출, 카테고리 선택 시 필터 API 호출 및 미지정 카드 제거를 확인한다. MVC로 카테고리 1·2 각각 정확한 방송만 남는지 확인한다. 카테고리 실패 후에도 태그를 선택할 수 있고 재시도 시 방송 요청을 반복하지 않는지 단언한다.

### AC 5 — 입력·카드 태그 조합과 해제·이동

✅ 충족
- 테스트: LivesPage.test.tsx:136-152, BroadcastSearchIntegrationTest.java:239-248, broadcastExplore.test.ts:7-16.
- 구현: LivesPage.tsx:63-76,114-141, LiveCard.tsx:65-81, api/broadcasts.ts:47-52, BroadcastMapper.xml:38-57.
- 근거: 화면에서 게임 → 롤 → 솔랭 → 롤 해제 → 솔랭 해제 요청을 순서대로 확인하고 태그 버튼은 이동 없이, 카드 제목은 채널로 이동한다. 실제 DB의 두 태그 AND 조건과 정확한 일치 및 대소문자 무시를 롤과 LoL로 확인한다.

### AC 6 — 태그 유효성·중복·선택 보존과 400

✅ 충족
- 테스트: LivesPage.test.tsx:90-185, BroadcastSearchIntegrationTest.java:210-221,250-288.
- 구현: LivesPage.tsx:69-76,119-124, BroadcastSearchService.java:44-65.
- 근거: 1·2·14·15자, 4·5·6개 경계를 확인한다. 다섯 선택에 대소문자 변형을 추가해도 요청과 카운트가 늘지 않으며, 공백·특수문자·자모·16자·6개째 오류 안내 및 선택 보존을 확인한다. HTTP에서도 올바른 필터 결과와 유효하지 않은 값의 400 코드를 확인한다.

### AC 7 — 전역 21위만 일치하거나 빈 결과, DB 조회 및 일괄 카운트

⚠️ 부분 충족
- 테스트: BroadcastExploreServiceTest.java:58-82, LivesPage.test.tsx:188-197, BroadcastSearchIntegrationTest.java:239-248.
- 구현: BroadcastSearchService.java:100-120,130-149,169-180, BroadcastMapper.xml:38-57, ViewerSnapshot.java:232-234.
- 근거: 서비스 단위 테스트는 mapper 2회/1회와 후보 카운트 1회/0회, 화면은 1건/빈 안내를 확인한다. 실제 SQL은 순위를 자르기 전에 조건에 맞는 진행 방송 전체를 조회하며 Redis 카운트는 multiGet을 사용한다. 다만 sparse()의 ranked(ids(21)) 뒤 mapper 반환을 21번 ID 하나로 미리 덮어 쓰므로, 실제 전역 상위 20개가 조건 불일치인 판에서 21위가 누락되지 않는지를 검증하지 않는다. 같은 통합 테스트 파일의 combined()는 조건 필터를 실제 DB에서 실행하지만 후보 4개뿐이다. 구현의 경로는 충족하나 AC가 명시한 전역 순위 상황을 연결해 검증하는 단언이 부족하다.
- 확인 명령과 출력: `rg -n 'should |assertThat|verify\(' backend/src/test/java/com/livestream/broadcast/BroadcastExploreServiceTest.java`의 58-82행, `Get-Content -Encoding UTF8 ...BroadcastExploreServiceTest.java`의 21-103행에서 sparse/none의 목 및 단언을 확인했다. `Get-Content -Encoding UTF8 ...BroadcastSearchIntegrationTest.java`의 75-411행에서 실제 DB 필터와 21개 상세 탈락 테스트를 확인했으나 전역 상위 20개 불일치 설정은 해당 절에 없다.

### AC 8 — 21개 일치 후보 중 앞 20개 상세 탈락 시 더 보기

✅ 충족
- 테스트: BroadcastSearchIntegrationTest.java:371-409, BroadcastExploreServiceTest.java:85-102, LivesPage.test.tsx:199-210.
- 구현: BroadcastSearchService.java:130-180, BroadcastMapper.xml:47-57,63-69, LivesPage.tsx:41-61,145-158.
- 근거: 실제 DB의 21개 일치 후보에서 상세 직전 열 건 종료·열 건 태그 삭제를 실행한다. 첫 페이지는 빈 items와 커서, mapper 보충 조회 없음 및 21개 일괄 카운트를 확인하고 다음 페이지는 마지막 ID 한 건만 확인한다. 19·20·21개 후보 경계와 화면에서 빈 안내 없음·더 보기 소멸도 검사한다.

### AC 9 — 조건 전환·이전 응답 무시와 재시도

✅ 충족
- 테스트: LivesPage.test.tsx:212-257 (두 종류의 조건 전환, 첫 조회와 더 보기 오류).
- 구현: LivesPage.tsx:35-67,105-121,148-158, broadcastList.ts:15-33.
- 근거: 해결 대기 중인 이전 페이지가 있는 상태에서 카테고리와 태그를 각각 변경한다. 새 요청은 커서 없이 시작하고 이전 응답을 해결한 뒤에도 새 카드 20개만 남는지 확인한다. 실패 후 같은 요청을 재시도하며 더 보기 실패에서는 기존 카드와 cursor가 보존된다. effect 정리에서 AbortController를 호출하고 응답 처리에서 aborted 여부를 확인한다.

### AC 10 — 공개 explore 입력 및 커서 검증

✅ 충족
- 테스트: BroadcastSearchIntegrationTest.java:290-369.
- 구현: BroadcastExploreController.java:19-28, BroadcastSearchService.java:44-89,191-220, SecurityConfig.java:63.
- 근거: 빈 필터의 명시적/암묵적 정렬, categoryId·sort·cursor 반복, 공백·음수·0·소수·문자·오버플로 카테고리, 미지원 정렬, 실제 발급 커서의 변조 및 다른 카테고리·태그 재사용을 MVC 400 INVALID_INPUT으로 확인한다. 없는 양의 ID는 비어 있는 items·hasMore false·nextCursor null을 확인한다. 필터의 대소문자·순서·중복·명시적 기본 정렬이 달라도 의미가 같으면 이어지는 양의 사례도 있다.

### 요약

AC 10개 중 — ✅ 9 / ⚠️ 1 / ❌ 0

### 추가 시나리오 제안

- [ ] [경계] `exploreBroadcasts` — should return the sole globally ranked twenty-first matching broadcast from an actual snapshot when the top twenty live broadcasts fail the filter, with one candidate query, one detail query and one count batch

### 가짜 테스트 목록

단언 없이 끝나는 테스트 등의 가짜 테스트는 확인되지 않았다. AC 7의 sparse 단위 테스트는 호출 및 상세 조합은 검증하지만 전역 판에서의 필터 의미까지 검증하지 않으므로 위 부분 충족에 반영했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 독립 검증 역할·판정 절차 확인.
2. `rg -n '^## |AC 대조표' docs/result/scenarios/issue-150.md`, `rg -n '②|6\. GitHub' C:\tdd-harness\skills\test-scenarios\SKILL.md`, `git diff --name-only 41ddf5f..0a23743` → AC 대조표·경계 규칙·변경 파일 확인.
3. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-150.md`의 95-193행 → AC 10개, 시나리오 53개 확인.
4. `rg -n 'should |@Test|@ParameterizedTest|assert|expect\(' backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java`, 같은 파일 76-411행 읽기 → 실제 DB/MVC 검증 본문 확인.
5. `rg -n 'should |expect\(' frontend/src/pages/LivesPage.test.tsx`, 같은 파일 56-259행 읽기 → 화면 호출·상태·안내·재시도 확인.
6. `rg -n 'should |expect\(' frontend/src/components/Header.test.tsx frontend/src/api/broadcastExplore.test.ts` (각 파일별), `rg -n 'should |assertThat|verify\(' backend/src/test/java/com/livestream/broadcast/BroadcastExploreServiceTest.java` → 헤더 경계와 API 인코딩·서비스 호출 검증 위치 확인.
7. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java` → 유효성·판 선택·일괄 조회·커서·상세 조회 흐름 확인.
8. `rg -n`으로 BroadcastMapper.xml, BroadcastExploreController.java, SecurityConfig.java, ChannelSearchService.java, ViewerSnapshot.java의 조건과 조회 위치 검색 → 공개 경로, 카운트 multiGet 확인.
9. `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml` 24-95행, `rg -n 'searchChannels|INSTR' backend/src/main/resources/mapper/channel/ChannelMapper.xml`, 프론트의 필터/검색/API 관련 `rg -n` → 후보/상세 조건과 UI 연결 확인.
10. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/broadcast/BroadcastExploreServiceTest.java` 21-103행 및 LivesPage.tsx 11-156행 → AC 7 목 구성과 AC 4·5·6·8·9의 구현 확인.
11. `rg -n`으로 프론트 merge/nextBroadcastRequest와 길이 검증 위치 검색, `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastExploreController.java` 및 Header.test.tsx 1-104행 → 반복 파라미터와 헤더의 실제 요청 단언 확인.
12. `rg -n`으로 BroadcastSearchService.java, broadcastList.ts, search.ts, Header.tsx, SearchPage.tsx, Header.test.tsx, SearchPage.test.tsx의 관련 메서드와 단언 위치 확인.
13. 시나리오 문서 마지막 40행과 기존 AC 검증 절 검색, 날짜 확인 → Green 기록 53개 통과 및 기존 AC 검증 절 없음 확인.

이번 독립 검증은 지정대로 변이 검사를 하지 않았으며 테스트 실행은 하지 않았다. Green 기록에 있는 통과 수는 구현 단계의 실행 결과다.

---

## AC 검증 (재검증 2026-12-18)

### 재검증 — AC 7 전역 21위 단독 일치·빈 결과·조회 횟수

✅ 충족
- 테스트: BroadcastSearchIntegrationTest.java:372-426 (sparseSnapshot), BroadcastExploreServiceTest.java:73-82, LivesPage.test.tsx:188-197.
- 구현: BroadcastMapper.xml:38-57, BroadcastSearchService.java:100-120,130-149,169-180, ViewerSnapshot.java:232-234.
- 근거: 보강한 sparseSnapshot()은 실제 DB에 필터 불일치 방송 20개와 일치 방송 한 개를 넣는다. 실제 Redis ZSET과 해시에 시청자 수 21~2와 1을 저장하고 rank()로 전역 상위 20개 전체 및 21위 ID를 독립적으로 단언한다. Mockito delegatesTo로 실제 mapper와 실제 Redis 조회를 실행하며, 결과가 21위 하나인지, 시청자 수가 1인지, 커서가 없는지 검증한다. 실제 후보 조회와 상세 조회 각각 1회, 다른 mapper 호출 없음, readSearchCounts 정확히 1회와 배치 인자가 해당 ID 하나임을 단언한다. 기존 빈 후보 테스트에서 mapper 1회·카운트 없음, 화면에서 단독 카드 및 빈 안내를 확인한다. 첫 검증의 갭을 해소했다.
- 실행 결과: Gradle 생성 XML의 ExploreBroadcasts 테스트 2개에서 skipped 0, failures 0, errors 0이며 sparseSnapshot 항목의 실행 시간은 0.244초다. 재검증에서 테스트 본문과 XML을 독립 확인했다.

### 요약

재검증 대상 AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0

추가 시나리오 제안 없음. 가짜 테스트 발견 없음.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` 및 `rg -n 'sparseSnapshot|twenty-first|globally ranked' backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java docs/result/scenarios/issue-150.md` → 재검증 절차와 보강 테스트·시나리오 위치 확인.
2. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java` 366~446행 → 실제 DB와 Redis 판 구성, rank 검증, 서비스 결과 및 조회 호출 횟수 단언 확인.
3. `rg -n`으로 ViewerSnapshot.java, BroadcastMapper.xml, BroadcastSearchService.java의 관련 조회 구현 및 `rg -n 'sole globally ranked|failures=' backend/build/test-results/test -g '*ExploreBroadcasts.xml'` → 구현 경로와 테스트 XML 성공 결과 확인.
4. `rg -n '^## AC 검증|^### 재검증|AC 7 전역' docs/result/scenarios/issue-150.md`와 문서 마지막 8행 읽기 → 기존 판정 원문 보존 및 추가 위치 확인.

변이 검사는 하지 않았다. 테스트를 재실행하지 않고 보강 테스트 코드와 생성된 XML 실행 결과를 확인했다.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-18). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 저장 구조 변경 없음 — `git diff 41ddf5f...HEAD --stat`에 마이그레이션·Redis 저장 구조 변경 없음
- ✅ 공개 검색의 길이·방송 태그 일치 조건 변경 — `ChannelSearchService.java`, `BroadcastSearchService.java`, `BroadcastMapper.xml`, `api/search.ts`
- ✅ 공개 GET `/api/broadcasts/explore` 및 요청·응답 — `BroadcastExploreController.java`, `BroadcastExploreRequest.java`, `BroadcastExploreFilter.java`, `BroadcastSearchService.java`, `BroadcastMapper.java`, `BroadcastMapper.xml`, `SecurityConfig.java`, `api/broadcasts.ts`
- ✅ 전체 방송 필터·카드 태그 버튼 — `LivesPage.tsx`, `LivesPage.module.css`, `LiveCard.tsx`, `LiveCard.module.css`
- ✅ 기존 테스트의 1자 거부를 허용으로 변경하고 길이 안내를 수정 — `BroadcastSearchServiceTest.java`, `BroadcastSearchIntegrationTest.java`, `ChannelSearchControllerTest.java`, `Header.test.tsx`, `SearchPage.test.tsx`. AC 1에서 명시한 동작 변경에 해당한다. 누락·공백·31자 등에 대한 기존 단언을 유지했다.
- ✅ 기존 테스트에 필터 시나리오 추가 — `LivesPage.test.tsx`, `BroadcastSearchIntegrationTest.java` (AC 7 재검증 보강분 포함). 기존 테스트의 단언을 지우지 않았다.

범위 목록의 기존 파일은 모두 변경했다. 트래픽 경로·장치 대조 결과, `explore`는 기존 방송 순위 판을 읽으며 nginx에서는 `/api/broadcasts`와 정확히 일치하는 경로만 기본 목록 캐시를 사용한다. 새 판·잠금·캐시·Lua 변경은 없다.

### 🟡 1 — 태그 글자 규칙 중복

- 위치 · `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java:29`, `backend/src/main/java/com/livestream/channel/UpdateTagsRequest.java:15`, `frontend/src/pages/LivesPage.tsx:69`, `frontend/src/pages/StudioBroadcastPage.tsx:341`.
- 이번 변경은 스튜디오에서 이미 검사하는 태그의 허용 문자·최대 길이를 두 계층 각각에 추가로 구현했다. 지금 값은 일치하지만 변경 지점이 늘었다. 프로젝트 지침의 기존 로직 재사용 및 이번 변경의 중복 검토 대상이다.
- 바꿀 방향 · 언어별로 허용 문자와 길이 규칙만 공유할 수 있는지 검토한다. 필터 입력의 앞뒤 공백 제거·중복 무시·중복 제거 후 최대 5개와 스튜디오 저장의 중복 거절 규칙은 각각의 동작을 유지한다.

### 🟡 2 — 필터 조작 부품의 높이 상수 중복

- 위치 · `frontend/src/components/LiveCard.module.css:122`, `frontend/src/pages/LivesPage.module.css:132`.
- `docs/design.md` 3절은 화면 크기에 공통 변수를 사용하도록 정한다. 새 버튼과 입력부에서 동일한 `min-height: 2.75rem`을 직접 지정했다. 현재 값은 일치한다.
- 바꿀 방향 · 2.75rem 클릭 영역을 쓰는 판단을 유지하면서 공통 크기 변수로 표현하는 방안을 검토한다. 기존 `--control-height`는 2.5rem이므로 단순 치환하면 조작 영역이 작아진다.

### ⚪ 1 — 개발 모드의 카테고리 조회 중복 응답

- 위치 · `frontend/src/pages/LivesPage.tsx:26–32`, `frontend/src/main.tsx`의 `StrictMode`.
- 개발 모드에서 StrictMode가 최초 Effect를 두 번 설정하므로 카테고리 요청 두 개가 생긴다. 한 요청이 실패하고 다른 요청의 성공이 뒤따르면 `setCategories`는 호출되지만 `categoryError`는 true인 상태여서 성공 목록을 표시하지 않는다. 카테고리 다시 시도를 누르면 복구된다. 운영 빌드의 일반 마운트에는 이중 Effect 실행이 없으므로 ⚪로 기록한다.

### 요약

**🔴 0 / 🟡 2 / ⚪ 1 · 범위 ❌ 0**

후보와 상세의 공통 SQL 조건, 판에 없는 방송과 0명 방송의 구분, 동점 순위 비교, 후보 기준 커서와 판 변경 시 교체, 목록 실패 재시도 및 이전 응답 무시 경로, 조회 오류의 503 전달을 읽었다. 정상 운영 경로에서 잘못된 결과를 내는 추가 결함은 발견하지 않았다.

### 판단하지 않은 것

- AC 자체의 충족 및 테스트 실행·변이 검증은 AC 검증 단계에서 다룬다. 테스트는 실행하지 않았으며 기존 수정분의 기대값은 범위 대조에서 확인했다.
- 비밀값·취약점·로그 개인정보는 보안 점검에서 다룬다.
- 필터 없는 기존 목록·검색 순위 판의 변경되지 않은 내부 구현은 신규 경로가 참조하는 동작에 한정해 읽었다. 역순·최신순은 #151의 범위다.
- 브라우저 시각 검증, 개발 모드 중복 응답 재현은 실행하지 않았다. ⚪ 판정은 코드와 StrictMode 설정에 근거한다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 절차 확인.
2. `Get-Content -Encoding UTF8 .claude/harness.json`, `git diff 41ddf5f...HEAD --stat`, `rg -n '^## |^### ' docs/result/scenarios/issue-150.md docs/result/prd/viewer.md docs/conventions.md`, `git status --short`, `git log -1 --oneline` — 운영 코드 범위와 Green 커밋(0a23743), AC 보강 작업 트리 확인.
3. 위 `rg -n`의 절 위치에 따라 `Get-Content -Encoding UTF8`과 `Select-Object -Skip ... -First ...`로 시나리오 10~94행 및 194~203행, PRD 76~167행, 컨벤션 1~94행 확인.
4. `Get-Content -Encoding UTF8`로 `BroadcastSearchService.java`, `LivesPage.tsx`, `broadcastList.ts`, `BroadcastMapper.xml`을 줄 번호와 함께 읽음 — 필터·후보와 상세·커서·화면 요청 및 누적 상태 확인.
5. `Get-Content -Encoding UTF8`로 `BroadcastExploreController.java`, `BroadcastExploreRequest.java`, `BroadcastExploreFilter.java`, `api/broadcasts.ts`, `api/search.ts` 읽음. `git diff 41ddf5f...HEAD --`로 `BroadcastMapper.java`, `ChannelSearchService.java`, `SecurityConfig.java` 대조 — HTTP 파라미터, API 경로, 공개 설정 확인.
6. `Get-Content -Encoding UTF8`로 `LiveCard.tsx`, `LiveCard.module.css`, `LivesPage.module.css`, `ViewerSnapshot.java` 읽음 — 태그 버튼 링크 분리, 스타일, 판 조회 및 실패 처리 확인.
7. `git diff --diff-filter=M --unified=2 41ddf5f...HEAD --`로 `BroadcastSearchServiceTest.java`, `ChannelSearchControllerTest.java`, `Header.test.tsx`, `SearchPage.test.tsx` 대조. `git diff --diff-filter=M --unified=1 41ddf5f...HEAD --`로 `BroadcastSearchIntegrationTest.java`, `LivesPage.test.tsx`의 삭제 줄 확인 후 통합 테스트의 변경 단언 주변을 `--unified=4`로 확인. `git diff 41ddf5f...HEAD --`로 `BroadcastSearchService.java` 변경분 확인 — 기존 기대값 변경은 1자 검색 정책에 해당하고 그 밖의 단언 삭제 없음.
8. `rg -n`으로 `nginx`, V17 마이그레이션, 폼 CSS, `docs/design.md` 절, Header·SearchPage의 검색어 검증 위치 검색. 처음 지정한 nginx 폴더 및 Windows 경로 와일드카드 검색은 실패하여 `rg -n 'location.*broadcasts|location.*api' -g '*.conf'`와 `rg --files backend/src/main/resources/db/migration | Select-String 'V17'`로 경로를 재확인. `Get-Content -Encoding UTF8`로 `api/client.ts`, `docs/design.md` 1~76행, `form.module.css`, `V17__add_channel_tags.sql`, `infra/nginx/nginx.conf` 94~154행, `main.tsx` 확인 — 잘못된 캐시 적용 없음, 태그 색인과 개발 모드 설정 확인.
9. `rg -n`으로 `--control-height`, `--space-`, 2.75rem CSS 사용 및 태그 정규식 검색. `Get-Content -Encoding UTF8`로 `UpdateTagsRequest.java`와 `StudioBroadcastPage.tsx` 327~371행 읽고 `rg -n 'tags|tag' .../channel/ChannelService.java` — 기존 검증 규칙과 새 검증의 중복 확인.
10. `git diff --numstat`, `git diff --unified=0 -- backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java | Select-String -Pattern '^-(?!--)'`, `Get-Content -Encoding UTF8 docs/result/scenarios/issue-150.md | Select-Object -Last 16` — AC 7 보강은 추가만 있고 기존 리뷰 절이 없음을 확인.

## 리팩터

| 항목 | 전후 변경 및 근거 |
| --- | --- |
| 중복 제거 (코드 리뷰 🟡 1) | `ChannelTagRules.java:4`, `UpdateTagsRequest.java:15`, `BroadcastSearchService.java:30`에서 저장과 조회의 허용 문자·길이 정규식을 공유한다. `pages/channelTags.ts:1`의 검사도 `LivesPage.tsx:73`과 `StudioBroadcastPage.tsx:343`에서 공유한다. 태그 규칙이 달라질 때 두 경로를 따로 수정할 위험을 줄인다. 각 경로의 공백 제거·중복 처리·개수 제한·안내는 유지한다. |
| 컨벤션 일치 (코드 리뷰 🟡 2) | `global.css:60`에 `--filter-control-height: 2.75rem`을 추가하고 `LiveCard.module.css:122`, `LivesPage.module.css:132`에서 사용한다. 두 필터 조작 부품에만 적용하며 기존 `--control-height` 및 실제 높이는 유지한다. |
| 포기한 것 | 없음 |
| 손대지 않은 것 | 코드 리뷰 ⚪ 1 (개발 모드의 카테고리 응답 중복) |
| 테스트 | 기준선: 이슈 및 태그 저장 관련 Gradle 5개 클래스와 Vitest 6개 파일 통과. 변경 후 같은 Gradle 152개 및 Vitest 79개 통과, TypeScript `tsc -b` 통과, 린트 종료 0 (기존 다른 화면의 경고 3건). 전체 테스트·보안 점검은 이후 단계에서 실행한다. |

## 보안 점검

- 타입 검사: Gradle `compileJava compileTestJava` 및 `npx tsc -b` 종료 0.
- 취약점 감사: `npm audit` 종료 0, Trivy 0.70.0 `gradle.lockfile` 스캔(개발 의존성 포함) 신규 취약점 0, 종료 0. 기존 예외 적용 후의 결과다.
- 비밀값: 운영 소스 및 perf의 자격증명 문자열·알려진 접두사 검색에서 일치 없음. 이번 브랜치의 커밋과 작업 트리에 `.env` 변경 없음. 클라이언트 노출 접두사 검색에서도 발견 없음.
- 입력 검증: `BroadcastExploreController.java:19-28`은 단일 매개변수의 반복을 거절한다. `BroadcastSearchService.java:44-89`의 태그·카테고리·정렬·커서 검증과 검색어 길이 확인 후 조회한다. `BroadcastMapper.xml:24-57`의 검색어·카테고리·태그는 `#{...}`로 바인딩한다. 공개 GET 경로는 조회만 수행한다.
- 응답·로그: 변경된 서비스의 INVALID_INPUT은 `GlobalExceptionHandler.java:16-19`가 정해진 코드·메시지로 반환한다. Redis 장애는 503으로 처리한다. 변경된 운영 소스에서 비밀값·개인정보를 기록하는 로그 추가 및 인증 코드·비밀번호 저장, 쿠키 옵션 변경 없음. 신규 화면은 JSX 텍스트 렌더링을 쓰며 `dangerouslySetInnerHTML`·명시적 `any` 사용 없음.
- 🔴 0건, 🟡 0건, ⚪ 기존 예외 대장 6건.
- ⚪ `backend/.trivyignore.yaml:2-31` (CVE-2026-47884, CVE-2026-47890, CVE-2026-59281, CVE-2026-49844) — 운영 의존성이지만 XSLT 뷰, SSE 뷰 프래그먼트, HTML 오류 렌더링, Log4j JSON 직렬화 경로가 없어 기존 수용 근거를 유지한다.
- ⚪ `backend/.trivyignore.yaml:32-47` (CVE-2024-25710, CVE-2024-26308) — Testcontainers의 테스트 전용 commons-compress. 기존 수용 근거를 유지한다.
- 예외 대장 6건은 관리 기준 3건을 초과한다. 모두 기존 등록 항목이며 재검토 날짜는 2027-03-10으로 아직 지나지 않았다. 이번 이슈의 신규 예외는 없다.

- 전체 검증 실행 결과: Gradle `build` 성공, 백엔드 테스트 1215개 통과(실패·오류·건너뜀 0). 프론트 린트 종료 0, TypeScript·Vite 빌드 성공, Vitest 46개 파일에서 467개 통과. perf lint 위반 0. 기존 린트 경고 3건 및 Vite 번들 크기 경고가 출력됐다.
- 전체 검증: {verify} 통과, 코드 지문 261b2c3b6a8afdabc03d1b58f71ac5849e9d14c0

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
- 코드 리뷰 🟡 2: 고침
