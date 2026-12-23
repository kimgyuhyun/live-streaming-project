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
| 읽는 도중 판 만료 | `ViewerSnapshot`이 던지는 `ResponseStatusException`을 `BusinessException(VIEWER_COUNT_UNAVAILABLE)`로 바꾼다 | 503 |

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
- [x] [정상] `nginx live category cache` — should get a new answer from Spring when the cached categories have expired
- [x] [정상] `nginx live category cache` — should keep only 200 answers and for 1 second in the location of the categories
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
- [x] [경계] `GET /api/broadcasts/categories` — should return 200 without viewerCount when viewers:current still points to a snapshot that has no keys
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
- [x] [예외] `findLiveCategories` — should throw VIEWER_COUNT_UNAVAILABLE when the snapshot expires while viewer counts are read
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
| 4. 판 없음 | 테스트 | `GET` … no snapshot is alive(판 번호도 없음), … viewers:current still points …(번호만 남음) |
| 4. Redis 연결 불가 503 | 테스트 | `findLiveCategories`의 Redis 두 개, `GET` … 503 with code … |
| 5. 1초 안 캐시, `?x=1` | 테스트 | `nginx live category cache` … within 1 second, … ?x=1 …. 뺀 경계: 1초 직전·직후 — nginx 캐시 시각이 초 단위라 실제로 1~2초 사이에서 흔들린다. AC도 3초 뒤로 확인한다 |
| 5. 3초 뒤 새 답, 503 안 담음, 안 섞임 | 테스트 | `nginx live category cache` … have expired, … for 1 second in the location …, … not store a 503, … apart …. 만료는 최대 10초까지 다시 물어 확인하고(도커 가상 머신의 시계가 뒤로 가면 3초로는 모자란다), 캐시 시간 1초는 설정에서 확인한다 |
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

**커버리지:** AC 11개 / 시나리오 47개 / 미커버 0개 / 테스트 아닌 확인 2개(AC 6의 배치는 테스트와 함께)

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 새 nginx location이 요청 제한을 물려받지 않아 한 IP가 제한 없이 부른다 | 시나리오 | [예외] `nginx rate limit` — should answer 429 to some of 60 category requests when one IP sends them at once |
| 오프라인에서 요청이 멈춰 있다가 다시 연결될 때 스스로 나간다. 그동안 안내도 없다 | 시나리오 | [예외] `useLiveCategories` — should show the failure notice instead of waiting for a connection when the browser is offline |
| 처음 실패한 뒤 다시 받는 동안 조회 상태가 처음으로 돌아가 안내가 사라진다 | 시나리오 | [예외] `useLiveCategories` — should keep the notice and disable only 다시 시도 while retrying when nothing was received before |
| 새로고침을 연달아 누르면 누른 만큼 요청이 나간다 | 시나리오 | [경계] `useLiveCategories` — should send no extra request when refresh is clicked again while one is in flight |
| 집계가 밀려 조회 도중 판이 만료되면 시청자 수가 0으로 보인다 | 이미 막힘 + 시나리오 | `ViewerSnapshot.readSearchCounts`가 읽은 뒤 판을 다시 확인한다. [예외] `findLiveCategories` — should throw VIEWER_COUNT_UNAVAILABLE when the snapshot expires while viewer counts are read |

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

테스트 위치의 백엔드 파일은 `backend/src/test/java/com/livestream/broadcast/`, 구현 파일은 `backend/src/main/java/com/livestream/broadcast/` 아래다. 프론트 파일은 `frontend/src/` 아래다.

### AC 1 — Given 음악 둘(7·0명), 공부 하나(3명), 카테고리 없는 방송(10명), When 비로그인 조회, Then 음악(7, 2), 공부(3, 1) 두 줄

✅ 충족
- 테스트: `should return only 음악 with 7 viewers and 2 broadcasts …` (LiveCategoryIntegrationTest.java:92), `should put a category with 6 viewers and 1 broadcast before …` (LiveCategoryServiceTest.java:85)
- 구현: `LiveCategoryService.findLiveCategories()` (LiveCategoryService.java), `findLiveCategoryRows` (BroadcastMapper.xml, `JOIN category`가 카테고리 없는 방송을 뺀다), `SecurityConfig`의 공개 GET 목록
- 근거: 실제 Oracle·Redis와 보안 필터를 거친 세션 없는 요청이 200이고, JSON을 STRICT로 비교해 순서·필드·줄 수를 모두 단언한다. 시청자 수가 방송 수보다 앞서는 것은 6명/1개와 5명/2개로 가른다

### AC 2 — Given 모두 5명인 공부(2개), 음악(1개), 저스트 채팅(1개), When 조회, Then 공부, 저스트 채팅, 음악

