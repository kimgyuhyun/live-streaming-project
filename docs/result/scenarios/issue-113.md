# 이슈 #113 — 스튜디오에서 방송 카테고리를 고르고, 채널 페이지와 방송 목록에서 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/113
> PRD: `docs/result/prd/channel.md`, `docs/result/prd/viewer.md` V2
> 상태: 보안 점검 완료

## 시그니처

### 관련 ADR

채널에 방송 제목을 두는 결정과 같은 방식으로 카테고리를 채널에 저장한다. 채널과 방송 목록의 기존 쿼리에 `LEFT JOIN category`를 붙인다. viewer V2의 판과 시작순 조회 모두 진행 중인 방송을 카테고리 유무에 관계없이 돌려준다. 쓰기 요청은 스튜디오 약관과 역할 검사를 따른다.

### 백엔드

| 대상 | 시그니처 |
| --- | --- |
| 카테고리 | `Category(long id, String name)`, `CategoryMapper.findAll(): List<Category>`, `CategoryMapper.findById(long id): Optional<Category>` |
| 공개 목록 | `GET /api/categories` → `List<Category>`, `sort_order` 순 |
| 스튜디오 저장 | `PUT /api/studio/category`의 `UpdateCategoryRequest(Long categoryId)` → `ChannelResponse` |
| 서비스·매퍼 | `ChannelService.updateCategory(long memberId, UpdateCategoryRequest request): ChannelResponse`, `ChannelMapper.updateCategory(long id, Long categoryId): void` |
| 응답 | `ChannelResponse.category()`와 `BroadcastListItem.category()`는 `Category` 또는 `null` |

V16이 `category`와 52개 seed, nullable `channel.category_id`를 만든다. 이전 마이그레이션은 그대로 사용한다.

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 존재하지 않는 id | `CATEGORY_NOT_FOUND` | 400 |
| 필드 누락 | `INVALID_INPUT` | 400 |
| 미로그인 | `UNAUTHENTICATED` | 401 |
| 일반 회원 | `FORBIDDEN` | 403 |
| 스튜디오 약관 미동의 | `STUDIO_TERMS_NOT_AGREED` | 403 |
| 내 채널 없음 | `CHANNEL_NOT_FOUND` | 404 |

### 프론트

- `Category = { id: number; name: string }`, `fetchCategories(): Promise<Category[]>`, `updateCategory(categoryId: number | null): Promise<ChannelResponse>`
- `ChannelResponse.category`와 `BroadcastItem.category`는 `Category | null`이다. `BroadcastInfo`에 저장된 값을 넘기고 `LiveCardData`는 선택적 `category`를 받는다.
- 스튜디오에서 목록을 읽고 부분 일치로 거른다. 선택과 지우기는 같은 저장 API를 호출한다.

## 테스트 시나리오

### 정상

- [x] [정상] `GET /api/categories` — should return all 52 seeded categories in display order without login
- [x] [정상] `PUT /api/studio/category` — should save the selected category and return it on the next studio channel read
- [x] [정상] `PUT /api/studio/category` — should update only the signed-in streamer's channel
- [x] [정상] `GET /api/channels/{id}` — should return the category object for a categorized channel and null for an uncategorized channel
- [x] [정상] `GET /api/broadcasts` — should return both broadcasts and their categories when a viewer snapshot is live
- [x] [정상] `GET /api/broadcasts` — should return both broadcasts and their categories in start order when no snapshot is live
- [x] [정상] `StudioBroadcastPage` — should filter categories by substring, save the chosen category and show it after reload
- [x] [정상] `ChannelPage` — should show the chosen category next to the broadcast title and omit it when unset
- [x] [정상] `HomePage` — should show the chosen category on its popular live card and omit it from an uncategorized card

### 경계

- [x] [경계] `PUT /api/studio/category` — should clear the saved category when categoryId is explicitly null
- [x] [경계] `StudioBroadcastPage` — should list all categories in display order for empty input and ignore letter case when filtering
- [x] [경계] `StudioBroadcastPage` — should clear the category on X and show an empty field

### 예외

- [x] [예외] `PUT /api/studio/category` — should reject an unknown category ID and preserve the previous category
- [x] [예외] `PUT /api/studio/category` — should reject a missing categoryId without clearing the previous category
- [x] [예외] `PUT /api/studio/category` — should answer 401 when the caller is not logged in
- [x] [예외] `PUT /api/studio/category` — should answer 403 when the caller is a regular member

