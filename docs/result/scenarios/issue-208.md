# 이슈 #208 — 커뮤니티에 글을 올리고 좋아요를 누르며 팔로잉에서 최근 소식을 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/208
> PRD: `docs/result/prd/community.md`
> 담당: 미지정
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

---

## 시그니처

### 관련 ADR

- PRD CM2 B에 따라 게시글에 두 개수를 저장하고 좋아요 행의 변경과 개수 증감을 한 트랜잭션(함께 저장하거나 함께 취소하는 작업)에서 처리한다. 최근 소식은 원문과 현재 채널 팔로우를 한 번에 읽는다.
- CM1 A에 따라 동영상 댓글 저장 경로는 유지한다. 커뮤니티 댓글은 후속 이슈에서 별도 테이블로 도입한다.
- 공개 읽기와 관리 화면은 같은 게시글 응답을 쓴다. 권한이 있어도 관리 버튼은 내 채널에서만 보인다. 스튜디오 공통 권한에는 운영자가 포함되므로 게시글 관리 경로에 스트리머 전용 검사를 앞세운다.

### 저장 구조

새 Oracle 마이그레이션(저장 구조를 바꾸는 스크립트) `V44__community_post.sql`을 추가한다.

- `community_post` — 재사용하지 않는 `id`, 채널 참조 `channel_id`, `body` CLOB(긴 문자열), `created_at`, `edited_at`, `version` 초기 1, `like_count`·`comment_count` 초기 0·음수 금지. 채널·작성 시각·글 번호 순 색인.
- `community_post_like` — `(post_id, member_id)` 기본 키, 게시글·회원 외래 키, 회원 색인.
- `community_request` — 회원 번호, 종류, 등록 요청 번호, 입력 지문(동일 입력을 판별하는 요약값), 처리 시각·결과, 게시글·댓글 번호, 제한 종료 시각, 성공 시각. 등록에만 회원·종류·요청 번호 조합 고유 제약. 회원·종류·성공 시각 및 게시글 번호 색인. 본문·닉네임은 저장하지 않는다. 댓글 테이블은 참조하지 않는다.
- 등록은 회원, 수정은 회원 → 글, 삭제·좋아요는 글부터 잠근다. 각 잠금은 최대 5초다. 삭제 시 요청 기록 정리 → 좋아요 → 글 순으로 처리한다. 매시간 1,000건 단위로 만료 기록을 정리하고 삭제 상태인 최초 등록 번호는 유지한다.

### 타입과 서비스

`com.livestream.community` 아래에 둔다. 공개 조회의 viewer가 null이면 비로그인, 수정 시각과 다음 커서의 null은 각각 미수정과 마지막 페이지다. PostActor는 서버가 세션에서 확인한 번호와 역할만 담는다.

```java
record PostActor(long id, Role role) {}
record PostItem(long id, long channelId, String channelName, String body,
                Instant createdAt, Instant editedAt, long version,
                long likeCount, long commentCount, boolean liked,
                boolean canEdit, boolean canDelete) {}
record PostPage(List<PostItem> items, String nextCursor) {}
record FollowingPost(long id, long channelId, String channelName, Instant createdAt,
                     String preview, long likeCount, long commentCount) {}
record FollowingPosts(List<FollowingPost> items) {}
record CreatePost(String body, String requestKey) {}
record EditPost(long id, String body, long version) {}
record CreatedPost(long id) {}

// CommunityPostService
PostPage list(long channelId, String cursor, PostActor viewer)
PostItem detail(long id, PostActor viewer)
FollowingPosts following(long memberId)
CreatedPost create(PostActor author, CreatePost input)
void edit(PostActor author, EditPost input)
void delete(PostActor author, long id)
void like(long memberId, long id)
void unlike(long memberId, long id)

// CommunityRequestCleanup
void cleanup()
```

### 요청·응답과 검증

모든 주소 앞에 `/api`를 붙인다. 화면에서는 숫자를 number, 시각을 ISO 문자열로 받는다. 회원 번호는 요청 본문에서 받지 않는다. 공개 조회의 개인별 상태와 최근 소식을 공용 캐시에 저장하지 않는다.

| 요청 | 결과 |
|---|---|
| GET /channels/{channelId}/posts?cursor= | 200 PostPage, 작성 시각·번호 내림차순. 채널·목록 종류·마지막 시각과 번호가 담긴 커서(다음 페이지의 기준값)로 21개까지 읽어 20개 반환 |
| GET /posts/{id} | 200 PostItem |
| POST /studio/posts | {body}와 Idempotency-Key 헤더의 UUID(등록 한 번을 식별하는 번호)를 받아 201 {id} |
| PATCH /studio/posts/{id} | {body,version}을 받아 204, 본문 버전이 맞을 때만 갱신 |
| DELETE /studio/posts/{id} | 204, 글과 좋아요 영구 삭제 |
| PUT /posts/{id}/like, DELETE /posts/{id}/like | 204, 반복 요청도 성공 |
| GET /me/following/posts | 200 FollowingPosts, 최신순 최대 10개. preview는 보이는 문자 경계로 앞 120자 |

