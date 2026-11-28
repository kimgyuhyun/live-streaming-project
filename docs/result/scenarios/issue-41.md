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

**커버리지:** AC 10개 / 시나리오 46개 / 미커버 0개