### 리뷰 후 추가

- [x] [예외] `PUT /api/studio/category` — should reject a fractional category ID without replacing the saved category
- [x] [예외] `PUT /api/studio/category` — should reject an empty string category ID without clearing the saved category

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 근거 |
| --- | --- | --- |
| [예외] `PUT /api/studio/category` — should answer 401 when the caller is not logged in | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45`, `:63` | 스튜디오 경로 검사 |
| [예외] `PUT /api/studio/category` — should answer 403 when the caller is a regular member | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47`, `:63` | 스튜디오 경로 검사 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 비로그인 목록 52개, 순서와 응답 형태 | 테스트 | 공개 목록에서 52개 이름의 전체 순서, 고유 숫자 id, 객체의 필드를 비교 |
| 2. 스트리머 저장 후 내 채널 카테고리 | 테스트 | 선택 저장 응답과 후속 스튜디오 조회의 id·이름을 비교 |
| 3. 명시적 null 저장 | 테스트 | 카테고리를 저장한 뒤 null로 지우고 후속 조회에서 확인 |
| 4. 없는 id 400 및 이전 값 유지 | 테스트 | 기존 카테고리가 있을 때 없는 id를 보내고 오류 코드와 후속 조회 확인 |
| 5. 미로그인 401 | 테스트 | 쿠키 없이 카테고리 변경 요청 |
| 6. 일반 회원 403 | 테스트 | 일반 회원의 실제 로그인 쿠키로 변경 요청 |
| 7. A의 요청은 B를 바꾸지 않음 | 테스트 | A·B의 저장값을 각각 읽어 A만 변경되고 B는 같은지 확인 |
| 8. 공개 채널에 객체 또는 null | 테스트 | 카테고리가 있는 채널과 없는 채널로 요청해 필드의 모양 확인 |
| 9. 두 목록 경로 모두 객체 또는 null | 테스트 | 판이 있을 때와 없을 때 각각 두 방송의 순서와 카테고리 응답 확인 |
| 10. 기존 채널이 있는 Compose DB 업그레이드 | 수동 확인 | 격리 Compose DB에서 V15로 채널을 만든 뒤 V16을 적용하고 기존 채널 응답의 null 확인. 결과는 아래 절에 기록 |
| 11. 입력, 선택, 저장 및 재진입 | 테스트 | 스튜디오 검색과 선택 후 저장값을 다시 읽는 화면 흐름 및 빈 검색의 전체 순서·대소문자 무시 확인 |
| 12. X로 지우기 | 테스트 | 기존 선택을 지우고 저장값과 빈 입력 확인 |
| 13. 채널 제목 옆과 인기 LIVE 카드에 표시 | 테스트 | 선택된 채널·카드에 이름을 표시하고 미선택 채널·카드에서 생략 |

**커버리지:** AC 13개 / 시나리오 18개 / 미커버 0개 / 수동 확인 1개

id는 목록의 원소인지로 판정한다. 숫자 크기에 따른 임곗값은 없다. 필드 누락과 명시적 null의 경계는 각각 검증한다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 실수로 `{}`를 보내 기존 선택이 지워짐 | 시나리오 | 누락은 400이며 기존 값 유지 |
| 카테고리 없는 방송이 조인 결과에서 누락됨 | 시나리오 | 순위 판 및 시작순 목록에서 모두 확인 |
| 약관 미동의 스트리머가 쓰기 요청을 보냄 | 이미 막힘 | `/api/studio/**`의 기존 약관 검사 |

## Compose 업그레이드 수동 확인

별도 Compose 프로젝트 `live-streaming-issue113-verify`에서 저장소의 Oracle 23.26.4·Redis 이미지와 격리된 볼륨을 사용했다. `main`(`1ba0739`) 앱에서 V1~V15를 적용하고 스트리머의 채널을 추가했다. 채널 1의 이름은 `Legacy113`, 제목은 `BeforeV16`이었다.

같은 DB에서 이번 이슈의 앱을 띄웠다. Flyway 로그가 현재 버전 15와 V16 적용 성공을 기록했다. `GET /api/channels/1`은 HTTP 200과 함께 같은 id·이름·제목, 명시적 `"category":null`을 반환했다. 비로그인 `GET /api/categories`는 52개를 반환했고 첫 항목은 리그 오브 레전드, 끝 항목은 기타였다.

## Red 기록

