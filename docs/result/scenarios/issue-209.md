# 이슈 #209 — 커뮤니티 게시글에 댓글과 답글을 남기고 관리한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/209
> PRD: `docs/result/prd/community.md`
> 담당: 미지정
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

---

## 시그니처

### 관련 ADR

- PRD CM1 A에 따라 게시글 전용 댓글 테이블을 둔다. 동영상 댓글의 저장·권한·삭제 경로는 그대로 두고, 화면의 입력·표시 규칙은 기존 부품을 함께 쓴다.
- PRD CM2 B에 따라 댓글 행의 등록·삭제와 `community_post.comment_count` 증감을 한 트랜잭션(함께 저장하거나 함께 취소하는 작업)에서 처리한다.
- 변경 순서·재시도·횟수·거절 보관은 PRD community "변경 순서와 재시도", 응답과 화면 동작은 PRD video "댓글 API와 화면"과 사양 14·15절을 따른다.

### 저장 구조

새 Oracle 마이그레이션(저장 구조를 바꾸는 스크립트) `V45__community_comment.sql`을 추가한다.

- `community_comment` — 재사용하지 않는 `id`, 게시글 참조 `post_id`, 원댓글 참조 `parent_id`(원댓글이면 null), 회원 참조 `member_id`, `body` 4,000바이트, `created_at`, `edited_at`, `deleted_at`, `version` 초기 1. 색인은 (게시글·원댓글·작성 시각·댓글 번호), 원댓글, 회원이다.
- `community_request`는 열을 바꾸지 않고 `kind='COMMENT'` 행을 쓴다. `comment_id`에 외래 키를 더하지 않는다. 댓글 행은 게시글을 지울 때만 없어지고, 그때 같은 트랜잭션에서 요청 기록을 먼저 정리한다.
- 등록·수정은 회원 → 게시글 → 판정에 쓸 댓글 요청 기록, 삭제는 게시글부터 잠근다. 각 잠금은 최대 5초다. 기준 시각은 잠근 뒤에 DB에서 읽는다.
- 게시글 삭제는 요청 기록 정리 → 좋아요 → 답글 → 원댓글 → 게시글 순이다. 댓글 요청은 직전 60초의 성공만 회원·종류·성공 시각을 남기고 나머지를 지운다. 게시글 등록 번호의 기존 보관 규칙은 바꾸지 않는다.
- 매시간 정리는 댓글 종류의 60초 지난 수정·분리된 성공과 24시간 지난 거절도 1,000건씩 지운다. 게시글이 있는 등록 성공 기록은 남긴다.

### 타입과 서비스

`com.livestream.community`에 `CommunityCommentController`, `CommunityCommentService`, `CommunityCommentMapper`(+ `mapper/community/CommunityCommentMapper.xml`), `CommunityCommentCursor`를 둔다. 조회의 `memberId`가 null이면 비로그인이다. 회원 번호는 세션에서만 꺼낸다.

```java
record CommentQuery(Long parentId, String cursor) {}
record CreateComment(String body, Long parentId, String requestKey) {}
record EditComment(long commentId, String body, long version) {}
record CreatedComment(long id) {}
record CommentPage(List<CommentItem> items, String nextCursor, boolean canWrite, String restrictionMessage) {}
sealed interface CommentItem permits VisibleComment, DeletedComment {}
record VisibleComment(long id, String nickname, String body, Instant createdAt, Instant editedAt, long version,
                      boolean canEdit, boolean canDelete, boolean hasReplies, boolean deleted) implements CommentItem {}
record DeletedComment(long id, boolean deleted, boolean hasReplies) implements CommentItem {}

class CommunityCommentService {
    CommentPage list(long postId, Long memberId, CommentQuery query);
    VisibleComment get(long postId, Long memberId, long commentId);
    CreatedComment create(long postId, long memberId, CreateComment input);
    void edit(long postId, long memberId, EditComment input);
    void delete(long postId, long memberId, long commentId);
}
```

`CommunityPostService`의 공개 메서드와 생성자는 그대로다. `CommunityPostMapper`에 댓글 요청을 정리하는 `detachComments(long id, Instant at)`·`removeCommentRequests(long id)`와 답글·원댓글을 지우는 `removeReplies(long id)`·`removeRoots(long id)`를 더한다.

### 요청·응답과 검증

