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
- 화면의 폭과 잘림은 이 단계에서 보지 않았다. 리팩터 뒤에 창 없는 Chrome으로 확인했다. 결과는 `### 화면 확인`에 있다.

### 화면 확인
- 게시글 상세를 모의 응답(80자 한글과 140자 주소가 든 댓글·답글, 삭제된 원댓글)으로 360px·1000px `iframe`에 그렸다. 목록, 펼친 답글, 답글 입력, 수정 입력을 봤다.
- 두 폭 모두 문서 폭이 화면 폭과 같고(360·1000), 화면 밖으로 나간 요소와 넘친 요소가 0개다. 긴 주소는 줄이 바뀐다.
- 제한 안내, 오류 안내, 삭제 확인 창은 브라우저로 보지 않았다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

아래에서 `IT`는 `backend/src/test/java/com/livestream/community/CommunityCommentIntegrationTest.java`, `UI`는 `frontend/src/pages/CommunityComments.test.tsx`, `Service`는 `backend/src/main/java/com/livestream/community/CommunityCommentService.java`, `CommentXml`은 `backend/src/main/resources/mapper/community/CommunityCommentMapper.xml`, `PostXml`은 같은 폴더의 `CommunityPostMapper.xml`이다.

### AC 1 — Given 원댓글 21개와 답글 21개, When 비로그인으로 열고 더 본다, Then 20개와 1개, 커서 규칙, 로그인 링크

✅ 충족
- 테스트: `order`(IT:325), `moving`(IT:348), `twenty`(IT:368), `cursor`(IT:385), 화면(UI:115)
- 구현: `Service.list`(Service:75 부근), `CommentXml`의 `list`, `CommunityCommentCursor.parse`
- 근거: 같은 시각의 행을 번호로 정렬하고 시각이 다른 행도 섞어 원댓글 최신순·답글 오래된 순을 단언한다. 기준 행을 지우고 새 글을 더한 뒤 다음 묶음을 비교한다. 정확히 20개(null 커서)와 21개를 모두 본다. 다른 게시글·부모·게시글 목록·영상 커서는 400이다. 로그인 링크와 입력칸 없음을 화면에서 단언한다.

### AC 2 — Given 회원, When 작성·수정한다, Then 길이·줄바꿈·닉네임·시각, 400·401, 댓글 수, 화면 갱신

✅ 충족
- 테스트: `created`(IT:460), `normalize`(IT:481), `counted`(IT:492), `bounds`(IT:528), `invalidText`(IT:738), `anonymous`(IT:1133), 화면(UI:136, 150, 215, 276, 352), `frontend/src/api/community.test.ts:31`
- 구현: `Service.body`, `Service.register`, `CommentXml`의 `insert`·`countComment`, `frontend/src/components/Comments.tsx:253`
- 근거: 1·500·501자와 4,000·4,001바이트를 등록과 수정 양쪽에서 확인한다. 상세·목록·최근 소식의 수를 0→1→2로 단언한다. 답글은 펼친 범위를 다시 읽고, 범위 밖이면 안내와 더보기를 보인다.

### AC 3 — Given 같은 등록 번호, When 두 앱으로 재전송한다, Then 같은 201과 번호, 한 번만 증가, 400·422·404 우선순위

✅ 충족
- 테스트: `separate`(IT:503), `duplicate`(IT:542), `deletedRetry`(IT:563), `missingPost`(IT:578), `invalidKey`(IT:757), `reused`(IT:767), 화면(UI:227, 246)
- 구현: `Service.create`·`register`, V44의 `uq_community_request`, `Comments.tsx:257`
- 근거: 원댓글과 답글 각각 두 앱이 동시에 보내 번호 하나, 행 하나, 수 하나를 단언한다. 본문·부모·게시글 변경 422, 게시글 삭제 뒤 404 우선을 확인한다.
- 변이: 등록 번호의 유일성 무력화 → `duplicate`·`deletedRetry`·`reused` 실패. 지문 비교 제거 → `reused` 실패. 번호 형식 검사 제거 → `invalidKey` 실패. 화면이 매번 새 번호를 발급 → UI:227 실패.

### AC 4 — Given 한 회원의 작성·수정 여섯 번이 겹친다, When 직전 60초를 센다, Then 다섯 건만 성공

