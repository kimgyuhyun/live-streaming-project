# 이슈 #166 — 카테고리 목록에서 방송 중인 카테고리를 먼저 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/166
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- V6: 이름 조회와 숫자 조회(카테고리별 시청자 수·방송 수)를 동시에 보낸다. 전에 받은 숫자가 없으면 숫자 조회가 끝난 뒤 목록을 그린다. 이름이 오기 전에는 숫자가 오거나 실패해도 제목만 보인다. 이름이 실패하면 화면 전체를 이름 안내로 보인다.

### 타입

새 함수·타입·API는 없다. 아래를 그대로 쓴다.

```ts
// components/useLiveCategories.ts (#165)
function useLiveCategories(): { categories: LiveCategory[] | undefined; failed: boolean; fetching: boolean; refresh: () => void }
// components/LiveCategoriesError.tsx (#165)
function LiveCategoriesError(props: { fetching: boolean; onRetry: () => void }): ReactElement
// pages/formatViewers.ts (#165)
function formatViewers(n: number): string
```

### 화면 상태

위에서부터 먼저 맞는 것을 그린다.

| 이름 | 숫자 | 화면 |
| --- | --- | --- |
| 실패 | 무엇이든 | "카테고리를 불러오지 못했습니다."와 "다시 시도" 하나 |
| 아직 안 옴 | 무엇이든 | 제목만 |
| 옴 | 받은 값 있음 | 방송 중인 카테고리(서버 순서) + 나머지 이름. 마지막 조회가 실패했으면 위에 숫자 안내 |
| 옴 | 받은 값 없음, 받는 중, 이 화면에 목록을 그린 적 없음 | 제목만 |
| 옴 | 받은 값 없음, 받는 중, 이 화면에 목록을 그린 적 있음 | 숫자 안내(버튼은 누를 수 없음) + 이름 |
| 옴 | 받은 값 없음, 실패로 끝남 | 숫자 안내 + 이름 |

- `failed`는 받은 값 없이 다시 받는 동안에도 `true`라서, 메인에서 실패한 뒤 들어온 경우(처음 그리기 전)와 이 화면에서 다시 시도한 경우(이름이 이미 보임)를 가르지 못한다. 화면이 "목록을 그린 적 있는지"를 기억해 가른다. 훅은 고치지 않는다.
- 방송 중인 카테고리는 서버가 준 순서를 그대로 쓴다. 나머지는 이름 목록에서 `categoryId`가 같은 것을 뺀 것이다.
- 이름 안내의 "다시 시도"는 이름을 다시 받고, 숫자도 실패했으면 `refresh`를 같이 부른다.

### 에러 케이스

새 에러 코드는 없다.

| 상황 | 화면 |
| --- | --- |
| 숫자 조회 503 또는 3초 무응답 | "카테고리 숫자를 불러오지 못했습니다" + "다시 시도" |
| 이름 조회 실패 | "카테고리를 불러오지 못했습니다." + "다시 시도" |

### 컴포넌트 Props

`CategoriesPage`는 Props가 없다.

### 이 이슈에서 만들지 않는 것

- 이름 조회의 시간 제한, 화면의 자동 갱신(V6)

## 범위 확인

| 쓰는 것 | 이슈의 "건드리는 것" |
| --- | --- |
| `GET /api/categories`, `GET /api/broadcasts/categories` 읽기 | 있음 |
| `useLiveCategories`, `LiveCategoriesError`, `formatViewers` 가져다 쓰기 | 있음 |
| `CategoriesPage.tsx`, `CategoriesPage.module.css`, `CategoriesPage.test.tsx` 수정 | 있음 |

목록 밖: 없음. 멈춤 조건에 걸리는 것: 없음.

---

## 테스트 시나리오

### 정상

- [x] [정상] `CategoriesPage` — should list the live categories in server order with viewers and live counts and then the other 50 by name only when two of 52 categories are live
- [x] [정상] `CategoriesPage` — should link all 52 categories to the lives of that category when two of them are live
- [x] [정상] `CategoriesPage` — should draw the previous order right away and replace it when new numbers arrive after the page is opened again
- [x] [정상] `CategoriesPage` — should shorten the viewers and group the live count when the numbers are large

### 경계

- [x] [경계] `CategoriesPage` — should show only the title until the numbers arrive when the names arrived first
- [x] [경계] `CategoriesPage` — should show only the title until the names arrive when the numbers arrived first
- [x] [경계] `CategoriesPage` — should show only the title until the names arrive when the numbers failed first
- [x] [경계] `CategoriesPage` — should show only the title until the numbers arrive when the page is opened again after the numbers failed
- [x] [경계] `CategoriesPage` — should list the live categories first with only live counts when viewerCount is missing
- [x] [경계] `CategoriesPage` — should show 0명 when viewerCount is 0
- [x] [경계] `CategoriesPage` — should show only the 52 names when no category is live
- [x] [경계] `CategoriesPage` — should show the numbers when they arrive at 2,999 ms

### 예외

