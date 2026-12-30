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

### 검증 후 추가

- [x] [경계] `like` — should reject a new like one database tick before restriction expiry and accept it exactly at expiry when the decision time is fixed
- [x] [경계] `delete` — should block a new like after existing likes are removed and return 404 after commit when deletion pauses before removing the post

### 리뷰 후 추가

- [x] [경계] `FollowButton` — should exclude the unfollowed channel when the first news response is held until unfollow succeeds and then released
- [x] [예외] `PostList` — should keep only surviving posts and offer retry when deletion returns 204 and the subsequent list read fails with 503
- [x] [경계] `create` — should replay the denial without a server error when a latch pauses the duplicate before reading its result and cleanup runs across the twenty four hour boundary
- [x] [경계] `create` — should never record six successes within sixty seconds when a latch pauses the sixth write after reading database time and deletion clears the oldest timestamp just after expiry

- [x] [예외] `CommunityPostPage` — should hide the body and show the deleted notice and return link when a deferred delete is released with 204 after opening its detail and the detail refetch returns 503

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
|---|---|---|
| [경계] `like` — should reject a new like one database tick before restriction expiry and accept it exactly at expiry when the decision time is fixed | backend/src/main/resources/mapper/chat/ChatRestrictionMapper.xml:16, CommunityPostService.java:143 | #208 Green |
| [경계] `delete` — should block a new like after existing likes are removed and return 404 after commit when deletion pauses before removing the post | backend/src/main/resources/mapper/community/CommunityPostMapper.xml:44, CommunityPostService.java:132–141 | #208 Green |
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
| 5. 두 앱 5/6회·삭제·60초 직전과 도달·거절 24시간 직전과 도달 | 테스트 | [경계] `create` — should allow five successes and return one 429 when two apps race six valid creates and edits for one member<br>[경계] `create` — should reject a sixth write with 429 and keep the fifth success counted after deletion when its age is just under sixty seconds<br>[경계] `create` — should allow the next write when a counted success is exactly sixty seconds old<br>[경계] `create` — should replay 429 despite freed capacity when the denial is just under twenty four hours old<br>[경계] `create` — should judge the same key anew before cleanup when the denial reaches twenty four hours<br>[경계] `create` — should replay the denial without a server error when a latch pauses the duplicate before reading its result and cleanup runs across the twenty four hour boundary<br>[경계] `create` — should never record six successes within sixty seconds when a latch pauses the sixth write after reading database time and deletion clears the oldest timestamp just after expiry |
| 6. 두 창 204/409·순서·버전·반응 독립·입력 유지 | 테스트 | [경계] `edit` — should keep order and the first 204 edit and return 409 for the second when two windows save version one<br>[경계] `edit` — should preserve version and edit time and accept the pending edit when likes change during editing<br>[예외] `PostEditor` — should show the latest post alongside the draft when saving conflicts<br>[정상] `PostEditor` — should submit the displayed version and refresh the edited text when the owner saves a revision |
| 7. 중복·동시 좋아요와 취소·회원별 행과 개수·로그인 이동 | 테스트 | [경계] `like` — should return 204 each time and match list and detail counts to distinct rows when members repeat and race likes and cancellations<br>[정상] `PostLikeButton` — should go to login when a guest presses like<br>[정상] `PostLikeButton` — should refresh the count and personal state when a member likes then unlikes |
| 8. 제한 중 신규·반복·취소·기간·영구·해제·만료·다른 채널·안내 두 곳 | 테스트 | [예외] `like` — should return 403 with duration or permanent notice and no reason when adding a new like during a channel restriction<br>[경계] `unlike` — should return 204 for repeated likes and cancellation when a restriction starts after liking<br>[정상] `like` — should accept new likes when a restriction is lifted or expired or applies to another channel<br>[예외] `PostLikeButton` — should show the duration or permanent notice without adding a like when restricted<br>[정상] `RestrictMemberModal` — should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer<br>[정상] `StudioRestrictionsPage` — should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer in studio<br>[경계] `like` — should reject a new like one database tick before restriction expiry and accept it exactly at expiry when the decision time is fixed |
| 9. 삭제 확인·경쟁·영구 삭제·최소 기록과 정리 후 재생성 방지 | 테스트 | [정상] `PostList` — should warn of permanent post and reaction removal and delete only after confirmation when the owner chooses delete<br>[경계] `delete` — should remove prior and racing likes and reject later edits and reactions with 404 when deletion races edits and likes<br>[경계] `cleanup` — should retain only the original key identity and deleted state and prevent recreation when deleted successes expire<br>[경계] `delete` — should omit deleted content from list and return 404 on detail and repeated delete when deletion succeeded<br>[경계] `delete` — should block a new like after existing likes are removed and return 404 after commit when deletion pauses before removing the post<br>[예외] `PostList` — should keep only surviving posts and offer retry when deletion returns 204 and the subsequent list read fails with 503 |
| 10. 중간 실패·잠금·제한 장애·늦은 조회·재시도·계정 전환 | 테스트 | [예외] `create` — should roll back post and request changes when recording success fails during creation or editing<br>[예외] `like` — should roll back reaction and count together when the count update fails on like or cancellation<br>[예외] `delete` — should restore requests likes and post when deletion fails midway<br>[예외] `edit` — should return 503 without partial changes when a member or post lock times out<br>[예외] `like` — should reject new likes with 503 but allow reads and cancellation when restriction lookup fails<br>[예외] `PostList` — should preserve drafts and loaded rows for retry and block duplicate clicks when saving is pending then fails<br>[경계] `PostList` — should keep the successful result when an older list or detail request resolves late<br>[경계] `PostList` — should hide the previous draft and personal like state when the account changes<br>[예외] `PostLikeButton` — should keep the old count and permit retry when a reaction fails |
| 11. 전체 팔로우에서 10/11개·동률·채널 편중·알림·팔로우 전·오프라인·둘째 페이지 | 테스트 | [경계] `following` — should include all ten from one offline muted channel beyond page one when its posts predate the follow<br>[경계] `following` — should fetch only the newest ten by date and id in one query when eleven posts span followed channels with ties |
| 12. 채널 추가·취소·관심 카테고리와 타 회원 배제·401과 로그인 이동 | 테스트 | [정상] `following` — should reflect additions and cancellations and exclude category only broadcasts and other accounts when follows change<br>[예외] `following` — should return 401 when a guest requests following posts<br>[예외] `FollowingPage` — should redirect to login when the news request returns 401<br>[정상] `FollowButton` — should refresh news for the current account when a channel is followed or unfollowed<br>[경계] `FollowButton` — should exclude the unfollowed channel when the first news response is held until unfollow succeeds and then released |
| 13. 카드와 상세 일치·120/121자·결합 문자·예시 및 그림 제거·원문 이동 | 테스트 | [경계] `following` — should return the full preview when the post has exactly one hundred twenty visible characters<br>[경계] `following` — should preserve emoji and combining clusters at the cutoff when a liked post has one hundred twenty one visible characters<br>[정상] `FollowingPostsSection` — should show matching channel name date preview likes and zero comments without samples or image slots when opening a card and its detail<br>[정상] `following` — should match the detail identity channel time and counts and preserve short text when returning a liked post |
| 14. 원문 왕복·갱신·삭제 안내와 복귀·이전 응답 배제 | 테스트 | [정상] `following` — should reflect edits and reaction counts then omit the deleted post when querying news again<br>[정상] `FollowingPage` — should refresh text and counts and remove deleted cards when returning from detail<br>[예외] `CommunityPostPage` — should clear content and link back to the list or home when a card or direct address points to a deleted post<br>[경계] `FollowingPage` — should discard late account and predeletion responses when changing users or deleting a post<br>[예외] `CommunityPostPage` — should hide the body and show the deleted notice and return link when a deferred delete is released with 204 after opening its detail and the detail refetch returns 503 |
| 15. 채널 0건·실패와 독립된 소식 빈 상태·재시도·다른 칸 유지 | 테스트 | [경계] `FollowingPage` — should show independent empty news or real cards when the channel list is empty or fails<br>[예외] `FollowingPage` — should retry only news and keep live video offline and category views usable when news alone fails |