✅ 충족
- 테스트: `should order 공부, 저스트 채팅, 음악 …` (LiveCategoryServiceTest.java:96)
- 구현: `POPULARITY` 비교자와 `byCategory`의 `sortOrder` 정렬 (LiveCategoryService.java)
- 근거: 입력을 음악, 저스트 채팅, 공부 순서로 섞어 넣고 `containsExactly`로 순서를 단언한다

### AC 3 — Given 판 뒤에 종료·이동·시작, When 조회, Then 끝난 방송과 새 방송은 빠지고 옮긴 방송은 공부에 더해진다. DB 1번, 시청자 수 한 번에

✅ 충족
- 테스트: `should leave out the ended and the newly started broadcast …` (LiveCategoryIntegrationTest.java:103), `should query the database once and read every viewer count in one batch …` (LiveCategoryServiceTest.java:69)
- 구현: `counts.containsKey` 거르기 (LiveCategoryService.java), `ended_at IS NULL` (BroadcastMapper.xml), `ViewerSnapshot.readSearchCounts`의 `multiGet` 1회 (ViewerSnapshot.java:232)
- 근거: 끝난 방송 20명이 음악에서 빠지고, 옮긴 4명이 공부 2명에 더해져 6명/2개가 된다. 새 방송은 있던 카테고리(음악)와 없던 카테고리(그림) 둘 다로 확인한다. 방송 30개에서 매퍼 호출 1번뿐임을 `verifyNoMoreInteractions`로, 시청자 수 읽기 1번을 `verify`로 확인한다

### AC 4 — Given 살아 있는 판이 없음, When 조회, Then 200, `viewerCount` 없이 방송 수·정해진 순서. Redis 연결 불가면 503 `VIEWER_COUNT_UNAVAILABLE`

⚠️ 부분 충족
- 테스트: `should return 200 without viewerCount …` (LiveCategoryIntegrationTest.java:123), Redis 실패 2개 (LiveCategoryServiceTest.java:121, 131), `should answer 503 with code …` (LiveCategoryControllerTest.java:40)
- 구현: `currentSnapshot().filter(viewerSnapshot::isSearchSnapshotAlive)` (LiveCategoryService.java)
- 충족한 것: 판 번호가 아예 없을 때의 200·필드 생략·순서, Redis 연결 실패와 시간 초과의 503과 코드
- 빠진 것: **`viewers:current`는 남아 있는데 가리키는 판이 없는 경우를 확인하는 테스트가 없다.** `viewers:current`에는 만료가 없으므로(ViewerSnapshot.java 상단 주석) 집계가 2분 넘게 멈췄을 때와, 방송이 0개이다가 첫 방송이 시작했을 때는 모두 이 경우다. PRD V6이 "살아 있는 판이 없으면"의 예로 든 두 상황이다. 지금 테스트는 `CURRENT_KEY`를 지워(LiveCategoryIntegrationTest.java:54) 판 번호 자체가 없는 상태만 만든다
- 잡지 못하는 결함: 구현에서 `.filter(viewerSnapshot::isSearchSnapshotAlive)`를 빼면 `readSearchCounts`가 판이 없다고 503을 던져 AC가 깨진다. 그래도 지금 테스트는 모두 통과한다(테스트 본문을 읽고 판단했다. 변이 검사는 하지 않았다)
- 구현은 코드를 읽은 바로는 맞다. 부족한 것은 테스트다
- 명령과 출력: `grep -rn "CURRENT_KEY\|isSearchSnapshotAlive" backend/src/test` → LiveCategory 테스트에서는 `LiveCategoryIntegrationTest.java:54`(삭제)와 `LiveCategoryServiceTest.java:54`(`willReturn(true)`) 두 줄뿐이다. `willReturn(false)`는 다른 서비스의 테스트(BroadcastSearchServiceTest, BroadcastExploreServiceTest)에만 있다

### AC 5 — Given nginx를 거친 조회, When 1초 안에 같은 주소와 `?x=1`, Then 캐시. 3초 뒤 새 답, 503은 안 담음, `/api/broadcasts`와 안 섞임

✅ 충족
- 테스트: NginxLiveCategoryCacheTest.java:95, 103, 111, 124, 139
- 구현: `location = /api/broadcasts/categories` (infra/nginx/nginx.conf:154)
- 근거: 저장소의 `nginx.conf`를 실제 nginx 컨테이너에 넣어 확인한다. 두 주소 모두 `HIT`, 3초 뒤 `EXPIRED`이고 본문이 바뀐다. 503 다음 요청은 200에 `MISS`나 `EXPIRED`다. 두 주소가 모두 `HIT`일 때 본문이 각자의 주소로 시작한다
- 뺀 경계(1초 직전·직후): nginx의 캐시 시각이 초 단위라 1~2초 사이가 흔들린다는 이유가 성립한다. AC도 3초 뒤를 요구한다