본문은 줄바꿈을 LF로 통일하고 앞뒤 공백을 제거한 뒤 MessageText.visibleLength 기준 1~2,000자다. 일반 글로 표시한다. 등록 지문은 경로와 정리한 본문을 기준으로 한다. 형식 검사 → 대상 존재 확인 → 지문 비교 순이다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
|---|---|---|
| 잘못된 커서·다른 채널 커서, 빈 글·초과, 요청 번호 누락·형식 오류, 잘못된 버전 형식 | INVALID_INPUT | 400 |
| 비로그인 변경·최근 소식 조회 | UNAUTHENTICATED | 401 |
| 일반 회원·운영자의 글 관리 | FORBIDDEN | 403 |
| 약관 미동의 | STUDIO_TERMS_NOT_AGREED | 403 |
| 활동 제한 중 새 좋아요 | CHANNEL_RESTRICTED와 기간 또는 영구 안내 | 403 |
| 없는 글, 다른 스트리머의 글 변경, 삭제된 최초 등록 번호 재사용 | COMMUNITY_POST_NOT_FOUND | 404 |
| 이미 수정된 버전 | COMMUNITY_POST_CONFLICT | 409 |
| 같은 등록 번호에 다른 입력 | COMMUNITY_POST_KEY_REUSED | 422 |
| 직전 60초에 이미 5회 성공 | COMMUNITY_POST_RATE_LIMITED | 429 |
| 잠금 시간 초과·제한 판정 장애 | SERVICE_UNAVAILABLE | 503 |

### 컴포넌트 Props (화면 부품에 건네는 값)

`frontend/src/api/community.ts`에서 서버와 같은 이름·필드의 조회 타입을 사용한다.

```ts
fetchPosts(channelId: number, cursor?: string, signal?: AbortSignal): Promise<PostPage>
fetchPost(id: number, signal?: AbortSignal): Promise<PostItem>
fetchFollowingPosts(signal?: AbortSignal): Promise<FollowingPosts>
createPost(body: string, requestKey: string): Promise<{ id: number }>
editPost(id: number, input: { body: string; version: number }): Promise<void>
deletePost(id: number): Promise<void>
likePost(id: number): Promise<void>
unlikePost(id: number): Promise<void>

CommunityPage(): React.JSX.Element
CommunityPostPage(): React.JSX.Element
PostList(props: { channelId: number; memberId: number | null; manage: boolean }): React.JSX.Element
PostEditor(props: { post?: PostItem; onSaved: () => void; onCancel?: () => void }): React.JSX.Element
PostLikeButton(props: { post: PostItem; memberId: number | null }): React.JSX.Element
FollowingPostsSection(props: { memberId: number }): React.JSX.Element
```

기존 useStudioEntry()에 openTerms(onAgreed: () => void): void를 추가해 동의 후 같은 탭에서 내 채널을 다시 읽는다. 공개 화면은 /channels/:channelId/community, /posts/:id다. 삭제된 글은 이전 목록으로, 직접 접속이면 홈으로 안내한다. 계정·대상별로 입력과 조회를 분리한다. 성공 시 진행 중인 옛 조회를 취소하고 관련 목록·상세·최근 소식을 다시 읽는다. 일시 실패 시 입력과 목록을 유지한다.

### 이 이슈에서 만들지 않는 것

커뮤니티 댓글 작성·조회·삭제, 이미지, 공지 고정, 새 글 알림, 실시간 갱신, 회원별 소식 복제, 수정 이력·삭제 복원, 새 의존성은 제외한다.

## 범위 확인

저장 구조 세 개, 조회·관리·좋아요·최근 소식 경로가 이슈의 목록과 일치한다. 기존 변경 대상은 SecurityConfig.java, ErrorCode.java, router.tsx, MyChannelPage.tsx, useStudioEntry.tsx, ChannelPage.tsx, RestrictMemberModal.tsx, StudioRestrictionsPage.tsx, FollowingPage.tsx, FollowButton.tsx, 관련 스타일·테스트와 samplePosts.ts 제거다. 새 파일은 이슈에 적힌 community 패키지·매퍼·마이그레이션·화면·테스트 범위에 둔다.

---

## 테스트 시나리오

동시 등록·수정·삭제·반응과 중간 실패는 실제 Oracle에서 확인한다. 두 앱의 경합은 같은 DB에 연결한 두 서비스와 독립 트랜잭션으로 재현한다. 시간 경계는 DB 기준 시각을 고정한 입력으로 비교한다.

### 정상