✅ 충족
- 테스트: `limit`(IT:590), `withinMinute`(IT:616), `afterMinute`(IT:620), `independent`(IT:624), `deletionDuringLimit`(IT:646), `replayDenial`(IT:703), `expiredDenial`(IT:707)
- 구현: `Service.register`·`edit`·`limited`, `CommentXml`의 `lockHistory`·`countSuccesses`·`expire`
- 근거: 60초 직전(1마이크로초 전)과 정각, 24시간 직전과 정각을 둘 다 확인한다. 게시글·영상 댓글과의 독립은 양방향으로 확인한다.
- 변이: 60초 경계 `>`→`>=` → `afterMinute` 실패. 24시간 경계 `<=`→`<` → `expiredDenial` 실패. 종류 조건 제거 → `independent` 실패. 등록의 `lockHistory` 제거 → `deletionDuringLimit` 실패.
- **지정 장치 `posts.lockMember(memberId)`를 빼도 `limit`은 통과했다**(전체 실행 2회). 등록과 수정의 `lockHistory`가 같은 회원의 최근 성공 행을 잠가, 넷이 쌓인 뒤의 두 요청을 줄 세우기 때문이다. 장치가 겹쳐 있어 결과는 여전히 맞다. `lockMember` 제거는 `timeout`(IT:846)이 등록·수정 양쪽에서 잡았다.
- `lockMember`와 `lockHistory`를 모두 빼면 `limit`은 7회 중 2회만 실패했다. 이 테스트 하나로는 보호가 사라진 것을 안정적으로 잡지 못한다. 같은 변이를 `timeout`과 `deletionDuringLimit`이 잡으므로 판정은 유지한다.

### AC 5 — Given 다른 게시글의 원댓글 또는 답글, When 답글을 등록한다, Then 404, 삭제가 먼저면 409와 입력 유지, 답글이 먼저면 답글과 삭제 안내

⚠️ 부분 충족 — "409와 입력을 유지"를 맡은 화면 테스트가 입력이 사라져도 통과한다
- 테스트: `rootFirst`(IT:711), `replyFirst`(IT:975), `wrongParent`(IT:782), 화면(UI:291)
- 구현: `CommentXml`의 `findParentDeleted`, `Service.register`·`delete`의 `lockPost`, `Comments.tsx:121`의 `failure`
- 충족한 부분: 404, 409와 횟수·개수 0, 답글이 먼저일 때의 가려진 원댓글과 새 답글 409는 실제 Oracle에서 확인했다. 구현도 거절된 입력을 "보내지 못한 답글"로 목록 위에 남긴다.
- 갭: UI:299의 `kept`는 곧 화면에서 제거되는 답글 입력칸을 잡는다. UI:302가 비교할 때 그 칸은 이미 문서에서 떨어져 있다. 임시 복사본으로 측정한 값은 원래 코드에서 `kept.isConnected=false`, 이름 `답글 입력`, 위치 비교값 37이다. 37은 떨어진 노드의 값이고 FOLLOWING 비트(4)가 켜져 있어 단언이 참이 된다.
- 변이: `Comments.tsx:128`에서 거절된 입력을 버리면 화면의 `남은 입력`은 0개인데 UI:291은 통과했다(전체 파일 2회, 단독 5회). 명령은 아래 목록 14·15·16번이다.
- 완화: 두 화면이 함께 쓰는 부품이라 같은 변이를 `VideoComments.test.tsx`의 4개 테스트가 잡는다. 지금 제품 동작이 틀린 것은 아니다.
- 변이(서버): 부모가 원댓글이라는 조건 제거, 게시글 조건 제거 → 각각 `wrongParent` 실패. `lockPost`의 잠금 제거 → `rootFirst` 실패(409 대신 성공). **`replyFirst`는 `lockPost`를 빼도 통과했다.** 답글 등록의 댓글 수 UPDATE가 같은 게시글 행을 잠가 삭제가 기다리므로 결과가 같다.

### AC 6 — Given 같은 댓글을 두 창에서 수정한다, When 같은 버전으로 저장한다, Then 첫 변경만 204, 두 번째 409

✅ 충족
- 테스트: `conflict`(IT:868), `EditTests.deletion`(IT:886), `precedence`(IT:901), `EditTests.permission`(IT:916), 화면(UI:308)
- 구현: `Service.edit`, `CommentXml`의 `findVersion`·`edit`, `Comments.tsx:314`
- 근거: 204와 409 각 하나, 목록 순서, 버전 2, 세 곳의 수를 단언한다. 채널 주인·다른 회원·운영자의 수정은 404다. 충돌 화면은 최신 글과 입력을 함께 보이고 최신 버전으로 저장한다.
- 변이: 버전 검사 제거 → `conflict`·`precedence` 실패. 작성자 조건 제거 → `permission`·`precedence` 실패. `lockPost`의 잠금 제거 → `deletion` 실패(404 대신 503). 화면이 옛 버전으로 저장 → UI:308 실패.

### AC 7 — Given 댓글 수가 2다, When 원댓글을 두 번 삭제하고 마지막 답글도 지운다, Then 204로 1·1·0

✅ 충족
- 테스트: `DeleteTests.counts`(IT:942), `retained`(IT:960), `DeleteTests.permission`(IT:1046), `hidden`(IT:406), 화면(UI:169, 187, 352)
- 구현: `Service.delete`, `Viewer.item`, `CommentXml`의 `findDeletable`·`find`·`list`
- 근거: 작성자와 채널 주인 두 경우 모두 단계마다 상세·목록·최근 소식이 1·1·0인지 단언한다. 목록 응답은 `{id, deleted, hasReplies}`와 통째로 비교하고 단건은 404다.
- 변이: 재삭제 처리 제거 → `counts`·`retained` 실패. 채널 주인 조건 제거 → `counts`·`retained` 실패. 삭제한 글 가림 제거 → `hidden`·`counts` 실패. 단건의 삭제 조건 제거 → `hidden`·`retained` 실패. 화면의 원댓글 재조회 제거 → UI:187 실패. 화면의 댓글 수 갱신 제거 → UI:352 실패.