모든 주소 앞에 `/api`를 붙인다. 조회 응답은 `no-store`다.

| 요청 | 누가 | 결과 |
| --- | --- | --- |
| GET /posts/{id}/comments?parentId=&cursor= | 누구나 | 200 CommentPage. parentId가 없으면 원댓글을 최신순, 있으면 그 답글을 오래된 순으로 21개까지 읽어 20개를 준다 |
| GET /posts/{id}/comments/{commentId} | 누구나 | 200 VisibleComment. 삭제한 글은 404 |
| POST /posts/{id}/comments | 회원 | {body, parentId?}와 `Idempotency-Key` UUID(등록 한 번을 식별하는 번호)로 201 {id} |
| PATCH /posts/{id}/comments/{commentId} | 작성자 | {body, version}으로 204 |
| DELETE /posts/{id}/comments/{commentId} | 작성자·채널 주인 | 204. 이미 지운 글도 권한이 맞으면 204이고 수는 그대로다 |

- 본문은 줄바꿈을 LF로 통일하고 앞뒤 공백을 뺀 뒤 `MessageText.visibleLength` 1~500자와 UTF-8 4,000바이트를 따로 검사한다.
- 커서(다음 묶음의 기준값)는 `comment/{게시글}/{원댓글 또는 0}/{작성 시각}/{댓글 번호}`다. 다른 게시글·원댓글·게시글 목록·동영상의 커서는 400이다.
- 삭제된 원댓글은 보이는 답글이 있을 때만 `{id, deleted:true, hasReplies:true}`로 준다.
- `canWrite`는 로그인했고 활동 제한이 없으며 제한 확인에 성공했고 답글 목록이면 원댓글이 남아 있을 때 true다. 제한 중이면 `restrictionMessage`에 기간·영구 안내를, 제한 확인만 실패하면 "잠시 후 다시 시도해 주세요"를 준다. 그때도 읽기와 `canDelete`는 유지한다.
- 등록 판정은 형식 → 게시글 → 같은 등록 번호의 최초 결과 → 원댓글 → 활동 제한 → 횟수 순이다. 수정 판정은 형식 → 게시글 → 대상·작성자 → 활동 제한 → 버전 → 횟수 순이다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 빈 글·501자·4,001바이트(이유 문구 포함), 버전 누락·0, 커서 오류, 등록 번호 누락·형식 오류 | INVALID_INPUT | 400 |
| 비로그인 변경 | UNAUTHENTICATED | 401 |
| 활동 제한 중 작성·수정 | CHANNEL_RESTRICTED와 기간 또는 영구 안내 | 403 |
| 없는 게시글·삭제된 게시글 | COMMUNITY_POST_NOT_FOUND | 404 |
| 없는 댓글, 권한 없는 수정·삭제, 삭제한 글 수정·조회, 다른 게시글의 댓글이나 답글을 부모로 지정 | COMMUNITY_COMMENT_NOT_FOUND | 404 |
| 삭제된 원댓글에 답글 등록 | COMMUNITY_COMMENT_PARENT_DELETED | 409 |
| 이미 수정된 버전 | COMMUNITY_COMMENT_CONFLICT | 409 |
| 같은 등록 번호로 본문·부모·게시글 변경 | COMMUNITY_COMMENT_KEY_REUSED | 422 |
| 직전 60초에 작성·수정 5회 성공 | COMMUNITY_COMMENT_RATE_LIMITED | 429 |
| 잠금 시간 초과·제한 판정 장애 | SERVICE_UNAVAILABLE | 503 |

등록의 원댓글 404·409, 제한 403, 횟수 429만 24시간 미만 동안 같은 거절로 재현한다. 새 에러 문구는 같은 뜻의 동영상 댓글 문구를 그대로 쓴다.

### 컴포넌트 Props

`frontend/src/api/community.ts`에 추가한다. 응답 타입은 `videoComments.ts`의 `CommentPage`·`VisibleComment`를 쓴다.

```ts
fetchPostComments(postId: number, query: { parentId?: number; cursor?: string }, signal?: AbortSignal): Promise<CommentPage>
fetchPostComment(postId: number, commentId: number): Promise<VisibleComment>
createPostComment(postId: number, input: { body: string; parentId?: number }, requestKey: string): Promise<{ id: number }>
editPostComment(postId: number, commentId: number, input: { body: string; version: number }): Promise<void>
deletePostComment(postId: number, commentId: number): Promise<void>
```

