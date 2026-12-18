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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-18). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 세 정렬 A-C-B, B-A-C, C-B-A 및 첫 진입 시청자순

✅ 충족
- 테스트: `BroadcastSearchIntegrationTest.java:333` (`threeSorts`), `frontend/src/pages/LivesPage.test.tsx:284`.
- 구현: `BroadcastSearchService.java:32`, `:126`, `frontend/src/pages/LivesPage.tsx:21`, `:115`.
- 근거: 실제 Oracle 방송의 시작 시각과 Redis 판의 3·0·3 시청자 수를 설정하고 세 HTTP 응답의 ID 순서를 각각 명시적으로 단언한다. 화면은 최초 선택값 및 정렬 옵션과 첫 요청 경로를 단언한다. 0명은 판의 유효한 값으로 포함되고 역순에서도 동점 비교 방향은 V2 그대로다.

### AC 2 — 동점 21개를 세 정렬로 20+1, 중복 및 누락 없이 이어 보기

✅ 충족
- 테스트: `BroadcastExploreServiceTest.java:223` (`ties`).
- 구현: `BroadcastSearchService.java:32`, `:144`, `:209`, `ViewerSnapshot.java:273`.
- 근거: 세 정렬 각각 19·20·21개에서 V2 문자열 순위의 명시적인 기대 ID 배열을 단언한다. 21개일 때 마지막 1번만 이어 받고 hasMore=false 및 커서 null을 확인한다. 나머지 두 크기에는 커서가 없다. 구현은 동일한 비교자로 커서 경계를 자르고 정렬한 후 최대 21개를 고른다.

### AC 3 — 카테고리와 태그 유지, 순위 전체 적용, 늦은 응답 무시

✅ 충족
- 테스트: `BroadcastSearchIntegrationTest.java:417` (`combinedSorted`), `frontend/src/pages/LivesPage.test.tsx:307`, `frontend/src/api/broadcastExplore.test.ts:19`.
- 구현: `BroadcastMapper.xml:38`, `:47`, `:55`, `BroadcastSearchService.java:51`, `:144`, `frontend/src/pages/LivesPage.tsx:43`, `:115`, `frontend/src/api/broadcasts.ts:49`.
- 근거: 실제 mapper에서 두 태그와 카테고리를 만족하는 21개 및 더 늦게 시작했으나 태그 또는 카테고리 조건을 어긴 두 방송을 구별한다. 역순 및 최신순 각각 첫 20개와 마지막 1개의 전체 ID 순서를 단언한다. 화면 테스트는 진행 중인 더 보기 응답을 정렬 변경 뒤 완료시키고 새 20개만 남는지, 필터와 UI 선택값을 유지하며 커서를 초기화하는지 확인한다. API 테스트는 두 정렬의 쿼리 문자열에 반복 태그와 카테고리 및 커서가 포함되는지 확인한다.

### AC 4 — 필터 없는 역순·최신순 두 DB 조회 이내, 기본 정렬 복귀 시 기존 첫 페이지

✅ 충족
- 테스트: `BroadcastExploreServiceTest.java:199` (`unfiltered`), `frontend/src/pages/LivesPage.test.tsx:284`.
- 구현: `BroadcastSearchService.java:107`, `:187`, `BroadcastMapper.xml:47`, `:55`, `frontend/src/pages/LivesPage.tsx:48`.
- 근거: 두 정렬 각각 첫 페이지 및 마지막 페이지에 후보·상세 mapper 호출을 각각 1회 확인하고 verifyNoMoreInteractions로 추가 호출을 막는다. mapper SQL은 각 호출당 단일 SELECT이며 태그 포함 상세도 같은 SQL로 조회한다. 화면 테스트는 첫 진입·시청자순 복귀에 인자 없는 fetchBroadcasts만 호출하고, 다른 두 정렬에 explore를 쓰는 것을 호출 배열로 단언한다.

### AC 5 — 이전 판 유지, 만료 시 새 판 첫 페이지로 교체