### AC 8 — Given 활동 제한 중인 회원, When 작성·수정한다, Then 해당 채널만 403과 안내

✅ 충족
- 테스트: `restricted`(IT:796), `released`(IT:514), `passedCheck`(IT:722), 화면(UI:201)
- 구현: `Service.register`·`edit`의 제한 검사, `Service.viewer`
- 근거: 기간·영구 안내 문구를 정확히 비교하고, 제한 중 읽기와 본인 삭제, 다른 채널 작성, 해제·만료 뒤 성공, 검사 통과 뒤 완료를 확인한다.
- 뺀 경계(만료 직전·정각)는 이유가 성립한다. 댓글도 `ChatRestrictionService.findActive` → `ChatRestrictionMapper.findActive`를 쓰고, 그 SQL을 `CommunityPostIntegrationTest.java:534`가 1마이크로초 전과 정각으로 확인한다.

### AC 9 — Given 삭제한 댓글과 보이는 답글, When 댓글 변경과 게시글 영구 삭제가 겹친다, Then 남는 것이 없고 이후 404

✅ 충족
- 테스트: `missingPost`(IT:578), `postRace`(IT:989), `history`(IT:1012), `concurrentCount`(IT:1033), `cleanup`(IT:1097), `CreateTests.rollback`(IT:820), `DeleteTests.rollback`(IT:1061), 화면(UI:411)
- 구현: `CommunityPostService.delete`, `PostXml`의 `detachComments`·`removeCommentRequests`·`removeReplies`·`removeRoots`·`purgeExpired`
- 근거: 경쟁 뒤 댓글·좋아요·연결된 요청이 0이고 이후 등록·수정·삭제·조회가 404다. 남은 기록은 회원·종류·성공 시각 말고 모두 null이다. 저장한 수와 미삭제 행 수를 함께 단언한다.
- 변이: 최근 성공 분리 제거 → `history` 실패. 댓글 요청 삭제 제거 → `history`·`deletionDuringLimit` 실패. 게시글 삭제의 트랜잭션 제거 → `DeleteTests.rollback` 실패. 댓글 수 갱신 확인 제거 → `CreateTests.rollback` 실패. 정리의 60초 경계 변경 → `cleanup` 실패. `lockPost`의 잠금 제거 → `concurrentCount`·`postRace` 실패. 화면의 게시글 없음 처리 제거 → UI:411 실패.

### AC 10 — Given 제한 확인 장애·잠금 시간 초과·목록 실패, When 다시 시도한다, Then 503과 부분 저장 없음, 입력 유지

✅ 충족
- 테스트: `lookupFailure`(IT:433), `timeout`(IT:846), 화면(UI:261, 323, 340, 352, 388, 411)
- 구현: `Service.viewer`·`database`, `lockMember`·`lockPost`의 `WAIT 5`, `Comments.tsx`의 `Rows`·`Section`
- 근거: 회원·게시글 잠금을 실제로 잡아 등록·수정·삭제가 503이고 행·수·요청이 그대로인지 본다. 제한 확인만 실패하면 읽기와 삭제가 된다. 화면은 읽던 글과 입력을 유지하고 삭제·계정 전환·글 이동 뒤 늦은 응답을 버린다.

### 요약

```
AC 10개 중 — ✅ 9 / ⚠️ 1 / ❌ 0
```

시나리오 66개는 모두 같은 이름의 테스트가 있다. 되돌린 뒤 마지막 실행은 백엔드 47개, 프런트 5개 파일 98개 모두 통과다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

AC 5는 새 시나리오가 아니라 기존 시나리오의 테스트를 조이면 된다.

- [ ] [예외] `CommunityComments` — should keep the refused reply text above the list and mask the root when the parent was deleted during submission

조일 내용: 삭제 안내가 나온 뒤에 남은 입력칸을 다시 찾는다.

```ts
const placeholder = await screen.findByText(gone)
const kept = screen.getByRole('textbox', { name: '보내지 못한 답글' }) as HTMLTextAreaElement
expect(kept.value).toBe('남은 입력')
expect(kept.compareDocumentPosition(placeholder) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
```

### 가짜 테스트 목록

- `frontend/src/pages/CommunityComments.test.tsx:299,302` — 문서에서 떨어진 입력칸의 위치를 비교해, 입력이 사라져도 통과한다. 위 코드처럼 조인다. (AC 5의 ⚠️ 사유)
- (선택) `CommunityCommentIntegrationTest.java:590` `limit` — 회원 단위 잠금을 모두 빼도 7회 중 2회만 실패한다. 성공 4건을 `fill`로 넣고, 기존 `overlap`으로 첫 게시글의 등록이 커밋되기 전에 다른 게시글의 등록이 기다리다 429를 받는지 보면 매번 가를 수 있을 것이다(제안이며 돌려 보지 않았다).
- (선택) `Service.edit`의 `mapper.lockHistory(memberId, null)` — 빼도 47개가 모두 통과했다. `deletionDuringLimit`(IT:646)은 등록만 확인한다. 같은 준비로 수정도 429인지 보면 된다. 구현에는 이 잠금이 있다.
- (선택) Green 기록의 "장치에 기대는 테스트" 중 `limit`·`duplicate`의 `lockMember`, `replyFirst`의 `lockPost`는 그 장치 하나만 빼서는 실패하지 않는다. 다른 잠금이 같은 결과를 지킨다. `duplicate`는 등록 번호의 유일성을 무력화하면 실패한다.