### AC 6 — Given 카테고리 12개, When 메인을 열면, Then 서버 순서로 앞 10개 카드. 누르면 `/lives?categoryId={ID}`. `viewerCount`가 없으면 그 자리만 빈다

✅ 충족
- 테스트: `should show the first 10 categories in server order …` (pages/HomePage.test.tsx:264), `should open the lives filtered by that category …` (:284), `should leave out only the viewer count …` (:293)
- 수동 확인(배치): `## 수동 확인` 결과 1. 1920·1024·360px에서 카드 10장이 1·3·5줄로 모두 보인다. 절차와 결과가 있고 `auto-fill, minmax(9rem, 1fr)`(pages/HomePage.module.css)와 맞는다
- 구현: `categories.slice(0, CATEGORIES_SHOWN)`과 `CategoryCard`의 `Link` (pages/HomePage.tsx)
- 근거: 가짜 응답을 시청자 수 순이 아니게 두어 화면이 다시 정렬하면 실패한다. 카드 10장의 글자를 전부 비교한다
- 뺀 경계(10개·11개): 12개에서 정확히 10개가 나오므로 이유가 성립한다

### AC 7 — Given 카테고리 12개, When 사이드바, Then 앞 3개, "더보기"로 10개. 줄을 누르면 거른 전체 방송, 덮어 연 사이드바가 닫힌다

✅ 충족
- 테스트: components/Sidebar.test.tsx:177(앞 3개), :188(10개), :199(이동과 `onClose`), :217(정확히 3개), :225(4개)
- 구현: `PopularCategories` (components/Sidebar.tsx), `onClose={() => setDrawerOpen(false)}` (layouts/RootLayout.tsx:54)
- 근거: 3개와 4개로 "더보기" 경계를 양쪽에서 확인한다. 줄을 누르면 주소가 `/lives?categoryId=44`가 되고 `onClose`가 1번 불린다. `onClose`가 덮은 사이드바를 닫는 것은 기존 레이아웃 코드에서 확인했다
- 뺀 경계(10개·11개): AC 6과 같은 이유로 성립한다

### AC 8 — Given 메인과 사이드바가 함께 보임, When 열고 새로고침, Then 1번씩만 조회하고 같이 바뀐다. 창을 다시 눌러도 조회 안 함. 빈 안내

✅ 충족
- 테스트: components/useLiveCategories.test.tsx:136(여는 때 1번), :143(누른 때 1번, 두 칸 동시), :187(창 포커스), :179(빈 안내), :211(연달아 눌러도 1번)
- 구현: `useLiveCategories()` (components/useLiveCategories.ts)
- 근거: 실제 `HomePage`와 `Sidebar`를 함께 띄우고 앱처럼 기본 설정의 `QueryClient`를 쓴다. 두 칸의 글자와 호출 횟수를 같이 단언한다. 지연 로딩 경로가 없어(`grep "lazy("` 0건) 실제 앱에서도 두 칸이 함께 붙는다. 수동 확인 3의 조회 횟수(1번, 합계 2번)와도 맞는다

### AC 9 — Given 503이거나 3초 안에 답 없음, When 메인을 열면, Then 두 칸에 안내와 "다시 시도", 인기 LIVE 유지. 전 숫자 유지, 다시 받는 동안 버튼만 막힘, 성공하면 안내 사라짐

✅ 충족
- 테스트: components/useLiveCategories.test.tsx:248(503, 인기 LIVE), :224(2,999ms), :235(3,000ms), :268(전 숫자 유지), :279·:292(다시 받는 동안), :168(성공 뒤)
- 신호 전달: `should request /api/broadcasts/categories with the given abort signal …` (api/broadcasts.test.ts:7)
- 구현: `fetchWithTimeout`과 `failed` 계산 (components/useLiveCategories.ts), `LiveCategoriesError` (components/LiveCategoriesError.tsx)
- 근거: 시간 제한을 양쪽 경계로 확인한다. 다시 받는 동안은 받은 숫자가 있을 때와 없을 때를 나눠 안내 유지, "다시 시도" 비활성, 새로고침 버튼 활성을 단언한다

### AC 10 — Given 데모 채널 4개, When `demo/setup.mjs`, Then 저스트 채팅, 음악, 공부, 저스트 채팅. 손으로 바꾼 뒤 다시 돌려도 같음

✅ 충족 (수동 확인)
- 기록: `## 수동 확인` 결과 2. 절차, 네 채널의 값을 읽은 방법, 둘째를 그림으로 바꾸고 다시 돌린 결과가 있다
- 구현: `DEMO_CATEGORIES`, `demoCategoryIds()`, `categoryIds[(i - 1) % categoryIds.length]` (demo/setup.mjs)
- 근거: 코드가 4번째를 저스트 채팅으로 돌려 쓰고 매번 `PUT /studio/category`로 덮어써 기록과 맞는다. 첫 재실행이 429로 멈춘 것은 확인용 요청에 이어 쉬지 않고 돌린 탓으로 적혀 있고, 몇 초 뒤 통과했다. 이 검증에서 스크립트를 다시 돌리지는 않았다