✅ 충족
- 테스트: `BroadcastExploreServiceTest.java:250` (`oldSnapshot`), `frontend/src/pages/LivesPage.test.tsx:339`, `:259`.
- 구현: `BroadcastSearchService.java:124`, `:137`, `:144`, `frontend/src/pages/broadcastList.ts:15`.
- 근거: 세 정렬마다 새 방송을 추가하고 새 판의 인원 순위를 뒤집은 뒤 판 7의 유효 기간에는 기존의 마지막 방송만 이어 받고 새 판 8 선택 시 전체 첫 20개 순서를 다시 확인한다. 화면은 판 번호 변경 시 누적 목록이 교체되는 것을 단언한다. 만료 경계는 이 이슈의 판 생존 여부이며 실제 TTL 측정은 #41의 기존 책임이다.

### AC 6 — 판 없는 세 정렬, 시청자 수 숨김, 복구 시 첫 페이지 교체

✅ 충족
- 테스트: `BroadcastExploreServiceTest.java:277` (`fallbackSorts`), `:301` 부근 (`fallbackLatestTie`), `frontend/src/pages/LivesPage.test.tsx:339`.
- 구현: `BroadcastSearchService.java:38`, `:120`, `:169`, `BroadcastListItem.java:10`, `frontend/src/pages/LivesPage.tsx:144`, `frontend/src/components/LiveCard.tsx:50`, `frontend/src/pages/broadcastList.ts:15`.
- 근거: 21개 시작 시각을 서로 다르게 정하고 두 인원 정렬은 오름차순, 최신순은 내림차순 ID 배열로 첫 20개 및 마지막 1개를 단언한다. 양쪽 페이지의 모든 시청자 수가 null이고 복구 시 판 7의 첫 20개 및 null이 아닌 인원을 확인한다. 백엔드 null은 JSON에서 생략되며 카드도 undefined 시 인원 표기를 생략한다. 화면에서 null 판에서 판 8로 바뀔 때 목록 교체도 확인한다. 최신순 시각 동점의 숫자 ID 오름차순도 따로 검증한다.

### AC 7 — 더 보기 Redis 실패 후 같은 조건·커서로 재시도하고 한 번만 추가

✅ 충족
- 테스트: `BroadcastExploreServiceTest.java:312` (`retry`), `frontend/src/pages/LivesPage.test.tsx:356`.
- 구현: `BroadcastSearchService.java:132`, `frontend/src/pages/LivesPage.tsx:36`, `:48`, `:57`, `:163`, `frontend/src/pages/broadcastList.ts:21`.
- 근거: 두 정렬에 RedisConnectionFailureException을 주입해 503을 확인하고 같은 커서로 다시 호출해 마지막 항목·판 번호·hasMore=false를 단언한다. 화면에서 실패 후 기존 카드가 보존되고 재시도 요청 인자가 실패한 요청과 동일하며 두 카드만 남고 더 보기 버튼이 없어지는지 확인한다. 이전 페이지 상태는 실패 시 변경하지 않고 로딩 중 버튼을 비활성화한다.

### 요약