`VideoComments.tsx`의 목록·입력·답글·수정 부품을 `components/Comments.tsx`로 옮겨 두 화면이 함께 쓴다. `VideoComments`의 Props와 화면 동작은 그대로다.

```ts
type CommentSource = {
  queryKey: readonly [string, number]
  list(query: { parentId?: number; cursor?: string }, signal?: AbortSignal): Promise<CommentPage>
  get(commentId: number): Promise<VisibleComment>
  create(input: { body: string; parentId?: number }, requestKey: string): Promise<{ id: number }>
  edit(commentId: number, input: { body: string; version: number }): Promise<void>
  remove(commentId: number): Promise<void>
  codes: { gone: string; notFound: string; parentDeleted: string; conflict: string; closed?: string }
  goneMessage: string
  onGone?: () => void
  onCountChange?: () => void
}

Comments(props: { source: CommentSource; memberId?: number }): React.JSX.Element
VideoComments(props: { videoId: number; memberId?: number }): React.JSX.Element
CommunityComments(props: { postId: number; memberId: number | null }): React.JSX.Element
```

- `CommunityPostPage`의 게시글 아래에 `CommunityComments`를 둔다. 게시글·회원·원댓글별로 목록과 입력을 나눈다.
- 등록·삭제가 성공하거나 이미 삭제된 것을 확인하면 `onCountChange`로 게시글 목록·상세·최근 소식의 진행 중인 옛 조회를 취소하고 다시 읽는다. #208의 `refresh`를 `CommunityPage.tsx`에서 내보내 함께 쓴다.
- 게시글이 없다는 응답을 받으면 댓글과 입력을 비우고 상세도 다시 읽어 "삭제된 게시글입니다"와 돌아갈 링크를 보인다.

### 이 이슈에서 만들지 않는 것

답글의 답글, 비밀 댓글, 댓글 좋아요, 복원·수정 이력, 알림, 실시간 갱신, 커뮤니티 댓글에서 활동 제한 등록, 채팅 금칙어 적용, 새 의존성은 제외한다. 인기 글 한 행의 잠금 대기 측정은 PRD CM2의 배포 후 작업이다.

## 범위 확인

- 저장 구조: Oracle `community_comment` 추가, `community_request`에 댓글 종류 사용, `community_post.comment_count` 증감. 이슈 목록과 같다. Redis 키는 더하지 않는다.
- API: 이슈 목록의 다섯 요청만 더한다.
- 목록 안의 기존 파일: `CommunityPostService.java`, `CommunityPostMapper.java`·`.xml`, `CommunityRequestCleanup.java`(필요할 때만), `SecurityConfig.java`, `ErrorCode.java`, `api/community.ts`, `CommunityPostPage.tsx`, `CommunityPage.tsx`와 관련 테스트.
- 목록 밖의 기존 파일 — 시그니처 게이트에서 사용자가 A안으로 승인했다
  - `frontend/src/pages/VideoComments.tsx`·`VideoComments.module.css`: 부품을 `components/`로 옮기고 동영상용 연결만 남긴다. PRD CM1의 "두 화면의 같은 입력·표시 규칙은 기존 부품을 활용한다"를 따른다.
  - `backend/src/main/java/com/livestream/video/InvalidCommentException.java`: 다른 패키지에서 입력 이유 문구를 쓰도록 생성자를 `public`으로 바꾼다. 동작은 같다.

---

## 테스트 시나리오

동시 요청과 중간 실패는 실제 Oracle에서 확인한다. 두 앱은 같은 DB에 연결한 두 서비스 인스턴스와 독립 트랜잭션으로 재현한다. 시간 경계는 DB 기준 시각을 고정하거나 저장된 시각을 옮겨 비교한다.

### 정상

