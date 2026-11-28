# 이슈 #41 — 메인 화면에서 방송 중 목록을 시청자 수 순으로 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/41
> PRD: `docs/result/prd/viewer.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 결정

- **PRD viewer V2** — 집계가 회차마다 새 판을 만든다. `viewers:{판}:rank`(순위 집합(sorted set, 점수 순으로 정렬해 두는 Redis 자료형) — 값 `{역순 시작 시각}:{방송ID}`, 점수 시청자 수)와 `viewers:{판}:count`를 다 쓴 다음 `viewers:current`를 바꾼다. 판은 2분 뒤 만료. 진행 중 방송은 0명이어도 판에 넣는다.
- **이슈 본문 "이 이슈에서 정한 것"** — API `GET /api/broadcasts?snapshot=&offset=` → `{snapshot, items: [{broadcastId, channelId, channelName, title, viewerCount, startedAt}], hasMore}`. 만료된 판으로 물으면 지금 판의 첫 묶음. 집계가 멈추면(지금 판이 없거나 2분 넘음) DB의 진행 중 방송을 시작 순으로, `viewerCount` 없이, `snapshot: null`. nginx는 `snapshot` 없는 첫 묶음만 1초 캐시.
- **PRD viewer 작은 결정** — 패키지 `com.livestream.broadcast`. 방송 목록 썸네일은 기본 이미지.
- 기존 패턴: 20개 묶음·`hasMore`·`offset` 음수 거절은 팔로잉 목록(#38 `FollowService.following`)과 같은 모양. 제목이 없으면 `"{채널 이름}의 방송"`(확정 사양 4절, `FollowService.withDefaultTitle`과 같은 규칙). nginx 캐시는 채널 조회(#29)와 같은 방식.

### 타입

```java
// com.livestream.broadcast — 기존 레코드에 시작 시각을 더한다(순위 값의 "역순 시작 시각"에 쓴다)
public record LiveBroadcast(long id, long channelId, LocalDateTime startedAt) {}

// 판에서 꺼낸 한 줄(순위 순)
record RankedBroadcast(long broadcastId, long viewerCount) {}

// DB에서 읽은 목록 한 줄. title은 저장값 그대로(NULL 가능)
public record BroadcastListRow(long broadcastId, long channelId, String channelName, String title,
                               LocalDateTime startedAt) {}

// 응답. 집계가 멈춘 폴백이면 snapshot null, 각 항목의 viewerCount는 JSON에서 빠진다
public record BroadcastListResponse(Long snapshot, List<BroadcastListItem> items, boolean hasMore) {}
public record BroadcastListItem(long broadcastId, long channelId, String channelName, String title,
                                @JsonInclude(JsonInclude.Include.NON_NULL) Long viewerCount,
                                LocalDateTime startedAt) {}
```

```java
// ViewerSnapshot (Redis 키 묶음, #39) — 바뀌고 더해지는 것
class ViewerSnapshot {
    // 기존 write(Map<Long, Long>)를 대신한다. 새 판에 count와 rank를 다 쓴 다음 viewers:current를 바꾼다.
    // rank 값은 {역순 시작 시각}:{방송ID} — 역순 시작 시각 = Long.MAX_VALUE − 시작 시각(epoch ms), 19자리 0채움.
    // 같은 점수는 값의 사전 역순으로 꺼내므로, 먼저 시작한 방송(역순 값이 큼)이 앞에 온다
    void write(List<LiveBroadcast> live, Map<Long, Long> countsByBroadcastId);

    Optional<Long> currentSnapshot();            // viewers:current 값. 없으면 empty
    boolean isAlive(long snapshot);              // 그 판의 rank 키가 남아 있나(2분 만료 = "2분 넘음")
    List<RankedBroadcast> rank(long snapshot, int offset, int count);   // 시청자 수 많은 순으로 offset부터 count개
}

// BroadcastMapper — 더하는 것 (SQL은 mapper/broadcast/BroadcastMapper.xml)
List<BroadcastListRow> findLiveRows(@Param("broadcastIds") List<Long> broadcastIds); // 그중 진행 중인 것만. 순서 없음
List<BroadcastListRow> findLiveRowsByStart(@Param("offset") int offset, @Param("limit") int limit); // 시작 순, id 순

// BroadcastListService
public static final int PAGE_SIZE = 20;
public BroadcastListResponse list(Long snapshot, int offset);

// BroadcastListController
@GetMapping("/api/broadcasts")
BroadcastListResponse list(@RequestParam(required = false) Long snapshot, @RequestParam(defaultValue = "0") int offset);
```

`list`의 판 고르기(하나의 규칙: **응답 판 번호가 요청과 다르면 언제나 첫 묶음**):

| 요청 | 판 상태 | 응답 |
| --- | --- | --- |
| `snapshot=S` | S가 살아 있음 | S에서 `offset`부터 |
| `snapshot` 없음 또는 S 만료 | 지금 판 C가 살아 있음 | C에서 0부터, `snapshot: C` |
| `snapshot` 없음 | 살아 있는 판 없음(집계 멈춤) | DB 진행 중 방송 시작 순 `offset`부터, `snapshot: null` |
| S 만료 | 살아 있는 판 없음 | DB 진행 중 방송 시작 순 0부터, `snapshot: null` |

- 판에서 21개를 꺼내 21번째가 있으면 `hasMore: true`. 앞 20개의 ID로 DB를 한 번 읽어 끝난 방송을 거른다(그래서 한 묶음이 20개보다 적어도 `hasMore`가 true일 수 있다).
- 진행 중 방송이 없으면 판의 rank 키가 생기지 않아 "살아 있는 판 없음"이 되고, 폴백도 빈 목록이다(`snapshot: null`, `items: []`).

```nginx
# infra/nginx/nginx.conf — 첫 묶음만 1초 캐시. snapshot·offset이 붙으면 담지도 꺼내지도 않는다
location = /api/broadcasts {
    limit_req zone=api_per_ip burst=40 nodelay;
    proxy_pass http://api;  ...
    proxy_cache broadcasts;
    proxy_cache_key $uri;                       # 다른 query로 캐시를 지나치지 못하게
    proxy_cache_bypass $arg_snapshot$arg_offset;
    proxy_no_cache $arg_snapshot$arg_offset;
    proxy_cache_valid 200 1s;
    proxy_ignore_headers Cache-Control Expires;
    add_header X-Cache-Status $upstream_cache_status always;
}
```

```typescript
// frontend/src/api/broadcasts.ts
export interface BroadcastItem {
  broadcastId: number; channelId: number; channelName: string; title: string
  viewerCount?: number   // 집계가 멈춘 폴백이면 없다
  startedAt: string
}
export interface BroadcastListResponse { snapshot: number | null; items: BroadcastItem[]; hasMore: boolean }
export interface BroadcastPageRequest { snapshot: number | null; offset: number }
// 인자가 없으면 첫 묶음(/broadcasts — nginx 캐시 대상). 있으면 ?snapshot=&offset= (snapshot null이면 offset만)
export function fetchBroadcasts(request?: BroadcastPageRequest): Promise<BroadcastListResponse>