- [x] [정상] `list` — should return matching public items and detail with viewer permissions when an offline channel is read anonymously or by a member
- [x] [정상] `CommunityPage` — should open the post from the offline channel link without management controls when a guest or owner browses publicly
- [x] [정상] `MyChannelPage` — should show management only on the consenting streamer owner tab when switching roles and tabs
- [x] [정상] `MyChannelPage` — should reload the channel on the same tab after consent and keep public reading after cancellation when terms are pending
- [x] [정상] `PostList` — should append the remaining post and hide more when the last cursor is null
- [x] [정상] `create` — should trim edges and normalize internal line breaks when saving and editing multiline text
- [x] [정상] `PostList` — should display line breaks and literal markup when reading formatted text
- [x] [정상] `PostLikeButton` — should go to login when a guest presses like
- [x] [정상] `PostLikeButton` — should refresh the count and personal state when a member likes then unlikes
- [x] [정상] `like` — should accept new likes when a restriction is lifted or expired or applies to another channel
- [x] [정상] `RestrictMemberModal` — should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer
- [x] [정상] `StudioRestrictionsPage` — should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer in studio
- [x] [정상] `PostList` — should warn of permanent post and reaction removal and delete only after confirmation when the owner chooses delete
- [x] [정상] `following` — should reflect additions and cancellations and exclude category only broadcasts and other accounts when follows change
- [x] [정상] `FollowButton` — should refresh news for the current account when a channel is followed or unfollowed
- [x] [정상] `FollowingPostsSection` — should show matching channel name date preview likes and zero comments without samples or image slots when opening a card and its detail
- [x] [정상] `following` — should reflect edits and reaction counts then omit the deleted post when querying news again
- [x] [정상] `FollowingPage` — should refresh text and counts and remove deleted cards when returning from detail
- [x] [정상] `community` — should send the approved paths methods bodies versions and registration header when reading and changing posts
- [x] [정상] `PostEditor` — should submit the displayed version and refresh the edited text when the owner saves a revision
- [x] [정상] `following` — should match the detail identity channel time and counts and preserve short text when returning a liked post

### 경계

- [x] [경계] `list` — should return twenty ordered posts and a null cursor when exactly twenty exist
- [x] [경계] `list` — should return twenty then one without duplicates when tied dates among twenty one posts meet a new post and a deleted cursor row
- [x] [경계] `create` — should accept one visible character on create and edit when surrounded by whitespace
- [x] [경계] `edit` — should preserve two thousand Korean characters on create and edit when the body reaches the limit
- [x] [경계] `create` — should return 201 with one id and store one post and success when concurrent submissions and a lost response retry share a key
- [x] [경계] `create` — should return 404 even for changed valid text but 400 for blank or oversized text when replaying a deleted registration
- [x] [경계] `PostEditor` — should reuse the key only for an uncertain retry when input changes or a new submission follows success
- [x] [경계] `PostEditor` — should discard the draft and key when navigating away or reloading after an uncertain result
- [x] [경계] `create` — should allow five successes and return one 429 when two apps race six valid creates and edits for one member
- [x] [경계] `create` — should reject a sixth write with 429 and keep the fifth success counted after deletion when its age is just under sixty seconds
- [x] [경계] `create` — should allow the next write when a counted success is exactly sixty seconds old
- [x] [경계] `create` — should replay 429 despite freed capacity when the denial is just under twenty four hours old
- [x] [경계] `create` — should judge the same key anew before cleanup when the denial reaches twenty four hours
- [x] [경계] `edit` — should keep order and the first 204 edit and return 409 for the second when two windows save version one
- [x] [경계] `edit` — should preserve version and edit time and accept the pending edit when likes change during editing
- [x] [경계] `like` — should return 204 each time and match list and detail counts to distinct rows when members repeat and race likes and cancellations
- [x] [경계] `unlike` — should return 204 for repeated likes and cancellation when a restriction starts after liking
- [x] [경계] `delete` — should remove prior and racing likes and reject later edits and reactions with 404 when deletion races edits and likes
- [x] [경계] `cleanup` — should retain only the original key identity and deleted state and prevent recreation when deleted successes expire
- [x] [경계] `PostList` — should keep the successful result when an older list or detail request resolves late
- [x] [경계] `PostList` — should hide the previous draft and personal like state when the account changes
- [x] [경계] `following` — should include all ten from one offline muted channel beyond page one when its posts predate the follow
- [x] [경계] `following` — should fetch only the newest ten by date and id in one query when eleven posts span followed channels with ties
- [x] [경계] `following` — should return the full preview when the post has exactly one hundred twenty visible characters
- [x] [경계] `following` — should preserve emoji and combining clusters at the cutoff when a liked post has one hundred twenty one visible characters
- [x] [경계] `FollowingPage` — should discard late account and predeletion responses when changing users or deleting a post
- [x] [경계] `FollowingPage` — should show independent empty news or real cards when the channel list is empty or fails
- [x] [경계] `create` — should keep registrations independent when two members submit the same key
- [x] [경계] `cleanup` — should preserve live registration replay and clear only expired history when cleanup crosses a thousand rows
- [x] [경계] `CommunityPostController` — should avoid shared caching of viewer state and news when responses vary by account
- [x] [경계] `create` — should replay the original id without another success when normalized input matches at the rate limit
- [x] [경계] `delete` — should omit deleted content from list and return 404 on detail and repeated delete when deletion succeeded