**커버리지:** AC 15개 / 시나리오 86개 / 미커버 0개 / 테스트 아닌 확인 0개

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
- 재리뷰 후 상세 삭제 상태 반영을 확인했다. 화면 pages 48개 파일 652건 통과.
- 리뷰 후 보강한 서버 53건과 화면 pages 48파일 651건 통과. 잠금 전에는 거절 재시도 1건이 서버 오류, 여섯 번째 등록 1건이 성공했다. 잠금 후에는 두 건 모두 횟수 초과로 거절하고 정리와 삭제가 끝났음을 확인했다.
- 검증 후 추가한 AC 8·9는 운영 코드 변경 없이 원본 Oracle 통합 테스트 51건 모두 통과했다. 제한 종료 1µs 전 반응 0건, 종료 시점 1건이다. 삭제 중 반응 1건은 대기 후 글 없음으로 거절되고 글과 반응은 0건이다.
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

### 검증 후 추가
- AC 8·9는 기존 구현으로 통과한다. 빌드 출력에서만 종료 비교를 >=로 바꾸고 게시글 잠금을 뺐을 때 종료 시점에 ChannelRestrictedException, 삭제 중 좋아요가 대기 없이 성공해 AssertionError가 발생했다. 기존 잠금 시간 초과 검사도 실패했다. Gradle 종료 1, 51건 중 3건 실패. 첫 임시 실행은 빌드 경로 중복으로 테스트 전 중단돼 경로 수정 후 실행했다.

### 리뷰 후 추가
- Oracle 통합 테스트 종료 1, 53건 중 새 테스트 2건 실패. 중복 거절 재생은 prior가 null이라 NullPointerException, 삭제와 겹친 여섯 번째 쓰기는 횟수 초과 예외 없이 성공했다. 삭제 경쟁은 기존 세 요청과 동시에 출발한 네 번째 요청이 삭제 성공을 기다렸다가 수정해 404를 확인한다. 기존 단언을 유지했다.
- 화면 테스트 종료 1, 29건 중 새 테스트 2건 실패. 팔로우 취소 후 빈 상태를 찾지 못했고 삭제한 글의 본문 요소가 남았다. 시나리오 85건과 테스트 이름 불일치 0건.

### 재리뷰 후 추가
- 화면 30건 중 새 테스트 1건 실패, 종료 1. 삭제가 완료되고 상세 재조회가 실패한 뒤 ‘삭제된 게시글입니다’를 찾지 못했다.

## Green 기록

### 준비 코드 수정
- frontend/src/pages/FollowingPage.test.tsx:11,23 — 회원 조회 결과와 빈 소식을 준비해 기존 칸 순서를 검증한다.
- frontend/src/pages/CategoryFollow.test.tsx:11, frontend/src/pages/VideoDiscovery.test.tsx:13, frontend/src/components/Sidebar.test.tsx:13 — 소식 조회를 빈 응답으로 분리했다.
- backend/src/test/java/com/livestream/community/CommunityPostIntegrationTest.java:194,422-424,697 — 같은 테스트의 빈 글·누락 검사에 같은 첫 글을 사용한다. 각 입력마다 준비 글을 삽입하면 두 번째 검사에서 성공 이력이 두 건이 됐다.
- frontend/src/pages/CommunityPage.test.tsx:31 — 카테고리 탭의 변경 내역을 빈 객체로 준비했다.

### 승인한 기대값 변경
- backend/src/test/java/com/livestream/community/CommunityPostIntegrationTest.java:510 — 확정 사양 6절대로 영구 제한은 종료 시각과 ‘영구’라는 단어 없이 ‘이 채널에서 활동이 제한되었습니다’와 정확히 일치하는지 검사한다.

### 장치에 기대는 테스트
- should replay the denial without a server error when a latch pauses the duplicate before reading its result and cleanup runs across the twenty four hour boundary — backend/src/main/resources/mapper/community/CommunityPostMapper.xml:58 요청 기록 잠금 FOR UPDATE WAIT 5 (Red에서 잠금 없이 실패 확인)
- should never record six successes within sixty seconds when a latch pauses the sixth write after reading database time and deletion clears the oldest timestamp just after expiry — backend/src/main/resources/mapper/community/CommunityPostMapper.xml:58 요청 기록 잠금 FOR UPDATE WAIT 5 (Red에서 잠금 없이 실패 확인)
- should block a new like after existing likes are removed and return 404 after commit when deletion pauses before removing the post — backend/src/main/resources/mapper/community/CommunityPostMapper.xml:44 게시글 잠금 FOR UPDATE WAIT 5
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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

테스트의 메서드와 행은 backend/src/test/java/com/livestream/community/CommunityPostIntegrationTest.java, 화면 행은 frontend/src/pages/CommunityPage.test.tsx 기준이다. 서비스는 CommunityPostService.java, SQL은 CommunityPostMapper.xml, 화면 구현은 CommunityPage.tsx다. 각 테스트의 Given·When·Then은 위 AC 대조표 순서와 같다.

### AC 1 — 방송 종료 채널과 공유 주소의 공개 읽기, 관리 권한과 약관 복귀

✅ 충족
- 테스트: publicRead·foreign·anonymous·role·terms (265,685,856–874), 화면 110–164, community.test.ts:7
- 구현: SecurityConfig.java:66–70, CommunityPostController.java:19–58, MyChannelPage.tsx:106–114, 화면 구현 18–25,104–114
- 근거: 목록과 상세의 본문·권한 일치, 401·403·404 및 다른 작성자의 원문 보존을 확인한다. 안내 취소 후 관리 입력이 없으며 동의하면 같은 탭에서 채널을 다시 읽는다. 공개 링크는 관리 권한이 있어도 버튼을 숨긴다.

### AC 2 — 동률 글 20/21개와 기준 글 삭제 뒤 더보기

✅ 충족
- 테스트: last·more·invalidCursor (282–311), 화면 168–175
- 구현: 서비스 51–56, SQL 13–20, PostCursor.java:12–26, 화면 구현 43–68
- 근거: 동률 번호순 20개와 새 글 추가·기준 행 삭제 후 남은 한 번호를 대조한다. 마지막 커서는 null이고 형식 오류와 타 채널은 400이다.

### AC 3 — 등록·수정의 길이, 줄바꿈과 평문

✅ 충족
- 테스트: normalize·minimum·empty·maximum·oversized (317–326,420–425,648–651,695–698), 화면 178–183,452–468
- 구현: 서비스 196–208, SQL 89–96, 화면 구현 90,165–195, CommunityPage.module.css:25
- 근거: 공백 제거 후 0/1자, 한글 2,000/2,001자 양쪽과 저장 후 읽기, 실패 시 400과 입력·이유 유지, 줄바꿈 및 태그를 평문으로 표시하는지 확인한다.