백엔드 11개 중 새 동작 9개 실패. 공개 목록은 200 대신 401, 저장은 200 대신 404, 방송 목록은 명시적 JSON null 대신 필드가 누락됐다. 프론트 새 동작 5개는 선택지, 저장된 이름 또는 표시할 이름을 찾지 못해 실패했다.

### 기존 구현으로 통과

- `should answer 401 when the caller is not logged in` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45`, `:63`
- `should answer 403 when the caller is a regular member` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47`, `:63`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## Green 기록

- 백엔드 카테고리 변경 및 인접 테스트 121개 통과. 프론트엔드 스튜디오·채널·홈 및 채널·목록 응답을 쓰는 테스트 98개 통과. TypeScript 검사 통과.
- 기존 테스트 데이터에 카테고리 필드만 채웠다. 서비스 생성자와 매퍼 테스트 대역도 시그니처를 맞췄다. 기존 동작의 기대값은 모두 유지했다.
- 하네스에 커버리지 명령이 설정돼 있지 않다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-04). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 비로그인 카테고리 목록 52개와 응답 형태

✅ 충족
- 테스트: `ChannelIntegrationTest.java:146`의 쿠키 없는 요청은 200, 객체별 두 필드, 고유한 정수 ID, 52개 이름의 전체 순서를 단언한다.
- 구현: `SecurityConfig.java:61`이 GET을 공개하고 `CategoryController.java:16`, `CategoryMapper.xml:5`가 DB의 `sort_order` 순으로 id·name을 읽는다.

### AC 2 — 스트리머 카테고리 저장 및 내 채널 재조회

✅ 충족
- 테스트: `ChannelIntegrationTest.java:195`에서 id 1의 저장 응답과 별도의 스튜디오 채널 조회 결과를 모두 확인한다.
- 구현: `ChannelController.java:45`에서 로그인 회원 식별자로 `ChannelService.java:54`를 부른다. `ChannelMapper.xml:53`·`:69`가 회원 채널 조회·저장을 처리한다.

### AC 3 — 명시적 null로 카테고리 해제

✅ 충족
- 테스트: `ChannelIntegrationTest.java:209`에서 먼저 선택을 저장하고 명시적 null을 전송한 뒤 재조회에서 JSON null을 단언한다.
- 구현: `ChannelService.java:57`의 null 분기가 Oracle의 nullable 열에 값을 쓰고, `ChannelMapper.xml:6`의 매핑이 조인 결과에 ID가 없을 때 null로 읽는다.

### AC 4 — 없는 ID는 400이고 기존 선택 유지

✅ 충족
- 테스트: `ChannelIntegrationTest.java:219`에서 400, `CATEGORY_NOT_FOUND`, 기존 id 유지까지 단언한다.
- 구현: `ChannelService.java:58`에서 조회 결과가 없으면 update 이전에 예외를 던진다. `ErrorCode.java:25`가 400에 대응한다. `ChannelIntegrationTest.java:231`은 필드 누락도 별도로 검증한다.

### AC 5 — 로그인하지 않은 요청은 401

✅ 충족
- 테스트: `ChannelIntegrationTest.java:181`의 요청 도우미에 null 쿠키를 넘기는 `:243`에서 401과 `UNAUTHENTICATED`를 함께 단언한다. 허용된 Origin과 유효한 body를 보내 요청 경로의 미인증 처리를 검증한다.
- 구현: `SecurityConfig.java:44`·`:63`의 기존 스튜디오 경로 규칙을 사용한다. Red 통과가 사전에 선언된 기존 보안 동작과 일치한다.

### AC 6 — 일반 회원 요청은 403

✅ 충족
- 테스트: `ChannelIntegrationTest.java:251`에서 일반 회원을 가입시킨 뒤 그 계정의 로그인 쿠키로 요청하여 403과 `FORBIDDEN`을 함께 단언한다.
- 구현: `SecurityConfig.java:46`·`:63`의 기존 역할 검사와 거절 응답을 사용한다. 테스트가 확인한 오류 코드로 약관 검사나 누락된 세션으로 인한 실패와 구분할 수 있다.

### AC 7 — 채널 A의 저장으로 채널 B가 바뀌지 않음

✅ 충족
- 테스트: `ChannelIntegrationTest.java:262`에서 B에 id 2를 저장하고 A에 id 1을 저장한 뒤 두 채널을 각각 조회한다.
- 구현: `ChannelController.java:45`·`ChannelService.java:54`가 세션의 회원 ID로 소유 채널을 찾고 `ChannelMapper.xml:69`가 해당 채널 ID만 갱신한다.