### 예외

- [x] [예외] `CommunityPostController` — should return 401 for all changes when signed out
- [x] [예외] `CommunityPostController` — should return 403 for all management calls when a member or operator tries them
- [x] [예외] `CommunityPostController` — should return 403 for all management calls when the streamer has not agreed
- [x] [예외] `edit` — should return 404 and preserve the post when another streamer edits or deletes it
- [x] [예외] `list` — should return 400 when the cursor is malformed or belongs to another channel
- [x] [예외] `create` — should reject with 400 on create and edit when trimmed text is empty or missing
- [x] [예외] `edit` — should reject with 400 on create and edit when text has two thousand and one visible characters
- [x] [예외] `PostEditor` — should retain input and show the reason when creating or editing empty or oversized text
- [x] [예외] `create` — should return 400 without writing when the registration key is missing or malformed
- [x] [예외] `create` — should reject changed text with 422 but create another post with a fresh key when a registration already succeeded
- [x] [예외] `PostEditor` — should show the latest post alongside the draft when saving conflicts
- [x] [예외] `like` — should return 403 with duration or permanent notice and no reason when adding a new like during a channel restriction
- [x] [예외] `PostLikeButton` — should show the duration or permanent notice without adding a like when restricted
- [x] [예외] `create` — should roll back post and request changes when recording success fails during creation or editing
- [x] [예외] `like` — should roll back reaction and count together when the count update fails on like or cancellation
- [x] [예외] `delete` — should restore requests likes and post when deletion fails midway
- [x] [예외] `edit` — should return 503 without partial changes when a member or post lock times out
- [x] [예외] `like` — should reject new likes with 503 but allow reads and cancellation when restriction lookup fails
- [x] [예외] `PostList` — should preserve drafts and loaded rows for retry and block duplicate clicks when saving is pending then fails
- [x] [예외] `following` — should return 401 when a guest requests following posts
- [x] [예외] `FollowingPage` — should redirect to login when the news request returns 401
- [x] [예외] `CommunityPostPage` — should clear content and link back to the list or home when a card or direct address points to a deleted post
- [x] [예외] `FollowingPage` — should retry only news and keep live video offline and category views usable when news alone fails
- [x] [예외] `edit` — should reject missing and nonpositive versions with 400 when editing a post
- [x] [예외] `PostList` — should distinguish empty content from a failed read and retry in place when loading the first page fails
- [x] [예외] `PostLikeButton` — should keep the old count and permit retry when a reaction fails

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
|---|---|---|
| [예외] `CommunityPostController` — should return 401 for all changes when signed out | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:46,75,79` | 기존 스튜디오·기본 인증 |
| [예외] `CommunityPostController` — should return 403 for all management calls when the streamer has not agreed | `backend/src/main/java/com/livestream/channel/StudioTermsWebConfig.java:21-23`, `backend/src/main/java/com/livestream/channel/StudioTermsInterceptor.java:29` | #35 |
| [예외] `following` — should return 401 when a guest requests following posts | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:46,79` | 기본 인증 |

---

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
|---|---|---|---|
| `frontend/src/components/RestrictMemberModal.test.tsx:28-31` | 다시보기·후원 숨김과 댓글 작성·수정 제한 및 기존 댓글 유지 | 기존 단언을 유지하고 새 좋아요 제한도 확인 | 채팅에서 활동 제한을 걸 때 효과 안내 |
| `frontend/src/pages/StudioRestrictionsPage.test.tsx:78-81` | 같은 기존 안내 | 기존 단언을 유지하고 새 좋아요 제한도 확인 | 스튜디오에서도 효과 안내 |