### 실행한 명령 목록

이슈 본문과 설정 값은 프롬프트로 받아 `gh issue view`와 `harness.json` 읽기는 하지 않았다. 변이는 작업 폴더 밖의 임시 스크립트로 넣고 묶음마다 `git restore backend/src/main frontend/src`로 되돌렸다. 백엔드 테스트는 `./gradlew test --rerun --tests ...`다.

```
1.  git status --short; git diff --stat origin/main...HEAD → 시작할 때 변경 없음, 24개 파일
2.  시나리오 문서·구현·매퍼·V44·V45·테스트·화면 코드 읽기 → AC별 근거 확인
3.  node(시나리오 이름 대조) → 66개 중 테스트에 없는 이름 0개
4.  grep(만료 시각 테스트, findActive) → CommunityPostIntegrationTest.java:534 확인
5.  변이 A(등록 lockHistory, 지문, 부모 원댓글 조건, 24시간·60초 경계, 재삭제, 수정 작성자 조건, 정리 경계) → 47개 중 11개 실패, 모두 예상한 테스트
6.  변이 B(detachComments, 버전 검사, 댓글 수 확인, 단건 삭제 조건, 번호 형식, 종류 조건) → 47개 중 8개 실패, 모두 예상한 테스트
7.  변이 C(lockMember, 등록 번호 유일성, 댓글 요청 삭제) → 47개 중 10개 실패. limit은 예상과 달리 통과
8.  변이 D(lockPost 잠금 제거) 전체 → concurrentCount·postRace·deletion 실패 뒤 timeout 테스트에서 멈춤. 띄운 테스트 프로세스를 종료했다
9.  변이 D로 rootFirst·replyFirst·deletion·concurrentCount만 → 3개 실패, replyFirst 통과
10. 변이 E(채널 주인 조건, 게시글 삭제 트랜잭션, 가림, 부모 게시글 조건) → 47개 중 11개 실패, 모두 예상한 테스트
11. 변이 H1(lockMember만) → timeout 1개만 실패
12. 변이 H2(lockMember와 lockHistory 둘 다) → 전체 1회: timeout·deletionDuringLimit 실패, limit 통과. limit만 6회: 2회 실패
13. 변이 G1(수정의 lockHistory만) → 47개 모두 통과
14. 변이 F(화면 6개) npx vitest run CommunityComments.test.tsx → 5개 실패, 거절된 입력을 버리는 변이만 통과
15. 거절된 입력 변이만 CommunityComments·VideoComments → CommunityComments 모두 통과, VideoComments 4개 실패
16. UI:291의 임시 복사본으로 값 측정(뒤에 삭제) → 원래 코드 [false, '답글 입력', 37, 1개], 변이 [false, '답글 입력', 37, 0개]
17. 원래 코드로 백엔드 CommunityCommentIntegrationTest* → 47개 통과, 건너뜀 0
18. 원래 코드로 npx vitest run CommunityComments CommunityPage community VideoComments VideoPage → 98개 통과
19. git status --short → 변이와 임시 파일이 남지 않음
```

시계 때문으로 볼 실패는 없었다. 8번에서 멈춘 테스트는 뒷정리를 못 해 테스트용 Oracle에 그 테스트의 행이 남았을 수 있다. 확인하지 않았다.

---

### 갭 판단
- AC 5 — 메움. 사용자가 "고친다"로 정했다. 새 시나리오 없이 `should keep the refused reply text above the list and mask the root when the parent was deleted during submission`의 테스트를 조였다(커밋 0ebbd7e. 제목은 `docs:`지만 바뀐 것은 이 테스트다). 삭제 안내가 나온 뒤 "보내지 못한 답글" 칸을 다시 찾아 값과 위치를 본다. 구현이 이미 맞아 Red 대신 변이로 확인했다. `Comments.tsx`의 `failure`가 거절된 입력을 버리게 바꾸면 18개 중 이 테스트만 실패하고, 되돌리면 모두 통과한다.

## AC 검증 (재검증 2026-12-30)

> `harness:ac-verifier` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

대상은 AC 5 하나다. 기준 커밋은 `0ebbd7e`이고, 앞 검증의 기록 커밋은 `bbb735f`다.

### AC 5 — Given 다른 게시글의 원댓글 또는 답글, When 답글을 등록한다, Then 404, 삭제가 먼저면 409와 입력 유지, 답글이 먼저면 답글과 삭제 안내