// frontend/src/pages/broadcastList.ts — 화면 상태를 고르는 순수 함수
export const BROADCAST_PAGE_SIZE = 20
export interface BroadcastListState { snapshot: number | null; items: BroadcastItem[]; hasMore: boolean; nextOffset: number }
// request가 있고(더 보기) 응답 판 번호가 요청과 같으면 이어 붙이고, 아니면(첫 요청·판이 바뀜) 응답으로 새로 그린다
export function mergeBroadcastPage(state: BroadcastListState | null, request: BroadcastPageRequest | null,
                                   response: BroadcastListResponse): BroadcastListState
export function nextBroadcastRequest(state: BroadcastListState): BroadcastPageRequest
```

```typescript
// frontend/src/components/LiveCard.tsx — 예시 데이터(LiveSummary)와 API 항목을 같이 받는다
export interface LiveCardData { title: string; channelName: string; viewers?: number; tags?: string[] }
function LiveCard({ live, to }: { live: LiveCardData; to?: string })   // to가 있으면 카드 전체가 링크
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| `offset`이 음수 | `INVALID_INPUT` | 400 |
| `snapshot`·`offset`이 숫자가 아님 | 기존 `MethodArgumentTypeMismatchException` 처리(`INVALID_INPUT`) | 400 |
| 없는·만료된 `snapshot` | 에러 아님 — 지금 판의 첫 묶음(AC 6) | 200 |

### 컴포넌트 Props

- `HomePage` — Props 없음. "인기 LIVE" 칸의 예시 데이터를 API 목록으로 바꾼다. 카드 아래 "더 보기"(`hasMore`일 때만), 방송이 없으면 "지금 방송 중인 채널이 없습니다". "전체보기" 링크와 카테고리 칸은 그대로 둔다.
- `LiveCard` — 위 시그니처. `viewers`가 없으면 시청자 수 배지를 그리지 않는다(LIVE 배지는 남긴다). 썸네일은 기존 기본 그림(`BroadcastIcon`).

### 판단이 갈린 곳

- **"2분 넘음" 판정** — 판 생성 시각을 따로 두지 않고 지금 판의 rank 키가 남아 있는지로 본다. 판이 2분 뒤 만료되므로 같은 뜻이고 키를 하나 덜 쓴다.
- **`snapshot` 없이 `offset`만 온 요청** — 판이 살아 있으면 첫 묶음(위 규칙), 폴백이면 `offset`을 따른다. 그래서 nginx는 `offset`이 붙은 요청도 캐시하지 않는다(폴백의 둘째 묶음이 첫 묶음 자리에 담기지 않게).
- **다음 `offset`** — 화면이 받은 개수가 아니라 "앞 요청 offset + 20"으로 센다. 끝난 방송이 걸러져 한 묶음이 20개보다 적어도 판의 다음 자리부터 묻는다. API 모양을 바꾸지 않으려고 화면이 20을 안다.
- **`write` 시그니처** — 순위 값에 시작 시각이 필요해 `LiveBroadcast`에 `startedAt`을 더하고 `write(live, counts)`로 바꾼다. 기존 `ViewerCounterTest`의 생성자 호출과 캡처 도우미가 따라 바뀐다(단언 내용은 그대로).
- **상태 관리** — 판이 바뀌면 목록을 갈아 끼워야 해 `useInfiniteQuery` 대신 `useEffect` + `useState`와 순수 함수(`mergeBroadcastPage`)로 한다.

### 이 이슈에서 만들지 않는 것

- 썸네일 생성(탐색 도메인), 검색, 전체 방송 화면(`/lives`, 예시 데이터 그대로)의 API 연결.
- 채널 조회 `viewerCount`는 #39대로 `count` 해시에서 읽는다(바꾸지 않는다).
- 측정 계획(PRD V2 — 진행 중 방송 100·1,000개에서 목록 p95)은 이 이슈의 AC가 아니다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `ViewerSnapshot.write` — should rank a broadcast with 9 viewers ahead of one with 5 when both are in the snapshot
- [x] [정상] `ViewerCounter.aggregate` — should hand the live broadcasts with their start times to the snapshot together with the counts
- [x] [정상] `BroadcastListService.list` — should return items in rank order with each viewer count when the current snapshot is alive
- [x] [정상] `BroadcastListService.list` — should return the first 20 with hasMore true and the snapshot number when the snapshot has 25 broadcasts
- [x] [정상] `BroadcastListService.list` — should return the remaining 5 with hasMore false when asked with the same snapshot from offset 20
- [x] [정상] `BroadcastListService.list` — should read the requested snapshot even when a newer snapshot is current
- [x] [정상] `BroadcastListService.list` — should leave out a broadcast that ended after the snapshot was made
- [x] [정상] `BroadcastListService.list` — should use the title "{channel name}의 방송" when the channel has no title
- [x] [정상] `GET /api/broadcasts` — should list 9, X, Y when the viewers are 9, 5, 5 and X started before Y
- [x] [정상] `GET /api/broadcasts` — should return 20 with hasMore true and then 5 with hasMore false for 25 live broadcasts with the same snapshot
- [x] [정상] `GET /api/broadcasts` — should return no duplicates or gaps across two batches when a new snapshot reorders the broadcasts in between
- [x] [정상] `GET /api/broadcasts` — should leave out a broadcast that ended after the snapshot was made
- [x] [정상] `GET /api/broadcasts` — should answer without login
- [x] [정상] `nginx broadcast list cache` — should answer a second /api/broadcasts request within 1 second from the cache with X-Cache-Status HIT
- [x] [정상] `nginx broadcast list cache` — should pass every request with snapshot to Spring without caching
- [x] [정상] `mergeBroadcastPage` — should append the next batch when it comes from the same snapshot
- [x] [정상] `nextBroadcastRequest` — should ask the same snapshot from offset 20 after the first batch
- [x] [정상] `HomePage` — should request the first batch without snapshot or offset when the page opens
- [x] [정상] `HomePage` — should list the cards in the order the server returns
- [x] [정상] `HomePage` — should show the default thumbnail, title, channel name and viewer count on each card
- [x] [정상] `HomePage` — should go to the channel page when a card is clicked
- [x] [정상] `HomePage` — should append the next batch below when 더 보기 is clicked

### 경계