### AC 4 — 같은 번호의 동시 등록과 응답 유실 후 재시도

✅ 충족
- 테스트: duplicate·deletedKey·invalidKey·changed·rateReplay (329–351,410–442), 화면 414–450
- 구현: 서비스 82–111,185–194, V44__community_post.sql:35–39, 화면 구현 132–155,185–189
- 근거: 4건과 재시도 1건이 같은 201 번호, 글과 성공 각 1행이다. 키 오류 400, 변경 422, 새 번호, 삭제 후 404보다 빈 글·초과 400 우선, 이동·재마운트 시 번호 폐기를 확인한다. 고유 색인을 제거하면 서로 다른 번호가 발급됐다.

### AC 5 — 두 앱에서 한 회원의 5/6회, 60초와 24시간

✅ 충족
- 테스트: twoApps·beforeMinute·minute·beforeDay·day (230–259,354–397)
- 구현: 서비스 89–125, SQL 36–38,49–60
- 근거: 시나리오 127행대로 같은 DB에 독립 트랜잭션을 여는 서비스 두 개로 재현했다. 5건 반영과 1건 거절, 삭제 후에도 유지되는 횟수, 60초와 24시간 각각 1µs 전과 정확한 경계를 확인한다. 회원 잠금을 빼면 6건이 성공했다.

### AC 6 — 두 창의 편집 충돌과 좋아요 독립

✅ 충족
- 테스트: conflict·likes (654–681), 화면 403–412,471–480
- 구현: 서비스 115–125, SQL 93–96,108–110, 화면 구현 137–182
- 근거: 첫 저장 204, 두 번째 409와 최초 순서·저장 내용, 좋아요 후 동일 버전·시각, 최신 글과 입력 동시 표시를 확인한다. 버전 증가를 빼면 두 번째도 204였다.

### AC 7 — 회원별 중복·동시 좋아요와 취소

✅ 충족
- 테스트: LikeTests.concurrent (480–497), 화면 253–269
- 구현: 서비스 139–153, SQL 99–111, V44__community_post.sql:18, 화면 구현 202–219
- 근거: 중복 등록·취소와 혼합 경쟁의 204, 행 수와 목록·상세 수, 비로그인 이동을 확인한다. 기본 키를 빼면 중복 INSERT가 성공하고 게시글 잠금을 빼면 204 대신 503이 발생했다.

### AC 8 — 활동 제한 중 새 좋아요와 기존 반응

⚠️ 부분 충족
- 테스트: release·blocked·restricted (464–477,500–513,740–752), 화면 271–279, RestrictMemberModal.test.tsx:28–32, StudioRestrictionsPage.test.tsx:78–82
- 구현: 서비스 139–153, ChatRestrictionMapper.xml:16, RestrictMemberModal.tsx:39, StudioRestrictionsPage.tsx:166
- 근거: 403의 기간·영구 문구와 사유 비공개, 반복·취소 204, 해제·다른 채널·만료 후 허용과 두 안내는 확인했다. Get-Content로 본 제한 종료 시각은 2000년과 2099년이다. rg로 찾은 기존 ChatRestrictionIntegrationTest.java:1375,1936,1948도 DB 현재 시각과 별개 문장으로 시각을 설정한다. 새 좋아요가 종료 직전 거절되고 정확히 종료 시점에 허용되는지는 검증하지 못한다.

### AC 9 — 삭제 확인과 수정·반응 경쟁, 정리 뒤 재생성 방지

⚠️ 부분 충족
- 테스트: DeleteTests.concurrent·removed·CleanupTests.deleted (758–785,805–822), 화면 186–198
- 구현: 서비스 129–136, SQL 39–45,112–137, CommunityRequestCleanup.java:16–21
- 근거: 확인 뒤 삭제, 404와 행 제거, 정리 뒤 최소 기록과 재등록 거부는 확인했다. 게시글 잠금을 제거한 Gradle 단독 변이 두 번 모두 DeleteTests.concurrent가 통과했다. 168–178행의 시작 장벽은 삭제가 반응을 지운 직후에 다른 좋아요가 끼는 순서를 보장하지 않는다. 구현은 잠그지만 이 경쟁 테스트는 잠금 누락을 잡지 못했다.

### AC 10 — 중간 실패·잠금 시간 초과·제한 장애와 늦은 응답

✅ 충족
- 테스트: recordFailure·countFailure·failedDelete·timeout·unavailableRestriction (446–458,516–546,701–726,788–799), 화면 200–240,282–291
- 구현: 서비스 88–111,129–181, 화면 구현 30–49,137–155, MyChannelPage.tsx:114, CommunityPostPage.tsx:14–28
- 근거: 실제 DB에서 중간 실패 후 글·기록·반응·수 보존과 503, 제한 조회 장애 시 읽기와 취소, 늦은 목록 취소와 계정 전환·재시도 상태를 확인한다. 각각의 잠금을 제거하면 timeout이 실패했다.

### AC 11 — 전체 팔로우 채널에서 최신 10개

✅ 충족
- 테스트: deep·mixed (595–615)
- 구현: 서비스 69–72, SQL 26–30
- 근거: 알림 없는 오프라인 채널의 팔로우 전 글 10건과 20개 추가 팔로우, 두 채널 11건에서 동률을 포함한 상위 10개 번호와 매퍼 호출 1회를 대조한다.

### AC 12 — 채널 팔로우 추가·취소와 로그인

✅ 충족
- 테스트: scope·anonymous (552–567,639–642), 화면 295–305,378–382
- 구현: SQL 26–30, SecurityConfig.java:70, FollowButton.tsx:36, FollowingPostsSection.tsx:10–17
- 근거: 다른 회원 및 카테고리 방송만으로는 빈 결과이고 추가·취소에 따라 번호가 변한다. 401과 로그인 이동도 확인했다.

### AC 13 — 카드 본문 120자와 상세 연결

✅ 충족
- 테스트: card·complete·preview (584–592,618–636), 화면 309–325
- 구현: 서비스 69–80, FollowingPostsSection.tsx:59–82
- 근거: 120자 전체와 121자 중 마지막 이모지·결합 문자 보존, 이름·시각·반응 수·댓글 0과 상세 주소 일치, 예시 및 그림 자리 부재를 확인한다.

### AC 14 — 원문 왕복과 삭제·계정 전환 뒤 갱신

✅ 충족
- 테스트: fresh (570–581), 화면 329–363,484–495
- 구현: SQL 26–30, FollowingPostsSection.tsx:10–17,61, CommunityPostPage.tsx:14–37
- 근거: 수정·좋아요 후 재조회, 삭제 뒤 카드 제거, 이전 계정과 삭제 전 지연 응답 무시, 삭제 안내와 목록 또는 홈 복귀를 확인한다.

### AC 15 — 채널 목록과 소식의 독립 조회·재시도

✅ 충족
- 테스트: 화면 365–376,384–399
- 구현: FollowingPage.tsx:149, FollowingPostsSection.tsx:9–32
- 근거: 채널 0건과 오류에서도 소식을 조회한다. 소식 재시도 때 채널 호출은 1회로 유지되고 라이브·오프라인·동영상·카테고리가 남는다.

### 요약

