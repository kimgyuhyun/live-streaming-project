# 이슈 #151 — 전체 방송을 시청자순·시청자역순·최신순으로 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/151
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- V2의 판(같은 집계 회차의 시청자 수와 순위)을 재사용한다. V5 A에 따라 조건과 정렬을 전체 후보에 적용하고 20개씩 반환한다. 페이지당 DB 조회는 최대 2회다.
- 시청자순은 인원 내림차순, 역순은 인원 오름차순이며 동수면 V2 순위 값 내림차순으로 고른다. 최신순은 시작 시각 내림차순 뒤 V2 순위 값 내림차순이다.
- 커서(직전 페이지에서 고른 마지막 후보 위치)는 정렬, 정규화한 필터, 판 번호 및 비교값을 담는다. 최신순의 비교값은 시작 시각과 V2 순위 값이다. 판이 없으면 시청자 수를 숨기고 시작 시각 오름차순(최신순만 내림차순), 방송 ID 숫자 오름차순으로 이어 본다. 판 만료·복구 시 첫 페이지로 교체한다.

### 타입

```java
// BroadcastSearchService
BroadcastSearchPage exploreBroadcasts(BroadcastExploreRequest request)

// BroadcastExploreController
BroadcastSearchPage explore(@RequestParam MultiValueMap<String, String> params)

record BroadcastExploreRequest(String categoryId, List<String> tags, String sort, String cursor) {}
record BroadcastExploreFilter(Long categoryId, List<String> tags, String sort) {}
```

공개 GET `/api/broadcasts/explore`의 sort는 VIEWERS_DESC(기본), VIEWERS_ASC, LATEST다. 기존 응답 BroadcastSearchPage(snapshot, items, hasMore, nextCursor)를 유지한다.