- [x] [정상] `list` — should return twenty then one roots newest first and replies oldest first by time and id when a guest pages twenty one tied roots and replies
- [x] [정상] `CommunityComments` — should append the remaining root and reply and offer a login link instead of an input when a guest expands and loads more
- [x] [정상] `create` — should return 201 with only an id and read the current nickname and creation time when a member posts a root and a reply then renames
- [x] [정상] `create` — should trim edges and keep inner line breaks as LF when posts and edits contain CRLF and CR
- [x] [정상] `create` — should raise the same comment count by one in the post list detail and news when each root or reply is registered
- [x] [정상] `community` — should send the approved comment paths methods bodies versions and registration header when reading and changing comments
- [x] [정상] `CommunityComments` — should show the new root first with name time line breaks and literal markup when registration succeeds
- [x] [정상] `CommunityComments` — should open the target replies and refresh the already expanded range when a reply is posted
- [x] [정상] `create` — should create separate comments when a member uses a fresh key or another member uses the same key
- [x] [정상] `delete` — should return 204 and leave counts of one one and zero when a root is deleted twice then its last reply is deleted by the author or channel owner
- [x] [정상] `delete` — should keep the last body author and first deletion time only in the database when a comment is deleted twice
- [x] [정상] `CommunityComments` — should offer only permitted actions and hide the comment immediately after confirmation when deletion succeeds
- [x] [정상] `CommunityComments` — should drop the deleted root placeholder when its last visible reply is removed
- [x] [정상] `create` — should accept new posts and edits when the restriction is lifted or expired or applies to another channel
- [x] [정상] `CommunityComments` — should replace the input and edit buttons with the timed or permanent notice but keep own deletion when the viewer is restricted

### 경계

- [x] [경계] `list` — should neither skip nor repeat comments when the cursor row is deleted and a newer comment is added between pages
- [x] [경계] `list` — should return a null cursor when exactly twenty visible roots or replies remain among deleted rows
- [x] [경계] `create` — should accept one and five hundred visible characters and four thousand bytes when creating and editing
- [x] [경계] `CommunityComments` — should show 답글을 등록했습니다 and 더보기 when the new reply is beyond the expanded range
- [x] [경계] `CommunityPostPage` — should show the new comment count and ignore older list detail and news responses when a comment is registered or deleted
- [x] [경계] `create` — should return the same 201 id with one row one success and one count when two apps concurrently submit one key for a root and for a reply
- [x] [경계] `create` — should return only the original id without restoring the row or count when a deleted comment registration is retried
- [x] [경계] `create` — should return 404 even for changed text when the target post was deleted before the retry
- [x] [경계] `CommunityComments` — should reuse the key only for an uncertain retry and issue a new one when the input changes or a new comment follows success
- [x] [경계] `CommunityComments` — should discard the draft and key when the page is left or reloaded after an uncertain result
- [x] [경계] `create` — should allow five successes and return one 429 when two apps race six roots replies and edits by one member across posts
- [x] [경계] `create` — should reject a sixth change when the oldest success is just under sixty seconds old even though its comment was deleted
- [x] [경계] `create` — should allow the next change when the oldest success is exactly sixty seconds old
- [x] [경계] `create` — should count comments apart from community posts and video comments when each reaches its own limit
- [x] [경계] `create` — should still reject the sixth change when another post holding an earlier success is deleted while the limit is being judged
- [x] [경계] `create` — should replay the original 404 409 403 and 429 without counting when each denial is just under twenty four hours old
- [x] [경계] `create` — should judge the same key anew before cleanup when the denial reaches twenty four hours
- [x] [경계] `create` — should return 409 without a row success or count when root deletion commits before a waiting reply
- [x] [경계] `delete` — should keep the reply under a masked root and refuse further replies when the reply commits before a waiting root deletion
- [x] [경계] `edit` — should return one 204 and one 409 while keeping order and count when two windows save the same version
- [x] [경계] `edit` — should never revive or disclose a comment when an edit races its deletion in either order
- [x] [경계] `edit` — should return 404 before 403 before 409 before 429 when several edit checks fail
- [x] [경계] `create` — should finish the change that already passed the restriction check and reject the next one when a restriction starts in between
- [x] [경계] `delete` — should leave no comments likes or linked requests and reject later changes with 404 when post deletion races comment changes
- [x] [경계] `delete` — should retain only the member kind and time of successes within sixty seconds when a post with visible and deleted comments is removed
- [x] [경계] `delete` — should match the stored count to undeleted rows when members concurrently add and delete comments on one post
- [x] [경계] `cleanup` — should clear comment history at sixty seconds and denials at twenty four hours but keep live registrations when more than one thousand rows expire
- [x] [경계] `CommunityComments` — should keep a confirmed deletion hidden when an older list response arrives late
- [x] [경계] `CommunityPostPage` — should discard comments drafts and late responses when the account or post changes
- [x] [경계] `CommunityCommentController` — should forbid caching when returning comment lists and single comments