AC 15개 중 — ✅ 13 / ⚠️ 2 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `like` — should reject a new like one database tick before restriction expiry and accept it exactly at expiry when the decision time is fixed
- [ ] [경계] `delete` — should block a new like after existing likes are removed and return 404 after commit when deletion pauses before removing the post

### 가짜 테스트 목록

발견하지 않았다. (선택) CommunityPage.test.tsx:147–164는 취소 뒤 동의까지 마치고 공개 글을 연다. 취소 직후 동의 없이 공개 글을 여는 경우를 분리하면 더 직접적이다. 200–212는 목록의 늦은 응답을 다룬다. 상세도 같은 방식으로 늦게 완료시키면 두 경로를 구분할 수 있다.

### 실행한 명령 목록

동일 명령의 여러 범위는 순서대로 묶었다. 이슈 본문과 설정은 전달받은 값을 사용했다.

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 판정·변이·기록 절차 확인.
2. `git status -sb`, `Get-Date -Format yyyy-MM-dd`, `rg -n '^## |②' C:\tdd-harness\skills\test-scenarios\SKILL.md`, `rg -n '^## ' docs/result/scenarios/issue-208.md`, `git diff --name-only main...HEAD` → 작업 브랜치·날짜·190행 경계 규칙·대조표 위치·변경 파일 확인.
3. `Get-Content -Encoding UTF8`로 issue-208.md 251–276, CommunityPostIntegrationTest.java 1–330,331–605,606–876, CommunityPostMapper.xml, CommunityPostService.java, V44__community_post.sql, TestcontainersConfiguration.java 순으로 읽음 → 15개 AC의 단언, 잠금·제약·버전과 회차별 새 Oracle 사용자 확인.
4. `Copy-Item`으로 임시 백엔드를 만들고 `.\gradlew.bat test --tests 'CommunityPostIntegrationTest*'` 실행 → 임시 복사본은 Gradle 입력 누락으로 5회 모두 테스트 전 중단. `git diff --stat` 출력 없음. 원본 같은 명령 통과.
5. `Get-Content -Encoding UTF8 backend/build.gradle.kts` → 67행의 nginx.conf 입력 확인. `Copy-Item`으로 설정과 gradle.lockfile을 추가했다. 원본 V44는 그대로 두고 임시 복사본에만 회차별 V45를 추가하거나 매퍼 한 곳만 바꿨다. 매회 해당 임시 파일을 제거하거나 원본 매퍼를 복사했다.
6. 같은 Gradle 명령과 `Get-ChildItem build\test-results\test\*.xml` 및 `Get-Content -Encoding UTF8 -Raw`로 단독 변이별 실패 대조. 고유 색인 제거 시 예상한 duplicate 등 8건 실패(88–91과 재시도 92로 분리). 좋아요 기본 키 제거 시 LikeTests.concurrent 1건 실패(예외 없음). 회원 잠금 제거 시 twoApps·timeout 실패(6건 성공, 503 대신 204). 게시글 잠금 제거 시 LikeTests.concurrent·timeout 실패(204 대신 503, 대기 제한 초과), 예상한 DeleteTests.concurrent는 통과. 버전 증가 제거 시 conflict·likes·twoApps·normalize·minimum·maximum 6건 실패(409 대신 204 등). `git diff --stat` 출력 없음. 복원 후 같은 명령 통과.
7. 게시글 잠금 단독 변이로 같은 Gradle 명령 재실행 → 위와 동일한 2건만 실패. `git diff --stat` 출력 없음. 복원 후 같은 명령 통과.
8. `Get-Content -Encoding UTF8`로 CommunityPage.tsx, CommunityPage.test.tsx 1–280,281–496, FollowingPostsSection.tsx, CommunityPostPage.tsx 확인 → 입력·응답·계정·카드 전환과 단언 대조.
9. `rg -n '좋아요|should warn about irreversible|community|커뮤니티|PostList|FollowingPostsSection|onAgreed|white-space' frontend/src`에 관련 파일 필터 적용 → 제한 안내 두 곳, 화면 연결과 줄바꿈 확인. `Get-Content -Encoding UTF8`로 community.test.ts, CommunityPostController.java, PostCursor.java → 요청 계약과 커서 검증 확인.
10. `rg -n '두 앱|만료|활동 제한|동시|영구|경쟁' docs/result/prd/community.md`, 시나리오와 제한 매퍼·서비스의 `rg -n`, `git status --short` → 만료·삭제 기록·동시 실행 전제 확인, 작업 트리 변경 없음.
11. `rg -n '만료|expir|exactly' backend/src/test/java/com/livestream/chat -g '*Restriction*'`와 SecurityConfig·router·community.ts·CommunityRequestCleanup 및 ChatRestrictionIntegrationTest·MyChannelPage의 `rg -n` → 종료 시각 사례, 경로·인증·정리 작업·약관 복귀 확인.
12. frontend에서 `npx.cmd vitest run CommunityPage.test.tsx community.test.ts FollowingPage.test.tsx RestrictMemberModal.test.tsx StudioRestrictionsPage.test.tsx` → 5개 파일 62건 통과.
13. `git status -sb`, `Get-ChildItem backend/build/test-results/test/*CommunityPostIntegrationTest*.xml`과 `Measure-Object -Sum`, `rg -n '^## AC 검증' docs/result/scenarios/issue-208.md` → 변경 없음, 원본 49건, 기존 검증 절 없음.

---

## AC 검증 (재검증 2026-12-30)

> `harness:ac-verifier` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 8 — 제한 중 새 좋아요는 거부하고 반복·취소와 해제·만료 뒤 등록은 허용한다

✅ 충족
- 테스트: CommunityPostIntegrationTest.java:470–512,535–549,775–787의 `expiryBoundary`, `release`, `blocked`, `restricted`. CommunityPage.test.tsx:271–280, RestrictMemberModal.test.tsx:28–32, StudioRestrictionsPage.test.tsx:78–82.
- 구현: CommunityPostService.java:139–154에서 이미 누른 경우 먼저 반환하고 새 등록에만 제한을 확인한다. ChatRestrictionMapper.xml:16은 종료 시각이 없거나 현재보다 늦은 제한만 적용한다. CommunityPage.tsx:202–220, RestrictMemberModal.tsx:39, StudioRestrictionsPage.tsx:166에서 오류와 제한 효과를 안내한다.
- 근거: 실제 매퍼의 시계만 고정해 종료 1µs 전에는 거절과 0행, 종료 시각에는 성공과 1행·상세 1개를 확인했다. 비교를 ≥로 바꾸면 두 번 모두 정확히 만료된 시점에 ChannelRestrictedException으로 실패했다. HTTP 테스트에서 403과 기간·영구 문구, 사유 비공개, 기존 반응 반복·취소 204, 다른 채널·제한 해제·만료 뒤 204를 확인했다. 화면은 제한 응답 시 누르지 않은 상태를 유지한다.

### AC 9 — 삭제를 확인하면 기존 반응도 지워지고 뒤따르는 요청과 원래 번호 재등록은 404다