### AC 11 — Given 로컬 도커와 데모 방송 3개, When 스튜디오에서 카테고리를 바꾸고 10초 뒤 사이드바 새로고침, Then 메인과 사이드바에 바뀐 카테고리

✅ 충족 (수동 확인)
- 기록: `## 수동 확인` 결과 3. 절차, 바꾸기 전후의 순서, 조회 횟수가 있다
- 근거: 화면 대신 API로 바꾼 것은 충분하다고 본다. 이 AC가 보는 것은 바뀐 값이 집계·캐시·두 칸까지 전해지는지이고, 그 구간은 실제 스택과 브라우저로 밟았다. 스튜디오 화면은 이번 변경에 없고 같은 `PUT /api/studio/category`를 부른다(api/categories.ts:14, pages/StudioBroadcastPage.tsx:444). 화면이 그 함수를 부르는 것은 기존 테스트(pages/StudioBroadcastPage.test.tsx:295)가 확인한다
- 결과의 순서(저스트 채팅, 그림, 공부)는 정해진 순서(43, 46, 50)와 맞는다. 확인에 쓴 커밋 1904281과 지금 HEAD의 차이는 이 문서뿐이다. 이 검증에서 다시 재현하지는 않았다

### 요약

```
AC 11개 중 — ✅ 10 / ⚠️ 1 / ❌ 0
```

### 추가 시나리오 제안

AC 4:

```
- [ ] [경계] `GET /api/broadcasts/categories` — should return 200 without viewerCount when viewers:current still points to a snapshot that has no keys
```

`writeSnapshot(Map.of())`로 빈 판을 공개한 뒤 `goLive(MUSIC)`를 하고 조회하면 된다. 방송이 0개이다가 첫 방송이 시작한 상황과 같고, 만료된 판과도 Redis 상태가 같다. 기대값은 `[{"categoryId": 44, "name": "음악", "liveCount": 1}]`이다. 구현이 이미 맞아 보이므로 처음부터 통과할 것으로 예상한다.

### 가짜 테스트

없음.

### 실행한 명령

1. `cat .claude/harness.json` → 설정 확인
2. `git status --short`, `git diff --stat main...HEAD` → 작업 트리 깨끗함, 31개 파일 변경
3. `cat docs/result/scenarios/issue-165.md` → AC 대조표와 수동 확인 기록을 읽음
4. `sed`·`grep`으로 `docs/result/prd/viewer.md`의 V6과 test-scenarios `SKILL.md`의 ② 문단 → 결정과 경계 기준 확인
5. `git diff main...HEAD -- backend/src/main infra demo frontend/src`(테스트·CSS 제외) → 구현 전체를 읽음
6. `cat -n` LiveCategoryControllerTest·LiveCategoryIntegrationTest·LiveCategoryServiceTest·NginxLiveCategoryCacheTest, useLiveCategories.test.tsx, `git diff`로 NginxRateLimitTest·Sidebar·HomePage·broadcasts·formatViewers 테스트와 HomePage.module.css → 테스트 본문을 읽음
7. `cat ViewerSnapshot.java` → `viewers:current`에 만료가 없고, 판이 없으면 `readSearchCounts`가 503을 던지는 것을 확인
8. `grep`으로 카테고리 ID·정해진 순서(V16 마이그레이션), `studio/category`·`updateCategory` 사용처, 테스트 이름과 줄 번호 → 위 근거의 위치 확인
9. `npx vitest run useLiveCategories HomePage Sidebar broadcasts formatViewers` → 6개 파일 64개 통과, 종료 코드 0
10. `docker ps` → 떠 있는 컨테이너 이름만 확인
11. `./gradlew test --rerun --tests "LiveCategory*" --tests "NginxLiveCategoryCacheTest" --tests "NginxRateLimitTest"` → 종료 코드 0. 결과 XML에서 1+3+7+5+19 = 35개, 실패 0, 건너뜀 0
12. `git diff --stat 1904281 HEAD` → 이 문서만 다름
13. `grep`으로 `<Sidebar`·`lazy(` 사용처, `cat -n RootLayout.tsx` → 지연 로딩 없음, `onClose` 연결 확인
14. `grep -rn "CURRENT_KEY\|isSearchSnapshotAlive" backend/src/test` → AC 4의 빈 곳 확인

백엔드 전체 테스트는 이 검증에서도 돌리지 않았다.

### 구현자 이견

