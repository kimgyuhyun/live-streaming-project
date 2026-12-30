# 이슈 #207 — 관심 카테고리를 팔로우하고 팔로잉에서 해당 방송을 찾는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/207
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

viewer 작은 결정 카테고리 팔로우와 V6. 공개 숫자는 그대로 두고 회원별 목록만 React Query(화면 사이 조회 결과 공유 도구)로 공유한다. Oracle 기본 키로 중복을 가려 두 앱이 동시에 써도 최초 시각을 보존한다.

### 타입

- CategoryFollowController.follow/unfollow(long id, LoginMember member) → ResponseEntity<Void> (204), following(LoginMember member) → FollowingCategories(List<FollowedCategory> items). FollowedCategory(long id, String name, OffsetDateTime followedAt).
- CategoryFollowService.follow/unfollow(long memberId, long categoryId) → void, following(long memberId) → FollowingCategories. CategoryFollowMapper.exists(long categoryId) → boolean, insert/delete(long memberId, long categoryId) → int, following(long memberId) → List<FollowedCategory>.
- fetchFollowingCategories(signal: AbortSignal) → Promise<{items: FollowedCategory[]}>, FollowedCategory는 Category에 followedAt: string 추가. changeCategoryFollow(id: number, method: 'PUT' | 'DELETE', signal: AbortSignal) → Promise<void>. useCategoryFollows()는 회원별 목록, 변경과 확인 상태, 재시도를 반환한다.

### 에러 케이스

|상황|에러 코드|HTTP|
|---|---|---|
|비로그인|기존 인증 실패|401|
|없는 카테고리 등록·취소|FOLLOW_CATEGORY_NOT_FOUND|404|

### 컴포넌트 Props

CategoryFollowButton({category: Category, follows: ReturnType<typeof useCategoryFollows>}). 두 페이지 인자 변경 없음.

### 이 이슈에서 만들지 않는 것

채널 팔로우·채팅·알림·공개 집계 변경 없음.

## 범위 확인

- V43 category_follow(member_id, category_id 복합 기본 키 및 각각 외래 키, created_at DB 시각), category_id 색인. follow 패키지와 SQL·테스트 추가.
- PUT·DELETE /api/categories/{id}/follow, GET /api/me/following/categories만 추가. SecurityConfig.java, ErrorCode.java 변경.
- CategoriesPage·FollowingPage, 각 스타일·테스트, api/categories.ts 및 공통 버튼·조회만 사용. 중단 조건에 해당하는 변경 없음.

## 테스트 시나리오

### 정상

- [x] [정상] `CategoryFollowController` — should return 204 twice and renew only my timestamp when unfollowing twice then following again
- [x] [정상] `CategoryFollowController` — should list all 52 by newest then descending id when times tie and categories lack broadcasts
- [x] [정상] `CategoryFollowController` — should keep follower count chat eligibility notifications and public fields unchanged when following and cancelling
- [x] [정상] `CategoriesPage` — should follow only by button and navigate by name when numbers fail for 52 categories
- [x] [정상] `CategoriesPage` — should send guests to login without saving when they press follow
- [x] [정상] `FollowingPage` — should share cancellation and the empty link without counts when no channel is followed
- [x] [정상] `FollowingPage` — should show category links and cancel without counts when channels fail
- [x] [정상] `CategoriesPage` — should keep the newest choices and lock only pending buttons when older reads finish late
- [x] [정상] `CategoriesPage` — should hide old choices when accounts change during a request

### 경계

- [x] [경계] `CategoryFollowController` — should keep one original row and return three 204s when two apps follow together then repeat
- [x] [경계] `CategoriesPage` — should end the list wait at 5000 ms but not 4999 and allow retry when names are public
- [x] [경계] `CategoriesPage` — should read once at 5000 ms but not 4999 and lock the last value until retry when the change times out

### 예외

- [x] [예외] `CategoryFollowController` — should reject all three requests when signed out
- [x] [예외] `CategoryFollowController` — should return the dedicated 404 when following or cancelling a missing category
- [x] [예외] `CategoriesPage` — should keep the new value locked until list retry when confirmation fails after 204
- [x] [예외] `CategoriesPage` — should keep the last selection and allow retry when a change is rejected
- [x] [예외] `CategoryFollowController` — should enforce both references and required time when invalid rows are inserted