✅ 충족
- 테스트: CommunityPage.test.tsx:186–198, CommunityPostIntegrationTest.java:793–863,882–900의 `likeDuringDeletion`, `concurrent`, `removed`, `deleted`.
- 구현: CommunityPage.tsx:84,113–120, CommunityPostService.java:98,115–159, CommunityPostMapper.xml:39–45,112–137. 수정·삭제·반응이 같은 글을 잠그며 삭제 시 요청 기록을 분리하고 반응과 글을 순서대로 지운다. 정리 작업은 삭제된 최초 등록의 성공 시각만 비운다.
- 근거: 취소 시 호출 없음과 확인 시 본문 제거, 경쟁 후 글·반응 0행과 후속 수정·반응·상세·재삭제 404, 빈 목록을 확인했다. 기존 반응 삭제 직후 글 삭제를 멈추면 새 좋아요가 대기하다 커밋 뒤 글 없음으로 끝난다. 게시글 잠금만 빼면 두 번 모두 대기 단언이 실패했다. 정리 뒤 회원·종류·등록 번호와 삭제 상태 한 건만 남고 같은 번호는 404이며 글은 0행이다.

### 요약

AC 2개 중 — ✅ 2 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. (선택) CommunityPostIntegrationTest.java:846 부근 `DeleteTests.concurrent`의 `containsOnly(204, 404)`는 두 코드가 모두 나와야 통과한다. 수정과 좋아요가 삭제보다 앞서면 정상 결과 [204, 204, 204]도 실패한다. 삭제 전 두 성공과 삭제 후 404를 각각 실행 순서를 고정한 사례로 나눠 검증하는 것을 권한다. 삭제 후 요청 단언과 새 대기 검사가 별도로 있어 AC 판정은 유지한다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 재검증 절차 확인. 이슈와 설정은 전달받은 값 사용.
2. `git status --short --branch`, `Get-Date -Format yyyy-MM-dd`, `rg -n '②|^## 6' C:\tdd-harness\skills\test-scenarios\SKILL.md`, `rg --files` 필터 → 브랜치·날짜·양쪽 경계 기준과 파일 위치 확인.
3. `rg -n`으로 issue-208.md와 CommunityPostIntegrationTest.java 대상 시나리오 검색, `Get-Content -Encoding UTF8`으로 통합 테스트 468–550,773–902와 ChatRestrictionMapper.xml 1–20 확인 → 경계·경쟁 단언과 종료 비교 일치.
4. `rg -n '^' CommunityPostMapper.xml`, `Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md -Tail 25`, `Get-ChildItem`으로 빌드 매퍼 확인, CommunityPostService.java의 `rg -n` 및 `Get-Content -Encoding UTF8` 111–169 → 잠금·삭제·재등록 경로와 이전 기록 확인.
5. backend에서 JDK 21로 `.\gradlew.bat test -x processResources --tests 'CommunityPostIntegrationTest*'`를 변이별로 실행하고 `Get-ChildItem`과 `Get-Content -Raw -Encoding UTF8`로 결과 XML 대조. build/resources/main의 매퍼만 한 번에 한 곳씩 바꾸고 매번 원래 바이트를 복원했다. 종료 비교 ≥는 예상한 expiryBoundary와 별도로 DeleteTests.concurrent가 [204, 204, 204]에서 404가 없어 실패. 게시글 잠금 제거는 likeDuringDeletion에서 “Expecting code to raise a throwable.”, timeout에서 “Expecting value to be true but was false”로 실패. 예상에 포함한 LikeTests.concurrent는 통과. `git diff --stat` 출력 없음. 복원 후 같은 명령 51건 통과.
6. 예상과 달라 5번과 동일한 단독 변이 두 회차와 복원 검사를 반복했다. 종료 비교는 expiryBoundary만 실패했고 잠금 제거는 likeDuringDeletion과 timeout만 실패했다. `git diff --stat` 출력 없음. 복원 후 통과.
7. `rg -n`으로 frontend/src의 제한·삭제 문구와 처리 경로 검색, `rg -n -A 12`로 CommunityPage.test.tsx 두 사례, `Get-Content -Encoding UTF8`으로 CommunityPage.tsx 202–224 확인 → 취소·확인과 오류 표시 대조.
8. `git status -sb` 변경 없음. frontend에서 `npx.cmd vitest run CommunityPage.test.tsx RestrictMemberModal.test.tsx StudioRestrictionsPage.test.tsx` → 3개 파일 45건 통과.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 게시글·좋아요·등록 요청과 성공 시각 저장, 개수 제약 및 등록 고유 색인 — V44__community_post.sql
- ✅ 공개 목록·상세, 등록·수정·삭제, 좋아요·취소, 팔로잉 최근 소식 8개 API 및 응답 — CommunityPostController.java, CommunityPostService.java, CommunityPostMapper.java, CommunityPostMapper.xml, PostCursor.java, CommunityRequestCleanup.java
- ✅ 공개 읽기와 회원·스트리머 경로 구분, 오류 코드 추가 — SecurityConfig.java, ErrorCode.java
- ✅ 약관 동의 후 내 채널 복귀와 관리, 공개 목록·상세 및 채널에서 이동 — router.tsx, MyChannelPage.tsx, useStudioEntry.tsx, ChannelPage.tsx, ChannelPage.module.css, CommunityPage.tsx, CommunityPostPage.tsx, CommunityPage.module.css, api/community.ts
- ✅ 두 활동 제한 안내 — RestrictMemberModal.tsx, StudioRestrictionsPage.tsx
- ✅ 팔로우 변경 후 최근 소식 조회 및 예시 글 제거 — FollowingPage.tsx, FollowingPage.module.css, FollowingPostsSection.tsx, FollowButton.tsx, samplePosts.ts
- ✅ 승인된 테스트 제목 변경과 새 좋아요 안내 단언 추가, 기존 안내 단언 유지 — RestrictMemberModal.test.tsx, StudioRestrictionsPage.test.tsx
- ✅ 현재 회원과 빈 소식 응답 준비만 변경, 기존 단언·제목·입력 유지 — FollowingPage.test.tsx, CategoryFollow.test.tsx, VideoDiscovery.test.tsx, Sidebar.test.tsx
- ✅ 새 테스트에서 동일 글 준비와 카테고리 목만 변경, 승인된 영구 제한 문구 단언과 제한 만료·삭제 중 좋아요 사례 추가 — CommunityPostIntegrationTest.java, CommunityPage.test.tsx, community.test.ts

목록에 있으나 바뀌지 않음:
- 없음

### 🔴 1 — 팔로우 취소 뒤에 처음 도착한 최근 소식에 취소한 채널이 남는다

- 위치: `frontend/src/pages/FollowButton.tsx:34-36`, `frontend/src/pages/FollowingPostsSection.tsx:10-16`
- 상황: 팔로우 취소 응답을 기다리는 동안 팔로잉으로 이동한다. 취소가 저장되기 전에 첫 소식 조회가 해당 채널을 읽고, 취소 성공 응답 뒤에야 첫 조회 응답이 도착하면 취소한 채널의 글이 표시된다.
- 근거: 성공 시 `invalidateQueries`만 부른다. 설치된 TanStack Query의 `query.ts:720-727`은 최초 데이터가 아직 없는 요청이라면 취소 옵션이 있어도 진행 중인 약속을 그대로 돌려준다. 첫 조회를 명시적으로 취소한 뒤 현재 소식을 다시 조회해야 한다.
- 제안 시나리오: - [ ] [경계] `FollowButton` — should exclude the unfollowed channel when the first news response is held until unfollow succeeds and then released

### 🔴 2 — 삭제 성공 뒤 목록 갱신이 실패하면 지운 글과 관리 버튼이 남는다