두 테스트의 제목은 위 RestrictMemberModal·StudioRestrictionsPage 시나리오로 바꾼다. `frontend/src/pages/FollowingPage.test.tsx:98-109`의 전체 탭 순서와 채널 0건 안내는 그대로 유지한다. 예시 글 자체를 단언한 테스트는 없어 실제 카드·빈 상태·실패 검증을 추가한다.

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
|---|---|
| `frontend/src/pages/FollowingPage.test.tsx:19-25,50-53` | 현재 회원과 소식 조회 응답 준비 |
| `frontend/src/pages/CategoryFollow.test.tsx:31-37,59-64` | 카테고리용 가짜 응답과 소식 요청 분리 |
| `frontend/src/pages/VideoDiscovery.test.tsx:21-31,67-68` | 팔로잉을 열 때 회원과 빈 소식 응답 준비 |
| `frontend/src/components/Sidebar.test.tsx:71,86-92` | 회원으로 팔로잉에 들어갈 때 빈 소식 응답 준비 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
|---|---|---|
| 1. 방송 종료 시 공개 읽기·상세 이동, 내 채널 관리·역할·약관 동의와 취소 | 테스트 | [정상] `list` — should return matching public items and detail with viewer permissions when an offline channel is read anonymously or by a member<br>[정상] `CommunityPage` — should open the post from the offline channel link without management controls when a guest or owner browses publicly<br>[정상] `MyChannelPage` — should show management only on the consenting streamer owner tab when switching roles and tabs<br>[정상] `MyChannelPage` — should reload the channel on the same tab after consent and keep public reading after cancellation when terms are pending<br>[예외] `CommunityPostController` — should return 401 for all changes when signed out<br>[예외] `CommunityPostController` — should return 403 for all management calls when a member or operator tries them<br>[예외] `CommunityPostController` — should return 403 for all management calls when the streamer has not agreed<br>[예외] `edit` — should return 404 and preserve the post when another streamer edits or deletes it<br>[정상] `community` — should send the approved paths methods bodies versions and registration header when reading and changing posts |
| 2. 같은 시각·추가·기준 삭제·20/21개·잘못된 커서 | 테스트 | [경계] `list` — should return twenty ordered posts and a null cursor when exactly twenty exist<br>[경계] `list` — should return twenty then one without duplicates when tied dates among twenty one posts meet a new post and a deleted cursor row<br>[예외] `list` — should return 400 when the cursor is malformed or belongs to another channel<br>[정상] `PostList` — should append the remaining post and hide more when the last cursor is null |
| 3. 등록·수정 0/1자와 2,000/2,001자·줄바꿈·일반 글·입력 유지 | 테스트 | [경계] `create` — should accept one visible character on create and edit when surrounded by whitespace<br>[경계] `edit` — should preserve two thousand Korean characters on create and edit when the body reaches the limit<br>[정상] `create` — should trim edges and normalize internal line breaks when saving and editing multiline text<br>[정상] `PostList` — should display line breaks and literal markup when reading formatted text<br>[예외] `create` — should reject with 400 on create and edit when trimmed text is empty or missing<br>[예외] `edit` — should reject with 400 on create and edit when text has two thousand and one visible characters<br>[예외] `PostEditor` — should retain input and show the reason when creating or editing empty or oversized text |
| 4. 등록 번호 재시도·동시 처리·400/404/422 우선순위·화면 수명 | 테스트 | [경계] `create` — should return 201 with one id and store one post and success when concurrent submissions and a lost response retry share a key<br>[예외] `create` — should return 400 without writing when the registration key is missing or malformed<br>[예외] `create` — should reject changed text with 422 but create another post with a fresh key when a registration already succeeded<br>[경계] `create` — should return 404 even for changed valid text but 400 for blank or oversized text when replaying a deleted registration<br>[경계] `PostEditor` — should reuse the key only for an uncertain retry when input changes or a new submission follows success<br>[경계] `PostEditor` — should discard the draft and key when navigating away or reloading after an uncertain result<br>[경계] `create` — should replay the original id without another success when normalized input matches at the rate limit |
| 5. 두 앱 5/6회·삭제·60초 직전과 도달·거절 24시간 직전과 도달 | 테스트 | [경계] `create` — should allow five successes and return one 429 when two apps race six valid creates and edits for one member<br>[경계] `create` — should reject a sixth write with 429 and keep the fifth success counted after deletion when its age is just under sixty seconds<br>[경계] `create` — should allow the next write when a counted success is exactly sixty seconds old<br>[경계] `create` — should replay 429 despite freed capacity when the denial is just under twenty four hours old<br>[경계] `create` — should judge the same key anew before cleanup when the denial reaches twenty four hours |
| 6. 두 창 204/409·순서·버전·반응 독립·입력 유지 | 테스트 | [경계] `edit` — should keep order and the first 204 edit and return 409 for the second when two windows save version one<br>[경계] `edit` — should preserve version and edit time and accept the pending edit when likes change during editing<br>[예외] `PostEditor` — should show the latest post alongside the draft when saving conflicts<br>[정상] `PostEditor` — should submit the displayed version and refresh the edited text when the owner saves a revision |
| 7. 중복·동시 좋아요와 취소·회원별 행과 개수·로그인 이동 | 테스트 | [경계] `like` — should return 204 each time and match list and detail counts to distinct rows when members repeat and race likes and cancellations<br>[정상] `PostLikeButton` — should go to login when a guest presses like<br>[정상] `PostLikeButton` — should refresh the count and personal state when a member likes then unlikes |
| 8. 제한 중 신규·반복·취소·기간·영구·해제·만료·다른 채널·안내 두 곳 | 테스트 | [예외] `like` — should return 403 with duration or permanent notice and no reason when adding a new like during a channel restriction<br>[경계] `unlike` — should return 204 for repeated likes and cancellation when a restriction starts after liking<br>[정상] `like` — should accept new likes when a restriction is lifted or expired or applies to another channel<br>[예외] `PostLikeButton` — should show the duration or permanent notice without adding a like when restricted<br>[정상] `RestrictMemberModal` — should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer<br>[정상] `StudioRestrictionsPage` — should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer in studio |
| 9. 삭제 확인·경쟁·영구 삭제·최소 기록과 정리 후 재생성 방지 | 테스트 | [정상] `PostList` — should warn of permanent post and reaction removal and delete only after confirmation when the owner chooses delete<br>[경계] `delete` — should remove prior and racing likes and reject later edits and reactions with 404 when deletion races edits and likes<br>[경계] `cleanup` — should retain only the original key identity and deleted state and prevent recreation when deleted successes expire<br>[경계] `delete` — should omit deleted content from list and return 404 on detail and repeated delete when deletion succeeded |
| 10. 중간 실패·잠금·제한 장애·늦은 조회·재시도·계정 전환 | 테스트 | [예외] `create` — should roll back post and request changes when recording success fails during creation or editing<br>[예외] `like` — should roll back reaction and count together when the count update fails on like or cancellation<br>[예외] `delete` — should restore requests likes and post when deletion fails midway<br>[예외] `edit` — should return 503 without partial changes when a member or post lock times out<br>[예외] `like` — should reject new likes with 503 but allow reads and cancellation when restriction lookup fails<br>[예외] `PostList` — should preserve drafts and loaded rows for retry and block duplicate clicks when saving is pending then fails<br>[경계] `PostList` — should keep the successful result when an older list or detail request resolves late<br>[경계] `PostList` — should hide the previous draft and personal like state when the account changes<br>[예외] `PostLikeButton` — should keep the old count and permit retry when a reaction fails |
| 11. 전체 팔로우에서 10/11개·동률·채널 편중·알림·팔로우 전·오프라인·둘째 페이지 | 테스트 | [경계] `following` — should include all ten from one offline muted channel beyond page one when its posts predate the follow<br>[경계] `following` — should fetch only the newest ten by date and id in one query when eleven posts span followed channels with ties |
| 12. 채널 추가·취소·관심 카테고리와 타 회원 배제·401과 로그인 이동 | 테스트 | [정상] `following` — should reflect additions and cancellations and exclude category only broadcasts and other accounts when follows change<br>[예외] `following` — should return 401 when a guest requests following posts<br>[예외] `FollowingPage` — should redirect to login when the news request returns 401<br>[정상] `FollowButton` — should refresh news for the current account when a channel is followed or unfollowed |
| 13. 카드와 상세 일치·120/121자·결합 문자·예시 및 그림 제거·원문 이동 | 테스트 | [경계] `following` — should return the full preview when the post has exactly one hundred twenty visible characters<br>[경계] `following` — should preserve emoji and combining clusters at the cutoff when a liked post has one hundred twenty one visible characters<br>[정상] `FollowingPostsSection` — should show matching channel name date preview likes and zero comments without samples or image slots when opening a card and its detail<br>[정상] `following` — should match the detail identity channel time and counts and preserve short text when returning a liked post |
| 14. 원문 왕복·갱신·삭제 안내와 복귀·이전 응답 배제 | 테스트 | [정상] `following` — should reflect edits and reaction counts then omit the deleted post when querying news again<br>[정상] `FollowingPage` — should refresh text and counts and remove deleted cards when returning from detail<br>[예외] `CommunityPostPage` — should clear content and link back to the list or home when a card or direct address points to a deleted post<br>[경계] `FollowingPage` — should discard late account and predeletion responses when changing users or deleting a post |
| 15. 채널 0건·실패와 독립된 소식 빈 상태·재시도·다른 칸 유지 | 테스트 | [경계] `FollowingPage` — should show independent empty news or real cards when the channel list is empty or fails<br>[예외] `FollowingPage` — should retry only news and keep live video offline and category views usable when news alone fails |

