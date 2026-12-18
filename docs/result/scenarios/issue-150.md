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
| 7 전역 21위(예시값)·빈 결과와 조회 횟수 | 테스트 | [경계] `exploreBroadcasts` — should return only global rank twenty one with two database reads and one count batch when it alone matches<br>[경계] `exploreBroadcasts` — should return no items after one database read without count lookup when nothing matches<br>[경계] `LivesPage` — should show the single matching card then an empty notice when changing from one result to no matches |
| 8 상세 탈락과 더 보기 | 테스트 | [경계] `exploreBroadcasts` — should return nineteen cards without continuation when nineteen candidates match<br>[경계] `exploreBroadcasts` — should return twenty cards without continuation when twenty candidates match<br>[경계] `exploreBroadcasts` — should read counts together and continue after twenty without refilling when the first twenty of twenty one end or lose tags before details<br>[경계] `LivesPage` — should skip the empty notice then append only the last card and hide load more when the first page loses every detail |
| 9 조건 전환·실패와 재시도 | 테스트 | [정상] `LivesPage` — should restart with twenty new cards and ignore late pages when category or tags change during load more<br>[예외] `LivesPage` — should retry the same filters when the first request fails<br>[예외] `LivesPage` — should preserve cards and retry the same cursor when filtered load more fails |
| 10 공개 explore 입력·커서 검증 | 테스트 | [예외] `explore` — should return 400 INVALID_INPUT when no filter accompanies implicit or explicit viewer order<br>[예외] `explore` — should return 400 INVALID_INPUT when categoryId sort or cursor repeats even identically<br>[예외] `explore` — should return 400 INVALID_INPUT when category is blank negative zero fractional nonnumeric or overflowing<br>[경계] `explore` — should return 200 with no items when positive category ID does not exist<br>[예외] `explore` — should return 400 INVALID_INPUT when sort is empty unsupported or reserved for later<br>[예외] `explore` — should return 400 INVALID_INPUT when a cursor is empty malformed or from another category or tag set<br>[정상] `explore` — should continue from the same position when tag order case duplicates or explicit default sort change |
|  PRD V5 추가 검증 | 테스트 | [경계] `exploreBroadcasts` — should keep zero counts and rank ties in snapshot order when a new broadcast is absent from the snapshot<br>[경계] `exploreBroadcasts` — should hide counts and continue by start time and numeric ID when no snapshot exists<br>[경계] `exploreBroadcasts` — should restart from the first page when a snapshot expires or recovers<br>[경계] `LivesPage` — should replace accumulated cards when the snapshot changes during pagination<br>[예외] `exploreBroadcasts` — should return 503 when Redis disconnects or times out |

**커버리지:** AC 10개 / 시나리오 53개 / 미커버 0개 / 테스트 아닌 확인 0개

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