- [x] [경계] `ViewerSnapshot.write` — should rank the earlier-started broadcast first when two broadcasts have the same viewer count
- [x] [경계] `ViewerSnapshot.write` — should rank a live broadcast with 0 viewers last
- [x] [경계] `ViewerSnapshot.write` — should let the rank expire within 2 minutes after writing
- [x] [경계] `BroadcastListService.list` — should return hasMore false when the snapshot has exactly 20 broadcasts
- [x] [경계] `BroadcastListService.list` — should keep hasMore true when an ended broadcast is filtered out of a full batch
- [x] [경계] `BroadcastListService.list` — should return an empty list with hasMore false and snapshot null when nothing is live
- [x] [경계] `GET /api/broadcasts` — should include a live broadcast with 0 viewers at the end
- [x] [경계] `nginx broadcast list cache` — should pass a request with offset but no snapshot to Spring without caching
- [x] [경계] `nginx broadcast list cache` — should ask Spring again when /api/broadcasts is requested after 1 second
- [x] [경계] `mergeBroadcastPage` — should append when both the request and the response have snapshot null
- [x] [경계] `nextBroadcastRequest` — should ask offset 40 after two batches even when an ended broadcast made a batch shorter than 20
- [x] [경계] `HomePage` — should hide 더 보기 when hasMore is false
- [x] [경계] `HomePage` — should show cards without a viewer count when the list comes without viewerCount
- [x] [경계] `HomePage` — should show 지금 방송 중인 채널이 없습니다 when nothing is live
- [x] [경계] `ViewerSnapshot.write` — should keep the rank for close to 2 minutes after writing
- [x] [경계] `HomePage` — should go to the card's channel page, not the broadcast id, when a card is clicked

### 예외

- [x] [예외] `BroadcastListService.list` — should return the current snapshot's first batch and number when the requested snapshot has expired
- [x] [예외] `BroadcastListService.list` — should list live broadcasts by start time without viewer counts and with snapshot null when no current snapshot is alive
- [x] [예외] `BroadcastListService.list` — should fall back from offset 0 when an expired snapshot is requested and no current snapshot is alive
- [x] [예외] `BroadcastListService.list` — should reject a negative offset with INVALID_INPUT
- [x] [예외] `GET /api/broadcasts` — should return the current snapshot's first batch and number when the requested snapshot has expired
- [x] [예외] `GET /api/broadcasts` — should list live broadcasts by start time without viewerCount when the current snapshot is more than 2 minutes old
- [x] [예외] `GET /api/broadcasts` — should answer 400 INVALID_INPUT when snapshot is not a number
- [x] [예외] `nginx broadcast list cache` — should answer from the same cache entry when an unrelated query parameter is added
- [x] [예외] `mergeBroadcastPage` — should replace the list when the next batch comes with a different snapshot
- [x] [예외] `HomePage` — should redraw the list from the new batch when 더 보기 returns a different snapshot
- [x] [예외] `nginx broadcast list cache` — should not store a response to a request with snapshot in the first-batch cache

테스트 위치:

| 시나리오 | 파일 | 방식 |
| --- | --- | --- |
| `ViewerSnapshot.write`, `GET /api/broadcasts` | `backend/.../broadcast/BroadcastListIntegrationTest.java` | `@SpringBootTest` + Testcontainers. 판은 `viewerSnapshot.write`를 직접 불러 만든다. DB를 다른 테스트와 같이 쓰므로 매 테스트 앞에서 진행 중 방송을 모두 끝낸다 |
| `ViewerCounter.aggregate` | `ViewerCounterTest.java` (기존) | Mockito |
| `BroadcastListService.list` | `BroadcastListServiceTest.java` | Mockito(`ViewerSnapshot`·`BroadcastMapper` 가짜) |
| `nginx broadcast list cache` | `NginxBroadcastListCacheTest.java` | 저장소 `nginx.conf`를 넣은 진짜 nginx + 가짜 Spring(#29 `NginxChannelCacheTest`와 같은 방식) |
| `mergeBroadcastPage`, `nextBroadcastRequest` | `frontend/src/pages/broadcastList.test.ts` | Vitest |
| `HomePage` | `frontend/src/pages/HomePage.test.tsx` (기존) | Vitest + Testing Library, `vi.mock('../api/broadcasts.ts')` |

### Red 기록

- 테스트 46개 작성, 전부 실패 확인. 백엔드 단위(`BroadcastListServiceTest` 13, `ViewerCounterTest` +1)는 파일 단위로, 컨테이너를 띄우는 `BroadcastListIntegrationTest`(13)·`NginxBroadcastListCacheTest`(5)는 다 쓰고 파일 단위로 한 번 돌렸다. 실패는 stub의 `UnsupportedOperationException`, 401(비로그인 막힘), `X-Cache-Status` 없음(단언 실패)이었다. 프론트 14개는 `not implemented`와 요소 없음.
- stub: `RankedBroadcast`·`BroadcastListRow`·`BroadcastListItem`·`BroadcastListResponse`·`BroadcastListService`·`BroadcastListController`, `ViewerSnapshot`의 새 메서드 4개, `BroadcastMapper`의 새 메서드 2개, `api/broadcasts.ts`, `pages/broadcastList.ts`.
- 시그니처 변경에 따라 바뀐 기존 것: `LiveBroadcast`에 `startedAt`(매퍼 SELECT에 `started_at` 한 열 — 레코드 생성자 매핑이 열 수를 맞춰야 해서 Red에서 같이 바꿨다), `ViewerCounterTest`의 생성자 호출·`write` 캡처 도우미. 도우미가 새 `write(live, counts)`를 보게 바뀌어 기존 `ViewerCounterTest` 10개도 Red에서 실패했다(Green에서 집계가 새 `write`를 부르며 다시 통과).
- 기존 `HomePage` 테스트 "should list 인기 LIVE with the most viewers first"는 예시 데이터 정렬을 보던 것이라 지웠다(이제 서버가 정렬한다). 남은 두 테스트는 API 가짜를 붙여 그대로 둔다.
- `check-scenarios.mjs 41 main`: 시나리오 46 · 더한 테스트 46 · 불일치 0.

### Green 기록

- 46개 전부 통과. 회귀: `./gradlew build` 559개 통과, 프론트 `lint`·`tsc -b`·`build`·`npm test` 175개 통과.
- 만든·고친 파일: `ViewerSnapshot`(`write(live, counts)`로 바꾸고 rank를 같이 씀, `currentSnapshot`·`isAlive`·`rank`), `ViewerCounter`(새 `write` 호출), `BroadcastListService`·`BroadcastListController`, `BroadcastMapper.xml`(`findLiveRows`·`findLiveRowsByStart`), `SecurityConfig`(GET `/api/broadcasts` 공개), `infra/nginx/nginx.conf`(`location = /api/broadcasts` 1초 캐시), 프론트 `api/broadcasts.ts`·`pages/broadcastList.ts`·`components/LiveCard.tsx`(+css)·`pages/HomePage.tsx`(+css).
- 테스트 하나를 고쳤다: `HomePage` "should show cards without a viewer count…"가 `item(1, '가', undefined)`로 시청자 수를 빼려 했는데, 기본값 매개변수라 `undefined`를 넘기면 10이 들어가 어떤 구현으로도 통과할 수 없었다. `{ ...item(1, '가'), viewerCount: undefined }`로 바꿨다(검사하는 내용은 같다).
- 커버리지: 설정의 `coverage`가 비어 있어 재지 않았다.
- `fromSnapshot`의 빈 묶음 분기(판은 살아 있는데 offset이 끝을 넘음)는 테스트가 직접 부르지 않는다. 빈 목록으로 `IN ()`을 만들면 SQL 오류라 매퍼 약속("빈 목록으로 부르지 않는다")을 지키려고 둔다.

### AC 검증 갭 처리 (검증 뒤)

검증자가 부분 충족으로 본 AC 7·8·10에 제안한 시나리오 3개를 위 목록에 넣고 테스트를 더했다(구현은 바꾸지 않았다 — 셋 다 바로 통과).
- AC 7: rank TTL이 110~120초인지(`BroadcastListIntegrationTest`).
- AC 8: 카드 링크가 `/channels/{channelId}`(101)인지(`HomePage.test.tsx`).
- AC 10: 2.1초 기다린 뒤 snapshot 요청 → 첫 묶음 요청이 HIT가 아닌지(`NginxBroadcastListCacheTest`). `nginx.conf`에서 `proxy_no_cache` 줄을 빼면 이 테스트만 실패하는 것을 확인하고 되돌렸다.

### Refactor 기록

리팩토링 대상 없음. 점검한 파일: `ViewerSnapshot`·`ViewerCounter`·`BroadcastListService`·`BroadcastListController`·`BroadcastMapper(.xml)`·`LiveBroadcast`·새 레코드 4개·`SecurityConfig`, 프론트 `api/broadcasts.ts`·`pages/broadcastList.ts`·`components/LiveCard.tsx`·`pages/HomePage.tsx`(+css). 기준: 중복·이름·단일 책임·복잡도·컨벤션.
- `BroadcastMapper.xml`의 두 SELECT가 같은 열 목록을 쓴다 — 두 번뿐이라 `<sql>`로 묶지 않았다(세 번째부터 뽑는다).
- `HomePage.module.css`의 더 보기 버튼 모양이 `AccountPages.module.css`(#38)와 같다. 화면마다 CSS 모듈을 두는 규칙(design.md 4절)이라 그대로 두고, 공통 부품으로 뽑을지는 별도 판단으로 남긴다.

### 수동 확인 (시나리오 수에 넣지 않는다)

nginx 캐시(AC 10)는 `NginxBroadcastListCacheTest`가 진짜 nginx 이미지로 확인한다. 로컬 compose에서 보려면 사용자가 스택을 다시 빌드한 뒤:

```bash
curl -si http://localhost:8000/api/broadcasts | grep -i x-cache-status            # MISS
curl -si http://localhost:8000/api/broadcasts | grep -i x-cache-status            # 1초 안: HIT
curl -si "http://localhost:8000/api/broadcasts?snapshot=1&offset=20" | grep -i x-cache-status   # BYPASS
```

작업 agent는 사용자 스택을 건드리지 않으므로 이 확인은 하지 않았다(not verified).

---

## AC 대조

| AC | 커버하는 시나리오 |
| --- | --- |
| 1. 9, 5, 5(X가 먼저) → 9, X, Y | `ViewerSnapshot.write` 9>5 · 같은 수면 먼저 시작 · `ViewerCounter.aggregate` 시작 시각 전달 · `list` 순위 순 · `GET` 9, X, Y · `HomePage` 서버 순서 |
| 2. 0명 방송도 목록에(맨 뒤) | `ViewerSnapshot.write` 0명 맨 뒤 · `GET` 0명 끝에 포함 |
| 3. 25개 → 20 + `hasMore` + 판 번호, 다음 5 + false | `list` 처음 20 · 나머지 5 · 정확히 20 · `GET` 20→5 · `nextBroadcastRequest` offset 20 · `mergeBroadcastPage` 이어 붙임 · `HomePage` 더 보기 이어 붙임 · 더 보기 숨김 |
| 4. 새 판에서 순위 바뀌어도 같은 판 → 겹침·빠짐 없음 | `list` 요청한 판을 읽음 · `GET` 두 묶음 겹침·빠짐 없음 · `mergeBroadcastPage` 같은 판 이어 붙임 |
| 5. 판 뒤 끝난 방송은 빠진다 | `list` 끝난 방송 거름 · 가득 찬 묶음에서 걸러도 `hasMore` · `GET` 끝난 방송 빠짐 · `nextBroadcastRequest` offset 40 |
| 6. 만료된 판 → 지금 판 첫 묶음 + 새 번호 | `list` 만료 판 · 만료 판 + 폴백은 0부터 · `GET` 만료 판 · `mergeBroadcastPage` 다른 판이면 새로 · `HomePage` 새로 그림 |
| 7. 판이 2분 넘음 → 시작 순, `viewerCount` 없음 | `ViewerSnapshot.write` 2분 안 만료 · `list` 폴백 · `GET` 2분 넘은 판 폴백 · `mergeBroadcastPage` null끼리 이어 붙임 · `HomePage` 시청자 수 없는 카드 |
| 8. 카드: 기본 썸네일·제목·채널 이름·시청자 수, 누르면 채널 페이지 | `HomePage` 카드 내용 · 카드 누르면 채널 페이지 |
| 9. 방송 없음 → "지금 방송 중인 채널이 없습니다" | `HomePage` 빈 문구 · `list` 빈 목록 |
| 10. `snapshot` 없는 목록 1초 안 두 번 → HIT, `snapshot` 있으면 캐시 안 함 | `nginx` HIT · snapshot 통과 · offset 통과 · 1초 뒤 다시 · 다른 query 무시 · `HomePage` 첫 요청에 snapshot 없음 · 수동 확인 |

AC에 없는데 넣은 시나리오:

- `list` 제목 없으면 `"{채널 이름}의 방송"` — 확정 사양 4절의 기존 규칙. 목록도 같은 값을 보여야 한다.
- `list` 음수 offset · `GET` snapshot 숫자 아님 · `GET` 비로그인 — 공개 API의 입력 경계와 권한(팔로잉 목록 #38과 같은 규칙).

**커버리지:** AC 10개 / 시나리오 49개 / 미커버 0개 (AC 검증 갭 처리로 3개 추가 — 아래 Green 기록)

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-11-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

테스트 실행 결과(이번 검증에서 직접 돌림): 백엔드 4개 클래스 `BUILD SUCCESSFUL` — `GET /api/broadcasts` 9 · `ViewerSnapshot.write` 4 · `BroadcastListService.list` 13 · `nginx broadcast list cache` 5 · `ViewerCounter.aggregate` 13, 실패 0(결과 XML 시각 2026-11-28T22:28Z = 오늘 07:28 KST). 프론트 `HomePage.test.tsx`·`broadcastList.test.ts` 16개 통과.

### AC 1 — Given 방송 세 개의 시청자 9, 5, 5(5명인 X가 Y보다 먼저 시작), When 목록을 보면, Then 9명, X, Y 순이다

✅ 충족
- 테스트: `should list 9, X, Y when the viewers are 9, 5, 5 and X started before Y` (backend/src/test/java/com/livestream/broadcast/BroadcastListIntegrationTest.java:187) — 진짜 Redis·Oracle·HTTP를 거쳐 `containsExactly(nine, x, y)`. 판에 넣는 순서를 일부러 `y, nine, x`로 섞어 입력 순서로 통과할 수 없다
- 경계(같은 수): `should rank the earlier-started broadcast first when two broadcasts have the same viewer count` (같은 파일:152) — 나중 시작 방송을 먼저 만들어 id 순으로 통과할 수 없다
- 집계가 시작 시각을 넘기는지: `should hand the live broadcasts with their start times to the snapshot together with the counts` (ViewerCounterTest.java, `verify(viewerSnapshot).write(List.of(first, second), Map.of(11L, 1L, 12L, 0L))`)
- 구현: `ViewerSnapshot.write`·`rankMember`·`rank` (backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:46-81, 95-98) — 점수=시청자 수, 값=`{MAX−시작ms 19자리}:{id}`, `reverseRangeWithScores`. 서비스는 판 순서를 유지(BroadcastListService.java:55-58, 가짜 DB가 id 순으로 돌려줘도 판 순서로 되돌림을 서비스 테스트 `returnsRankOrder`가 확인)

### AC 2 — Given 시청자 0명인 방송, When 목록을 보면, Then 목록에 있다(맨 뒤)

✅ 충족
- 테스트: `should include a live broadcast with 0 viewers at the end` (BroadcastListIntegrationTest.java:198) — 0명 방송을 먼저 시작시켜도 `containsExactly(three, zero)`. `should rank a live broadcast with 0 viewers last` (같은 파일:163)
- 구현: `ViewerSnapshot.write`가 진행 중 방송 전부를 돌며 `getOrDefault(id, 0L)`로 순위에 넣는다(ViewerSnapshot.java:50-56, getOrDefault는 :52)

### AC 3 — Given 방송 25개, When 처음 보면, Then 20개와 `hasMore: true`와 판 번호, 같은 판으로 다음 묶음에서 5개와 `hasMore: false`다

✅ 충족
- 테스트: `should return 20 with hasMore true and then 5 with hasMore false for 25 live broadcasts with the same snapshot` (BroadcastListIntegrationTest.java:208) — `(snapshot, 20, true, 5, false)`를 한 번에 단언, 판 번호는 실제 `viewers:current` 값과 비교
- 경계: 정확히 20개 → `hasMore false` (BroadcastListServiceTest.java:145), 21개 → true (같은 파일:83, `ranked(1, 21)`), 남은 5개 (같은 파일:95)
- 화면: `should append the next batch below when 더 보기 is clicked` (frontend/src/pages/HomePage.test.tsx:92), `should hide 더 보기 when hasMore is false` (:105), `nextBroadcastRequest` offset 20 (frontend/src/pages/broadcastList.test.ts:49)
- 구현: `fromSnapshot`이 21개를 꺼내 20개로 자르고 `ranked.size() > PAGE_SIZE` (BroadcastListService.java:46-60), 화면 `hasMore &&` 버튼 (frontend/src/pages/HomePage.tsx:72)

### AC 4 — Given 첫 묶음을 받은 뒤 새 판에서 순위가 바뀜, When 같은 판으로 다음 묶음을 받으면, Then 두 묶음 사이에 겹치거나 빠진 방송이 없다

✅ 충족
- 테스트: `should return no duplicates or gaps across two batches when a new snapshot reorders the broadcasts in between` (BroadcastListIntegrationTest.java:226) — 첫 묶음 뒤 순위를 완전히 뒤집은 새 판을 쓰고, 두 묶음 합이 25개 전체와 `containsExactlyInAnyOrderElementsOf`(개수까지 비교하므로 중복도 잡는다). 구현이 지금 판을 읽었다면 둘째 묶음이 첫 묶음 일부와 겹쳐 실패한다
- 서비스: `should read the requested snapshot even when a newer snapshot is current` (BroadcastListServiceTest.java:107)
- 구현: 요청 판이 살아 있으면 그 판에서 offset부터 (BroadcastListService.java:35-37)

### AC 5 — Given 판에는 있지만 그 뒤 끝난 방송, When 목록을 보면, Then 그 방송은 빠진다

✅ 충족
- 테스트: `should leave out a broadcast that ended after the snapshot was made` (BroadcastListIntegrationTest.java:247) — 판을 쓴 뒤 DB에서 `ended_at`을 채우고 `containsExactly(0번, 2번)`. 서비스 수준도 같은 이름 (BroadcastListServiceTest.java:120), 가득 찬 묶음에서 걸러도 `hasMore` 유지 (:156)
- 구현: `findLiveRows`의 `WHERE b.ended_at IS NULL AND b.id IN (...)` (backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:20-28) + 서비스의 `rows.containsKey` 필터 (BroadcastListService.java:56)

### AC 6 — Given 만료된 판 번호, When 다음 묶음을 물으면, Then 지금 판의 첫 묶음과 새 판 번호가 온다

✅ 충족
- 테스트: `should return the current snapshot's first batch and number when the requested snapshot has expired` (BroadcastListIntegrationTest.java:265) — `?snapshot={old}&offset=20`로 물어 `(current, 지금 판 상위 20개 id)`를 단언. offset 20을 그대로 따랐다면 다른 5개가 와서 실패한다. 서비스 수준 (BroadcastListServiceTest.java:181), 만료 판 + 폴백은 0부터 (:205)
- 화면: `should redraw the list from the new batch when 더 보기 returns a different snapshot` (HomePage.test.tsx:127), `mergeBroadcastPage` 다른 판이면 교체 (broadcastList.test.ts:39)
- 구현: BroadcastListService.java:38-41, frontend/src/pages/broadcastList.ts:20-29
- 참고: 만료는 키를 지워 흉내 낸다. 실제 만료 시간은 AC 7의 TTL 단언이 맡는다

### AC 7 — Given 집계가 멈춰 판이 2분 넘음, When 목록을 보면, Then 진행 중 방송이 시작 순으로 오고 `viewerCount`가 없다

⚠️ 부분 충족
- 테스트: `should list live broadcasts by start time without viewerCount when the current snapshot is more than 2 minutes old` (BroadcastListIntegrationTest.java:285) — 판 키를 지운 뒤 `snapshot null`·시작 순(나중 시작 방송을 먼저 만들어 id 순과 구분)·어느 항목에도 `viewerCount` 키 없음을 확인. 서비스 수준 (BroadcastListServiceTest.java:193), 화면 `should show cards without a viewer count…` (HomePage.test.tsx:113)
- 구현: `isAlive` = rank 키 존재 (ViewerSnapshot.java:72-74), TTL `SNAPSHOT_TTL = Duration.ofMinutes(2)` (:28, :61), 폴백 `findLiveRowsByStart` `ORDER BY b.started_at, b.id` (BroadcastMapper.xml:31-38), `@JsonInclude(NON_NULL)` (BroadcastListItem.java)
- 갭(경계): "2분"이라는 수를 지키는 단언은 `should let the rank expire within 2 minutes after writing` (BroadcastListIntegrationTest.java:174-179)의 `isBetween(1L, 120L)` 하나뿐이다. 하한이 1초라 TTL이 5초여도 통과한다. 그러면 집계가 정상인데도 판이 곧 사라져 폴백(시청자 수 없는 시작 순)이 자주 나와 AC(2분 넘었을 때만 폴백)를 어긴다. 즉 "2분 직전에는 아직 판을 쓴다" 쪽 경계가 잠겨 있지 않다. 지금 구현값(2분)은 맞다

### AC 8 — Given 메인 화면, Then 카드마다 기본 썸네일·방송 제목·채널 이름·시청자 수가 보이고, 누르면 채널 페이지로 간다

⚠️ 부분 충족
- 테스트: `should show the default thumbnail, title, channel name and viewer count on each card` (HomePage.test.tsx:70) — `img[name=기본 썸네일]`·제목·`채널1`·`9명`을 한 카드 안에서 확인. `should go to the channel page when a card is clicked` (:83)
- 구현: LiveCard 썸네일 `role="img" aria-label="기본 썸네일"` (frontend/src/components/LiveCard.tsx:22), 시청자 수 배지 (:27), 카드 전체를 `Link`로 감쌈 (:48), HomePage가 `to`에 `/channels/{channelId}`를 넘김 (HomePage.tsx:64)
- 갭(약한 단언): 클릭 테스트의 라우트가 `/channels/:channelId` 전체에 같은 문구 `채널 화면`을 그리고 그 문구만 찾는다. 테스트 데이터는 `broadcastId 1`, `channelId 101`인데 링크가 `/channels/1`(방송 id를 잘못 씀)이어도 통과한다. 방송 id와 채널 id를 헷갈리는 것은 이 화면에서 실제로 일어날 법한 실수다. 구현은 `channelId`를 써서 맞다

### AC 9 — Given 방송 중인 방송이 없음, When 메인 화면을 열면, Then "지금 방송 중인 채널이 없습니다"가 보인다

✅ 충족
- 테스트: `should show 지금 방송 중인 채널이 없습니다 when nothing is live` (HomePage.test.tsx:121) — 빈 응답(`snapshot null`, `items []`)에서 문구를 `findByText`. 서버 쪽 빈 응답 모양: `should return an empty list with hasMore false and snapshot null when nothing is live` (BroadcastListServiceTest.java:168)
- 구현: HomePage.tsx:70 (항목이 없으면 문구). 서버는 rank 키가 없으면 폴백 → 빈 목록 (BroadcastListService.java:38-42)

### AC 10 — Given nginx, When `snapshot` 없는 목록을 1초 안에 두 번 요청하면, Then 두 번째는 캐시에서 온다(`X-Cache-Status: HIT`). `snapshot`이 있는 요청은 캐시하지 않는다

⚠️ 부분 충족
- 테스트(저장소 `infra/nginx/nginx.conf`를 넣은 진짜 nginx): `should answer a second /api/broadcasts request within 1 second from the cache with X-Cache-Status HIT` (backend/src/test/java/com/livestream/broadcast/NginxBroadcastListCacheTest.java:88), `should pass every request with snapshot to Spring without caching` (:96, `BYPASS`), offset만 붙은 요청 `BYPASS` (:104), 2.1초 뒤 `EXPIRED` (:112), 무관한 query는 같은 항목 `HIT` (:122)
- 구현: `location = /api/broadcasts` (infra/nginx/nginx.conf:104), `proxy_cache_key $uri`, `proxy_cache_bypass` (:114), `proxy_no_cache` (:115), `proxy_cache_valid 200 1s` (:117), `proxy_ignore_headers`
- 갭(일부 조건만 검증): AC 후반 "`snapshot`이 있는 요청은 캐시하지 않는다"는 "담지 않는다"까지다. 테스트는 `BYPASS`(캐시에서 꺼내지 않음, `proxy_cache_bypass`)만 보고, 응답을 담지 않는지(`proxy_no_cache`)는 보지 않는다. 캐시 키가 `$uri` 하나라서 `proxy_no_cache` 줄이 빠지면 "더 보기" 응답(둘째 묶음)이 첫 묶음 자리에 담기고 다음 메인 화면 요청이 그것을 `HIT`로 받는데, 지금 테스트 5개는 모두 그대로 통과한다. 구현에는 `proxy_no_cache`가 있어 동작은 맞다

### 요약

```
AC 10개 중 — ✅ 7 / ⚠️ 3 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `ViewerSnapshot.write` — should keep the rank for close to 2 minutes after writing (TTL이 110초 이상 120초 이하 — `isBetween(110L, 120L)` 또는 `SNAPSHOT_TTL` 기준)  ← AC 7
- [ ] [경계] `HomePage` — should go to the card's channel page, not the broadcast id, when a card is clicked (`broadcastId 1`·`channelId 101` 카드를 눌러 `/channels/101`에 도착했는지 — 라우트에서 `useParams`로 id를 그리거나 링크 `href`가 `/channels/101`인지 단언)  ← AC 8
- [ ] [예외] `nginx broadcast list cache` — should not store a response to a request with snapshot in the first-batch cache (캐시가 비도록 2.1초 기다린 뒤 `?snapshot=3&offset=20` 요청, 이어서 `/api/broadcasts` 요청이 `HIT`가 아니고(`MISS`/`EXPIRED`) 본문이 앞 응답의 `$request_id`와 다르다)  ← AC 10

### 가짜 테스트 목록

- 인자 없는 예외 단언·`await` 누락·단언 없는 테스트는 발견하지 못했다. 예외 단언은 `isInstanceOf(BusinessException.class)` + `extracting("code").isEqualTo(INVALID_INPUT)` (BroadcastListServiceTest.java:218-221)로 구체적이다.
- 목이 돌려준 값을 그대로 단언하는 모양에 가까운 것 하나: `should list live broadcasts by start time without viewer counts and with snapshot null when no current snapshot is alive` (BroadcastListServiceTest.java:193). 시작 순 정렬은 SQL이 하므로 이 테스트는 가짜 매퍼가 준 순서(`row(4), row(2)`)를 그대로 비교한다. `viewerCount null`·`snapshot null`·서비스가 순서를 바꾸지 않음은 검증하지만 "시작 순"은 검증하지 않는다. 시작 순은 통합 테스트(BroadcastListIntegrationTest.java:285)가 실제 SQL로 확인하므로 AC 7 판정에는 영향이 없다. 조일 필요는 없고, 이름의 "by start time"이 이 테스트의 검사 범위보다 넓다는 점만 적어 둔다.
- 약한 단언 세 개: `should let the rank expire within 2 minutes after writing` 하한 1초(AC 7 갭), `should go to the channel page when a card is clicked` 어떤 채널 id든 통과(AC 8 갭), nginx `BYPASS`만 보고 저장 여부 미확인(AC 10 갭). 조이는 방법은 위 추가 시나리오.

### 실행한 명령 목록

1. `cat .claude/harness.json && gh issue view 41 && git diff main...HEAD --stat` → 설정 확인(scenariosDir=docs/result/scenarios), AC 10개, 변경 파일 26개
2. `./gradlew test --tests BroadcastListServiceTest --tests BroadcastListIntegrationTest --tests NginxBroadcastListCacheTest --tests ViewerCounterTest` (JAVA_HOME=liberica-21, 백그라운드) → `BUILD SUCCESSFUL in 49s`, EXIT 0
3. Read `docs/result/scenarios/issue-41.md` → 시그니처·시나리오 46개·AC 대조표 확인
4. `git diff main...HEAD -- backend/src/main infra/nginx frontend/src/api ... HomePage.tsx LiveCard.tsx` → 구현 diff 전체 확인(서비스·ViewerSnapshot·매퍼 XML·SecurityConfig·nginx.conf·프론트)
5. Read `BroadcastListIntegrationTest.java`, `BroadcastListServiceTest.java` → 단언 본문 확인
6. `grep TTL/KEY ViewerSnapshot.java; cat NginxBroadcastListCacheTest.java; git diff main...HEAD -- ViewerCounterTest.java` → `SNAPSHOT_TTL = 2분`, nginx 테스트 5개 단언(HIT/BYPASS/BYPASS/EXPIRED/HIT), ViewerCounterTest 새 테스트 1개
7. `cat HomePage.test.tsx broadcastList.test.ts; npx vitest run HomePage.test.tsx broadcastList.test.ts` → 2 files, 16 passed
8. `tail be.log` → BUILD SUCCESSFUL, EXIT 0
9. `grep testsuite build/test-results/test/TEST-*.xml; grep formatViewers sampleHome.ts` → 9+4+13+5+13개 통과, 실패 0, 시각 22:28Z(이번 실행). `formatViewers(9)` = `9명`
10. `grep -n` HomePage.tsx·LiveCard.tsx·nginx.conf → 근거 줄 번호(HomePage.tsx:64·70·72, LiveCard.tsx:22·27·48, nginx.conf:104·114·115·117)
11. `grep -n "  it('"` 프론트 테스트 두 파일 → 테스트 줄 번호
12. `grep -n` ViewerSnapshot.java·BroadcastListService.java·BroadcastMapper.xml → 근거 줄 번호 확인 후 본문 인용 줄 번호를 실제 값으로 맞춤(write :46, getOrDefault :52, isAlive :72, rank :77, rankMember :95, list 분기 :35-42, fromSnapshot :46-60, findLiveRows :21-28, findLiveRowsByStart :31-38)

### 재검증 (dd3b22c 이후, AC 7·8·10)

> `harness:ac-verifier` 재검증 (2026-11-29). 커밋 dd3b22c가 더한 테스트 3개를 본문·구현과 대조하고 직접 돌렸다. 위 판정은 그대로 두고 이 소절에서만 바꾼다.

| AC | 판정 | 근거 |
| --- | --- | --- |
| 7. 판이 2분 넘음 → 시작 순, `viewerCount` 없음 | ✅ 충족 | 새 테스트 `should keep the rank for close to 2 minutes after writing` (backend/src/test/java/com/livestream/broadcast/BroadcastListIntegrationTest.java:182-187)가 실제 Redis에서 `getExpire(rankKey)`를 `isBetween(110L, 120L)`로 단언한다. 하한이 110초가 되어 TTL을 짧게(예: 5초) 바꾸면 실패하고, 상한 120초로 2분 넘게 남기는 것도 막는다. 구현 `SNAPSHOT_TTL = Duration.ofMinutes(2)` (backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:28)를 rank 키에 `expire` (:61). 폴백 동작(시작 순·`viewerCount` 없음·`snapshot null`)은 첫 검증의 통합 테스트(`should list live broadcasts by start time without viewerCount when the current snapshot is more than 2 minutes old`, BroadcastListIntegrationTest.java:293 — 첫 검증 때 :285, 테스트 하나가 위에 더해져 8줄 밀림)가 그대로 맡는다. 첫 검증의 갭("2분 직전에는 아직 판을 쓴다" 쪽 경계)이 닫혔다 |
| 8. 카드 내용 + 누르면 채널 페이지 | ✅ 충족 | 새 테스트 `should go to the card's channel page, not the broadcast id, when a card is clicked` (frontend/src/pages/HomePage.test.tsx:92-99)가 `broadcastId 1`·`channelId 101`(도우미 `item`, 같은 파일:11-20 — `channelId: 100 + broadcastId`) 카드의 `<a>`에서 `href`를 `'/channels/101'`로 단언한다. 방송 id를 쓴 `/channels/1`이면 실패한다. 클릭하면 실제로 이동하는지는 기존 `should go to the channel page when a card is clicked` (:83)가 같은 링크로 확인하므로, 두 테스트를 합쳐 "올바른 채널 id로 간다"가 잠긴다. 구현 `to={`/channels/${live.channelId}`}` (frontend/src/pages/HomePage.tsx:64), `Link`로 감쌈 (frontend/src/components/LiveCard.tsx:48) |
| 10. 첫 묶음 1초 캐시 HIT, `snapshot` 있으면 캐시 안 함 | ✅ 충족 | 새 테스트 `should not store a response to a request with snapshot in the first-batch cache` (backend/src/test/java/com/livestream/broadcast/NginxBroadcastListCacheTest.java:105-115): 2.1초 기다려 앞 테스트가 담은 첫 묶음을 만료시키고(:109, 1초 캐시가 초 단위 반올림으로 최대 2초 남는 것보다 길다), `?snapshot=3&offset=20`을 보낸 뒤 바로 `/api/broadcasts`가 `HIT`가 아님을 단언한다(:114). 캐시 키가 `$uri` 하나(infra/nginx/nginx.conf:113)이고 가짜 Spring이 snapshot 요청에도 200을 돌려주므로(같은 테스트 파일:31-41, `proxy_cache_valid 200 1s` nginx.conf:117), `proxy_no_cache $arg_snapshot$arg_offset` (nginx.conf:115) 줄이 없으면 bypass 응답이 그 키에 담겨 다음 첫 묶음이 `HIT`가 되어 실패한다 — "꺼내지 않음"(`BYPASS`, :96)에 더해 "담지 않음"이 잠겼다. 남는 약점(판정에 영향 없음): `isNotEqualTo("HIT")`는 헤더가 없어도(null) 통과하지만, 같은 location이 실제로 담고 꺼낸다는 것은 `HIT` 테스트(:88)가 따로 확인한다. 첫 검증 제안의 본문(`$request_id`) 비교는 넣지 않았다. 구현자가 적은 "`proxy_no_cache`를 빼면 이 테스트만 실패" 변이 확인은 이번 재검증에서 다시 하지 않았다(코드를 바꾸지 않는 원칙 — 위 추론으로 대신함, not verified) |

요약: 재검증한 AC 3개 중 — ✅ 3 / ⚠️ 0 / ❌ 0. 이로써 AC 10개 전체 — ✅ 10 / ⚠️ 0 / ❌ 0.

가짜 테스트: 새 테스트 3개에서 인자 없는 예외 단언·`await` 누락·단언 없음·목 값 되돌려 받기는 없다. 프론트 새 테스트는 `findByText`를 `await`한다(HomePage.test.tsx:96).

#### 재검증에서 실행한 명령

1. `git branch --show-current; cat .claude/harness.json; gh issue view 41; git show --stat dd3b22c` → 브랜치 feat/viewer/issue-41 체크아웃 상태, scenariosDir 확인, AC 10개, dd3b22c 변경 4파일(테스트 3 + 시나리오 문서)
2. `git show dd3b22c -- backend frontend` → 새 테스트 3개 본문 확인(구현 파일 변경 없음)
3. Read `docs/result/scenarios/issue-41.md` 148-402행 → 첫 검증의 AC 7·8·10 갭 내용, `### 구현자 이견` 없음 확인
4. `grep/sed ViewerSnapshot.java; grep BroadcastListIntegrationTest.java; sed nginx.conf 95-125` → `SNAPSHOT_TTL` 2분(:28), rank `expire`(:61), 첫 묶음 location 설정(:104-122)
5. `sed -n 1,130p NginxBroadcastListCacheTest.java` → 가짜 Spring이 모든 경로에 200, 새 테스트 흐름(sleep 2100 → snapshot 요청 → 첫 묶음 not HIT)
6. `sed -n 1,100p HomePage.test.tsx; grep channelId HomePage.tsx LiveCard.tsx` → `item`의 `channelId = 100 + broadcastId`, href 단언 `/channels/101`, 구현 HomePage.tsx:64·LiveCard.tsx:48
7. `npx vitest run HomePage.test.tsx` → 1 file, 12 passed
8. `./gradlew test --tests BroadcastListIntegrationTest --tests NginxBroadcastListCacheTest` → UP-TO-DATE(실제로 돌지 않음)
9. `./gradlew test --rerun --tests BroadcastListIntegrationTest --tests NginxBroadcastListCacheTest` + 결과 XML grep → `BUILD SUCCESSFUL in 58s`; `GET /api/broadcasts` 9 · `ViewerSnapshot.write` 5 · `nginx broadcast list cache` 6, 실패 0 (시각 2026-11-28T22:36~37Z, 이번 실행). 새 테스트 2개 testcase 이름 존재 확인
10. `grep -n` 테스트·nginx.conf·시나리오 문서 → 위 근거 줄 번호

---

## 보안 점검

브랜치 feat/viewer/issue-41, main과 비교. 🔴 없음 — 고친 것 없음.

| 점검 | 결과 |
| --- | --- |
| 타입 | `gradlew compileJava compileTestJava` 통과, `tsc -b` 오류 0 |
| 의존성 | `npm audit` 0건. 의존성 변경 없음 |
| 비밀값 | 바뀐 파일에 비밀값 패턴·알려진 접두사 없음. `.env` 커밋 없음 |
| 로그 | 새 로그 없음 |
| 입력 | `offset` 음수 400(`INVALID_INPUT`), `snapshot`·`offset` 숫자 아님 400. SQL은 MyBatis `#{}`만(IN 목록도 `foreach` + `#{}`). 없는 판 번호는 Redis `EXISTS` 한 번으로 끝난다 |
| 권한 | GET `/api/broadcasts`만 공개. 응답은 공개 정보(채널 이름·방송 제목·시청자 수·시작 시각)뿐이고 회원마다 다른 값이 없다 — nginx `$uri` 캐시가 남의 값을 보여 줄 수 없다 |
| 화면 | 제목·채널 이름은 React 텍스트로만 그린다(`dangerouslySetInnerHTML` 없음) |

⚪ 무시 가능
- `?offset=0`·`?snapshot=…`처럼 query를 붙이면 nginx 캐시를 지나 Spring까지 간다. "더 보기"가 원래 캐시 대상이 아니라 막을 수 없는 경로이고, 요청 하나의 비용은 Redis 범위 읽기 1번 + DB 20행이다. IP당 초당 10건 제한(#31, 같은 `api_per_ip` 영역)이 걸린다. 그 밖의 query(`?x=랜덤`)는 키에서 빠져 캐시를 지나치지 못한다(테스트로 박음).
- 폴백의 큰 `offset`은 Oracle이 진행 중 방송 수만큼만 훑는다(진행 중 방송 수에 묶인다).

🟡 권장 (이번에 고치지 않음)
- `HomePage`의 목록 요청이 실패하면 아무것도 보이지 않고, 첫 요청의 실패는 처리되지 않은 Promise로 남는다. 보안 문제는 아니고 화면 품질 문제다 — 오류 문구가 AC에 없어 넣지 않았다.
