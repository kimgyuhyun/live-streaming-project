# 이슈 #165 — 메인과 사이드바에서 인기 카테고리를 보고 그 방송으로 간다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/165
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- V6 B: 요청 때 합치고 nginx가 1초 담는다. 응답은 방송이 있는 카테고리를 인기순으로 담은 JSON 배열이다.
- V2의 판(한 집계 회차의 결과를 담은 Redis 키 묶음)을 V4·V5와 같은 방법으로 고르고 읽는다. `ViewerSnapshot`, `ViewerCounter`, `findLiveBroadcasts`는 고치지 않는다.

### 타입

```java
// com.livestream.broadcast — GET /api/broadcasts/categories (공개, 매개변수 없음)
class LiveCategoryController { List<LiveCategory> liveCategories() }

class LiveCategoryService {
    LiveCategoryService(ViewerSnapshot viewerSnapshot, BroadcastMapper broadcastMapper)
    // 판 고르기 → DB 조회 1번 → 시청자 수 일괄 조회 1번 → 합치기·정렬
    List<LiveCategory> findLiveCategories()
}

// 살아 있는 판이 없으면 viewerCount가 null이고 JSON에서 빠진다
record LiveCategory(long categoryId, String name, @JsonInclude(NON_NULL) Long viewerCount, long liveCount)

// 카테고리가 있는 진행 중 방송 하나
record LiveCategoryRow(long broadcastId, long categoryId, String categoryName, int sortOrder)

// BroadcastMapper에 추가
List<LiveCategoryRow> findLiveCategoryRows();
```

- 판에 없는 방송은 시청자 수와 방송 수 양쪽에서 뺀다. 남는 방송이 없는 카테고리는 줄도 없다.
- 카테고리가 있는 진행 중 방송이 없으면 시청자 수를 읽지 않고 빈 배열을 준다.
- `SecurityConfig`의 공개 GET 목록에 경로를 더한다. `nginx.conf`에 `location = /api/broadcasts/categories`를 더한다. 키는 `$uri`, 200만 1초, 저장 영역 `broadcasts`와 요청 제한 영역 `api_per_ip`는 #41과 같이 쓴다.

```ts
// api/broadcasts.ts
interface LiveCategory { categoryId: number; name: string; viewerCount?: number; liveCount: number }
function fetchLiveCategories(signal?: AbortSignal): Promise<LiveCategory[]>

// components/useLiveCategories.ts — 같은 조회 키로 나눠 쓴다
function useLiveCategories(): {
  categories: LiveCategory[] | undefined  // 받은 적 없으면 undefined. 실패해도 전에 받은 값은 남는다
  failed: boolean                         // 마지막 조회가 실패. 다시 받는 동안에도 true, 성공하면 false
  fetching: boolean
  refresh: () => void
}

// pages/formatViewers.ts — sampleHome.ts에서 옮긴다
function formatViewers(n: number): string
```

- 3초 제한은 훅이 `AbortController`로 건다. 자동 재시도, 창 포커스·재연결 갱신은 끈다.
- 오프라인에서도 요청을 보내 실패로 처리한다(`networkMode: 'always'`). 기본값은 요청을 멈춰 두었다가 다시 연결될 때 스스로 보낸다.
- 받는 중에 새로고침을 또 눌러도 요청을 더 보내지 않는다(`cancelRefetch: false`).

`demo/setup.mjs`: `DEMO_CATEGORIES = ['저스트 채팅', '음악', '공부']`를 순서대로 돌려 쓴다. ID는 `GET /api/categories`에서 이름으로 찾고 `PUT /api/studio/category`로 넣는다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| Redis 연결 실패·시간 초과 | `BusinessException(VIEWER_COUNT_UNAVAILABLE)` | 503 |
| 읽는 도중 판 만료 | `ViewerSnapshot`이 던지는 `ResponseStatusException` 그대로 | 503 |

### 컴포넌트 Props

```ts
LiveCategoriesError(props: { fetching: boolean; onRetry: () => void }): ReactElement
```