**커버리지:** AC 15개 / 시나리오 79개 / 미커버 0개 / 테스트 아닌 확인 0개

뺀 경계 없음. AC 명시 조건 밖의 아래 다섯 항목은 PRD와 승인된 계약을 명확히 하므로 AC 보강을 제안한다.

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
|---|---|---|
| 회원 간 등록 번호 충돌로 타인의 글 번호 노출 | 시나리오 | [경계] `create` — should keep registrations independent when two members submit the same key |
| 버전 누락·0으로 수정 충돌 검사 우회 | 시나리오 | [예외] `edit` — should reject missing and nonpositive versions with 400 when editing a post |
| 1,000건 초과 정리 시 유효한 성공 기록 손실 | 시나리오 | [경계] `cleanup` — should preserve live registration replay and clear only expired history when cleanup crosses a thousand rows |
| 첫 조회 장애를 빈 글 목록으로 오인 | 시나리오 | [예외] `PostList` — should distinguish empty content from a failed read and retry in place when loading the first page fails |
| 공용 캐시에서 회원별 반응·소식 노출 | 시나리오 | [경계] `CommunityPostController` — should avoid shared caching of viewer state and news when responses vary by account |

## Red 기록

### 기존 구현으로 통과
- should return 401 for all changes when signed out — SecurityConfig.java:46,75,79
- should return 403 for all management calls when the streamer has not agreed — StudioTermsWebConfig.java:21-23, StudioTermsInterceptor.java:29
- should return 401 when a guest requests following posts — SecurityConfig.java:46,79

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