### 리뷰 후 추가

- [x] [예외] `FollowingPage` — should keep the empty category link and omit the rejected category when an empty list is cached, a follow is rejected and the next read fails after opening the following tab
- [x] [예외] `CategoriesPage` — should retain the first category failure and retry notice when the second save starts a deferred list read, the first save is rejected and the read then resolves with only the second category

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
|---|---|---|
| [예외] `CategoryFollowController` — should reject all three requests when signed out | SecurityConfig.java:76 | 기존 공통 인증 |

## 기대값이 바뀌는 기존 테스트

없음

## 준비 코드만 바뀌는 기존 테스트

없음

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 (위에서부터 순번) |
|---|---|---|
|1 이름·버튼·비로그인|테스트|4·5·13. 52개는 고정 목록 전체|
|2 동시·중복·회원 분리·404|테스트|10·14·17. 두 앱의 실제 Oracle 쓰기와 다른 회원 목록|
|3 정렬·재등록·채널 독립|테스트|1·2·3. 같은 시각과 다른 시각, 재취소와 새 시각|
|4 탭·숫자 실패|테스트|4·6·7. 1건에서 0건, 채널 실패와 빈 목록|
|5 공유·잠금·회원 전환·공개 응답|테스트|3·6·8·9. 늦은 응답과 회원별 선택|
|6 실패·시간 제한·재시도|테스트|11·12·15·16. 조회와 변경 모두 4999/5000ms, 204와 결과 불명의 잠금 해제|

**커버리지:** AC 6개 / 시나리오 17개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

|위험|처리|근거|
|---|---|---|
|존재하지 않는 회원 또는 시각 누락|시나리오|17. 저장 구조 제약 확인|
|다른 회원의 같은 선택까지 삭제|시나리오|1. 취소 뒤 다른 회원 행 확인|

## Red 기록

- 리뷰 후 추가 Vitest 종료 1. 12개 중 2개 실패. 거절된 항목 링크 1개 노출(38ms), 두 요청 중 두 번째 조회가 끝나면 첫 실패 안내 1개 유실(410ms).

- Gradle 종료 1. 7개 중 1·2·3·10·14·17은 미구현 예외로 실패.
- Vitest 종료 1. 4~9·11·12·15·16은 버튼·링크·조회 누락으로 실패. 기존 40개 통과.
- check-scenarios 17개 대조, 불일치 0.

### 기존 구현으로 통과
- `should reject all three requests when signed out` — SecurityConfig.java:76

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- `should end the list wait at 5000 ms but not 4999 and allow retry when names are public` — 호출 전 인자를 읽어 TypeError가 나므로 조회 횟수를 먼저 단언했다. 기대 1회, 실제 0회로 실패.

## Green 기록

- 신규 17개 통과. Gradle follow·common.security·common.error 92개, Vitest pages·components·api 881개 통과. check-green-tests 종료 0. 커버리지 명령 미설정.
- 최초 화면 검사에서 CategoriesPage의 닫는 중괄호가 빠져 4개 파일의 변환 실패. 수정 후 4개 통과. 이후 이웃 StudioVideosPage의 9999ms 검사에서 '저장 중'이 한 차례 누락됐다. 가상 시계가 실제 시간에 따라서도 전진하는 테스트로, 변경 없이 단독 12개 및 영역 881개 재실행 통과.
- 타입 검사·oxlint 종료 0. MyPointsPage 기존 경고 2개. 준비 코드 수정 없음.
- 실제 Oracle을 공유하는 같은 JVM의 두 Spring MVC 앱 컨텍스트로 동시에 PUT 2건 전송. 컨트롤러와 서비스는 각각 생성하고 세션·데이터 소스를 공유했다. 기본 키 적용 전 204 두 건, DB 2행(테스트 3.18초). 적용 후 204 두 건, DB 1행, 추가 PUT도 204와 최초 시각 보존(테스트 0.676초). 시간은 테스트 전체 실행 시간이다.