이견 없음. AC 4의 제안을 받아 테스트를 더했다(`LiveCategoryIntegrationTest`의 `fallsBackWhenCurrentPointsToMissingSnapshot`). 운영 코드는 바꾸지 않았다. 지금 구현에서 통과했고, `LiveCategoryService`에서 `.filter(viewerSnapshot::isSearchSnapshotAlive)`를 잠깐 빼니 이 테스트만 실패했다(4개 중 1개). 되돌린 뒤 4개 모두 통과했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

백엔드 파일은 `backend/src/main/java/com/livestream/`, 프론트 파일은 `frontend/src/` 아래다.

### 범위 대조

- ✅ 저장 구조 변경 없음 (마이그레이션 없음) — `backend/src/main/resources/db`
- ✅ API 추가 `GET /api/broadcasts/categories` — `broadcast/LiveCategoryController.java`
- ✅ `findLiveCategoryRows` 추가 — `broadcast/BroadcastMapper.java`, `BroadcastMapper.xml`
- ✅ 공개 GET 목록에 경로 추가 — `common/security/SecurityConfig.java`
- ✅ `VIEWER_COUNT_UNAVAILABLE` 추가 — `common/error/ErrorCode.java`
- ✅ `location = /api/broadcasts/categories` 추가 — `infra/nginx/nginx.conf`
- ✅ `fetchLiveCategories` 추가 — `api/broadcasts.ts`
- ✅ 메인 카테고리 칸과 스타일 — `pages/HomePage.tsx`, `pages/HomePage.module.css`
- ✅ 사이드바 인기 카테고리 칸 — `components/Sidebar.tsx`
- ✅ 예시 데이터 삭제, `formatViewers` 이동 — `pages/sampleHome.ts`
- ✅ import 경로 변경 — `components/LiveCard.tsx`
- ✅ 데모 카테고리 넣기 — `demo/setup.mjs`
- ✅ 기존 테스트 기대값 3개 (승인된 `## 기대값이 바뀌는 기존 테스트`) — `pages/HomePage.test.tsx`, `components/Sidebar.test.tsx`
- ✅ 테스트 추가와 준비 코드 변경, 파일 이동 — `NginxRateLimitTest.java`, `HomePage.test.tsx`, `Sidebar.test.tsx`, `sampleHome.test.ts`
- ✅ `ViewerSnapshot`·`ViewerCounter`·`findLiveBroadcasts`를 바꾸지 않음 — `broadcast/`

목록에 있으나 바뀌지 않음:
- 사이드바 스타일(`components/Sidebar.module.css`). 팔로잉 줄이 쓰던 `a.row` 스타일을 그대로 쓴다

### 🟡 1 — 503으로 바꾸면서 원인을 어디에도 남기지 않는다

- 위치: `broadcast/LiveCategoryService.java:52-53`. `catch (… e)`의 `e`를 쓰지 않는다
- 어긋난 규칙: OPERATIONS.md 63행 `[절대]` "서버 원인의 실패(5xx, 외부 의존성 실패, 처리되지 않은 예외)는 ERROR로 남긴다"
- 지금 결과: `GlobalExceptionHandler.handleBusiness`도 로그를 남기지 않고 `BusinessException`에는 원인을 받는 생성자가 없다. 그래서 이 503은 nginx 접근 로그의 상태 코드로만 보이고, 연결 실패인지 시간 초과인지 알 수 없다. 화면과 응답은 맞으므로 🔴가 아니다
- 비교: `BroadcastSearchService.java:133`은 원인을 예외에 넣고, `PointRateLimiter.java:46-49`는 로그를 남긴다. `PaymentService.java:81`은 여기와 같이 원인을 버린다
- 바꿀 방향: 이 catch에서 `log.error`로 원인을 남긴다. `BusinessException`이나 전역 처리기를 고치는 것은 다른 기능까지 바뀌므로 이 이슈에서는 필요 없다

### 🟡 2 — 읽는 도중 판이 만료되면 비로그인 사용자는 503이 아니라 401을 받는다