✅ 충족
- 테스트(화면): `should keep the refused reply text above the list and mask the root when the parent was deleted during submission` (frontend/src/pages/CommunityComments.test.tsx:291)
- 테스트(서버): `rootFirst`(IT:711), `replyFirst`(IT:975), `wrongParent`(IT:782). 앞 검증의 판정을 그대로 쓴다. 이번에 다시 돌리지 않았다.
- 구현: `failure`(frontend/src/components/Comments.tsx:121), 알림의 "보내지 못한 답글" 입력칸(같은 파일의 `Section`)
- 근거: 테스트가 삭제 안내가 나온 뒤(299줄)에 `보내지 못한 답글` 입력칸을 이름으로 찾고(300줄) 값이 `남은 입력`인지 본다(301줄). 곧 사라지는 `답글 입력` 칸과 이름이 달라 앞 검증의 갭(떨어진 노드를 비교)이 없어졌다. 안내 문구(302줄), 목록보다 위인 위치(303줄), 원댓글 본문·작성자 가림(304·305줄), 등록 요청 1회(306줄)도 함께 확인한다.
- 변이: `Comments.tsx:128`의 `draft: parentDeleted ? draft : undefined`를 `draft: undefined`로 바꾸면 18개 중 이 테스트 하나만 300줄에서 실패한다(`Unable to find an accessible element with the role "textbox" and name "보내지 못한 답글"`). 되돌린 뒤 18개 모두 통과했다.
- 서버 코드: `bf41a7e` 이후 `backend`와 `frontend`에서 바뀐 파일은 `CommunityComments.test.tsx` 하나다. 404, 409와 횟수·개수 0, 답글이 먼저일 때의 판정 근거가 그대로다.

### 요약

```
AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

AC 5에는 없음. 앞 검증이 적은 `CommunityComments.test.tsx:299,302`의 문제는 해소됐다.

### 실행한 명령 목록

이슈의 AC 문장과 설정 값은 프롬프트로 받아 `gh issue view`와 `harness.json` 읽기는 하지 않았다.

```
1. git status; git log; git show --stat HEAD HEAD~1 → 시작할 때 변경 없음. 0ebbd7e는 CommunityComments.test.tsx만 바꿨다
2. git diff bbb735f -- frontend → UI:291 테스트의 3줄만 변경(추가 2, 삭제 1)
3. git diff --stat bf41a7e -- backend frontend → CommunityComments.test.tsx 하나. 운영 코드와 백엔드는 그대로
4. grep·sed로 테스트 본문, Comments.tsx, 앞 검증의 AC 5 읽기 → 위 근거 확인
5. npx vitest run src/pages/CommunityComments.test.tsx (원래 코드) → 18개 통과
6. 같은 명령 (거절된 입력을 버리는 변이) → 1개 실패(UI:291), 17개 통과
7. 변이를 되돌리고 git diff --stat; git status --short → 변경 없음
8. 같은 명령 (되돌린 코드) → 18개 통과
```

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

🔴 0 / 🟡 1 / ⚪ 5 · 범위 ❌ 0

### 범위 대조

이슈에 `## 자율 루프를 멈추는 조건`이 없어 멈춤 조건은 `docs/conventions.md`의 `## 트래픽 경로와 장치`로 봤다. 새 Redis 키·nginx 캐시·집계 회차는 없고, 회원 → 게시글 → 요청 기록 잠금은 PRD "변경 순서와 재시도"와 승인된 시그니처에 있다.

- ✅ 저장 구조 `community_comment` 추가 — `backend/src/main/resources/db/migration/V45__community_comment.sql`
- ✅ `community_request`의 댓글 종류 사용, `community_post.comment_count` 증감 — `backend/src/main/resources/mapper/community/CommunityCommentMapper.xml`
- ✅ `/api/posts/{id}/comments` GET·POST, `/{commentId}` GET·PATCH·DELETE — `backend/src/main/java/com/livestream/community/CommunityCommentController.java`
- ✅ 게시글 삭제·요청 기록 정리·매퍼와 SQL — `CommunityPostService.java`, `CommunityPostMapper.java`, `CommunityPostMapper.xml`
- ✅ 공개 읽기 경로와 오류 코드 — `SecurityConfig.java`, `ErrorCode.java`
- ✅ 댓글 API 함수와 상세 화면 — `frontend/src/api/community.ts`, `frontend/src/pages/CommunityPostPage.tsx`
- ✅ `refresh` 내보내기(게시글 목록·관련 갱신 처리) — `frontend/src/pages/CommunityPage.tsx`
- ✅ 공용 부품으로 이동(목록 밖, 사람이 A안으로 승인) — `frontend/src/pages/VideoComments.tsx`, `VideoComments.module.css` → `frontend/src/components/Comments.tsx`, `Comments.module.css`
- ✅ 생성자 `public`(목록 밖, 사람이 A안으로 승인) — `backend/src/main/java/com/livestream/video/InvalidCommentException.java`
- ✅ 기존 테스트에 새 시나리오 추가, 지운 줄 없음 — `frontend/src/api/community.test.ts`
- ✅ 준비 코드만 수정(가짜 함수 하나와 빈 목록 응답), 단언·이름·입력 그대로 — `frontend/src/pages/CommunityPage.test.tsx`

