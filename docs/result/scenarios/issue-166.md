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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

줄 번호는 `frontend/src/pages/CategoriesPage.test.tsx`(테스트)와 `frontend/src/pages/CategoriesPage.tsx`(구현) 기준이다. 변이 검사는 지정이 없어 하지 않았다. 브라우저로 보지 않았다.

### AC 1 — Given 52개 중 음악·공부만 방송 중, When 화면을 열면, Then 둘이 숫자와 함께 먼저, 나머지 50개는 이름만. 누르면 거른 전체 방송

✅ 충족
- 테스트: `should list the live categories in server order ...` (138), `should link all 52 categories ...` (145), `should shorten the viewers and group the live count ...` (171)
- 구현: 방송 중인 줄 37-41, 나머지 42-48, 링크 65, 숫자 69-74
- 근거: 52줄 전체의 글자와 순서를 `toEqual`로 비교한다. 가짜 이름 목록은 공부가 음악보다 앞이고 ID가 역순이라, 정해진 순서·ID 순서를 그대로 쓴 구현은 실패한다. 링크도 52개 전부 비교한다. 링크를 받는 쪽은 `LivesPage.tsx:28`이 주소의 `categoryId`를 읽고 `LivesPage.test.tsx:404`가 거른 채 열리는 것을 확인한다. 52·7·2·3·1은 예시값

### AC 2 — Given 받은 숫자가 없고 한쪽만 옴, When 기다리면, Then 둘 다 올 때까지 제목만, 오면 한 번에 그림

✅ 충족
- 테스트: 숫자 대기 180, 213, 367 / 이름 대기 191, 201
- 구현: `ready` 조건 21, 그린 적 기억 17·22
- 근거: 대기 중 `document.body.textContent`가 `카테고리`뿐인지 본다. 먼저 온 쪽이 실제로 응답했는지도 `toHaveResolvedTimes(1)`로 확인하므로 둘 다 안 온 상태로 통과하지 않는다. 숫자가 온 뒤 52줄 전체가 인기순이다

### AC 3 — Given 전에 받은 숫자가 있음, When 다시 들어오면, Then 그 순서로 바로 그리고 새 숫자로 바꿈

✅ 충족
- 테스트: `should draw the previous order right away and replace it ...` (156)
- 구현: `live !== undefined`면 바로 그림 21, 화면에 붙을 때마다 다시 받음 `frontend/src/components/useLiveCategories.ts:33`
- 근거: 같은 `QueryClient`로 다시 그린 직후 시간을 흘리지 않고 이전 순서를 단언하고, 응답 전(900ms)에는 그대로, 응답 뒤(1,100ms)에는 새 순서와 숫자로 바뀐 것을 단언한다

### AC 4 — Given 숫자만 503이거나 3초 무응답, When 화면을 열면, Then 위에 안내와 다시 시도, 52개 이름. 다시 받는 동안 이름 유지, 성공하면 인기순

✅ 충족
- 테스트: 503 267, 3초 279, 2,999ms 257, 다시 받는 동안 291, 성공 304
- 구현: 안내 34, 이름 42-48, 시간 제한 `frontend/src/components/useLiveCategories.ts:4,16-24`
- 근거: 안내 문구, 누를 수 있는 버튼, 이름 52줄, 링크 52개, 안내가 목록보다 앞인지를 단언한다. 시간 경계는 2,999ms에 온 응답은 숫자를 보이고, 답이 없으면 2,999ms까지 제목만이다가 3,009ms에 안내가 나오는 것으로 양쪽을 확인한다. 시간 제한은 목이 아닌 실제 훅을 탄다. 목은 끊는 신호를 받아야만 실패한다

### AC 5 — Given 이름 실패, 숫자는 옴, When 화면을 열면, Then 이름 안내와 다시 시도만. 둘 다 실패면 같이 다시 받음

✅ 충족
- 테스트: 326, 345, 354 (숫자가 왔으면 이름만 다시 받음 334)
- 구현: 이름 안내 51-58, `retry` 26-29
- 근거: 화면 전체 글자가 제목·이름 안내·버튼 하나와 정확히 같은지 단언한다. 둘 다 실패한 뒤 한 번 누르면 두 조회가 각각 2회째 불리고 인기순 목록이 나온다

### AC 6 — Given `viewerCount` 없는 응답, When 화면을 열면, Then 서버 순서로 먼저, 방송 수만. 방송 중이 없으면 52개 이름만