### 예외

- [x] [예외] `list` — should return 400 when the cursor is malformed or belongs to another post parent post list or video
- [x] [예외] `create` — should return 400 with a reason and no writes when created or edited text is missing blank five hundred one characters or four thousand one bytes
- [x] [예외] `CommunityComments` — should show the returned reason beside the retained input when text is rejected on create or edit
- [x] [예외] `CommunityCommentController` — should return 401 when a guest posts edits or deletes a comment
- [x] [예외] `create` — should return 400 without recording a request when the key is missing or malformed
- [x] [예외] `create` — should return 422 without another write when the key is reused with a different body parent or existing post
- [x] [예외] `create` — should return 404 without a row success or count when the parent belongs to another post or is a reply
- [x] [예외] `CommunityComments` — should keep the refused reply text above the list and mask the root when the parent was deleted during submission
- [x] [예외] `edit` — should return 404 when the channel owner or another member edits a comment by someone else
- [x] [예외] `edit` — should return 400 without changes when the version is missing or zero
- [x] [예외] `CommunityComments` — should show the latest text with the draft and save it with the latest version when an edit conflicts
- [x] [예외] `delete` — should return 404 without changes when a stranger an operator or the root author deletes a comment by another member or through another post
- [x] [예외] `list` — should expose no body or nickname in lists and return 404 on single reads when comments are deleted
- [x] [예외] `create` — should return 403 with the timed or permanent notice but no reason on create and edit and still allow reading and own deletion when restricted
- [x] [예외] `delete` — should restore comments likes requests and the post when post deletion fails midway
- [x] [예외] `create` — should roll back the row request and count together when the count update fails on create or delete
- [x] [예외] `create` — should return 503 without partial changes when the member or post lock times out on create edit or delete
- [x] [예외] `list` — should keep reading and permitted deletion but return 503 on create and edit when only the restriction lookup fails
- [x] [예외] `CommunityComments` — should keep loaded comments and drafts and retry in place when a list page or save fails
- [x] [예외] `CommunityComments` — should show 아직 댓글이 없습니다 only for an empty list and offer retry when the first read fails
- [x] [예외] `CommunityPostPage` — should clear comments and drafts and show the deleted post notice when a comment request reports the post is gone

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `CommunityCommentController` — should return 401 when a guest posts edits or deletes a comment | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java`의 401 진입점과 `anyRequest().authenticated()` | 기존 공통 설정 |

---

## 기대값이 바뀌는 기존 테스트

없음. `VideoComments.test.tsx`와 `VideoPage.test.tsx`는 고치지 않고 통과해야 한다. 공용 부품으로 옮긴 뒤 영상 댓글의 동작이 같은지 이것으로 확인한다.

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `frontend/src/pages/CommunityPage.test.tsx`의 `vi.mock('../api/community.ts')`와 `beforeEach` | 댓글 API 가짜 함수를 더하고 기본 응답으로 쓸 수 없는 빈 목록(`canWrite: false`)을 준비한다. 상세 화면에 등록·수정·삭제 버튼이 없다는 기존 단언은 게시글 관리 버튼을 보는 것이라 그대로 유지한다 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 원댓글·답글 21개 정렬과 더보기, 기준 행 삭제, 커서 400, 로그인 링크 | 테스트 | [정상] `list` — should return twenty then one roots newest first and replies oldest first by time and id when a guest pages twenty one tied roots and replies<br>[정상] `CommunityComments` — should append the remaining root and reply and offer a login link instead of an input when a guest expands and loads more<br>[경계] `list` — should neither skip nor repeat comments when the cursor row is deleted and a newer comment is added between pages<br>[경계] `list` — should return a null cursor when exactly twenty visible roots or replies remain among deleted rows<br>[예외] `list` — should return 400 when the cursor is malformed or belongs to another post parent post list or video |
| 2. 작성·수정 길이와 줄바꿈, 닉네임과 시각, 400·401, 세 곳의 댓글 수, 등록 뒤 목록 갱신 | 테스트 | [정상] `create` — should return 201 with only an id and read the current nickname and creation time when a member posts a root and a reply then renames<br>[정상] `create` — should trim edges and keep inner line breaks as LF when posts and edits contain CRLF and CR<br>[정상] `create` — should raise the same comment count by one in the post list detail and news when each root or reply is registered<br>[정상] `community` — should send the approved comment paths methods bodies versions and registration header when reading and changing comments<br>[정상] `CommunityComments` — should show the new root first with name time line breaks and literal markup when registration succeeds<br>[정상] `CommunityComments` — should open the target replies and refresh the already expanded range when a reply is posted<br>[경계] `create` — should accept one and five hundred visible characters and four thousand bytes when creating and editing<br>[경계] `CommunityComments` — should show 답글을 등록했습니다 and 더보기 when the new reply is beyond the expanded range<br>[경계] `CommunityPostPage` — should show the new comment count and ignore older list detail and news responses when a comment is registered or deleted<br>[예외] `create` — should return 400 with a reason and no writes when created or edited text is missing blank five hundred one characters or four thousand one bytes<br>[예외] `CommunityComments` — should show the returned reason beside the retained input when text is rejected on create or edit<br>[예외] `CommunityCommentController` — should return 401 when a guest posts edits or deletes a comment |
| 3. 같은 번호 재전송, 400·422·404 우선순위, 화면 안에서만 재사용, 숨긴 댓글 재시도 | 테스트 | [정상] `create` — should create separate comments when a member uses a fresh key or another member uses the same key<br>[경계] `create` — should return the same 201 id with one row one success and one count when two apps concurrently submit one key for a root and for a reply<br>[경계] `create` — should return only the original id without restoring the row or count when a deleted comment registration is retried<br>[경계] `create` — should return 404 even for changed text when the target post was deleted before the retry<br>[경계] `CommunityComments` — should reuse the key only for an uncertain retry and issue a new one when the input changes or a new comment follows success<br>[경계] `CommunityComments` — should discard the draft and key when the page is left or reloaded after an uncertain result<br>[예외] `create` — should return 400 without recording a request when the key is missing or malformed<br>[예외] `create` — should return 422 without another write when the key is reused with a different body parent or existing post |
| 4. 여러 게시글에서 5/6회, 독립 횟수, 삭제·60초 경계, 거절 24시간 재현 | 테스트 | [경계] `create` — should allow five successes and return one 429 when two apps race six roots replies and edits by one member across posts<br>[경계] `create` — should reject a sixth change when the oldest success is just under sixty seconds old even though its comment was deleted<br>[경계] `create` — should allow the next change when the oldest success is exactly sixty seconds old<br>[경계] `create` — should count comments apart from community posts and video comments when each reaches its own limit<br>[경계] `create` — should still reject the sixth change when another post holding an earlier success is deleted while the limit is being judged<br>[경계] `create` — should replay the original 404 409 403 and 429 without counting when each denial is just under twenty four hours old<br>[경계] `create` — should judge the same key anew before cleanup when the denial reaches twenty four hours |
| 5. 다른 게시글·답글 부모 404, 삭제와 답글의 선후 | 테스트 | [경계] `create` — should return 409 without a row success or count when root deletion commits before a waiting reply<br>[경계] `delete` — should keep the reply under a masked root and refuse further replies when the reply commits before a waiting root deletion<br>[예외] `create` — should return 404 without a row success or count when the parent belongs to another post or is a reply<br>[예외] `CommunityComments` — should keep the refused reply text above the list and mask the root when the parent was deleted during submission |
| 6. 두 창 204·409, 순서와 개수, 작성자만 수정, 삭제와 겹침 | 테스트 | [경계] `edit` — should return one 204 and one 409 while keeping order and count when two windows save the same version<br>[경계] `edit` — should never revive or disclose a comment when an edit races its deletion in either order<br>[경계] `edit` — should return 404 before 403 before 409 before 429 when several edit checks fail<br>[예외] `edit` — should return 404 when the channel owner or another member edits a comment by someone else<br>[예외] `CommunityComments` — should show the latest text with the draft and save it with the latest version when an edit conflicts |
| 7. 원댓글 재삭제와 마지막 답글 삭제의 1·1·0, DB 보관, 비노출, 권한 404, 세 곳의 수 | 테스트 | [정상] `delete` — should return 204 and leave counts of one one and zero when a root is deleted twice then its last reply is deleted by the author or channel owner<br>[정상] `delete` — should keep the last body author and first deletion time only in the database when a comment is deleted twice<br>[정상] `CommunityComments` — should offer only permitted actions and hide the comment immediately after confirmation when deletion succeeds<br>[정상] `CommunityComments` — should drop the deleted root placeholder when its last visible reply is removed<br>[경계] `CommunityPostPage` — should show the new comment count and ignore older list detail and news responses when a comment is registered or deleted<br>[예외] `delete` — should return 404 without changes when a stranger an operator or the root author deletes a comment by another member or through another post<br>[예외] `list` — should expose no body or nickname in lists and return 404 on single reads when comments are deleted<br>1·1·0 시나리오가 단계마다 목록·상세·최근 소식 응답을 비교한다 |
| 8. 제한 중 403과 안내, 읽기·본인 삭제, 통과한 요청 완료, 해제·만료 뒤 성공 | 테스트 | [정상] `create` — should accept new posts and edits when the restriction is lifted or expired or applies to another channel<br>[정상] `CommunityComments` — should replace the input and edit buttons with the timed or permanent notice but keep own deletion when the viewer is restricted<br>[경계] `create` — should finish the change that already passed the restriction check and reject the next one when a restriction starts in between<br>[예외] `create` — should return 403 with the timed or permanent notice but no reason on create and edit and still allow reading and own deletion when restricted<br>뺀 경계: 만료 직전과 정각. 같은 판정 SQL(`ChatRestrictionMapper.findActive`)을 #208의 `like` 만료 시각 시나리오가 두 값으로 확인한다 |
| 9. 댓글 변경과 게시글 영구 삭제 겹침, 최근 성공 시각만 유지, 되돌림, 행 수와 저장한 수 일치 | 테스트 | [경계] `create` — should return 404 even for changed text when the target post was deleted before the retry<br>[경계] `delete` — should leave no comments likes or linked requests and reject later changes with 404 when post deletion races comment changes<br>[경계] `delete` — should retain only the member kind and time of successes within sixty seconds when a post with visible and deleted comments is removed<br>[경계] `delete` — should match the stored count to undeleted rows when members concurrently add and delete comments on one post<br>[경계] `cleanup` — should clear comment history at sixty seconds and denials at twenty four hours but keep live registrations when more than one thousand rows expire<br>[예외] `delete` — should restore comments likes requests and the post when post deletion fails midway<br>[예외] `create` — should roll back the row request and count together when the count update fails on create or delete<br>[예외] `CommunityPostPage` — should clear comments and drafts and show the deleted post notice when a comment request reports the post is gone |
| 10. 제한 확인 장애·잠금 시간 초과·목록 실패, 입력 유지, 늦은 응답 | 테스트 | [경계] `CommunityPostPage` — should show the new comment count and ignore older list detail and news responses when a comment is registered or deleted<br>[경계] `CommunityComments` — should keep a confirmed deletion hidden when an older list response arrives late<br>[경계] `CommunityPostPage` — should discard comments drafts and late responses when the account or post changes<br>[예외] `create` — should return 503 without partial changes when the member or post lock times out on create edit or delete<br>[예외] `list` — should keep reading and permitted deletion but return 503 on create and edit when only the restriction lookup fails<br>[예외] `CommunityComments` — should keep loaded comments and drafts and retry in place when a list page or save fails<br>[예외] `CommunityComments` — should show 아직 댓글이 없습니다 only for an empty list and offer retry when the first read fails<br>[예외] `CommunityPostPage` — should clear comments and drafts and show the deleted post notice when a comment request reports the post is gone |

**커버리지:** AC 10개 / 시나리오 66개 / 미커버 0개 / 테스트 아닌 확인 0개

AC에 없는 시나리오 2개(수정 버전 누락·0, 댓글 응답 캐시 금지)는 PRD와 승인된 시그니처에 있는 규칙이다. 이슈 AC 보강을 제안한다.

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 횟수를 세는 사이 다른 게시글이 삭제돼 성공 기록이 사라지고 여섯 번째 글이 저장된다 | 시나리오 | [경계] `create` — should still reject the sixth change when another post holding an earlier success is deleted while the limit is being judged |
| 댓글 행과 저장한 수가 따로 확정돼 수가 어긋난다 | 시나리오 | [예외] `create` — should roll back the row request and count together when the count update fails on create or delete |
| 영상이나 게시글 목록의 커서로 다른 목록을 읽는다 | 시나리오 | [예외] `list` — should return 400 when the cursor is malformed or belongs to another post parent post list or video |
| 회원별 권한이 담긴 응답이 공용 캐시에 남는다 | 시나리오 | [경계] `CommunityCommentController` — should forbid caching when returning comment lists and single comments |
| 버전 없이 보낸 수정이 다른 창의 글을 덮는다 | 시나리오 | [예외] `edit` — should return 400 without changes when the version is missing or zero |

---

## Red 기록

### 기존 구현으로 통과
- `should return 401 when a guest posts edits or deletes a comment` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java`의 401 진입점과 `anyRequest().authenticated()`

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