`VideoComments.test.tsx`와 `VideoPage.test.tsx`는 이번 diff에 없다. 승인된 "기대값이 바뀌는 기존 테스트: 없음"과 같다.

목록에 있으나 바뀌지 않음:
- `FollowingPage.tsx` — 최근 소식 조회 키가 `['community','following',…]`이라 `refresh`가 함께 갱신한다. 고칠 필요가 없었다
- `CommunityRequestCleanup.java` — `purgeExpired` SQL만 넓혀 댓글 종류도 정리한다

### 🟡 1 — 본문 정리와 지문 계산이 같은 패키지 안에 한 벌 더 생겼다
- 위치: `backend/src/main/java/com/livestream/community/CommunityCommentService.java`의 `body`·`space`·`fingerprint`와 `CommunityPostService.java`의 `normalize`·`space`·`fingerprint`
- 어긋난 규칙: 이번 변경이 만든 중복. 줄바꿈을 LF로 바꾸고 앞뒤 공백을 빼는 반복문이 글자까지 같고 다른 것은 길이 제한뿐이다. 등록 번호 검사도 한쪽은 정규식, 한쪽은 `UUID.fromString`이다. PRD CM1이 받아들인 것은 동영상과 커뮤니티의 저장·삭제 경로가 둘인 것이고, community 패키지 안의 중복은 아니다
- 바꿀 방향: 줄바꿈·앞뒤 공백 정리와 SHA-256 계산을 community 패키지 안의 한 곳으로 모으고, 길이 제한과 오류 문구는 각 서비스에 남긴다. `VideoCommentService`는 이 이슈의 범위 밖이라 그대로 둔다

### ⚪ 1 — `edit`의 `lockHistory`는 맞게 걸리지만 지키는 테스트가 없다
- 코드는 맞다(아래 확인 요청 2). 이 줄을 지워도 백엔드 댓글 테스트 47개가 통과한다고 부르는 쪽이 알려 줬고, 경합 테스트(`deletionDuringLimit`)는 `create`만 부른다.
- 나중에 지워지면 수정이 여섯 번째로 성공할 수 있다. 막으려면 `edit` — should still reject the sixth change when another post holding an earlier success is deleted while the edit limit is being judged 를 더한다. 순서는 기존 테스트처럼 `posts.now()`가 불릴 때 다른 게시글 삭제를 끼워 넣어 만든다.

### ⚪ 2 — 삭제 확인 뒤 상세 재조회가 503인 경우를 지키는 테스트가 없다
- 코드는 맞다(아래 확인 요청 1). `CommunityComments.test.tsx:412`는 상세 재조회가 404인 경우만 본다. `onGone`이 `postId`를 넘기지 않게 바뀌어도 이 테스트는 통과한다.
- 막으려면 `CommunityPostPage` — should clear the post body when a comment request reports the post is gone and the detail reload fails with 503 을 더한다.

### ⚪ 3 — 목록을 읽는 도중 게시글이 삭제되면 404 대신 빈 목록 200이 나갈 수 있다
- `CommunityCommentService.list`는 `findAccess`와 `mapper.list`를 따로 실행한다. 그 사이 게시글 삭제가 확정되면 `items: []`, `canWrite: true`가 되어 "아직 댓글이 없습니다"가 보인다.
- 삭제 확정 전에 시작한 조회이고 본문이 새지 않는다. 저장되는 값도 없고, 다음 댓글 요청에서 404로 정리된다. 삭제 직전에 읽어 옛 댓글이 남은 화면과 같은 수준이라 🔴 조건에 들지 않는다고 봤다. 동영상 댓글도 같은 구조다.

### ⚪ 4 — 같은 회원의 기록 두 건 이상을 놓고 잠금 순서가 엇갈리면 교착이 날 수 있으나 503으로 끝난다
- `lockHistory`는 회원 기준으로, `detachComments`는 게시글 기준으로 `community_request` 행을 잠근다. 한 회원이 60초 안에 게시글 Q에 두 건 이상 쓰고 다른 글에 쓰는 순간 Q가 삭제되면, 두 작업이 서로의 행을 기다릴 수 있다.
- Oracle이 한쪽을 ORA-00060으로 끊고, 그 작업은 전부 되돌려진 뒤 503이 된다. 부분 저장은 없고 다시 시도하면 된다. PRD의 "잠금 시간 초과와 판정 장애는 503"과 같은 처리다. 실제로 재현하지는 않았다.

### ⚪ 5 — 공통 부품 표에 새 부품이 없다
- `docs/design.md` 5절은 새 부품을 만들기 전에 보는 표인데 두 화면이 함께 쓰는 `src/components/Comments.tsx`가 빠져 있다.

### 확인 요청에 대한 결론