### AC 8 — 공개 채널 조회가 객체 또는 null 반환

✅ 충족
- 테스트: `ChannelIntegrationTest.java:275`에서 카테고리 있는 채널의 id·name과 없는 채널의 명시적 null을 공개 경로에서 확인한다.
- 구현: `ChannelMapper.xml:46`의 기존 조회가 `LEFT JOIN category`를 사용하고 `ChannelService.java:81`에서 결과를 응답에 담는다.

### AC 9 — 판 유무에 관계없이 방송 두 개와 각 카테고리 반환

✅ 충족
- 테스트: `BroadcastListIntegrationTest.java:216`·`:234`에서 유효한 순위 판과 판 없는 시작순 경로를 각각 호출한다. 두 방송의 순서와 인덱스별 id, 정확한 카테고리 객체 또는 JSON null을 비교한다(`:204`).
- 구현: `BroadcastMapper.xml:21`·`:33`의 두 기존 조회가 `LEFT JOIN category`를 사용한다. `BroadcastListService.java:54`·`:64`·`:71`에서 각 경로의 행을 응답으로 바꾼다.

### AC 10 — 채워진 Compose DB에 V16 적용

✅ 충족 (수동 기록 근거)
- 근거: 이 문서 `:104`의 격리 Compose 검증에서 V15의 채널을 만든 후 같은 DB에 V16을 적용했다. Flyway 성공과 기존 채널의 HTTP 200, 동일한 id·이름·제목, 명시적 `"category":null`이 기록됐다.
- 구현: `V16__add_broadcast_category.sql:9`가 기본값 없이 nullable FK 열을 추가한다. `ChannelMapper.xml:46`의 LEFT JOIN으로 기존 행도 읽을 수 있다. 검증자는 Compose 업그레이드를 재실행하지 않았다.

### AC 11 — 검색·선택 후 다시 진입하면 저장된 이름 표시

✅ 충족
- 테스트: `StudioBroadcastPage.test.tsx:104`에서 “리그”를 입력해 후보를 클릭하고 저장 ID 및 재마운트 후 표시를 확인한다. `:123`은 빈 입력의 순서, 대소문자를 무시한 부분 검색, 목록 호출 한 번을 확인한다. 실제 저장과 후속 GET은 AC 2의 통합 테스트로 검증돼 있다.
- 구현: `StudioBroadcastPage.tsx:57`·`:354`가 채널 응답에서 선택을 읽고 목록을 한 번 가져와 이름 부분 문자열을 비교한다. `:417`의 선택이 `api/categories.ts:13`의 PUT을 부른다.

### AC 12 — X 버튼으로 선택 제거

✅ 충족
- 테스트: `StudioBroadcastPage.test.tsx:138`에서 선택이 채워진 화면의 지우기 버튼을 클릭해 빈 입력과 정확히 한 번의 null 저장 호출을 확인한다. 실제 null 저장과 후속 GET은 AC 3의 통합 테스트에서 확인한다.
- 구현: `StudioBroadcastPage.tsx:400`의 X 버튼이 null mutation을 부르고 `:361`에서 결과를 화면의 채널 데이터에 반영한다.

### AC 13 — 채널 제목 옆과 인기 LIVE 카드에 선택한 카테고리만 표시

✅ 충족
- 테스트: `ChannelPage.test.tsx:81`에서 방송 제목의 부모 안에 카테고리가 있는지 검사하고 미선택 응답에서는 표시가 없는지 확인한다. `HomePage.test.tsx:56`은 두 카드 각각의 범위에서 표시 여부를 확인한다.
- 구현: `ChannelPage.tsx:83`에서 제목 옆에 조건부로 표시하고 `HomePage.tsx:63`이 목록의 값을 전달하여 `LiveCard.tsx:37`에서 선택된 이름만 렌더링한다.

### 이슈 범위 및 자율 루프 중단 조건