- 위치: `broadcast/LiveCategoryService.java:45`·`:52`(그대로 내보냄), `broadcast/ViewerSnapshot.java:227`·`:236`(던지는 곳), `common/security/SecurityConfig.java`의 `anyRequest().authenticated()`
- 어긋난 규칙: PRD V6 "Redis 통신 실패나 읽는 도중의 판 만료는 503이다", 이 문서의 `### 에러 케이스` 둘째 줄
- 근거: `GlobalExceptionHandler`에는 `ResponseStatusException` 처리기가 없다. Spring MVC가 `sendError(503)`을 부르면 서블릿 컨테이너가 `/error`로 다시 보낸다(ERROR 디스패치). Spring Boot 3.5.16은 보안 필터를 모든 디스패치에 걸고 Spring Security 6.5.11의 `AuthorizationFilter`는 ERROR 디스패치도 검사한다(두 기본값을 jar에서 확인했다). `/error`는 공개 목록에 없으므로 비로그인이면 `authenticationEntryPoint`가 401 `UNAUTHENTICATED`를 쓴다. 로그인한 사용자는 503을 받는다
- 확인 수준: 코드와 라이브러리 기본값을 읽어 판단했다. 떠 있는 서버로 재현하지는 않았다. 지금 테스트는 서비스가 예외를 그대로 던지는 것까지만 본다(`LiveCategoryServiceTest`의 `passesOnExpiry`)
- 🔴로 두지 않은 이유: 집계가 2분 넘게 멈춰 판이 만료되는 순간에만 나온다. 화면은 상태 코드를 가리지 않아 401이어도 같은 안내와 "다시 시도"를 보인다. nginx는 200만 담아 401이 캐시되지 않고, 저장되는 값도 없다. 틀리는 것은 상태 코드와 본문뿐이다
- 바꿀 방향: 검색 두 API(`/api/search/broadcasts`, `/api/broadcasts/explore`)도 같은 길을 지난다. 한 곳에서 고치려면 전역 처리기에 `ResponseStatusException` 처리를 더하거나 보안 설정에서 ERROR 디스패치를 허용한다. 둘 다 기존 API의 응답을 바꾸므로 이 이슈에서 고칠지, 장부에 남길지 정해야 한다. 고친다면 MockMvc는 ERROR 디스패치를 하지 않으므로 실제 포트를 여는 테스트로 확인한다

### ⚪ 1 — 이미 맺은 Redis 연결이 끊기면 503까지 최대 60초 걸린다

- Redis 명령 제한 시간 설정이 없어 Lettuce 6.6.0 기본값 60초를 쓴다. 연결을 맺은 뒤 Redis가 멈추면 명령이 다시 연결되기를 기다리다가 60초 뒤 시간 초과가 된다(재연결 대기 동작은 실행해 보지 않았다). nginx의 기본 응답 대기도 60초라 503 대신 504가 나갈 수 있다
- 화면은 3초에 끊고 안내를 보이므로 사용자에게 보이는 결과는 맞다. 다만 화면이 끊은 뒤에도 서버의 요청 처리 스레드는 그동안 묶인다
- 이 설정은 이번 변경 전부터 있었고 방송 목록·검색도 같다. 고친다면 `spring.data.redis.timeout`이라 이 이슈의 범위가 아니다

### ⚪ 2 — DB 조회 시간 초과도 `VIEWER_COUNT_UNAVAILABLE`로 바뀐다

- `LiveCategoryService.java`의 try가 `findLiveCategoryRows()`까지 감싼다. `QueryTimeoutException`은 Redis와 DB가 같이 쓰는 Spring 예외라, DB 조회가 시간 초과로 끝나도 "시청자 수를 확인할 수 없습니다"가 된다
- 지금은 DB 문장 제한 시간 설정이 없어 실제로 나올 길을 찾지 못했다. `BroadcastSearchService`도 같은 모양이다. 🟡 1의 로그를 넣으면 원인이 구분된다

### ⚪ 3 — `demo/setup.mjs`를 쉬지 않고 다시 돌리면 429로 멈출 수 있다

- 채널마다 요청이 하나, 실행마다 카테고리 조회가 하나 늘었다. 수동 확인에서 한 번 멈췄고 몇 초 뒤 통과했다
- 중간에 멈추면 앞 채널의 키는 이미 재발급됐는데 `demo/streams.txt`에는 이전 키가 남는다. 이 성질은 전부터 있었고, 다시 돌리면 풀린다
- 손으로 돌리는 데모 준비용이고 실패가 `HTTP 429 RATE_LIMITED`로 드러나므로 기록만 한다

### 요약

🔴 0 / 🟡 2 / ⚪ 3 · 범위 ❌ 0

### 놓치기 쉬운 위험 5개가 코드에서 막혔는지

- 요청 제한 상속 안 됨: 막힘. 새 `location`에 `limit_req zone=api_per_ip burst=40 nodelay`가 있다
- 오프라인에서 멈춤: 막힘. `networkMode: 'always'`
- 다시 받는 동안 안내가 사라짐: 막힘. query-core 5.106.1은 받은 값이 없으면 다시 받을 때 상태를 `pending`으로 되돌린다. `failed`가 `errorUpdateCount`를 같이 본다
- 새로고침 연타: 막힘. `refetch({ cancelRefetch: false })`
- 판 만료 뒤 0명으로 보임: 막힘. `readSearchCounts`가 읽은 뒤 판을 다시 확인한다. 상태 코드 문제는 🟡 2다

### 판단하지 않은 것