1. **게시글 본문이 남는 경로 — 댓글 요청 쪽에는 남아 있지 않다.** 게시글이 없다는 응답은 목록·등록·수정·삭제·단건 조회 모두 `close()`를 거쳐 `onGone`을 부르고, `onGone`은 `refresh(client, postId)`로 글 번호를 넘긴다. `refresh`는 다시 읽기 전에 상세 값을 `null`로 바꾼다. `CommunityPostPage`는 `post.data === null`이면 "삭제된 게시글입니다"를 보인다. 뒤이은 재조회가 503이나 네트워크 오류로 끝나도 react-query 5.106.1은 `null`을 유지한다. 앞서 시작한 옛 조회는 취소되고, 직접 넣은 값이 되돌릴 기준도 바꾸므로 옛 본문이 돌아오지 않는다. 화면을 실행하지 않고 코드로 확인했다.
2. **`edit`의 `lockHistory(memberId, null)`는 맞게 걸린다.** 기준 시각보다 먼저 잠그고, 그 시점의 직전 60초 성공을 모두 잠근다. 기준 시각은 그 뒤라 판정에 필요한 행은 항상 잠근 행 안에 있다. 다른 게시글 삭제가 뒤에 오면 이 행들에서 기다린다. 삭제가 먼저 잡았으면 수정이 기다렸다가, 삭제가 60초 안이라고 보고 남긴 행을 센다. 삭제가 지운 행은 삭제의 기준 시각에서 이미 60초가 지났고 수정의 기준 시각은 그보다 늦으므로 세지 않는 것이 맞다. 같은 회원의 새 성공은 회원 잠금이 막는다. `key`가 null이면 등록 번호 조건만 빠지고, 수정에는 등록 번호가 없어 그것이 맞다. 이 잠금이 없으면 기준 시각을 읽은 뒤 삭제가 경계의 기록을 지워 여섯 번째가 통과할 수 있으므로 필요한 줄이다.
3. **503이 아닌 오류로 새는 곳은 찾지 못했다.** 회원 → 게시글 → 기록과 게시글 → 기록 사이에는 거꾸로 회원이나 게시글을 기다리는 작업이 없다. 남는 교착 가능성은 ⚪ 4의 기록 행 순서뿐이다. 잠금 대기 초과(ORA-30006·54)와 교착(ORA-00060)은 Spring 6.2.19의 Oracle 오류 표에 있어 `DataAccessException`이 되고, 목록에 없는 오류도 그 하위 예외로 바뀐다. `database()`가 트랜잭션 밖에서 이를 받아 되돌린 뒤 503으로 바꾼다. 매시간 정리가 기다리다 끊기면 묶음 하나만 취소되고 다음 시간에 다시 지운다. 만료된 값은 판정에서 이미 빠지므로 결과가 달라지지 않는다. `community_comment`·`community_request`의 외래 키 열에는 색인이 있어 부모 행 삭제가 테이블 전체를 잠그지 않는다.

그 밖에 확인한 것: `parentId`·`version`에 소수를 보내면 `accept-float-as-int: false` 설정으로 400이 되어 다른 번호로 저장되지 않는다. 공용 부품은 옛 `VideoComments.tsx`와 줄 단위로 비교했고 동영상 쪽 조회 키·오류 코드·안내 문구가 같다.

### 요약

🔴 0 / 🟡 1 / ⚪ 5 · 범위 ❌ 0

### 판단하지 않은 것
- AC 충족 여부 — `harness:ac-verifier`가 끝냈다
- 비밀값·의존성·로그의 개인정보 — `/harness:security-review`의 몫이다
- 공개 상세에서 **좋아요**를 눌러 404를 받은 뒤 상세 재조회까지 503이면 본문이 남는다. `PostLikeButton`이 `refresh(client)`에 글 번호를 넘기지 않는다. #208 코드이고 이번 diff가 바꾸지 않아 등급을 매기지 않았다. 고친다면 `refresh(client, post.id)` 한 곳이다
- DB 시계가 뒤로 가면 방금 성공한 기록이 기준 시각보다 미래가 되어 횟수에서 빠질 수 있다. `(현재 − 60초, 현재]`는 PRD가 정한 범위이고 게시글·동영상 댓글도 같아 결함으로 세지 않았다
- 인기 글 한 행의 잠금 대기 — PRD CM2의 배포 후 측정이다
- 동영상 댓글과 커뮤니티 댓글의 서비스·SQL·커서가 비슷한 것 — PRD CM1이 받아들인 결과다

### 실행한 명령 목록

테스트는 돌리지 않았다.