- 위치: `frontend/src/pages/CommunityPage.tsx:30-35,52-65,83-88,103-116`
- 상황: 삭제를 확인해 204를 받은 직후 목록 GET만 503이면 이미 영구 삭제한 본문과 수정·삭제 버튼이 다시 활성화된다. 재시도할 때까지 삭제한 글을 다시 편집할 수 있다.
- 근거: 성공 후 진행 중인 조회를 취소하고 활성 목록을 무효화하지만 그 안의 삭제된 항목은 제거하지 않는다. 재조회 실패 시에도 보관한 페이지 전체를 오류 안내와 함께 그린다. 삭제가 확정된 번호만 기존 페이지들에서 먼저 빼고 나머지 글과 재시도는 유지해야 한다.
- 제안 시나리오: - [ ] [예외] `PostList` — should keep only surviving posts and offer retry when deletion returns 204 and the subsequent list read fails with 503

### 🔴 3 — 등록 거절의 24시간 만료 정리가 중복 확인 사이에 끼면 재시도가 서버 오류로 끝난다

- 위치: `backend/src/main/java/com/livestream/community/CommunityPostService.java:89-100`, `backend/src/main/resources/mapper/community/CommunityPostMapper.xml:54-69,132-137`, `CommunityRequestCleanup.java:17-23`
- 상황: 같은 번호의 등록을 24시간 직전에 재시도한다. 기존 거절 때문에 INSERT가 중복으로 실패한 직후 처리가 지연된다. 그 사이 24시간이 지나 별도 정리 작업이 거절 행을 지우고 커밋하면 기존 결과 조회가 null이다. 429 재현이나 만료 후 새 판정 대신 NullPointerException이 발생한다.
- 근거: 정리는 회원 잠금을 거치지 않는다. 중복 INSERT와 기존 결과 조회는 별개의 문장이고 조회가 행을 못 찾은 경우에도 `prior.resultCode()`를 호출한다. 회원 잠금 뒤 만료 판단 전에 그 번호의 기존 행을 잠가 결과를 확보하거나 사라진 경우 현재 DB 시각으로 판정부터 다시 해야 한다.
- 제안 시나리오: - [ ] [경계] `create` — should replay the denial without a server error when a latch pauses the duplicate before reading its result and cleanup runs across the twenty four hour boundary

### 🔴 4 — 횟수를 셀 때 기준 시각 안에 있던 성공 기록이 삭제로 사라져 여섯 번째 글이 저장된다

- 위치: `backend/src/main/java/com/livestream/community/CommunityPostService.java:92-108,129-135`, `backend/src/main/resources/mapper/community/CommunityPostMapper.xml:49-52,112-117`
- 상황: DB 시각 T에 첫 성공이 59.9초 전이고 그 뒤 네 번 더 성공했다. 여섯 번째 등록이 T를 받고 횟수 조회 직전에 멈춘다. T+0.2초에 첫 글을 삭제하고 커밋한 뒤 등록을 재개하면 성공을 네 번으로 세고 여섯 번째 글도 T에 성공한 것으로 저장한다. 삭제하지 않으면 같은 T에서 429다.
- 근거: 삭제는 게시글만 잠그고 삭제 시각 기준 60초가 지난 성공 시각을 즉시 비운다. 등록은 앞서 읽은 T를 횟수 조회와 저장에 계속 사용한다. 정리가 수정 성공 시각을 지우는 경우도 같다. DB 시각과 해당 시각의 성공 수를 같은 조회에서 확보해 그 시각으로 저장해야 한다.
- 제안 시나리오: - [ ] [경계] `create` — should never record six successes within sixty seconds when a latch pauses the sixth write after reading database time and deletion clears the oldest timestamp just after expiry

### ⚪ 1 — 카드 수가 바뀐 뒤 가로 이동 화살표가 이전 목록 기준으로 남을 수 있다

- 위치: `frontend/src/pages/FollowingPostsSection.tsx:42-49,58,86-94`
- 처음 한 장이 칸 안에 다 들어가면 다음 화살표를 숨긴다. 같은 화면에서 재조회로 열 장이 되어도 최초 렌더와 스크롤 때만 끝 위치를 계산한다. 기존 예시 카드에서 옮겨 온 동작이고 실제 화면 너비에 따른 영향은 확인하지 않았다. 카드 목록 변경 시에도 끝 위치를 재계산하는 편이 좋다.

### 요약

🔴 4 / 🟡 0 / ⚪ 1 · 범위 ❌ 0

### 판단하지 않은 것