✅ 충족
- 테스트: 231, 241(0명), 248(방송 없음)
- 구현: `viewerCount !== undefined`일 때만 시청자 수 71, 방송 수 72
- 근거: `음악라이브 2개`처럼 줄 글자 전체를 비교해 시청자 수 자리가 비어 있음을 확인한다. 값 0은 `0명`으로 보여 없음과 0을 가른다. 빈 배열은 응답이 온 것을 확인한 뒤 이름 52줄과 안내 없음을 단언한다

### 요약

```
AC 6개 중 — ✅ 6 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

없음. API 함수 둘만 목이고 `useLiveCategories`·`LiveCategoriesError`·`formatViewers`는 실제 코드를 탄다. 기대값은 상수 글자다.

### 실행한 명령 목록

1. `cat .claude/harness.json` → 설정 확인
2. `gh issue view 166` → AC 6개, 프롬프트의 본문과 같음
3. `cat docs/result/scenarios/issue-166.md`, `grep -n "V6" -A22 docs/result/prd/viewer.md` → AC 대조표와 V6 결정 확인
4. `cat -n`으로 `CategoriesPage.tsx`, `CategoriesPage.test.tsx`, `useLiveCategories.ts`, `LiveCategoriesError.tsx`, `formatViewers.ts`, `api/categories.ts` → 본문과 구현 읽음
5. `npx vitest run CategoriesPage.test.tsx --reporter=verbose` → 24개 통과, 실패 0
6. `git diff main...HEAD -- frontend/src/pages/CategoriesPage.test.tsx | grep '^-'` → 지워진 줄은 import·렌더 도우미·`afterEach`뿐, 기존 단언 변경 없음
7. `git diff --stat main...HEAD` → 이슈가 허용한 화면 파일 3개와 이 문서만 바뀜
8. `sed`·`grep`으로 `LivesPage.tsx`, `LivesPage.test.tsx` → `categoryId`를 주소에서 읽음, 거른 채 열리는 테스트 404줄
9. `npx tsc -b` → 오류 없음
10. `npx eslint src/pages/CategoriesPage.tsx` → 이 저장소에 eslint 설정 파일이 없어 실행되지 않음. 판정에 쓰지 않음
11. `grep -rnE "CategoriesPage|LivesPage" src` → 라우터 연결 확인

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

읽어서만 봤다. 테스트를 돌리지 않았고 브라우저로 보지 않았다.

### 범위 대조
- ✅ `CategoriesPage.tsx` 수정 — frontend/src/pages/CategoriesPage.tsx
- ✅ `CategoriesPage.module.css` 수정 — frontend/src/pages/CategoriesPage.module.css
- ✅ `CategoriesPage.test.tsx` 수정(숫자 조회의 가짜 응답과 새 테스트 추가. 지운 줄은 import, `renderPage`의 인자, `afterEach`뿐이고 기존 단언은 그대로) — frontend/src/pages/CategoriesPage.test.tsx
- ✅ `useLiveCategories`, `LiveCategoriesError`, `formatViewers` 가져다 쓰기(고치지 않음) — frontend/src/pages/CategoriesPage.tsx

새 저장 구조, 새 API, 바뀐 응답, `infra/nginx/nginx.conf` 변경은 없다. 멈춤 조건에 걸린 것도 없다.

목록에 있으나 바뀌지 않음:
- 없음

### 🔴

없음

### 🟡

없음

### ⚪ 1 — 오프라인에서 이름 안내의 "다시 시도"를 누르면 연결될 때까지 제목만 남는다
- 위치: `frontend/src/pages/CategoriesPage.tsx:15`, `:27`
- 입력과 결과: 이름 조회가 실패한 화면에서 네트워크가 끊긴 채 "다시 시도"를 누른다 → 이름 조회는 `networkMode` 기본값이라 보내지지 않고 멈춘 `pending`이 되어 안내와 버튼이 사라진다. 다시 연결되면 저절로 이어서 받는다
- ⚪인 이유: 이번 변경 전에도 같았고, 연결되면 스스로 풀리며, 저장되는 값이 없다. PRD V6은 이름 조회에 시간 제한을 두지 않는다고만 정했고 오프라인은 정하지 않았다

### ⚪ 2 — "라이브 N개" 표기가 메인 카드와 한 줄씩 겹친다
- 위치: `frontend/src/pages/CategoriesPage.tsx:72`, `frontend/src/pages/HomePage.tsx`의 `CategoryCard`
- ⚪인 이유: 식 한 줄이고 두 곳의 태그와 스타일이 다르다. 함수로 뽑아도 얻는 것이 적다

### 놓치기 쉬운 위험 확인

| 위험 | 코드에서 막혔는가 |
| --- | --- |
| 다른 화면에서 숫자가 실패한 뒤 들어오면 순서가 바뀐다 | 막힘. 화면이 붙는 첫 렌더부터 `fetching`이 `true`이고(query-core의 낙관적 결과) `drawn`이 `false`라 `ready`가 `false`다(`CategoriesPage.tsx:21`) |
| 둘 다 실패하면 안내가 두 벌 나온다 | 막힘. 숫자 안내는 `ready`일 때만 그리고, `ready`는 이름이 성공해야 `true`다(`:21`, `:34`) |
| 0명과 집계 멈춤을 섞는다 | 막힘. `!== undefined`로 가른다(`:71`) |
| "다시 시도"를 연달아 눌러 요청이 겹친다 | 막힘. 숫자는 버튼을 끄고 진행 중인 요청에 합류한다. 이름은 누르는 즉시 `pending`이 되어 버튼이 사라진다 |

### 요약

`🔴 0 / 🟡 0 / ⚪ 2 · 범위 ❌ 0`

### 판단하지 않은 것

- AC 충족 여부 — `harness:ac-verifier`의 몫
- 비밀값, 의존성 취약점 — `/harness:security-review`의 몫
- 실제 화면의 줄바꿈과 카드 높이 — 브라우저로 보지 않았다. CSS는 정해진 변수만 쓰는지까지만 봤다
- `useLiveCategories`, `LiveCategoriesError`, 서버 응답 — #165의 코드라 이번 diff 밖이다. 이 화면이 맞게 쓰는지만 봤다
- 이전 숫자가 있을 때 새 숫자나 안내가 와서 목록이 움직이는 것 — PRD V6이 정한 동작이다

### 실행한 명령 목록

1. `git status --short`, `git log --oneline main..HEAD`, `git diff main...HEAD --stat`, `--name-status` → 화면 파일 3개와 이 문서만 바뀜
2. `cat .claude/harness.json`, `grep srcGlobs` → `frontend/src`가 운영 코드 범위
3. `gh issue view 166` → 건드리는 것과 멈춤 조건이 프롬프트와 같음
4. `git diff main...HEAD -- CategoriesPage.tsx CategoriesPage.module.css`, `cat` → 운영 코드 전체를 읽음
5. `cat useLiveCategories.ts LiveCategoriesError.tsx LiveCategoriesError.module.css categories.ts formatViewers.ts`, `grep broadcasts.ts` → 훅의 `failed`·`fetching` 의미와 응답 타입 확인
6. `sed`로 PRD viewer V6, `docs/conventions.md`의 트래픽 경로·프론트 절, `docs/design.md` 2~5절 → 어긋난 곳 없음
7. `git diff --diff-filter=M main...HEAD -- CategoriesPage.test.tsx | grep '^-'` → 지운 단언 없음
8. `sed`로 `HomePage.tsx`, `Sidebar.tsx` → 같은 훅을 쓰는 방식과 표기 비교(⚪ 2)
9. `grep "new QueryClient"`, `grep "'categories'"` → 기본 옵션을 바꾼 곳 없음, 같은 키를 쓰는 곳은 `StudioBroadcastPage.tsx` 하나
10. `grep`으로 `node_modules/@tanstack/query-core`(5.106.1)의 `fetchState`, `_optimisticResults`, `shouldFetchOnMount` → 받은 값 없이 다시 받으면 `pending`으로 돌아가고, 붙는 첫 렌더부터 받는 중으로 나옴. 오프라인이면 `paused`(⚪ 1)
11. `grep`으로 `global.css` → 새 CSS가 쓴 변수 4개가 모두 있음
12. `grep`으로 `docs/result/yellow-ledger.md` → 카테고리 관련 항목 없음

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

- 스캔 생략 — security-scope: 해당 파일 없음
- 전체 검증: 백엔드 빌드와 테스트 1279개(실패 0, 건너뜀 0), 프론트엔드 린트·빌드·테스트 542개, perf lint가 통과했다. 이번 변경과 무관한 기존 린트 경고 3개와 번들 크기 경고가 출력됐다.
- 전체 검증: {verify} 통과, 코드 지문 b5cf6a2401384878e35be22991063ee45400226b