AC 7개 중 — ✅ 7 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. mapper 및 Redis mock은 외부 입력과 호출 관찰용이며 결과의 순서, 커서 경계 및 화면 동작은 구현을 통해 단언한다. 이번 검증은 테스트 본문 및 구현 경로의 독립 검토이며 테스트 재실행과 변이 검사는 수행하지 않았다. Green 실행 기록은 시나리오 문서의 기존 기록을 확인했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인.
2. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-151.md` → AC 대조표 7개, 시나리오 15개 및 Green 기록 확인.
3. `rg -n '^## |GitHub 이슈의 AC' C:\tdd-harness\skills\test-scenarios\SKILL.md; git diff --stat main...HEAD; rg -n ... backend frontend/src` → 경계 절 위치, 변경 파일 8개, 관련 클래스와 테스트 검색.
4. `Get-Content -Encoding UTF8 C:\tdd-harness\skills\test-scenarios\SKILL.md | Select-Object -Skip 158 -First 59` → 경계 및 AC 대조 기준 확인.
5. `git diff --unified=5 main...HEAD -- backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java` → 비교자, 정렬별 커서, 폴백 분기 확인.
6. `git diff --unified=4 main...HEAD -- backend/src/test/java/com/livestream/broadcast/BroadcastExploreServiceTest.java` → 페이지 크기·판 변경·폴백·503 검증 본문 확인.
7. `git diff --unified=3 main...HEAD -- backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java` → 실제 HTTP 및 mapper 정렬·필터 단언 확인.
8. `git diff --unified=3 main...HEAD -- frontend/src/pages/LivesPage.test.tsx` → 화면 요청·필터·응답 순서·복구·재시도 단언 확인.
9. `Get-Content -Encoding UTF8 frontend/src/pages/LivesPage.tsx` (줄 번호 표시) → 기존 경로 분기, 요청 취소, 화면 정렬 및 재시도 구현 확인.
10. `rg -n 'RankPosition>|Comparator<StartCursor>|exploreBroadcasts\(|private BroadcastSearchPage search|chooseSnapshot|byRank\(|byStart\(|private BroadcastSearchPage page|private static Cursor parseCursor|findLiveExplore(Candidates|Rows)|rankMember\(|mergeBroadcastPage|nextBroadcastRequest|viewers !=|viewers ===|@DisplayName\("should (use at most|follow V2|continue the old|hide counts|return 503|choose the first|return A C B)|it\(\x27should (default to viewer|retain filters|replace accumulated|retain cards|send ascending)' backend/src frontend/src` → 근거 줄 번호 확인.
11. `Get-Content -Encoding UTF8`으로 `BroadcastMapper.xml` 첫 90줄, `broadcastList.ts`, `LiveCard.tsx` 첫 65줄, `BroadcastSearchService.java` 135~207줄 → SQL 조회와 카드 표시·병합, 판 및 커서 구현 확인.
12. `rg -n 'record BroadcastListItem|JsonInclude|viewerCount|hide.*(count|viewer)|without.*(count|viewer)' ...` 및 `Get-Content -Encoding UTF8 frontend/src/api/broadcastExplore.test.ts | Select-Object -First 45`, `Get-Content -Encoding UTF8 .../ViewerSnapshot.java | Select-Object -Skip 260 -First 22`, `rg -n 'V2|V5' docs/result/prd/viewer.md` → JSON null 생략, API 직렬화 테스트, 실제 V2 순위 표현, PRD 위치 확인.
13. `Get-Content -Encoding UTF8 docs/result/prd/viewer.md | Select-Object -Skip 132 -First 19`, `Get-Content -Encoding UTF8 frontend/src/api/broadcasts.ts | Select-Object -Skip 48 -First 23`, `rg -n 'isSearchSnapshotAlive|readSearchCounts|viewerCount.*doesNotExist|should.*(snapshot|판).*' ...` → V5 결정, 요청 경로 및 판 읽기 위치 확인.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-19). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 기존 조건 조회 API의 정렬값 추가, 판 및 커서 처리 확장 — `backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java`
- ✅ 기존 조건 조회 서비스·통합 테스트 확장 — `backend/src/test/java/com/livestream/broadcast/BroadcastExploreServiceTest.java`, `backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java`
- ✅ 승인된 기존 테스트 기대값 보정. 기존 badSort에서 새로 지원하는 VIEWERS_ASC·LATEST의 400 기대만 제거하고 빈 값·미지원 값의 400 INVALID_INPUT 기대를 유지함 — `backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java:324`
- ✅ API 타입의 정렬값 확장 및 직렬화 테스트 — `frontend/src/api/broadcasts.ts`, `frontend/src/api/broadcastExplore.test.ts`
- ✅ 전체 방송 화면의 정렬 선택·조건 조회 분기 및 테스트 — `frontend/src/pages/LivesPage.tsx`, `frontend/src/pages/LivesPage.test.tsx`
- ✅ 저장 구조 변경 없음. 기존 판 생성·Redis 키·잠금·집계 회차·nginx 캐시 변경 없음 — 전체 diff

목록에 있으나 바뀌지 않음:

- BroadcastExploreController.java는 기존의 단일 sort 매개변수 검사 및 서비스 위임을 그대로 재사용한다.
- LivesPage.module.css는 기존 필터 영역과 공용 폼 입력 스타일을 재사용한다.

### 리뷰 근거

- 정렬과 다음 페이지 경계에 동일한 comparator를 적용한다. 시청자역순의 동률은 V2 순위 값 역순이며 최신순의 폴백은 시작 시각만 역전하고 ID는 오름차순으로 유지한다. (`BroadcastSearchService.java:32-41, 149-163, 172-184`)
- 최신순 커서를 발급할 때 비교에 쓰는 시작 시각·순위 값을 함께 기록하고 파싱 시 두 값의 관계를 검증한다. 정렬 및 정규화된 조건이 다른 커서는 접두사 검사에서 거부한다. (`BroadcastSearchService.java:71-78, 161-163, 214-248`)
- 기존 판의 조회 및 만료 확인을 재사용하고 Redis 연결 실패·시간 초과는 503으로 전달한다. 상세 조회 결과가 줄어도 다음 커서는 상세 조회 전에 고른 후보를 기반으로 만든다. (`BroadcastSearchService.java:107-166, 187-198`, `ViewerSnapshot.java:223-246`)
- 화면은 조건 변경 시 누적 페이지와 요청 위치를 초기화하고 이전 effect를 정리할 때 abort한다. 응답 성공·실패 처리 모두 signal의 상태를 검사하며, 더 보기 실패 시 이전 페이지를 유지한다. (`LivesPage.tsx:36-63, 115-122, 158-167`)
- V5 A의 기존 후보·상세 조회 경로를 재사용하며 HTTP 입력 처리는 기존 컨트롤러, 정렬 및 조회 규칙은 서비스에 남는다. 공용 폼 스타일을 재사용한다.

**요약** — 🔴 0 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

**판단하지 않은 것**

- AC 충족과 테스트의 시나리오별 단언 충분성은 AC 검증 범위다. 기존 테스트의 삭제·수정된 줄만 범위 대조 대상으로 확인했다.
- 보안과 의존성 감사, 비밀값은 보안 점검 범위다.
- #150 및 그 이전의 운영 코드 결함은 이번 변경의 리뷰 범위 밖이다. 호출 관계 확인에 필요한 기존 구현만 읽었다.
- 브라우저 실제 화면 및 테스트 실행 결과는 리뷰에서 재실행하지 않았다.

**실행한 명령 목록**

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 절차 확인.
2. `Get-Content -Encoding UTF8 .claude/harness.json` — 리뷰 대상 경로·문서 확인.
3. `git diff main...HEAD --stat` — 변경 8개 파일 확인. 운영 코드 3개, 기존 테스트 4개 및 시나리오 문서 1개.
4. `rg -n '^## |^### ' docs/result/scenarios/issue-151.md docs/result/prd/viewer.md docs/conventions.md` — 필요한 절 위치 확인.
5. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-151.md | Select-Object -Skip 9 -First 53` — 시그니처와 정렬·커서 계약 확인.
6. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-151.md | Select-Object -Skip 120 -First 9` — 위험 4개 확인.
7. `Get-Content -Encoding UTF8 docs/result/prd/viewer.md | Select-Object -Skip 75 -First 92` — V2~V5 적용 결정 확인.
8. `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -First 95` — 트래픽 장치·계층 규칙 확인.
9. `git diff main...HEAD -- backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java` — 정렬·커서 변경 확인.
10. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastSearchService.java | ForEach-Object { '{0,4}: {1}' -f (++$n), $_ }` — 서비스 전체 흐름과 줄 위치 확인.
11. `git diff main...HEAD -- frontend/src/pages/LivesPage.tsx` — 정렬 UI 및 요청 변경 확인.
12. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/LivesPage.tsx | ForEach-Object { '{0,4}: {1}' -f (++$n), $_ }` — 조건 변경·effect·더 보기 흐름 확인.
13. `git diff main...HEAD -- frontend/src/api/broadcasts.ts` — API 타입 변경 확인.
14. `$n=0; Get-Content -Encoding UTF8 frontend/src/api/broadcasts.ts | ForEach-Object { '{0,4}: {1}' -f (++$n), $_ }` — 정렬 및 커서 직렬화 확인.
15. `git diff --diff-filter=M main...HEAD -- backend/src/test frontend/src | Select-String '^diff --git|^@@|^-[^-]'` — 기존 테스트 삭제·변경 줄 확인.
16. `rg -n 'rankMember|readSearchCounts|isSearchSnapshotAlive|currentSnapshot' backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java` — 기존 판 연동 메서드 위치 확인.
17. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java | Select-Object -Skip 209 -First 76` — 판 유지 및 순위 값 생성 방식 확인.
18. `Get-Content -Encoding UTF8 frontend/src/pages/broadcastList.ts` — 기존 페이지 병합 동작 확인.
19. `Get-Content -Encoding UTF8 frontend/src/pages/LivesPage.module.css` — 기존 필터 레이아웃 확인.
20. `git diff --diff-filter=M main...HEAD -- backend/src/test/java/com/livestream/broadcast/BroadcastSearchIntegrationTest.java | Select-Object -First 67` — 새 정렬 허용에 따른 기존 오류 테스트 변경의 범위 확인.
21. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastExploreController.java | ForEach-Object { '{0,4}: {1}' -f (++$n), $_ }` — 기존 매개변수 중복 검증 확인.
22. `rg -n '^## |^### |전체 방송|필터|정렬' docs/design.md` — 공용 스타일 규칙 위치 확인.
23. `Get-Content -Encoding UTF8 docs/design.md | Select-Object -Skip 37 -First 39` — 공용 입력 스타일 재사용 규칙 확인.
24. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-151.md | Select-Object -Skip 146 -First 12` — 기존 테스트 기대값 보정 승인 기록 확인.
25. `Get-Date -Format yyyy-MM-dd` — 기록 날짜 확인.