`HomePage`와 `Sidebar`의 Props는 바꾸지 않는다.

메인 카테고리 카드는 여러 줄로 넘겨 10장을 모두 보이고 빈 칸은 그대로 둔다(`auto-fill`).

### 이 이슈에서 만들지 않는 것

- 카테고리 목록 화면의 숫자(#166)
- 자동 갱신, 부하 측정

---

## 범위 확인

- 저장 구조 변경 없음. API는 이슈에 적힌 하나만 더한다.
- 이슈에 이름이 없는 새 백엔드 파일은 `LiveCategoryController`, `LiveCategoryService`, `LiveCategory`, `LiveCategoryRow`다. "API 추가"에 딸린 것이다.
- `sampleHome.ts`는 옮기고 나면 남는 것이 없어 지운다.
- 목록 밖의 기존 운영 파일은 고치지 않는다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `GET /api/broadcasts/categories` — should return only 음악 with 7 viewers and 2 broadcasts then 공부 with 3 viewers and 1 broadcast to a guest when an uncategorized broadcast with 10 viewers is also live
- [x] [정상] `GET /api/broadcasts/categories` — should leave out the ended and the newly started broadcast and count the moved one in 공부 when broadcasts change after the snapshot
- [x] [정상] `findLiveCategories` — should query the database once and read every viewer count in one batch when 30 broadcasts are live
- [x] [정상] `nginx live category cache` — should answer from the cache when the categories are requested again within 1 second
- [x] [정상] `nginx live category cache` — should answer from the same cache entry when ?x=1 is added to the categories request
- [x] [정상] `nginx live category cache` — should get a new answer from Spring when the categories are requested 3 seconds later
- [x] [정상] `nginx live category cache` — should keep the cached answers of /api/broadcasts and /api/broadcasts/categories apart when both are cached
- [x] [정상] `fetchLiveCategories` — should request /api/broadcasts/categories with the given abort signal when called
- [x] [정상] `HomePage` — should show the first 10 categories in server order with name, viewer count and live count when 12 are live
- [x] [정상] `HomePage` — should open the lives filtered by that category when a category card is clicked
- [x] [정상] `Sidebar` — should show the first three categories in server order with viewer count and live count when 12 are live
- [x] [정상] `Sidebar` — should show ten categories when 더보기 is clicked and 12 are live
- [x] [정상] `Sidebar` — should open the lives filtered by that category and close the drawer when a category row is clicked
- [x] [정상] `useLiveCategories` — should request once when the home page and the sidebar open together
- [x] [정상] `useLiveCategories` — should request once more and update both sections when the sidebar refresh button is clicked
- [x] [정상] `useLiveCategories` — should request again when the home page is opened again while the sidebar stays
- [x] [정상] `useLiveCategories` — should remove the failure notice from both sections when a retry succeeds

### 경계

- [x] [경계] `findLiveCategories` — should put a category with 6 viewers and 1 broadcast before one with 5 viewers and 2 broadcasts when ordering
- [x] [경계] `findLiveCategories` — should order 공부, 저스트 채팅, 음악 when all have 5 viewers and 공부 has 2 broadcasts and the others 1
- [x] [경계] `findLiveCategories` — should return an empty list without reading viewer counts when no categorized broadcast is live
- [x] [경계] `GET /api/broadcasts/categories` — should return 200 without viewerCount ordered by live count then fixed order when no snapshot is alive
- [x] [경계] `HomePage` — should leave out only the viewer count of a category card when the response has no viewerCount
- [x] [경계] `HomePage` — should show only the section title when the first category response has not arrived
- [x] [경계] `Sidebar` — should leave out only the viewer count of a category row when the response has no viewerCount
- [x] [경계] `Sidebar` — should not show 더보기 when exactly three categories are live
- [x] [경계] `Sidebar` — should show the fourth category after 더보기 is clicked when four categories are live
- [x] [경계] `useLiveCategories` — should show 지금 방송 중인 카테고리가 없습니다 in both sections when no category is live
- [x] [경계] `useLiveCategories` — should not request when the window gets focus again
- [x] [경계] `useLiveCategories` — should not request when the network reconnects
- [x] [경계] `useLiveCategories` — should send no extra request when refresh is clicked again while one is in flight
- [x] [경계] `useLiveCategories` — should show the categories when the response arrives at 2,999 ms
- [x] [경계] `useLiveCategories` — should show the failure notice when there is no response at 3,000 ms

### 예외

- [x] [예외] `findLiveCategories` — should throw VIEWER_COUNT_UNAVAILABLE without a database query when Redis cannot connect
- [x] [예외] `findLiveCategories` — should throw VIEWER_COUNT_UNAVAILABLE when Redis times out while reading viewer counts
- [x] [예외] `findLiveCategories` — should pass on the 503 of the snapshot when it expires while viewer counts are read
- [x] [예외] `GET /api/broadcasts/categories` — should answer 503 with code VIEWER_COUNT_UNAVAILABLE to a guest when viewer counts cannot be read
- [x] [예외] `nginx live category cache` — should not store a 503 when Spring fails
- [x] [예외] `nginx rate limit` — should answer 429 to some of 60 category requests when one IP sends them at once
- [x] [예외] `useLiveCategories` — should show the notice with 다시 시도 in both sections and keep 인기 LIVE when the request fails with 503
- [x] [예외] `useLiveCategories` — should not retry by itself when the request fails
- [x] [예외] `useLiveCategories` — should keep the previous numbers and add the notice when a refresh fails
- [x] [예외] `useLiveCategories` — should keep the notice and disable only 다시 시도 while retrying when nothing was received before
- [x] [예외] `useLiveCategories` — should keep the numbers and the notice and disable only 다시 시도 while retrying when numbers were received before
- [x] [예외] `useLiveCategories` — should show the failure notice instead of waiting for a connection when the browser is offline
- [x] [예외] `Sidebar` — should hide the failure notice when 인기 카테고리 is folded

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `nginx rate limit` — should answer 429 to some of 60 category requests when one IP sends them at once | `infra/nginx/nginx.conf:95` (`location /api/`) | #31 |

지금은 이 경로가 `location /api/`로 가서 제한을 받는다. 새 `location`은 제한을 물려받지 않으므로, 빠뜨리지 않게 테스트로 둔다.

---

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `frontend/src/pages/HomePage.test.tsx:212` `should show each category with its live count` | 예시 데이터의 `라이브 240개` | 가짜 응답이 준 `라이브 171개` | 예시 데이터를 지운다 |
| `frontend/src/components/Sidebar.test.tsx:144` `should show the three categories with the most viewers first` | 예시 데이터를 화면이 정렬한 `게임, 공부, talk` | 서버가 준 순서의 앞 3개. 이름도 `should show the first three categories in server order …`로 바꾼다 | 정렬을 서버가 한다 |
| `frontend/src/components/Sidebar.test.tsx:153` `should show every category when 더보기 is clicked` | 예시 데이터 전부(7개) | 12개 중 10개. 이름도 `should show ten categories …`로 바꾼다 | 최대 10개다 |

기대값은 그대로이고 준비 코드만 바뀌는 것: `HomePage.test.tsx`(조회 공급자와 새 조회의 가짜 응답), `Sidebar.test.tsx`(새 조회의 가짜 응답), `sampleHome.test.ts`(`formatViewers.test.ts`로 이름과 import 경로만 바꾼다).

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 음악(7, 2), 공부(3, 1) 두 줄 | 테스트 | `GET` … to a guest when an uncategorized broadcast …. 시청자 수가 방송 수보다 앞서는지는 `findLiveCategories` … 6 viewers and 1 broadcast …. 7·0·3·10명은 예시값 |
| 2. 동점이면 방송 수, 정해진 순서 | 테스트 | `findLiveCategories` … 공부, 저스트 채팅, 음악 … |
| 3. 판 뒤의 종료·이동·시작 | 테스트 | `GET` … leave out the ended and the newly started … |
| 3. DB 1번, 시청자 수 한 번에 | 테스트 | `findLiveCategories` … 30 broadcasts …. 30은 예시값 |
| 4. 판 없음 | 테스트 | `GET` … without viewerCount … |
| 4. Redis 연결 불가 503 | 테스트 | `findLiveCategories`의 Redis 두 개, `GET` … 503 with code … |
| 5. 1초 안 캐시, `?x=1` | 테스트 | `nginx live category cache` … within 1 second, … ?x=1 …. 뺀 경계: 1초 직전·직후 — nginx 캐시 시각이 초 단위라 실제로 1~2초 사이에서 흔들린다. AC도 3초 뒤로 확인한다 |
| 5. 3초 뒤 새 답, 503 안 담음, 안 섞임 | 테스트 | `nginx live category cache` … 3 seconds later, … not store a 503, … apart … |
| 6. 앞 10개, 이동 | 테스트 + 수동 확인 | 테스트: `HomePage` … first 10 …, … category card is clicked. 뺀 경계: 10개·11개 — 12개에서 정확히 10개가 나오면 자르는 수는 10뿐이다. 수동: 좁은 칸에서도 10장이 모두 보이는지는 jsdom이 배치를 계산하지 않아 `## 수동 확인`에 남긴다 |
| 6. `viewerCount` 없음 | 테스트 | `HomePage` … leave out only the viewer count … |
| 7. 앞 3개, 더보기 10개 | 테스트 | `Sidebar` … first three …, … ten categories …, … exactly three …, … fourth category …. 뺀 경계: 10개·11개 — 위와 같다 |
| 7. 이동, 덮은 사이드바 닫힘 | 테스트 | `Sidebar` … close the drawer …. |
| 8. 여는 때 1번, 누른 때 1번, 같이 바뀜 | 테스트 | `useLiveCategories` … request once …, … once more and update both … |
| 8. 창을 다시 눌러도 조회 안 함 | 테스트 | `useLiveCategories` … window gets focus … |
| 8. 빈 안내 | 테스트 | `useLiveCategories` … 지금 방송 중인 카테고리가 없습니다 … |
| 9. 503·3초 실패 안내, 인기 LIVE 유지 | 테스트 | `useLiveCategories` … fails with 503, … 2,999 ms, … 3,000 ms |
| 9. 전에 받은 숫자 유지 | 테스트 | `useLiveCategories` … when a refresh fails |
| 9. 다시 받는 동안과 성공 뒤 | 테스트 | `useLiveCategories` … nothing was received before, … numbers were received before, … retry succeeds |
| 10. 데모 카테고리 4개, 다시 돌려도 같음 | 수동 확인 | `## 수동 확인`. 이슈가 정한 방법이다. 실제 계정 준비 API를 끝까지 밟는 스크립트다 |
| 11. 카테고리를 바꾸고 10초 뒤 새로고침 | 수동 확인 | `## 수동 확인`. 이슈가 정한 방법이다. 송출·집계·캐시·화면을 모두 띄워야 보인다 |

**커버리지:** AC 11개 / 시나리오 45개 / 미커버 0개 / 테스트 아닌 확인 2개(AC 6의 배치는 테스트와 함께)

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 새 nginx location이 요청 제한을 물려받지 않아 한 IP가 제한 없이 부른다 | 시나리오 | [예외] `nginx rate limit` — should answer 429 to some of 60 category requests when one IP sends them at once |
| 오프라인에서 요청이 멈춰 있다가 다시 연결될 때 스스로 나간다. 그동안 안내도 없다 | 시나리오 | [예외] `useLiveCategories` — should show the failure notice instead of waiting for a connection when the browser is offline |
| 처음 실패한 뒤 다시 받는 동안 조회 상태가 처음으로 돌아가 안내가 사라진다 | 시나리오 | [예외] `useLiveCategories` — should keep the notice and disable only 다시 시도 while retrying when nothing was received before |
| 새로고침을 연달아 누르면 누른 만큼 요청이 나간다 | 시나리오 | [경계] `useLiveCategories` — should send no extra request when refresh is clicked again while one is in flight |
| 집계가 밀려 조회 도중 판이 만료되면 시청자 수가 0으로 보인다 | 이미 막힘 + 시나리오 | `ViewerSnapshot.readSearchCounts`가 읽은 뒤 판을 다시 확인한다. [예외] `findLiveCategories` — should pass on the 503 of the snapshot when it expires while viewer counts are read |

---

## 수동 확인

AC 6의 배치, AC 10, AC 11의 절차와 결과를 여기에 남긴다. 사용자 스택과 이름·포트가 겹치지 않는 도커 프로젝트에서 한다.

1. 메인 칸을 좁혀도(창 너비 1024px, 360px) 카테고리 카드 10장이 모두 보인다.
2. `node demo/setup.mjs 4`를 돌리면 저스트 채팅, 음악, 공부, 저스트 채팅이 들어간다. 하나를 손으로 바꾸고 다시 돌리면 같은 값이 된다.
3. 데모 방송 3개를 켜고 한 채널의 카테고리를 바꾼다. 10초 뒤 사이드바를 새로고침하면 메인과 사이드바에 바뀐 카테고리가 보인다.

결과 (2026-12-23, `feat:` 커밋 1904281의 코드로 띄운 별도 도커 프로젝트 `harness-check-165`, 포트 18000. 끝난 뒤 내렸다):

1. 통과. 헤드리스 Edge에서 12개짜리 가짜 응답으로 쟀다. 카드 10장이 모두 보이고 가로 넘침이 없다.

   | 창 너비 | 보인 카드 | 줄 수 |
   | --- | --- | --- |
   | 1920px | 10 | 1 |
   | 1024px | 10 | 3 |
   | 360px | 10 | 5 |

2. 통과. `demo/setup.mjs 4` 뒤 네 채널의 카테고리를 `GET /api/studio/channel`로 읽으니 저스트 채팅, 음악, 공부, 저스트 채팅이다. 둘째를 그림으로 바꾸고 다시 돌리니 같은 값으로 돌아왔다. 처음에는 확인용 요청에 이어 쉬지 않고 다시 돌려 `429 RATE_LIMITED`(IP당 초당 10건, 버스트 40)로 멈췄고, 몇 초 뒤 다시 돌려 통과했다.
3. 통과. 데모 방송 3개를 켜고 메인을 열었다(조회 1번: 저스트 채팅, 음악, 공부). 둘째 채널을 `PUT /api/studio/category`로 그림으로 바꾸고 10초 뒤 사이드바 새로고침을 눌렀다(조회 합계 2번). 메인과 사이드바가 모두 저스트 채팅, 그림, 공부가 됐다. 카테고리는 스튜디오 화면이 아니라 그 화면이 쓰는 API로 바꿨다.

---

## Red 기록

백엔드: 이번 이슈의 테스트 17개 중 16개 실패(미구현 예외, 401, `X-Cache-Status` 없음), 종료 코드 1. 프론트: 새 테스트 28개와 기대값을 바꾼 1개, 옮긴 `formatViewers` 3개가 모두 실패(미구현 예외, 예시 데이터와 다름), 종료 코드 1.

### 기존 구현으로 통과
- `should answer 429 to some of 60 category requests when one IP sends them at once` — `infra/nginx/nginx.conf:95`

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- `should show each category with its live count` — 원인: 예시 데이터의 "게임"도 `라이브 171개`라 구현 없이 통과함 / 고친 것: 가짜 응답에만 있는 "저스트 채팅" 카드 안에서 `라이브 171개`를 찾는다 / 고친 뒤 실패: "저스트 채팅"을 찾지 못함

---

## Green 기록

- 백엔드 `com.livestream.broadcast`·`com.livestream.common` 패키지와 `NginxRateLimitTest`: 전부 통과, 종료 코드 0. 프론트 전체(Vitest): 520개 통과, 종료 코드 0. 타입 검사와 lint 통과.
- 이슈의 목록에 없는 새 파일: `LiveCategoriesError.module.css`(안내의 스타일)