### 실행 결과
- 백엔드 `CommunityCommentIntegrationTest` — 47개 중 46개 실패. 42개는 stub의 `not implemented`, 4개는 비로그인 읽기를 아직 열지 않아 200 대신 401을 받은 단언 실패다.
- 프런트 `community.test.ts`·`CommunityComments.test.tsx` — 새 테스트 19개 모두 실패. 16개는 stub의 `not implemented`, 3개는 게시글 상세에 댓글이 아직 없어 `본문1`을 찾지 못한 단언 실패다. 기존 테스트는 통과했다.
- 승인된 테이블과 색인은 테스트가 시작될 수 있도록 stub과 함께 `V45__community_comment.sql`에 만들었다.

---

## Green 기록

### 준비 코드 수정
- `frontend/src/pages/CommunityPage.test.tsx:19,93` — 댓글 조회 가짜 함수와 빈 목록 응답을 더했다. 상세 화면이 댓글을 함께 읽기 때문이다. 단언은 바꾸지 않았다.

### 시그니처와 달라진 내부 이름
- 댓글 요청 정리는 `detach` 안에 넣지 않고 `detachComments`·`removeCommentRequests` 두 SQL로 나눴다. 동작은 승인된 순서와 같다.
- `CommentSource`에 `onGone`을 더했다. 게시글이 없다는 응답을 받으면 목록에서도 그 글을 빼고 상세를 다시 읽는다.