```ts
type BroadcastSort = 'VIEWERS_DESC' | 'VIEWERS_ASC' | 'LATEST'
type BroadcastExploreRequest = {
  categoryId?: number
  tags: string[]
  sort?: BroadcastSort
  cursor?: string | null
}
function fetchBroadcastExplore(request: BroadcastExploreRequest, signal?: AbortSignal): Promise<BroadcastSearchPage>
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 지원하지 않는 정렬, 다른 정렬의 커서, 필터 없는 시청자순으로 explore 요청 | BusinessException(INVALID_INPUT) | 400 |
| Redis 연결 실패·시간 초과 | ResponseStatusException | 503 |

### 컴포넌트 Props (화면 부품에 전달하는 값)

```ts
LivesPage(): ReactElement
```

기존 필터 영역에 정렬 선택 상자를 둔다. 필터 없는 시청자순은 기존 fetchBroadcasts, 나머지는 fetchBroadcastExplore를 사용한다. 조건 변경 시 첫 페이지부터 시작하고 이전 응답을 무시한다.

### 이 이슈에서 만들지 않는 것

조건별 판 저장, 신규 부하 측정, 헤더 검색의 정렬 변경.

## 범위 확인

저장 구조 변경 없음. 기존 explore API와 조건 조회 서비스·커서 처리 및 테스트, api/broadcasts.ts, LivesPage와 스타일·테스트를 확장한다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `explore` — should return A C B then B A C then C B A when each sort is requested for three broadcasts with counts three zero three
- [x] [정상] `exploreBroadcasts` — should choose the first twenty of all matching candidates with category and tags retained when changing to ascending or latest order
- [x] [정상] `exploreBroadcasts` — should use at most two database reads per page when ascending or latest order has no filters
- [x] [정상] `LivesPage` — should default to viewer order and use explore only for ascending and latest then return to the original list first page when switching unfiltered sorts
- [x] [정상] `fetchBroadcastExplore` — should send ascending or latest sort with filters and cursor when requesting another page

### 경계

- [x] [경계] `exploreBroadcasts` — should follow V2 tie order without duplicates or omissions when each sort paginates nineteen twenty or twenty one equal candidates
- [x] [경계] `exploreBroadcasts` — should continue the old snapshot order excluding newcomers and restart on the new snapshot when the old snapshot expires for each sort
- [x] [경계] `exploreBroadcasts` — should hide counts and paginate twenty plus one in start order for each sort then restart when a snapshot recovers
- [x] [경계] `exploreBroadcasts` — should preserve numeric ID tie order without a snapshot when latest pagination crosses equal start times
- [x] [경계] `LivesPage` — should retain filters reset the cursor and ignore late pages when sort changes during load more
- [x] [경계] `LivesPage` — should replace accumulated cards when a sorted continuation returns a different snapshot including recovery from fallback

### 예외

- [x] [예외] `exploreBroadcasts` — should return 503 and allow the same cursor to succeed when Redis fails during ascending or latest continuation
- [x] [예외] `LivesPage` — should retain cards and append a successful page once when retrying ascending or latest pagination with the same filters and cursor
- [x] [예외] `explore` — should reject a cursor from another sort or malformed latest cursor when requesting sorted pagination
- [x] [예외] `explore` — should return 400 INVALID_INPUT when sort is empty or unsupported

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [정상] `fetchBroadcastExplore` — should send ascending or latest sort with filters and cursor when requesting another page | `frontend/src/api/broadcasts.ts:51` (sort 직렬화는 이미 구현, TS 타입 확장 필요) | #150 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. A-C-B, B-A-C, C-B-A 및 첫 진입 시청자순 | 테스트 | A C B then B A C then C B A / default to viewer order (0명 경계 포함, 3명은 예시값) |
| 2. 세 정렬 동점 21개를 20+1, 중복·누락 없음 | 테스트 | follow V2 tie order without duplicates or omissions (19·20·21개 경계) |
| 3. 카테고리·태그 유지, 일치 21개 전체 정렬, 과거 응답 무시 | 테스트 | choose the first twenty of all matching candidates / retain filters reset the cursor and ignore late pages / send ascending or latest sort with filters and cursor |
| 4. 필터 없는 역순·최신순 DB 조회 최대 2회, 시청자순 복귀 시 기존 경로 | 테스트 | use at most two database reads per page / default to viewer order and use explore only for ascending and latest |
| 5. 이전 판 유지 및 만료 시 교체 | 테스트 | continue the old snapshot order excluding newcomers and restart / replace accumulated cards when a sorted continuation returns a different snapshot. 만료 경계는 판의 존재 여부로 판정하며 실제 2분 TTL(키 만료 시간)은 #41 ViewerCountIntegrationTest에서 검사하므로 이번 이슈에서 시간 측정은 중복하지 않는다. |
| 6. 판 없음 세 정렬 20+1, 인원 숨김, 복구 시 교체 | 테스트 | hide counts and paginate twenty plus one / replace accumulated cards when a sorted continuation returns a different snapshot |
| 7. 역순·최신순 Redis 실패 재시도 같은 조건 및 커서, 한 번만 추가 | 테스트 | return 503 and allow the same cursor to succeed / retain cards and append a successful page once |

**커버리지: AC 7개 / 시나리오 15개 / 미커버 0개 / 테스트 아닌 확인 0개**

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 정렬이 다른 커서 또는 잘못된 최신순 커서를 받으면 누락·중복 발생 | 시나리오 | [예외] `explore` — should reject a cursor from another sort or malformed latest cursor when requesting sorted pagination |
| 판 없는 최신순에서 시작 시각과 ID를 모두 역전하여 동점 순서를 틀림 | 시나리오 | [경계] `exploreBroadcasts` — should preserve numeric ID tie order without a snapshot when latest pagination crosses equal start times |
| 필터 없는 시청자순이 기존 캐시 경로를 우회 | 시나리오 및 기존 검사 | AC4 화면 테스트 및 #150 BroadcastSearchIntegrationTest의 emptyFilters |
| 정렬 매개변수 중복 또는 지원하지 않는 값 | 이미 막힘 | `BroadcastExploreController.java:20`, `BroadcastSearchService.java:44`. 지원 목록을 확장하고 잘못된 정렬 값은 기존 badSort의 단언으로 계속 검사한다. |

## Red 기록

- 백엔드: 종료 코드 1, 50개 중 신규 9개 실패 (미지원 정렬 INVALID_INPUT 또는 HTTP 200 기대에 400).
- 프론트: 종료 코드 1, 22개 중 신규 4개 실패 (정렬 선택 상자 없음).

### 기존 구현으로 통과

- `should send ascending or latest sort with filters and cursor when requesting another page` — `frontend/src/api/broadcasts.ts:51`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

### 동작 변경에 따른 기존 테스트 보정

- 승인 후 기존 badSort의 지원하지 않는 값 목록에서 VIEWERS_ASC와 LATEST만 제외하고 이름을 실제 검증 범위와 맞췄다. 빈 값과 미지원 값의 400 INVALID_INPUT 단언은 그대로이며, 신규 두 값은 세 정렬 정상 응답 시나리오에서 확인한다. 최초 Red에서 이 기존 테스트는 통과했다.

## Green 기록

- 15개 시나리오 모두 통과. 백엔드 방송 패키지 전체 349개, 프론트 pages·api 33개 파일 351개 테스트 통과.
- TypeScript 타입 검사 통과. Green에서 보정 커밋 이후 테스트 변경 없음. 커버리지 명령 미설정으로 수치 측정 생략.
- 첫 Green 실행의 #150 기존 정렬 오류 테스트 1개는 신규 정렬 허용으로 인해 실패했다. 승인된 테스트 기대값 보정 커밋 뒤 재검증했다.