```
1. git status --short; git log --oneline; git diff origin/main...HEAD --stat → 작업 폴더 깨끗함, 24개 파일
2. cat CommunityComment{Controller,Cursor,Mapper,Service}.java, V45, CommunityCommentMapper.xml → 새 백엔드 코드
3. cat CommunityPost{Service,Mapper}.java, CommunityPostMapper.xml, V44 → 삭제 순서, 정리 SQL, 색인
4. cat CommunityRequestCleanup, ChatRestrictionService, ActiveRestriction, MessageText → 정리 주기, 제한 조회가 DB만 읽음
5. cat VideoCommentService.java, VideoCommentMapper.xml → 동영상 쪽과 비교
6. sed로 이 문서·PRD community·PRD video·conventions의 해당 절 → 시그니처, 위험, 결정, 계층 규칙
7. cat Comments.tsx, CommunityComments.tsx, VideoComments.tsx, CommunityPostPage.tsx, CommunityPage.tsx, api/community.ts → 화면 경로
8. diff (origin/main의 VideoComments.tsx, Comments.tsx) → 대상별 값과 onGone·onCountChange 외에 차이 없음
9. git diff --diff-filter=M origin/main...HEAD -- '*test*' | grep '^-' → 지운 줄은 가짜 함수 목록 한 줄뿐
10. sed node_modules/@tanstack/query-core/build/modern/query.js → 취소·되돌리기·오류 때 값 유지 방식
11. sed application.yml; grep Jackson 설정 → accept-float-as-int: false
12. unzip -p spring-jdbc-6.2.19.jar sql-error-codes.xml → Oracle 54·30006·60이 잠금 오류로 등록됨
13. sed CommunityCommentIntegrationTest.java 645-702, CommunityComments.test.tsx 353-424 → 경합 테스트는 create만, 삭제 확인 테스트는 404만
14. grep queryKey 'community' → 최근 소식도 같은 앞부분을 쓴다
15. gh issue view 209 → ## 자율 루프를 멈추는 조건 절이 없음
16. grep docs/design.md → 공통 부품 표에 Comments 없음
```

---

## 리팩터

> 승인 범위가 PR 생성까지라 묻지 않고 정했다.

### 고친 것
- `CommunityCommentService.java`의 `body`·`space`·`fingerprint`, `CommunityPostService.java`의 `normalize`·`space`·`fingerprint` — 중복 제거. 줄바꿈·앞뒤 공백 정리와 SHA-256 계산을 새 `CommunityText.java`의 `trim`·`sha256`으로 모았다. 길이 제한, 오류 문구, 지문에 넣는 문자열은 각 서비스에 그대로 있다. 왜 지금인가: 같은 규칙이 `VideoCommentService`까지 세 벌이고, 두 벌은 이번 이슈가 고친 파일에 있다. 한쪽만 바뀌면 게시글과 댓글의 공백 처리가 달라진다.
- `CommunityPage.tsx`의 `refresh` — 컨벤션 불일치. 새 `communityRefresh.ts`로 옮겼다. 내용은 그대로다. 왜 지금인가: 이번 이슈가 내보내면서 린트 경고(`only-export-components`)가 하나 생겼고, 옮기면 없어진다.

### 포기한 것
없음

### 손대지 않은 것
- 등록 번호 검사(정규식과 `UUID.fromString`) — 두 벌뿐이고 짧아 합치지 않았다.
- `VideoCommentService.java` — 이 이슈의 범위 밖이다.
- 리뷰 ⚪ 5건은 기록만 남긴다.

### 테스트
- 기준선: 백엔드는 AC 검증의 마지막 실행(47개), 프런트는 재검증의 실행(18개)이다. 그 뒤 고치기 전까지 문서만 바뀌었다.
- 고친 뒤 한 번: 백엔드 `com.livestream.community.*` 통과, 프런트 6개 파일 114개 통과, 타입 검사 통과.

## 보안 점검

🔴 0 / 🟡 0 / ⚪ 1. security-scope가 `SecurityConfig.java` 때문에 스캔 대상으로 판정했다.

- 타입 검사: 백엔드·프런트 오류 0.
- 의존성: `npm audit` 0건, Trivy 0건(예외 대장 적용). 이번 이슈가 더한 의존성은 없다.
- 비밀값: 코드에 박힌 값, 알려진 접두사, 커밋된 `.env`가 없다.
- 공개 경로: 새 `permitAll`은 GET 두 경로(`/api/posts/*/comments`, `/api/posts/*/comments/*`)뿐이다. 등록·수정·삭제는 마지막 규칙 `authenticated()`에 걸린다.
- 권한: 회원 번호는 세션에서만 꺼낸다. 수정은 작성자 조건, 삭제는 작성자나 채널 주인 조건이 SQL에 있다. 없는 댓글과 권한 없는 댓글은 같은 404다.
- 개인정보: 응답에 회원 번호가 없다. 삭제한 댓글은 번호만 나간다. 조회 응답은 `no-store`다. 새 로그 출력은 없다.
- 입력: SQL 값은 모두 바인딩(`#{}`)이다. 본문 길이, 버전, 등록 번호, 커서를 서비스에서 검사한다. 화면은 본문을 글자로만 그린다.
- ⚪ 1 — Trivy 예외 대장에 이미 판정된 항목. 재검토일(2027-03-10)이 지나지 않아 다시 조사하지 않았다.

전체 검증 결과: 백엔드 2,032개 통과(실패·건너뜀 0), 프런트 81개 파일 938개 통과, 빌드·린트·부하 측정 검사 통과. 한 번에 통과해 다시 돌린 테스트가 없다.

전체 검증: {verify} 통과, 코드 지문 f1d330e0d3355bd613d566f35963fb2c98e6e9cb

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