- nginx의 새 `location`이 방송 목록 블록과 거의 같은 것: PRD V6이 "#41과 같은 설정"으로 정했다
- 캐시가 빈 순간 진행 중 방송 수만큼 읽는 비용, 겹친 요청이 직전 값을 받는 것: PRD V6 Consequences가 받아들였다
- 메인 카드를 여러 줄로 두는 배치: 사용자가 정했다
- AC 충족 여부: `## AC 검증`의 몫이다
- 공개 경로의 보안과 의존성: `/harness:security-review`의 몫이다
- 이슈 목록에 이름이 없는 새 파일(백엔드 4개, `LiveCategoriesError.module.css`): 목록에 있는 API와 안내 컴포넌트에 딸린 것이다. 이 문서의 `## 범위 확인`과 `## Green 기록`에 적혀 있다

### 실행한 명령

1. `cat .claude/harness.json`, `git status --short`, `git diff main...HEAD --stat` → 설정과 범위 확인. 작업 트리 깨끗함, 31개 파일
2. `git diff main...HEAD -- backend/src/main infra frontend/src demo`(테스트 제외) → 운영 코드 변경을 모두 읽음
3. `sed`로 PRD V6, 이 문서, `docs/conventions.md` 앞 130줄, `docs/result/issues.md`의 #165 → 결정·시그니처·규칙·범위 확인
4. `cat`·`sed`로 `ViewerSnapshot`, `BroadcastListService`, `BroadcastSearchService`, `PointRateLimiter`, `PaymentService`, `GlobalExceptionHandler`, `BusinessException`, `ErrorResponseWriter`, `SecurityConfig`, `application.yml`, `nginx.conf` → 실패 처리 경로와 기존 방식 비교
5. `cat`·`sed`로 `api/client.ts`, `RootLayout.tsx`, `CategoriesPage.tsx`, `Sidebar.tsx`, 관련 CSS → 화면 연결 확인
6. `grep -rn "queryClient\."` 등 → 카테고리 조회를 지우거나 초기화하는 코드 없음(초기화는 `['me']`뿐)
7. `sed`로 `@tanstack/query-core/build/modern/query.js` → 다시 받을 때의 상태 전이 확인
8. `git diff --unified=0 … | grep '^-'`(기존 테스트) → 지워진 단언은 승인된 3개뿐
9. `grep`으로 V16 마이그레이션 → 카테고리 이름·정해진 순서가 코드와 맞음. 넣은 값에서 확인한 순서는 겹치지 않음
10. `grep -rn "DispatcherType\|/error"`, `grep -rn "ResponseStatusException"` → 전역 처리기와 ERROR 디스패치 허용이 없음
11. `javap`로 `AuthorizationFilter`(6.5.11), `SecurityProperties$Filter`(3.5.16), `RedisURI`·`ClientOptions`(lettuce 6.6.0) → `filterErrorDispatch` 기본 true, 디스패치 전부, 명령 제한 60초, 자동 재연결 켜짐
12. `grep`으로 Redis 제한 시간·DB 문장 제한 시간 설정 → 없음
13. `grep`·`sed`로 CORE.md "에러와 로그", OPERATIONS.md 63행 → 🟡 1의 규칙 확인
14. `git diff main...HEAD --stat -- ViewerSnapshot.java ViewerCounter.java db build.gradle.kts package.json` → 변경 없음

테스트는 돌리지 않았고 떠 있는 스택에도 요청하지 않았다.

### 구현자 이견

이견 없음. 🟡 2는 실제 포트를 여는 임시 테스트로 재현했다(서비스가 판 만료 예외를 던지면 비로그인 응답이 `401 UNAUTHENTICATED`). 임시 테스트는 남기지 않았다.

## 리팩터

- 고친 것: `LiveCategoryService.java`의 catch에 `log.error`를 더해 503의 원인을 남긴다(컨벤션 불일치, 코드 리뷰 🟡 1). 응답은 그대로다.
- 포기한 것: 없음
- 손대지 않은 것: 없음. 바뀐 다른 운영 파일도 점검했고 고칠 것이 없었다.
- 테스트: 고친 뒤 `LiveCategory*` 12개 통과

### 결함 수정 (코드 리뷰 🟡 2)

판 만료 예외도 `VIEWER_COUNT_UNAVAILABLE` 503으로 바꾼다. `LiveCategoryServiceTest`의 기대값을 "예외를 그대로 던진다"에서 "`VIEWER_COUNT_UNAVAILABLE`을 던진다"로 바꿨다(사용자 승인). 고치기 전에는 이 테스트만 실패했고(12개 중 1개), 고친 뒤 12개 모두 통과했다. 비로그인 사용자가 이 코드를 503으로 받는 것은 `LiveCategoryControllerTest`가 확인한다.

## 보안 점검