- AC 충족 여부와 전체 테스트 결과는 별도 검증 단계의 몫이다. 테스트를 실행하지 않았고 위 순서는 코드로 추적했다.
- 새 테스트 자체의 품질은 운영 코드 판정에서 제외했다. 참고로 `DeleteTests.concurrent`의 `containsOnly(204, 404)`는 삭제가 마지막으로 잠겨 세 응답이 모두 204인 정상 순서에서 실패할 수 있다. 별도의 순서 고정으로 두 상태를 직접 검증하는 것을 권한다.
- 보안 점검과 배포 후 인기 게시글의 잠금 대기 측정은 각각 별도 점검과 PRD CM2의 측정 대상이다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 범위와 기록 형식 확인
2. `Get-Date -Format yyyy-MM-dd; git status --short --branch; git diff main...HEAD --stat; git diff main...HEAD --name-status --diff-filter=M` — 날짜·브랜치·35개 변경 파일 및 수정 파일 식별
3. `rg -n '^## ' docs/result/scenarios/issue-208.md` — 시그니처·위험·승인 절 위치 확인
4. `rg -n '^## ' docs/result/prd/community.md` — CM2 위치 확인
5. `rg -n '^## ' docs/conventions.md` — 계층·트래픽 절 위치 확인
6. `$n=0; Get-Content -Encoding UTF8 docs/result/prd/community.md | ForEach-Object { $n++; if ($n -ge 19 -and $n -le 105) { "$n $_" } }` — 시각·정리·순서 및 화면 처리 결정 확인
7. `$n=0; Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md | ForEach-Object { $n++; if ($n -ge 11 -and $n -le 124) { "$n $_" } }` — 응답과 시그니처 대조
8. `$n=0; Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md | ForEach-Object { $n++; if ($n -ge 236 -and $n -le 257) { "$n $_" } }` — 기대값 승인과 준비 변경 목록 확인
9. `$n=0; Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md | ForEach-Object { $n++; if ($n -ge 284 -and $n -le 293) { "$n $_" } }` — 다섯 위험 확인
10. `$n=0; Get-Content -Encoding UTF8 docs/conventions.md | ForEach-Object { $n++; if ($n -ge 5 -and $n -le 98) { "$n $_" } }` — 계층과 계정별 조회·취소 규칙 확인
11. `git log --oneline main..HEAD; git diff --diff-filter=M main...HEAD -- 'frontend/src/*.test.tsx'` — 첫 테스트 커밋 식별 및 기존 테스트 변경 확인
12. `git diff 402a6aa..HEAD -- backend/src/test/java/com/livestream/community/CommunityPostIntegrationTest.java` — 글 준비·승인 단언 및 두 추가 시나리오 확인
13. `git diff 402a6aa..HEAD -- frontend/src/pages/CommunityPage.test.tsx` — 카테고리 목 추가 확인
14. `git diff main...HEAD -- backend/src/main/java/com/livestream/common` — 권한과 오류 코드 추가 확인
15. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/community/CommunityPostService.java | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 쓰기 순서와 중복 분기 확인
16. `$n=0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/community/CommunityPostMapper.xml | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 정리와 삭제의 시각 조건 및 조회 대조
17. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/community/CommunityPostController.java | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 8개 경로·로그인 입력 확인
18. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/community/CommunityPostMapper.java | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 기존 결과 조회 타입과 명령 확인
19. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/community/CommunityRequestCleanup.java | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 만료 정리 주기 및 독립 작업 확인
20. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/community/PostCursor.java | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 커서 대상과 범위 확인
21. `$n=0; Get-Content -Encoding UTF8 backend/src/main/resources/db/migration/V44__community_post.sql | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 테이블·제약·색인 확인
22. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/CommunityPage.tsx | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 갱신·삭제 실패 뒤 표시와 입력 확인
23. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/CommunityPostPage.tsx | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 삭제 안내와 복귀 경로 확인
24. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/FollowingPostsSection.tsx | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 최근 소식 조회와 화살표 계산 확인
25. `$n=0; Get-Content -Encoding UTF8 frontend/src/api/community.ts | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 요청 헤더와 취소 신호 확인
26. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/CommunityPage.module.css | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 99999) { "$n $_" } }` — 본문·입력 스타일 확인
27. `git diff --diff-filter=MD main...HEAD -- frontend/src ':!*.test.tsx'` — 기존 화면과 스타일 변경 및 예시 데이터 제거 확인
28. `$n=0; Get-Content -Encoding UTF8 frontend/src/router.tsx | ForEach-Object { $n++; if ($n -ge 32 -and $n -le 61) { "$n $_" } }` — 복귀 링크 경로 확인
29. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/MyChannelPage.tsx | ForEach-Object { $n++; if ($n -ge 19 -and $n -le 34) { "$n $_" } }` — 채널 조회의 계정 키 확인
30. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/FollowButton.tsx | ForEach-Object { $n++; if ($n -ge 1 -and $n -le 31) { "$n $_" } }` — 팔로우 변경 호출부 확인
31. `rg -n '준비 코드만 고칠 때' C:\tdd-harness\skills\tdd-green\SKILL.md` — 준비 변경 규칙 위치 확인
32. `$n=0; Get-Content -Encoding UTF8 C:\tdd-harness\skills\tdd-green\SKILL.md | ForEach-Object { $n++; if ($n -ge 114 -and $n -le 127) { "$n $_" } }` — 준비 코드와 기대값 판별 기준 확인
33. `git diff -U13 402a6aa..HEAD -- backend/src/test/java/com/livestream/community/CommunityPostIntegrationTest.java | Select-Object -Last 14` — 경쟁 테스트의 기존 단언 유지 확인
34. `rg -n 'cancelRefetch|this.state.data !== undefined|this.#retryer.promise' frontend/node_modules/@tanstack/query-core/src/query.ts` — 설치된 조회 라이브러리의 취소 조건 위치 확인
35. `$n=0; Get-Content -Encoding UTF8 frontend/node_modules/@tanstack/query-core/src/query.ts | ForEach-Object { $n++; if ($n -ge 717 -and $n -le 731) { "$n $_" } }` — 첫 조회가 진행 중일 때 기존 요청을 반환함을 확인
36. `rg -n 'error|failure|latest|delet|refresh|follow|account' docs/result/scenarios/issue-208.md | Where-Object { $_ -match '^(1[2-9][0-9]|2[0-2][0-3]):' }` — 관련 시나리오 제목과 새 제안 중복 대조
37. `rg -n '^## 코드 리뷰|^## AC 검증' docs/result/scenarios/issue-208.md; git status --short --branch` — 기존 코드 리뷰 절 없음 및 작업 브랜치 재확인

### 결함 처리

- 🔴 1 고침 — 팔로우 변경이 저장되면 진행 중인 소식 조회를 취소한 뒤 다시 읽는다.
- 🔴 2 고침 — 삭제 성공 또는 이미 삭제된 경우 목록에서 해당 글을 즉시 제거하고 재조회한다.
- 🔴 3 고침 — 중복 등록을 판정하기 전에 같은 번호의 거절 기록을 잠가 만료 정리와 겹치지 않게 한다.
- 🔴 4 고침 — 등록·수정의 기준 시각을 읽기 전에 직전 60초의 성공 기록을 잠가 삭제와 정리 중에도 횟수가 유지된다.

---

## 코드 리뷰 (재리뷰 2026-12-30)

> `harness:code-reviewer` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 등록·수정의 기준 시각을 읽기 전에 회원별 성공 기록과 같은 번호의 등록 거절 기록 잠금 — CommunityPostMapper.java, CommunityPostMapper.xml, CommunityPostService.java
- ✅ 삭제 성공 또는 404 뒤 목록의 모든 페이지에서 해당 글을 제거하고 재조회 — CommunityPage.tsx
- ✅ 팔로우 변경 성공 뒤 진행 중인 최근 소식 조회를 취소하고 재조회 — FollowButton.tsx
- ✅ 기존 테스트 변경 없음. 준비 코드 수정 대상 여섯 파일의 단언·제목·입력 모두 기준 커밋과 동일 — FollowingPage.test.tsx, CategoryFollow.test.tsx, VideoDiscovery.test.tsx, Sidebar.test.tsx, CommunityPostIntegrationTest.java, CommunityPage.test.tsx

목록에 있으나 바뀌지 않음:
- 새 저장 구조·API·응답, 권한과 약관, 활동 제한 안내, 나머지 화면·스타일 및 테스트는 이번 수정 범위에 변경이 없다.

### 기존 결함 재검토

- 1·2의 재현 순서에서는 진행 중인 첫 소식 조회를 취소하고, 삭제한 글을 목록 캐시에서 먼저 제외하므로 재조회가 실패해도 목록에 남지 않는다. 삭제 중 상세로 이동하는 경우는 아래에 따로 기록한다.
- 3·4의 재현 순서에서는 만료 정리와 삭제가 판정에 쓰이는 행을 바꾸기 전에 등록·수정이 해당 행을 잠근다. 회원 잠금과 같은 트랜잭션에서 DB 시각을 읽고 만료·횟수를 판정한다.

### 🔴 1 — 삭제 처리 중 상세로 이동하면 삭제 성공 뒤 재조회 장애 때 본문이 남는다

- 위치: `frontend/src/pages/CommunityPage.tsx:30-43,92-96,113`, `frontend/src/pages/CommunityPostPage.tsx:14-34`
- 상황: 내 채널에서 삭제를 확인한다. 삭제가 처리되기 전에 아직 활성화된 본문 링크를 눌러 상세에서 글을 읽는다. 이어 삭제가 204로 끝나고 상세 재조회만 503이면 영구 삭제가 확인된 글의 본문과 좋아요 버튼이 오류 안내와 함께 남는다.
- 근거: 삭제 성공 콜백에 글 번호를 전달하지만 `refresh`는 비활성 조회를 지운 뒤 `['community', 'list']`에서만 그 번호를 뺀다. 이미 열린 상세 조회는 활성 상태라 남는다. TanStack Query는 재조회 오류에도 이전 데이터를 유지하고 상세는 404일 때만 본문을 숨긴다. 삭제가 확정된 번호의 활성 상세에도 삭제 상태를 먼저 반영해 재조회 실패 시에도 삭제 안내와 복귀 링크를 보여야 한다.
- 제안 시나리오: - [ ] [예외] `CommunityPostPage` — should hide the body and show the deleted notice and return link when a deferred delete is released with 204 after opening its detail and the detail refetch returns 503

