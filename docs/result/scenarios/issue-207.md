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