- [x] [예외] `CategoriesPage` — should show the notice above the 52 linked names when the numbers fail with 503
- [x] [예외] `CategoriesPage` — should show the notice and the 52 names when the numbers do not arrive in 3,000 ms
- [x] [예외] `CategoriesPage` — should keep the names and the notice and disable 다시 시도 when the numbers are requested again
- [x] [예외] `CategoriesPage` — should show the live categories first and remove the notice when the numbers retry succeeds
- [x] [예외] `CategoriesPage` — should keep the previous numbers and add the notice when new numbers fail after the page is opened again
- [x] [예외] `CategoriesPage` — should show only the names failure when the names fail and the numbers arrive
- [x] [예외] `CategoriesPage` — should request only the names again when 다시 시도 is clicked and the numbers had arrived
- [x] [예외] `CategoriesPage` — should show one failure and one 다시 시도 when both requests fail
- [x] [예외] `CategoriesPage` — should request the names and the numbers once more each when 다시 시도 is clicked after both failed
- [x] [예외] `CategoriesPage` — should show only the title until the numbers arrive when the names arrive first after both are retried

---

## 기존 구현으로 이미 동작하는 시나리오

없음

---

## 기대값이 바뀌는 기존 테스트

없음 (`CategoriesPage.test.tsx`에 숫자 조회의 가짜 응답만 더한다. 이슈가 예외로 허용한 것이다)

---

## AC 대조

시나리오는 모두 `CategoriesPage`의 것이다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 방송 중인 둘이 숫자와 함께 먼저, 나머지 50개는 이름만, 누르면 거른 전체 방송 | 테스트 | 순서·숫자·이름만: `should list the live categories in server order with viewers and live counts and then the other 50 by name only when two of 52 categories are live`<br>이동: `should link all 52 categories to the lives of that category when two of them are live`<br>표기: `should shorten the viewers and group the live count when the numbers are large`<br>52·7·2·3·1은 예시값 |
| 2. 숫자를 기다렸다 한 번에 그림. 숫자가 먼저 와도 이름까지 제목만 | 테스트 | 숫자 대기: `should show only the title until the numbers arrive when the names arrived first`, `… when the page is opened again after the numbers failed`, `… when the names arrive first after both are retried`<br>이름 대기: `should show only the title until the names arrive when the numbers arrived first`, `… when the numbers failed first` |
| 3. 전에 받은 순서로 바로 그리고 새 숫자로 바꿈 | 테스트 | `should draw the previous order right away and replace it when new numbers arrive after the page is opened again` |
| 4. 숫자만 503·3초 무응답이면 안내 + 이름, 다시 받는 동안 이름 유지, 성공하면 인기순 | 테스트 | 503·위치·이동: `should show the notice above the 52 linked names when the numbers fail with 503`<br>3초: `should show the notice and the 52 names when the numbers do not arrive in 3,000 ms`, `should show the numbers when they arrive at 2,999 ms`<br>다시 받는 동안: `should keep the names and the notice and disable 다시 시도 when the numbers are requested again`<br>성공: `should show the live categories first and remove the notice when the numbers retry succeeds` |
| 5. 이름 실패면 이름 안내만. 둘 다 실패면 같이 다시 받음 | 테스트 | `should show only the names failure when the names fail and the numbers arrive`, `should show one failure and one 다시 시도 when both requests fail`, `should request the names and the numbers once more each when 다시 시도 is clicked after both failed` |
| 6. `viewerCount` 없으면 서버 순서로 방송 수만. 방송 중이 없으면 이름만 | 테스트 | `should list the live categories first with only live counts when viewerCount is missing`, `should show 0명 when viewerCount is 0`, `should show only the 52 names when no category is live` |

AC에 없지만 PRD V6에 있어 더한 것: `should keep the previous numbers and add the notice when new numbers fail after the page is opened again`, `should request only the names again when 다시 시도 is clicked and the numbers had arrived`.

**커버리지:** AC 6개 / 시나리오 22개 / 미커버 0개 / 테스트 아닌 확인 0개

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 다른 화면에서 숫자가 실패한 뒤 들어오면 이름이 먼저 나왔다가 순서가 바뀌어 다른 카테고리를 누른다 | 시나리오 | [경계] `CategoriesPage` — should show only the title until the numbers arrive when the page is opened again after the numbers failed |
| 둘 다 실패하면 안내와 버튼이 두 벌 나온다 | 시나리오 | [예외] `CategoriesPage` — should show one failure and one 다시 시도 when both requests fail |
| 시청자 0명과 집계 멈춤을 섞어 0명 방송의 시청자 수가 사라진다 | 시나리오 | [경계] `CategoriesPage` — should show 0명 when viewerCount is 0 |
| "다시 시도"를 연달아 눌러 요청이 겹친다 | 이미 막힘 | `frontend/src/components/LiveCategoriesError.tsx:9`(받는 동안 버튼을 끈다), `frontend/src/components/useLiveCategories.ts:51` |

---

## Red 기록

`CategoriesPage.test.tsx` 24개 중 이번 이슈의 22개가 모두 실패했고 기존 2개는 통과했다. 새 시그니처가 없어 stub은 만들지 않았다. 실패는 모두 화면·호출 횟수 단언이나, 아직 없는 "다시 시도" 버튼을 찾는 데서 났다.

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음