### 장치에 기대는 테스트
- `should allow five successes and return one 429 when two apps race six roots replies and edits by one member across posts` — `CommunityCommentService.java`의 `posts.lockMember(memberId)`
- `should still reject the sixth change when another post holding an earlier success is deleted while the limit is being judged` — `CommunityCommentService.java`의 `mapper.lockHistory(memberId, input.requestKey())`
- `should return the same 201 id with one row one success and one count when two apps concurrently submit one key for a root and for a reply` — `posts.lockMember(memberId)`와 V44의 `uq_community_request`
- `should return 409 without a row success or count when root deletion commits before a waiting reply`, `should keep the reply under a masked root and refuse further replies when the reply commits before a waiting root deletion`, `should never revive or disclose a comment when an edit races its deletion in either order`, `should match the stored count to undeleted rows when members concurrently add and delete comments on one post` — `CommunityCommentService.java`의 `lockPost(postId)`

### 실행 결과
- 백엔드 `community` 패키지와 `VideoComment*` 149개 통과, 건너뜀 0. 프런트 `src/api`·`src/pages`·`src/components` 932개 통과. `VideoComments.test.tsx`와 `VideoPage.test.tsx`는 고치지 않았다. 타입 검사 통과.
- 앞선 실행에서는 백엔드 2개(`should return 201 with only an id and read the current nickname…`, #208의 `should replay 429 despite freed capacity…`)와 화면 1개(`should retain saving at 9999 ms…`)가 실패했다. 백엔드와 화면 테스트를 동시에 돌린 실행이었다. 코드를 바꾸지 않고 따로 다시 돌려 모두 통과했다.
- 백엔드 실패의 원인으로 보는 것: Docker 시계가 30초마다 뒤로 간다(테스트 Oracle 컨테이너에서 90초 동안 여섯 번, 한 번에 229~415ms). 그 순간에는 직전 성공이 기준 시각보다 미래가 되어 횟수에서 빠진다. 화면 실패의 원인은 확인하지 않았다.
- 화면의 폭과 잘림은 브라우저로 보지 않았다.