`security-scope`가 `LiveCategoryService.java`(로그), `SecurityConfig.java`(인증), `nginx.conf`(설정)를 짚어 스캔했다. 타입 검사 통과, `npm audit` 0건. Trivy는 예외 대장(`backend/.trivyignore.yaml`)에 없는 취약점 3종 때문에 종료 코드 1이다. 이 브랜치는 의존성을 바꾸지 않았고 `main`도 같은 버전을 쓴다.

🔴 0. 아래 셋은 운영 의존성이지만 취약한 기능을 쓰는 코드가 없어 즉시 수정으로 두지 않았다.

- 🟡 1 — `tomcat-embed-core` 10.1.59의 CVE-2026-118028(critical). 10.1.62에서 고쳐졌다
  - 재작성 규칙(`RewriteValve`)의 `[F]`·`[G]`·`[R]` 플래그 결함이다. `backend/src`와 `infra`에 `RewriteValve`와 재작성 설정이 없다(grep 0건)
  - 고치는 방법: `backend/build.gradle.kts`의 `tomcat.version`과 `gradle.lockfile`을 올린다
- ⚪ CVE-2026-59414(critical) — `spring-boot-autoconfigure`, `spring-boot-actuator-autoconfigure` 3.5.16. Trivy에 3.5 계열의 수정 버전이 없다
  - `EndpointRequest`·`PathRequest`로 만든 보안 규칙이 끝의 `/`를 잘못 다루는 결함이다. 운영 코드는 둘 다 쓰지 않는다. `SecurityConfig`는 경로를 문자열로 적고, 나머지는 모두 로그인을 요구한다
- ⚪ CVE-2026-47889(high) — `spring-web` 6.2.19. Trivy가 알려 주는 수정 버전은 7.0.9뿐이다
  - WebFlux를 Jetty에서 돌릴 때만 해당한다. `gradle.lockfile`에 WebFlux와 Jetty가 없다
- ⚪ 새 공개 API — 응답은 카테고리 이름과 합계뿐이라 회원 정보가 없다. 입력을 받지 않고, 쿼리 문자열로 캐시를 지나칠 수 없으며, IP당 요청 제한이 걸려 있다
- ⚪ 새 로그 — Redis 예외와 스택만 남는다. 회원 정보와 비밀값은 없다. 응답에는 정해진 문구만 나간다
- 비밀값: 바뀐 코드와 `srcGlobs`에서 0건. 커밋된 `.env` 없음. 브라우저에 `console` 출력 추가 없음
- 재스캔: CVE-2026-59414와 CVE-2026-47889를 예외 대장에 등록한 뒤(사용자 승인, 재검토 2027-03-10) Trivy에 남은 것은 🟡 1의 CVE-2026-118028뿐이다

### 전체 검증

세 번째 실행에서 전부 통과했다.

- 앞의 두 번은 백엔드 전체 테스트에서 매번 1271개 중 1개가 실패했다. 실패한 테스트는 서로 다르고, 각각 다른 실행에서는 통과했다. 두 실행 사이에 코드는 바뀌지 않았다.
  - 1회: `PointLedgerReconcilerIntegrationTest`의 `… while 100 donations to one channel are in flight`. 테스트가 무작위로 만든 닉네임이 겹쳤다(`이미 사용 중인 닉네임입니다`). 이 이슈가 건드리지 않은 코드다. 그 파일만 다시 돌려 통과했다.
  - 2회: `NginxLiveCategoryCacheTest`의 `should not store a 503 when Spring fails`. 3초를 기다렸는데 1초짜리 캐시의 200이 왔다. 그 파일만 6번 다시 돌려 모두 통과했다. 도커 가상 머신의 시계가 약 30초마다 2~3초씩 뒤로 가는 것을 쟀다(4분 동안 14번). nginx는 이 시계로 만료를 정하므로, 기다리는 동안 시계가 뒤로 가면 캐시가 남는다. 실패한 순간의 시계는 재지 못했다.
- 2회 실패를 보고 `NginxLiveCategoryCacheTest`를 고쳤다(사용자 승인). 3초 고정 대기를 만료될 때까지 최대 10초 다시 묻기로 바꾸고, 이 location의 캐시 시간이 `200 1s` 하나뿐인지 설정에서 확인하는 테스트를 더했다. 설정을 잠깐 `200 5s`로 바꾸면 새 테스트가, `any 1s`로 바꾸면 새 테스트와 503 테스트가 실패한다. 닉네임 겹침과 다른 nginx 테스트의 고정 대기는 그대로라 가끔 실패할 수 있다.
- 3회: 백엔드 1272개, 프론트 520개 모두 통과(건너뜀 0). lint·빌드·perf lint 통과.
- 전체 검증: {verify} 통과, 코드 지문 fa9dc79ab95aef064aefd4ec137e84b565896d8f

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
- 코드 리뷰 🟡 2: 고침
- 보안 점검 🟡 1: 장부