### 장치에 기대는 테스트
- should keep one original row and return three 204s when two apps follow together then repeat — 회원·카테고리 복합 기본 키 제거 (backend/src/main/resources/db/migration/V43__category_follow.sql:4)
- should enforce both references and required time when invalid rows are inserted — 회원 외래 키 제거 (backend/src/main/resources/db/migration/V43__category_follow.sql:6)
- should enforce both references and required time when invalid rows are inserted — 카테고리 외래 키 제거 (backend/src/main/resources/db/migration/V43__category_follow.sql:7, 앞줄 쉼표도 정리)
- should enforce both references and required time when invalid rows are inserted — created_at의 NOT NULL 제거 (backend/src/main/resources/db/migration/V43__category_follow.sql:5)

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 52개 이름과 버튼을 각각 누르면 필터 이동과 등록이 분리되고 비로그인은 로그인 이동 및 401

✅ 충족
- 테스트: `should follow only by button and navigate by name when numbers fail for 52 categories`, `should send guests to login without saving when they press follow` (CategoryFollow.test.tsx:80–103), `should reject all three requests when signed out` (CategoryFollowIntegrationTest.java:152–156).
- 구현: CategoriesPage.tsx:41–53,71, CategoryFollowButton.tsx:22–23, categories.ts:13–18, SecurityConfig.java:76–79, CategoryFollowController.java:21–35.
- 근거: 버튼 52개, PUT·DELETE 경로, 이름 클릭 후 필터 주소와 변경 총 2회, 비로그인 시 로그인 이동과 조회·저장 0회를 단언한다. 기존 인증 규칙으로 Red에서 통과했던 테스트는 실제 PUT·DELETE·GET 각각 401을 검사한다. 로그인 성공 경로도 아래 테스트에서 확인했다.

### AC 2 — 두 앱에서 동시에 등록하고 다시 등록해도 204 세 번과 최초 한 행, 회원 분리 및 없는 항목 404

✅ 충족
- 테스트: `should keep one original row and return three 204s when two apps follow together then repeat`, `should enforce both references and required time when invalid rows are inserted`, `should return the dedicated 404 when following or cancelling a missing category` (CategoryFollowIntegrationTest.java:104–149,160–166).
- 구현: CategoryFollowController.java:21–35, CategoryFollowService.java:17–36, CategoryFollowMapper.xml:4–10,17–20, V43__category_follow.sql:4–7, ErrorCode.java:53–54.
- 근거: 같은 JVM의 두 MVC 컨텍스트에서 시작을 맞춘 PUT 두 건과 이후 PUT의 204, Oracle 한 행과 반복 전후 시각 일치, 다른 회원 목록 0건을 단언한다. 없는 번호의 두 동작 모두 404와 전용 코드를 확인한다. 제약별 실패는 아래 변이 기록 참조.

### AC 3 — 전체 관심 항목을 최근순·동률 번호 역순으로 조회하고 두 번 취소한 뒤 새 시각에 재등록하며 채널 상태 유지

✅ 충족
- 테스트: `should return 204 twice and renew only my timestamp when unfollowing twice then following again`, `should keep follower count chat eligibility notifications and public fields unchanged when following and cancelling`, `should list all 52 by newest then descending id when times tie and categories lack broadcasts` (CategoryFollowIntegrationTest.java:173–190,194–228,235–252).
- 구현: CategoryFollowMapper.xml:8–20, CategoryFollowService.java:27–40, V43__category_follow.sql:5, ChatService.java:258, FollowService.java:54–56.
- 근거: 빈 목록과 52개 전부의 순서(1, 52 … 2), 두 DELETE의 204 및 본인 행 삭제와 타인 시각 보존, 재등록 시각 증가를 확인한다. 채널 팔로워 수와 알림 상태를 확인하고 채팅 권한에 실제 쓰이는 동일한 followMapper.exists 값을 검사한다. 채팅 전송 자체는 실행하지 않았다.

### AC 4 — 채널 0건·실패에도 숫자 요청 없이 탭을 열고 숫자 실패에도 목록 동작 유지