- V16이 추가한 저장 구조는 `category`와 `channel.category_id`다. 앞서 적용된 마이그레이션은 diff에 없다. 신규 엔드포인트는 카테고리 공개 목록과 스튜디오 카테고리 저장이다.
- 공개·스튜디오 채널 조회와 순위 판·시작순 방송 목록의 카테고리 이름은 기존 SQL의 LEFT JOIN에서 읽는다. `CategoryMapper.findById`는 저장할 ID의 유효성을 확인하는 PUT 경로에서만 호출된다. `ViewerCounter`, `ViewerSnapshot`, nginx 설정과 Redis 키에는 변경이 없다.
- 기존 테스트 변경은 추가된 category 필드와 생성자·매퍼 테스트 대역 시그니처를 맞춘 것이다. 기존 동작의 기대값 변경은 발견되지 않았다. 중단 조건에 해당하는 변경은 없다.

### 요약

AC 13개 중 — ✅ 13 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

없음. 프론트 테스트는 API 값뿐 아니라 선택·재마운트·카드별 DOM과 저장 호출을 검증한다. 백엔드 저장 검증은 후속 읽기를 포함한다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/ac-verifier.md`, `Get-Content -Raw docs/result/scenarios/issue-113.md`, `git diff --name-status main...163dfc8` → 검증 절차, 시나리오 16개, 수동 확인 기록 및 변경 경로 확인.
2. `rg -n 'scenariosDir|issuesDoc' .claude/harness.json` 및 `Get-Content docs/result/issues.md`의 414–482행 확인 → 하네스 경로, 인수 조건 13개, 중단 조건 세 가지 대조.
3. `rg -n -A 23`으로 `ChannelIntegrationTest.java`·`BroadcastListIntegrationTest.java`의 시나리오 이름 검색 → 실제 HTTP·보안 응답·카테고리 객체·후속 조회 단언 확인.
4. `rg -n -A 35`로 `frontend/src/pages` 테스트의 카테고리 시나리오 검색 및 화면·API 소스에서 카테고리 경로 검색 → 플로우, 필터링, 카드와 채널 페이지의 DOM 단언 확인.
5. `git diff -U0 85c56f5...163dfc8 -- backend/src/test frontend/src` 및 보안 설정·매퍼·서비스에서 카테고리와 경로 검색 → 기존 기대값과 쓰기 권한, 조회 분기 대조.
6. `git diff --name-status main...163dfc8 -- backend/src/main/resources/db/migration infra` 및 채널·방송 매퍼 diff 확인 → V16만 추가, 조회는 기존 SELECT에 LEFT JOIN.
7. `git diff --name-only main...163dfc8 | Select-String 'ViewerCounter|ViewerSnapshot|nginx'` → 변경 경로 없음. 검증 중 단위·통합 테스트는 재실행하지 않았다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-04). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 🔴 1 — 소수 카테고리 ID가 정수 ID로 바뀌어 저장된다

- 위치 `backend/src/main/java/com/livestream/channel/UpdateCategoryRequest.java:5`, `backend/src/main/java/com/livestream/channel/ChannelService.java:57`
- 다른 카테고리가 저장된 스트리머가 `{"categoryId":1.9}`를 보내면 DB에 없는 ID인 `1.9`를 거절해야 한다. 현재는 ID `1`의 리그 오브 레전드를 저장하고 200을 반환한다.
- 빌드의 Jackson 2.21.4에서 `ACCEPT_FLOAT_AS_INT`가 기본 활성화되어 있다. `Long` 역직렬화는 이 경로에서 `getValueAsLong()`을 호출한다. 서비스가 받는 시점에는 이미 정수 `1`로 바뀌어 원래 값을 검증할 수 없다.

- [ ] [예외] `PUT /api/studio/category` — should reject a fractional category ID without replacing the saved category

### 🔴 2 — 빈 문자열로 저장된 카테고리를 지울 수 있다

- 위치 `backend/src/main/java/com/livestream/channel/UpdateCategoryRequest.java:5`, `backend/src/main/java/com/livestream/channel/ChannelService.java:58`
- 기존 선택이 있는 스트리머가 `{"categoryId":""}`를 보내면 빈 문자열이 null로 바뀌어 기존 카테고리가 지워지고 200을 반환한다. 사양에서 지우기를 지정한 값은 JSON의 명시적 `null`이다.
- Jackson의 정수형 빈 문자열 처리 결과는 `AsNull`이다. `@JsonProperty(required = true)`는 필드가 존재하면 이 변환을 막지 않는다. 서비스가 null을 받으면 목록 검증 없이 해제 요청으로 처리한다.

- [ ] [예외] `PUT /api/studio/category` — should reject an empty string category ID without clearing the saved category

### 범위와 중단 조건

- V16에서 `category` 테이블과 nullable FK를 추가한다. 기존 채널에는 null이 허용된다. 추가된 API는 이슈에 적힌 두 건이다.
- 채널의 `findById`·`findByMemberId`와 방송 목록의 `findLiveRows`·`findLiveRowsByStart`는 각각 기존 SELECT에서 `LEFT JOIN category`를 사용한다. `CategoryMapper.findById` 호출은 스튜디오 PUT에서 선택한 ID를 검증할 때만 실행된다. Redis 키, 집계 코드, nginx의 변경이 없다.
- 기존 단언의 수정은 `ChannelResponse`와 `BroadcastListItem`에 `category: null`을 더하는 데 한정된다. 요청한 세 중단 조건에 해당하지 않는다.

**요약** — 🔴 2 / 🟡 0 / ⚪ 0

**판단하지 않은 것** — AC 최종 판정과 보안 점검은 각각 해당 검증 단계에서 확인한다. 브라우저 조작과 전체 테스트 재실행은 코드 리뷰 범위에서 제외했다.

**실행한 명령 목록**

1. `Get-Content -Raw C:/tdd-harness/agents/code-reviewer.md`로 리뷰 역할을 확인했다.
2. `Get-Content .claude/harness.json`, `git diff main...163dfc8 --stat`, `git diff main...163dfc8 -- backend/src/main`, 프론트 운영 코드 `git diff`로 범위와 변경 내용을 확인했다. `Get-Content`와 `rg`로 #113 시나리오·위험·이슈와 channel·viewer 기술 결정, CLAUDE 계층 규칙을 대조했다.
3. `Get-Content`로 스튜디오 선택기의 초점·검색·저장 처리, API 클라이언트를 읽고 `rg`로 쿼리 캐시 사용처와 약관·Jackson 설정을 확인했다.
4. `git diff --name-only main...163dfc8`, `git diff -U1 main...163dfc8 -- backend/src/test frontend/src`, `rg`로 새 스키마·엔드포인트, 이전 기대값과 채널·방송 목록 조회 경로를 확인했다.
5. `jar tf backend/build/libs/app.jar`로 Jackson의 실행 버전 2.21.4를 확인했다. 해당 로컬 JAR에 `javap -c -p`를 사용해 `DeserializationFeature`, `CoercionConfigs`, `StdDeserializer`의 기본값과 `Long` 변환 경로를 확인했다.

### 결함 처리

1. 고침 — 소수 ID를 보냈을 때 Red는 400 대신 200을 반환했다. 정수 토큰만 받도록 DTO를 고친 뒤 400 `INVALID_INPUT`과 저장된 기존 카테고리를 확인했다.
2. 고침 — 빈 문자열을 보냈을 때 Red는 400 대신 200을 반환했다. DTO에서 명시적 JSON null만 해제로 받고, 빈 문자열은 400 `INVALID_INPUT`과 함께 기존 값을 유지한다.

## 리팩토링

이번 변경에 포함된 SQL과 서비스, 스튜디오 선택 UI에서 관련 중복과 책임을 점검했다. 코드 리뷰의 구조 지적은 0건이었다. 별도 리팩토링 대상은 없었다.

## 보안 점검

- Java 운영·테스트 소스 컴파일과 TypeScript 검사를 통과했다. `npm audit` 결과 의존성 취약점은 0건이었다.
- 변경된 운영 코드에서 하드코딩된 비밀값, 비밀값의 프론트 공개 접두사, 개인정보를 기록하는 로그를 찾지 못했다. 환경 파일과 의존성 파일의 변경은 없다.
- 스튜디오 저장은 기존 역할·약관·출처 검사를 통과하고 로그인 회원의 채널만 바꾼다. DTO는 카테고리 ID의 타입을 확인하며 쿼리는 바인드 파라미터를 사용한다.
- 첫 백엔드 전체 실행은 882개 중 기존 nginx 캐시 타이밍 테스트 2개가 실패했다. 방송 목록 테스트는 `EXPIRED` 대신 `HIT`, 채널 테스트는 백엔드 호출 2회 대신 1회를 관찰했다. 두 테스트 클래스와 리뷰 수정의 채널 통합 테스트를 함께 다시 실행해 총 53개가 통과했다. nginx 설정과 두 테스트의 기대값은 유지했다.
- 프론트 전체 테스트는 41개 파일의 331개가 통과했다.
- 즉시 수정이 필요한 항목은 0건이다.