### 실행 결과
- 백엔드 종료 1. 49개 중 위 3개 통과, 46개 실패. 운영자 요청에 FORBIDDEN 대신 STUDIO_TERMS_NOT_AGREED, 나머지 45개는 not implemented.
- 프론트 종료 1. 46개 중 기존 16개 통과, 이번 30개 실패. not implemented 또는 아직 없는 링크·문구·동작 단언 실패.
- 시나리오 79개, 추가·교체한 테스트 79개, 누락·이름 차이 0개.

백엔드 실패 목록
- should return matching public items and detail with viewer permissions when an offline channel is read anonymously or by a member
- should trim edges and normalize internal line breaks when saving and editing multiline text
- should accept new likes when a restriction is lifted or expired or applies to another channel
- should reflect additions and cancellations and exclude category only broadcasts and other accounts when follows change
- should reflect edits and reaction counts then omit the deleted post when querying news again
- should match the detail identity channel time and counts and preserve short text when returning a liked post
- should return twenty ordered posts and a null cursor when exactly twenty exist
- should return twenty then one without duplicates when tied dates among twenty one posts meet a new post and a deleted cursor row
- should accept one visible character on create and edit when surrounded by whitespace
- should preserve two thousand Korean characters on create and edit when the body reaches the limit
- should return 201 with one id and store one post and success when concurrent submissions and a lost response retry share a key
- should return 404 even for changed valid text but 400 for blank or oversized text when replaying a deleted registration
- should allow five successes and return one 429 when two apps race six valid creates and edits for one member
- should reject a sixth write with 429 and keep the fifth success counted after deletion when its age is just under sixty seconds
- should allow the next write when a counted success is exactly sixty seconds old
- should replay 429 despite freed capacity when the denial is just under twenty four hours old
- should judge the same key anew before cleanup when the denial reaches twenty four hours
- should keep order and the first 204 edit and return 409 for the second when two windows save version one
- should preserve version and edit time and accept the pending edit when likes change during editing
- should return 204 each time and match list and detail counts to distinct rows when members repeat and race likes and cancellations
- should return 204 for repeated likes and cancellation when a restriction starts after liking
- should remove prior and racing likes and reject later edits and reactions with 404 when deletion races edits and likes
- should retain only the original key identity and deleted state and prevent recreation when deleted successes expire
- should include all ten from one offline muted channel beyond page one when its posts predate the follow
- should fetch only the newest ten by date and id in one query when eleven posts span followed channels with ties
- should return the full preview when the post has exactly one hundred twenty visible characters
- should preserve emoji and combining clusters at the cutoff when a liked post has one hundred twenty one visible characters
- should keep registrations independent when two members submit the same key
- should preserve live registration replay and clear only expired history when cleanup crosses a thousand rows
- should avoid shared caching of viewer state and news when responses vary by account
- should replay the original id without another success when normalized input matches at the rate limit
- should omit deleted content from list and return 404 on detail and repeated delete when deletion succeeded
- should return 403 for all management calls when a member or operator tries them
- should return 404 and preserve the post when another streamer edits or deletes it
- should return 400 when the cursor is malformed or belongs to another channel
- should reject with 400 on create and edit when trimmed text is empty or missing
- should reject with 400 on create and edit when text has two thousand and one visible characters
- should return 400 without writing when the registration key is missing or malformed
- should reject changed text with 422 but create another post with a fresh key when a registration already succeeded
- should return 403 with duration or permanent notice and no reason when adding a new like during a channel restriction
- should roll back post and request changes when recording success fails during creation or editing
- should roll back reaction and count together when the count update fails on like or cancellation
- should restore requests likes and post when deletion fails midway
- should return 503 without partial changes when a member or post lock times out
- should reject new likes with 503 but allow reads and cancellation when restriction lookup fails
- should reject missing and nonpositive versions with 400 when editing a post