### 요약

🔴 1 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

### 판단하지 않은 것

- `e9424f1...2b7ba45` 밖의 기존 구현과 앞선 리뷰의 화살표 표시는 수정 대상이 아니어서 재판정하지 않았다.
- AC 충족과 보안 점검은 별도 단계다. 테스트는 재실행하지 않았고 위 상황은 코드 경로로 확인했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 절차 및 판정 기준 확인
2. `git status -sb; git log -4 --oneline; git diff e9424f1...HEAD --stat; rg -n '^## |^### (🔴|🟡|준비 코드)' docs/result/scenarios/issue-208.md` — 브랜치와 커밋, 변경 파일 6개 및 기존 리뷰 위치 확인
3. `rg -n '^## ' docs/result/prd/community.md` — 기술 결정 절 위치 확인
4. `rg -n '^## ' docs/conventions.md` — 경로·계층 규칙 위치 확인
5. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md | Select-Object -Skip 10 -First 108` — 요청 시각, 입력과 조회 분리 및 삭제 시 동작 확인
6. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md | Select-Object -Skip 242 -First 22` — 승인된 테스트 변경 범위 확인
7. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md | Select-Object -Skip 290 -First 10` — 만료 정리와 조회 실패 위험 확인
8. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-208.md | Select-Object -Skip 625 -First 50` — 기존 결함 네 건의 재현 순서 확인
9. `Get-Content -Encoding UTF8 docs/result/prd/community.md | Select-Object -Skip 18 -First 87` — CM2와 변경 순서, 삭제된 본문 표시 규칙 확인
10. `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 4 -First 94` — 잠금·트래픽 범위와 프론트 조회 취소 규칙 확인
11. `git diff --diff-filter=M e9424f1...HEAD -- backend/src/test 'frontend/src/*.test.ts*' 'frontend/src/**/*.test.ts*'; git diff e9424f1...HEAD -- backend/src/main/java/com/livestream/community/CommunityPostMapper.java` — 기존 테스트 수정 없음, 기록 잠금 메서드 추가 확인
12. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/community/CommunityPostService.java | ForEach-Object { $n++; "{0,3} {1}" -f $n, $_ }` — 트랜잭션 안에서 잠근 뒤 시각을 읽는 순서 확인
13. `$n=0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/community/CommunityPostMapper.xml | ForEach-Object { $n++; "{0,3} {1}" -f $n, $_ }` — 성공 기록·거절 기록 잠금 대상과 정리 SQL 확인
14. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/CommunityPage.tsx | ForEach-Object { $n++; "{0,3} {1}" -f $n, $_ }` — 삭제 완료 시 목록에서만 제거하고 삭제 중 상세 링크를 허용함을 확인
15. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/FollowButton.tsx | ForEach-Object { $n++; "{0,3} {1}" -f $n, $_ }` — 팔로우 변경 후 첫 소식 조회를 취소하고 무효화함을 확인
16. `git diff -U0 e9424f1...HEAD -- backend/src/main frontend/src` — 다섯 운영 파일의 변경 줄 확정
17. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/CommunityPostPage.tsx | ForEach-Object { $n++; "{0,3} {1}" -f $n, $_ }` — 상세에서 404 외 오류에 이전 본문을 렌더링함을 확인
18. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/FollowingPostsSection.tsx | ForEach-Object { $n++; "{0,3} {1}" -f $n, $_ }` — 회원별 최근 소식 키가 취소 범위에 포함됨을 확인
19. `git diff e9424f1...HEAD -- docs/result/scenarios/issue-208.md` — 재현 네 건과 처리 기록 대조
20. `rg -n 'onSuccess|removeObserver|execute\(|observers|this.options.mutationFn' frontend/node_modules/@tanstack/query-core/src/mutation.ts` — 관찰자가 사라져도 변경 요청 자체의 성공 콜백이 실행되는 경로 확인
21. `rg -n -A 18 "case 'error'" frontend/node_modules/@tanstack/query-core/src/query.ts` — 재조회 오류에서 기존 data가 보존됨을 확인
22. `rg -n 'CommunityPostPage|CommunityPage|MyChannelPage|/posts/|path: .me' frontend/src/router.tsx` — 내 채널에서 상세로 이동하는 라우트 확인
23. `rg -n 'PostList|CommunityPostPage|PostCard|delete|detail' docs/result/scenarios/issue-208.md | Where-Object { $_ -match '^(1[2-9][0-9]|2[01][0-9]):' }` — 기존 삭제·늦은 조회 시나리오와 새 제안의 차이 확인
24. `git status --short --branch; rg -n '^## 코드 리뷰|^### 결함 처리' docs/result/scenarios/issue-208.md` — 같은 브랜치와 재리뷰 절 미작성 확인

### 결함 처리

- 🔴 1 고침 — 삭제를 확인한 글의 열린 상세 조회에도 삭제 상태를 먼저 반영한다. 상세 재조회가 503이어도 본문·좋아요를 숨기고 삭제 안내와 복귀 링크를 표시한다.

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

- SecurityConfig.java:66–70의 인증 경로 변경으로 검사했다. 백엔드 compileJava·compileTestJava, 화면 tsc -b 모두 종료 0이다.
- 비밀값 패턴과 접두사, .env 변경, 클라이언트 노출 변수 및 추가된 로그를 검사했다. 일치 없음. 기존 perf 스크립트의 콘솔 출력은 변경 대상 밖이다.
- 공개 목록과 상세는 GET만 열고 변경은 인증, 관리에는 스트리머 역할과 소유자를 확인한다. CommunityPostController.java:19–20,51 및 CommunityPostService.java의 본문·요청 번호 검사를 확인했다. 장애는 서비스 오류 코드로 응답한다. 인증값 저장·쿠키 설정 변경은 없다. application.yml:47–48에서 HttpOnly와 SameSite=Lax를 확인했으며 배포 HTTPS의 Secure 속성은 확인하지 않았다.
- 🔴 즉시 수정 없음
- 🟡 권장 수정 없음
- ⚪ 기존 예외 14건 유지 — backend/.trivyignore.yaml:2 이하의 테스트 전용 의존성 또는 운영에서 사용하지 않는 기능에 한정한 예외다. 2027-03-10 재검토하며 해당 기능 도입 전 또는 패치 적용 시 다시 판단한다. npm audit 0건, Trivy 0건(예외 적용), 둘 다 종료 0이다.

- 백엔드 Gradle build 통과(1,985건, 실패·건너뜀 0건). 화면 첫 실행에서 StudioVideosPage.test.tsx:83의 9,999ms ‘저장 중’ 확인이 실패했다(918/919). 코드 변경 없이 해당 파일 12건 통과 후 전체 검증을 다시 실행했다. Gradle 최신 상태, 화면 lint 및 build 종료 0, 80파일 919건 통과, perf lint 위반 0건이다. MyPointsPage.tsx:148,159의 기존 경고와 PostCSS·번들 크기 경고가 남았다.
- E2E는 미설정으로 실행하지 않았다.

전체 검증: {verify} 통과, 코드 지문 36a8fd6c08102d2206641b284d6fd8e575b9c096