✅ 충족
- 테스트: `should share cancellation and the empty link without counts when no channel is followed`, `should show category links and cancel without counts when channels fail` 및 AC 1의 숫자 실패 테스트 (CategoryFollow.test.tsx:204–231,80–94).
- 구현: FollowingPage.tsx:74–90,168–188, CategoriesPage.tsx:24–53.
- 근거: 채널 0건과 오류에서 각각 필터 링크와 취소 버튼, 숫자 조회 0회를 검사한다. 마지막 한 건을 취소하면 목록 링크가 나온다. 공개 숫자가 실패해도 이름으로 이동하며 두 변경 요청이 전달된다.

### AC 5 — 변경 중 해당 버튼만 잠그고 두 화면을 갱신하며 계정 전환과 늦은 응답에도 회원 상태 분리

✅ 충족
- 테스트: `should keep the newest choices and lock only pending buttons when older reads finish late`, `should hide old choices when accounts change during a request` (CategoryFollow.test.tsx:105–137), 같은 파일:204–218, CategoryFollowIntegrationTest.java:205–214.
- 구현: useCategoryFollows.ts:28–55,58–95, CategoryFollowButton.tsx:12–23, FollowingPage.tsx:169–181, CategoriesPage.tsx:17,44–52.
- 근거: 지연된 조회의 중단과 최신 선택 두 건 유지, 이전 회원의 늦은 204 뒤 새 회원 선택 유지, 취소 후 다른 화면에서 재조회가 끝나기 전의 버튼 값을 확인한다. 공개 이름과 방송 숫자 응답은 허용된 필드만 담는다.

### AC 6 — 조회·변경 실패에서 공개 목록과 선택을 유지하고 5초 뒤 재조회하며 확인 전 잠금 유지

✅ 충족
- 테스트: `should end the list wait at 5000 ms but not 4999 and allow retry when names are public`, `should read once at 5000 ms but not 4999 and lock the last value until retry when the change times out`, `should keep the new value locked until list retry when confirmation fails after 204`, `should keep the last selection and allow retry when a change is rejected` (CategoryFollow.test.tsx:139–200).
- 구현: useCategoryFollows.ts:13–24,40–54,70–95, CategoryFollowButton.tsx:14–23,30–45.
- 근거: Red에서 고친 조회 테스트는 호출 1회 확인 후 4999ms 미중단과 5000ms 중단, 링크 52개 유지와 재시도 후 선택을 단언한다. 변경에도 같은 두 경계가 있다. 변경은 1회만 보내며 재조회 실패 시 204면 새 값, 시간 초과면 이전 값으로 해당 버튼만 잠근다. 목록 재시도 성공 후 해제와 확정 거절 시 직접 재시도도 검사한다.

### 변이 검사

각 변이 전 예상 실패 테스트를 concurrent(동시 등록), constraints(제약), renew(재취소)로 지정했다. 같은 제약 테스트 또는 같은 등록·취소 경로를 거쳐 각각 분리했다. 매회 해당 파일 전체를 실행하고 원복했다.

|변이|예상|실제 실패 위치 CategoryFollowIntegrationTest.java|종료|
|---|---|---|---|
|복합 기본 키 제거|concurrent|127 행 수 AssertionError|1|
|회원 외래 키 제거|constraints|142 AssertionError|1|
|카테고리 외래 키 제거|constraints|144 AssertionError|1|
|시각 NOT NULL 제거|constraints|146 AssertionError|1|
|중복 예외 다시 던짐|concurrent|124 DuplicateKeyException|1|
|삭제 0행에 예외 발생|renew|184 IllegalStateException|1|

각 회차 예상한 테스트만 실패했다. 원복 후 BUILD SUCCESSFUL.

### 요약

AC 6개 중 — ✅ 6 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음.

### 실행한 명령 목록

1. Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md → 검증 절차 확인.
2. git status -sb, git diff --name-only main, rg -n (test-scenarios/SKILL.md, issue-207.md), Get-Date -Format yyyy-MM-dd → 작업 브랜치와 변경 파일, 경계 규칙 ②, 기록 위치와 날짜 확인.
3. Get-Content -Encoding UTF8 (순서대로 issue-207.md, CategoryFollowIntegrationTest.java, V43__category_follow.sql, CategoryFollowMapper.xml, CategoryFollowService.java) → 17개 대조표, 백엔드 7개 본문과 저장·중복 처리 확인.
4. Get-ChildItem backend -Name, Get-Content -Encoding UTF8 TestcontainersConfiguration.java → Gradle 실행기와 실행별 Oracle 스키마 확인.
5. backend에서 git status --porcelain -- 대상 파일, 각 변이마다 Get-Content -Raw -Encoding UTF8 및 .\gradlew.bat test --tests 'CategoryFollowIntegrationTest*', Get-ChildItem 및 Get-Content -Raw -Encoding UTF8 결과 XML → 위 순서로 6회 예상 실패 확인. git diff --exit-code -- 대상 파일 → 차이 없음. 같은 Gradle 명령 재실행 → 종료 0.
6. Get-Content -Encoding UTF8 (순서대로 CategoryFollow.test.tsx, useCategoryFollows.ts, FollowingPage.tsx, CategoryFollowButton.tsx, CategoriesPage.tsx, categories.ts, CategoryFollowController.java) → 화면 테스트 10개, 회원별 조회·버튼·API 연결 확인.
7. rg -n (SecurityConfig.java, ErrorCode.java, chat, viewer.md), git status -sb → 인증·오류 확인, chat에서 isFollowing 직접 호출 없음, 작업 트리 깨끗함.
8. Get-Content -Encoding UTF8 docs/result/prd/viewer.md | Select-Object -Skip 303 -First 14, rg -n (livestream, ChatService.java, FollowService.java) → 확정 결정과 채팅 권한이 참조하는 동일한 채널 관계 확인.
9. frontend에서 npx.cmd vitest run CategoryFollow.test.tsx CategoriesPage.test.tsx FollowingPage.test.tsx → 3개 파일 50개 통과.


---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ Oracle category_follow와 카테고리 색인, 등록 시각 및 키 제약 — V43__category_follow.sql
- ✅ PUT·DELETE /api/categories/{id}/follow, GET /api/me/following/categories 및 목록 응답 — CategoryFollowController.java, FollowingCategories.java, FollowedCategory.java
- ✅ 등록·취소·조회와 SQL — CategoryFollowService.java, CategoryFollowMapper.java, CategoryFollowMapper.xml
- ✅ 회원 전용 경로 및 팔로우 전용 404 — SecurityConfig.java, ErrorCode.java
- ✅ 회원별 조회 및 변경 요청 — frontend/src/api/categories.ts
- ✅ 이름 링크와 별도 버튼, 팔로잉 탭 — CategoriesPage.tsx, CategoriesPage.module.css, FollowingPage.tsx, FollowingPage.module.css
- ✅ 공통 버튼·조회 — CategoryFollowButton.tsx, CategoryFollowButton.module.css, useCategoryFollows.ts
- ✅ 새 통합·화면 테스트 — CategoryFollowIntegrationTest.java, CategoryFollow.test.tsx

목록에 있으나 바뀌지 않음:
- CategoriesPage.test.tsx, FollowingPage.test.tsx

### 🔴 1 — 등록이 거절된 항목이 팔로잉 목록에 나온다
- 위치: `frontend/src/components/useCategoryFollows.ts:86-92`, `frontend/src/pages/FollowingPage.tsx:173-182`
- 상황: 팔로우한 항목이 없는 회원이 카테고리 목록에서 등록을 시도해 4xx로 거절된다. 곧바로 팔로잉의 카테고리 탭을 열고 목록 재조회가 실패하면 등록되지 않은 항목과 ‘팔로우’ 버튼이 나타나고 빈 목록 링크가 사라진다.
- 근거: 76행은 거절도 changes에 남긴다. 90행은 마지막으로 받은 목록에 없는 변경 항목을 상태와 관계없이 items에 넣는다. 92행에서 selected만 지우고 items에는 그대로 두므로 팔로잉 탭이 이를 그린다. 거절 안내와 팔로잉 목록의 구성은 분리하고 거절된 미선택 항목을 행으로 추가하지 않는다.
- 제안 시나리오: - [ ] [예외] `FollowingPage` — should keep the empty category link and omit the rejected category when an empty list is cached, a follow is rejected and the next read fails after opening the following tab