프론트 실패 목록
- should open the post from the offline channel link without management controls when a guest or owner browses publicly
- should show management only on the consenting streamer owner tab when switching roles and tabs
- should reload the channel on the same tab after consent and keep public reading after cancellation when terms are pending
- should append the remaining post and hide more when the last cursor is null
- should display line breaks and literal markup when reading formatted text
- should go to login when a guest presses like
- should refresh the count and personal state when a member likes then unlikes
- should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer
- should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer in studio
- should warn of permanent post and reaction removal and delete only after confirmation when the owner chooses delete
- should refresh news for the current account when a channel is followed or unfollowed
- should show matching channel name date preview likes and zero comments without samples or image slots when opening a card and its detail
- should refresh text and counts and remove deleted cards when returning from detail
- should send the approved paths methods bodies versions and registration header when reading and changing posts
- should submit the displayed version and refresh the edited text when the owner saves a revision
- should reuse the key only for an uncertain retry when input changes or a new submission follows success
- should discard the draft and key when navigating away or reloading after an uncertain result
- should keep the successful result when an older list or detail request resolves late
- should hide the previous draft and personal like state when the account changes
- should discard late account and predeletion responses when changing users or deleting a post
- should show independent empty news or real cards when the channel list is empty or fails
- should retain input and show the reason when creating or editing empty or oversized text
- should show the latest post alongside the draft when saving conflicts
- should show the duration or permanent notice without adding a like when restricted
- should preserve drafts and loaded rows for retry and block duplicate clicks when saving is pending then fails
- should redirect to login when the news request returns 401
- should clear content and link back to the list or home when a card or direct address points to a deleted post
- should retry only news and keep live video offline and category views usable when news alone fails
- should distinguish empty content from a failed read and retry in place when loading the first page fails
- should keep the old count and permit retry when a reaction fails

## Green 기록

### 준비 코드 수정
- frontend/src/pages/FollowingPage.test.tsx:11,23 — 회원 조회 결과와 빈 소식을 준비해 기존 칸 순서를 검증한다.
- frontend/src/pages/CategoryFollow.test.tsx:11, frontend/src/pages/VideoDiscovery.test.tsx:13, frontend/src/components/Sidebar.test.tsx:13 — 소식 조회를 빈 응답으로 분리했다.
- backend/src/test/java/com/livestream/community/CommunityPostIntegrationTest.java:194,422-424,697 — 같은 테스트의 빈 글·누락 검사에 같은 첫 글을 사용한다. 각 입력마다 준비 글을 삽입하면 두 번째 검사에서 성공 이력이 두 건이 됐다.
- frontend/src/pages/CommunityPage.test.tsx:31 — 카테고리 탭의 변경 내역을 빈 객체로 준비했다.

### 승인한 기대값 변경
- backend/src/test/java/com/livestream/community/CommunityPostIntegrationTest.java:510 — 확정 사양 6절대로 영구 제한은 종료 시각과 ‘영구’라는 단어 없이 ‘이 채널에서 활동이 제한되었습니다’와 정확히 일치하는지 검사한다.

### 장치에 기대는 테스트
- should return 201 with one id and store one post and success when concurrent submissions and a lost response retry share a key — backend/src/main/resources/db/migration/V44__community_post.sql:35-39 등록 번호 고유 색인 (기존 마이그레이션 파일을 편집하지 않고 검증용 임시 스키마에서만 확인)
- should allow five successes and return one 429 when two apps race six valid creates and edits for one member — backend/src/main/resources/mapper/community/CommunityPostMapper.xml:37 회원 잠금 FOR UPDATE WAIT 5
- should return 204 each time and match list and detail counts to distinct rows when members repeat and race likes and cancellations — backend/src/main/resources/mapper/community/CommunityPostMapper.xml:44 게시글 잠금 FOR UPDATE WAIT 5, backend/src/main/resources/db/migration/V44__community_post.sql:18 좋아요 기본 키 (검증용 임시 스키마)
- should remove prior and racing likes and reject later edits and reactions with 404 when deletion races edits and likes — backend/src/main/resources/mapper/community/CommunityPostMapper.xml:44 게시글 잠금 FOR UPDATE WAIT 5
- should return 503 without partial changes when a member or post lock times out — backend/src/main/resources/mapper/community/CommunityPostMapper.xml:37,44 회원·게시글 잠금 FOR UPDATE WAIT 5

### 실행 결과
- 등록·수정 경합은 한 Oracle에 두 서비스 인스턴스와 독립 트랜잭션을 사용했다. 같은 키 동시 등록 4건과 재시도 1건의 결과는 201과 같은 번호, 글 1건·성공 1건이다. 등록·수정 6건은 성공 5건·횟수 초과 1건이다. 장치를 뺀 비교는 AC 검증에서 진행한다.
- 동일 영역 백엔드 58개, 프론트 79개 파일 912개 통과. 이번 시나리오 79개 포함. 타입 검사와 린트 종료 0, 기존 MyPointsPage.tsx:148,159 경고 2개. coverage 명령 미설정.
- 첫 실행에서 팔로잉 페이지의 기본 내보내기가 소식 부품으로 함께 이동해 8개 파일을 읽지 못했다. 해당 내보내기를 페이지에 복구했다. 준비 코드 수정 후 개별 재검증 통과.
- 기존 StudioVideosPage.test.tsx:83의 9,999ms 검사에서 ‘저장 중’을 찾지 못한 실패 1회. 변경 없이 해당 파일 12개와 같은 영역 912개를 다시 실행해 통과했다.