## 리팩터

- 점검 파일: BroadcastSearchService.java, broadcasts.ts, LivesPage.tsx.
- 점검 기준: 중복, 네이밍, 단일 책임, 복잡도, 컨벤션. 정렬별 비교기는 기존 비교 기준을 유지하고 페이지 경계와 정렬에서 공유한다. API 정렬 타입과 화면 선택값도 일치한다.
- 리팩토링 대상 없음. 코드 리뷰 🟡 없음. 고친 것·포기한 것 없음.
- 테스트: Green 기준선 15개 시나리오, 방송 패키지 349개 및 프론트 관련 351개 통과. 소스 변경 없음으로 영향 테스트 재실행 생략.

## 보안 점검

- 🔴 즉시 수정 필요 0건. 백엔드 compileJava·compileTestJava, 프론트 tsc -b 종료 코드 0.
- 🟡 권장 수정 0건.
- ⚪ 무시 가능: backend/.trivyignore.yaml의 기존 CVE 예외 6건(3건 초과). 2027-03-10 재검토 예정이며 Spring MVC XSLT/SSE·Spring Web HTML 오류 렌더링·Log4j JSON 직렬화 미사용 4건, Testcontainers 전용 commons-compress 2건의 근거 및 해소 조건을 대장에서 관리한다. npm audit 0건, Trivy 0건(기존 예외 적용), 감사 종료 코드 0.
- 비밀값 패턴 및 알려진 접두사 확인, .env 추가·변경 및 커밋 대조에서 발견 없음. 클라이언트 비밀값 접두사, 운영 코드 개인정보 로그 추가, 인증·쿠키 관련 변경 없음. perf의 로그는 기존 측정 출력이다.
- BroadcastExploreController.java:20 및 BroadcastSearchService.java:51,209에서 중복 매개변수·정렬·조건·커서를 검사한다. BroadcastMapper.xml:38-69에서 SQL 매개변수 바인딩을 사용한다. Redis 통신 실패는 메시지 없는 503으로 매핑하고 잘못된 입력은 GlobalExceptionHandler.java:17에서 정해진 오류 응답으로 처리한다.
- 전체 검증: {verify} 통과, 코드 지문 85e5c5b7e9ca7677ab3d723390e0e5daa040f012. 백엔드 build 통과(1224개, 실패·오류·skip 0), 프론트 lint·build 통과 및 Vitest 46개 파일 472개 통과, perf lint 위반 0(허용 목록 12). 기존 OverlayTtsPage/MyPointsPage React lint 경고 3개와 Vite 청크 크기 경고가 출력되었으나 검증 종료 코드 0.