### 🔴 2 — 다른 항목의 조회 성공이 변경 실패 안내까지 지운다
- 위치: `frontend/src/components/useCategoryFollows.ts:47-53,75-83`, `frontend/src/components/CategoryFollowButton.tsx:30-45`
- 상황: A와 B를 연달아 누른다. B의 등록 성공으로 시작된 목록 조회를 잠시 보류한다. 그 사이 A의 등록이 거절되고 B의 조회가 성공해 B만 반환되면 A에 대한 실패와 재시도 안내가 사라진다. 두 응답이 연달아 도착하면 안내를 볼 기회도 없다.
- 근거: 51행에서 목록 조회가 성공할 때마다 saving만 보존해 다른 요청의 rejected도 지운다. 안내는 이 기록만 읽는다. A의 실패 안내는 A를 다시 시도하거나 A의 변경이 확인될 때까지 별도로 유지한다.
- 제안 시나리오: - [ ] [예외] `CategoriesPage` — should retain the first category failure and retry notice when the second save starts a deferred list read, the first save is rejected and the read then resolves with only the second category

### 요약
🔴 2 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

### 판단하지 않은 것
- 테스트 통과 및 AC 판정은 앞 단계의 범위라 테스트를 실행하지 않았다.
- 비밀값·의존성 취약점·로그 개인정보는 보안 점검에서 다룬다.
- 실제 브라우저에서의 화면과 두 앱의 동시 실행 결과는 코드 리뷰에서 재현하지 않았다. 위 두 건은 운영 코드 경로를 따라 판정했다.

### 실행한 명령 목록
1. `git status --short --branch; git diff main...HEAD --stat; Get-Date -Format yyyy-MM-dd` — 리뷰 브랜치·변경 파일과 기록 날짜 확인. feat/viewer/issue-207, 20개 변경, 2026-12-30
2. `rg -n '^## ' docs/result/scenarios/issue-207.md` — 시나리오 검토 절과 기존 리뷰 유무 확인. 시그니처 8행, 위험 96행, 기존 리뷰 없음
3. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-207.md | Select-Object -Skip 7 -First 27` — 공개 메서드·회원 상태·지연 처리 계약 확인. 회원별 공유와 독립 처리
4. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-207.md | Select-Object -Skip 95 -First 7` — 회원 전환·응답 역전 등 위험 확인. 외래 키·시각 및 다른 회원 행 보호
5. `rg -n '^## |^### .*V6|카테고리 팔로우' docs/result/prd/viewer.md` — 관련 기술 결정 위치 파악. V6 168행, 팔로우 304행
6. `Get-Content -Encoding UTF8 docs/result/prd/viewer.md | Select-Object -Skip 303 -First 24` — 팔로우 시각·캐시·응답 실패 복구 규칙 확인. 목록은 선택 항목, 실패 시 마지막 확인값과 재시도 안내
7. `Get-Content -Encoding UTF8 docs/result/prd/viewer.md | Select-Object -Skip 167 -First 16` — 공개 집계와 카테고리 이름 재시도 기준 확인. 숫자와 이름 분리
8. `rg -n '^## ' docs/conventions.md` — 계층·데이터 접근·화면 규칙 위치 확인. 13·78행
9. `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 12 -First 86` — 컨트롤러·서비스·매퍼·화면 계층 확인. HTTP 입출력·업무·SQL 분리와 회원별 캐시
10. `git diff --diff-filter=M --name-only main...HEAD; git diff --diff-filter=M main...HEAD -- 'backend/src/test/**' 'frontend/src/**/*.test.*'` — 기존 파일 7개 수정, 기존 테스트 변경 없음. 수정 테스트 없음
11. `$i=0; Get-Content -Encoding UTF8 frontend/src/components/useCategoryFollows.ts | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 회원별 조회·변경·잠금과 재시도 순서 점검. 거절된 등록의 행 추가와 실패 기록 삭제 발견
12. `$i=0; Get-Content -Encoding UTF8 frontend/src/components/CategoryFollowButton.tsx | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 버튼 잠금·실패 안내·로그인 전 동작 확인. 거절 안내는 changes에 의존
13. `$i=0; Get-Content -Encoding UTF8 frontend/src/pages/FollowingPage.tsx | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 팔로잉 탭의 회원 경계·빈 목록·오류 상태 확인. items 길이로 빈 상태를 결정
14. `$i=0; Get-Content -Encoding UTF8 frontend/src/api/categories.ts | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 회원별 GET·PUT·DELETE와 취소 신호 확인. 세 요청에 signal 전달
15. `$i=0; Get-Content -Encoding UTF8 frontend/src/pages/CategoriesPage.tsx | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 공개 목록·팔로우 버튼 동작 분리 확인. 공개 목록 안에 별도 버튼
16. `git diff main...HEAD -- frontend/src/pages/CategoriesPage.module.css` — 이름과 버튼 영역의 배치 확인. flex로 분리
17. `git diff main...HEAD -- frontend/src/pages/FollowingPage.module.css` — 팔로잉 이름 링크 및 버튼 배치 확인. 링크와 행 스타일 추가
18. `$i=0; Get-Content -Encoding UTF8 frontend/src/components/CategoryFollowButton.module.css | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 선택·비활성화 표시 확인. 잠금 색상 구분
19. `git diff main...HEAD -- backend/src/main/java/com/livestream/common/error/ErrorCode.java` — 전용 404 추가 확인. 기존 400 보존
20. `git diff main...HEAD -- backend/src/main/java/com/livestream/common/security/SecurityConfig.java` — 세 API의 회원 전용 경로 확인. 회원 인증 명시
21. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/CategoryFollowController.java | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 세 API의 회원 번호 출처 및 응답 확인. 인증 주체에서 회원 번호 사용
22. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/CategoryFollowService.java | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 존재 검증과 트랜잭션, 예외 전파 확인. 등록·취소 트랜잭션과 중복 키만 처리
23. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/CategoryFollowMapper.java | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 매퍼 매개변수 확인. 쌍을 매개변수로 사용
24. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/FollowedCategory.java | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 개별 회원 목록 항목의 필드 확인. id·name·followedAt
25. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/FollowingCategories.java | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — items 응답 형태 확인. items 목록
26. `$i=0; Get-Content -Encoding UTF8 backend/src/main/resources/db/migration/V43__category_follow.sql | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 고유 제약·시각·외래 키와 색인 확인. 쌍 기본 키, 두 외래 키, DB 기본 시각 및 색인
27. `$i=0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/follow/CategoryFollowMapper.xml | ForEach-Object { '{0,3} {1}' -f (++$i), $_ }` — 회원별 삭제·등록 시각 보존·정렬 확인. 두 키 삭제 조건 및 시각·번호 내림차순

### 결함 처리
- 1 고침 — 거절한 항목은 목록에 추가하지 않는다. 미등록 링크 1개 → 0개(38ms → 39ms).
- 2 고침 — 동시에 2개 등록 중 거절된 항목은 서버에서 변경이 확인되거나 다시 시도할 때까지 안내를 유지한다. 안내 유실 1건 → 0건(410ms → 318ms). 화면 테스트 883개 통과.

## 리팩터
생략 — 리뷰 🟡 0

## 보안 점검

- 🔴 0 / 🟡 0. Java·TypeScript 타입 검사 및 npm audit 종료 0, Trivy 예외 적용 후 0건.
- ⚪ backend/.trivyignore.yaml:2 이하 기존 예외 14건(3건 초과). 미사용 Spring·Reactor·Log4j 경로와 테스트 전용 commons-compress. 해당 기능 도입 전 또는 2027-03-10 재검토, 패치 적용 후 제거.
- ⚪ perf/chat-check.mjs:42 등 콘솔 출력은 기존 측정 도구용. 앱 소스의 비밀값 패턴·공개 접두사 및 .env 변경 없음.
- 세 API 모두 인증을 요구하고 세션 회원 번호만 사용한다. 숫자 경로 변수는 존재 여부를 검사하고 회원 조건과 함께 바인딩한다. 비밀번호·쿠키·로그·내부 오류 처리 변경 없음.

백엔드 1932개, 프런트 888개 통과. 빌드·린트 종료 0(MyPointsPage 기존 경고 2건), perf lint 위반 0. E2E 설정 없음.

전체 검증: {verify} 통과, 코드 지문 0f0f164c51919cee30ba9a4510a6d1e517532bcc

