# 이슈 #191 — 다시보기와 업로드 영상에 댓글과 답글을 남기고 관리한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/191
> PRD: `docs/result/prd/video.md` · 사양 6·13·14절
> 담당: 미지정 · 선행: #195, #196, #198
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR

동영상 PRD의 기술 결정 VD8 A안과 VD3, 사양 6·13·14절을 따른다. Oracle에서 글과 성공 횟수를 한 트랜잭션(모두 저장하거나 모두 취소하는 단위)으로 확정한다. 시청 위치나 같은 영상의 다른 변경과 기다릴 수 있어 각 잠금은 최대 5초다. 외부 호출은 잠금 구간에 두지 않는다.

- `video_comment(id, video_id, parent_id, member_id, body, created_at, edited_at, deleted_at, version)`. 원댓글의 parent_id는 null, 답글은 같은 영상의 원댓글을 가리킨다. 본문 최대 4,000바이트, 첫 버전 1, 시각은 DB의 UTC 기준이다. 닉네임은 조회할 때 회원 정보에서 읽는다.
- `video_comment_request`에 회원·영상·처리 시각, 등록 번호와 지문(요청 방식·경로·원댓글 번호·정리한 본문이 같은지 확인하는 요약값), 결과 코드·등록 댓글 번호, 성공 시각, 활동 제한 최초 종료 시각을 둔다. 본문·닉네임·응답 전문은 저장하지 않는다. V40처럼 등록 번호가 없는 행은 고유 인덱스의 두 값 모두 null이다.
- 입력을 먼저 검사하고 등록·수정은 회원 → 영상, 삭제는 영상부터 잠근다. 현재 영상 권한 → 같은 등록 번호의 최초 결과 → 새 답글 대상 → 활동 제한 → 횟수 순이다. 수정은 영상 권한 → 대상·작성자 → 활동 제한 → 버전 → 횟수 순이다. 성공한 등록·수정만 모든 영상에서 회원별로 (지금 − 60초, 지금]에 최대 5회다.
- 등록 성공은 영상 삭제까지 남긴다. 등록의 원댓글 404·409, 제한 403, 횟수 429만 성공 시각 없이 24시간 기록한다. 만료된 거절은 정리 전에도 회원 잠금 안에서 지우고 새로 판정한다. 나머지 거절·장애는 기록하지 않는다.
- `VideoCleanup`의 영구 삭제에서 요청 기록 정리 → 답글 → 원댓글 → 영상 순으로 같은 트랜잭션에서 지운다. 최근 60초 내 성공은 회원 번호와 성공 시각만 남긴다. 만료된 횟수와 거절은 매시간 1,000행씩 정리한다.

### 타입

`com.livestream.video`의 `VideoCommentController`와 `VideoCommentService`, 매퍼와 `mapper/video` SQL을 쓴다. 기본 경로는 `/api/videos/{id}/comments`다. 회원 번호는 인증 정보에서 꺼내고 조회의 비회원은 null이다. 표의 메서드는 서비스가 받는 값이다.

| 요청 | 메서드와 반환 타입 | 성공 응답 |
| --- | --- | --- |
| GET, parentId·cursor 선택 | `list(long videoId, Long memberId, CommentQuery query): CommentPage` | 200 목록 |
| GET /{commentId} | `get(long videoId, Long memberId, long commentId): VisibleComment` | 200 현재 글 |
| POST {body, parentId?}와 Idempotency-Key | `create(long videoId, long memberId, CreateComment command): CreatedComment` | 201 {id} |
| PATCH /{commentId}에 {body, version} | `edit(long videoId, long memberId, EditComment command): void` | 204 |
| DELETE /{commentId} | `delete(long videoId, long memberId, long commentId): void` | 권한이 맞으면 재삭제도 204 |

- `CommentQuery(Long parentId, String cursor)`, `CreateComment(String body, Long parentId, String requestKey)`, `EditComment(long commentId, String body, long version)`, `CreatedComment(long id)`. 등록 번호는 UUID(8-4-4-4-12자리 16진수), 수정 버전은 1 이상이다. CRLF·CR은 LF로 바꾸고 앞뒤 공백을 뺀 뒤 `MessageText.visibleLength`로 1~500자와 UTF-8 4,000바이트 상한을 따로 검사한다.
- `CommentPage(List<CommentItem> items, String nextCursor, boolean canWrite, String restrictionMessage)`. 커서(다음 묶음의 기준)는 영상·원댓글 번호와 마지막 글의 시각·번호를 정밀도 손실 없이 담는다. 보일 글만 21개까지 읽어 20개를 보낸다. 다음 묶음이나 제한 안내가 없으면 해당 값은 null이다.
- `CommentItem`은 `VisibleComment(long id, String nickname, String body, Instant createdAt, Instant editedAt, long version, boolean canEdit, boolean canDelete, boolean hasReplies, boolean deleted)` 또는 답글이 남은 삭제 원댓글 `{id, deleted:true, hasReplies:true}`다. 수정 전 editedAt은 null이다. 목록 한 쿼리에서 닉네임과 보이는 답글 유무를 구한다.
- `ChatRestrictionService.findActive(long channelId, long memberId): Optional<ActiveRestriction>`와 `ActiveRestriction.message(): String`을 공유한다. 거절 재현은 최초 종료 시각을 사용하고 화면은 현재 제한을 다시 읽는다. 제한 사유는 주지 않는다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 본문·버전·커서·등록 번호 입력 오류 | INVALID_INPUT과 구체적인 입력 안내 | 400 |
| 비로그인 변경 | UNAUTHENTICATED | 401 |
| 활동 제한, 비공개 주인의 작성·수정 | CHANNEL_RESTRICTED, VIDEO_COMMENT_CLOSED | 403 |
| 접근 불가 영상, 없는 글·권한 없는 변경·잘못된 답글 대상 | VIDEO_NOT_FOUND, VIDEO_COMMENT_NOT_FOUND | 404 |
| 삭제된 원댓글에 등록, 수정 버전 충돌 | VIDEO_COMMENT_PARENT_DELETED, VIDEO_COMMENT_CONFLICT | 409 |
| 같은 등록 번호로 다른 본문·대상 | VIDEO_COMMENT_KEY_REUSED | 422 |
| 60초 안에 이미 5회 성공 | VIDEO_COMMENT_RATE_LIMITED | 429 |
| 잠금 시간 초과·권한 판정 장애 | SERVICE_UNAVAILABLE | 503 |

활동 제한 조회만 실패하면 읽기와 허용된 삭제는 유지하고 작성·수정 대신 “잠시 후 다시 시도해 주세요”를 안내한다. 영상 권한을 확인하지 못하면 글을 주지 않는다.

### 컴포넌트 Props

- `VideoPage()`의 채널 정보 아래에 `VideoComments({videoId: number, memberId?: number})`를 둔다. 영상·회원·원댓글별로 목록과 입력을 구분한다. 공통 폼 스타일과 삭제 확인 팝업을 쓴다.
- `fetchComments(videoId: number, query: {parentId?: number, cursor?: string}, signal?: AbortSignal): Promise<CommentPage>`, `fetchComment(videoId: number, commentId: number): Promise<VisibleComment>`.
- `createComment(videoId: number, input: {body: string, parentId?: number}, requestKey: string): Promise<{id: number}>`, `editComment(videoId: number, commentId: number, input: {body: string, version: number}): Promise<void>`, `deleteComment(videoId: number, commentId: number): Promise<void>`.
- 응답이 불확실할 때만 같은 번호를 유지하고 입력·대상이 바뀌면 버린다. 변경 후 진행 중인 옛 조회를 취소하고 관련 목록을 다시 읽는다. 답글은 펼친 범위만 갱신한다. 원댓글이 사라져도 거절 안내와 답글 입력은 댓글 칸 상단에 남긴다.

### 이 이슈에서 만들지 않는 것

답글에 다시 답글 달기, 복원·수정 이력 열람, 좋아요·인기순·알림·영상별 댓글 허용 설정은 제외한다. 목록 응답 시간 측정은 PRD의 배포 후 작업이다.

## 범위 확인

- Oracle V42에 `video_comment`와 `video_comment_request`를 추가한다. 등록 번호가 있는 행만 회원·번호 조합이 유일하다. Redis 키는 추가하지 않는다.
- `/api/videos/{id}/comments`에 GET·POST, 그 아래 `/{commentId}`에 GET·PATCH·DELETE를 추가한다. 영상 정보와 채팅 응답은 그대로 둔다.
- 기존 서버 파일은 `SecurityConfig.java`, `ErrorCode.java`, `GlobalExceptionHandler.java`, `ChatRestrictionService.java`, `ActiveRestriction.java`, `VideoCleanup.java`와 관련 테스트다.
- 기존 화면 파일은 `VideoPage.tsx`, `VideoPage.module.css`, `RestrictMemberModal.tsx`, `StudioRestrictionsPage.tsx`와 관련 테스트다. 두 활동 제한 화면의 테스트에서 가리는 대상을 지난 다시보기의 채팅·후원 알림으로 명시하고, 기존 댓글은 남는다는 안내도 확인한다.
- 새 파일은 video 패키지의 댓글 요청·응답, 컨트롤러, 서비스, 매퍼와 SQL, 만료 기록 정리 작업, 화면의 댓글 API·입력·목록 부품과 스타일, 관련 테스트다. 이슈 목록 밖 변경이나 새 의존성은 없다.

## 테스트 시나리오

### 정상

- [x] [정상] `VideoPage` — should show twenty then one root and reply below the channel with a login link when a guest expands each public replay and upload list
- [x] [정상] `create` — should return 201 with only an id and read the current nickname and creation time when a member posts a root and a reply then renames
- [x] [정상] `VideoComments` — should show a new root first once with name and time when registration succeeds
- [x] [정상] `VideoComments` — should open target replies and refresh only the first or already expanded pages when a reply is posted
- [x] [정상] `create` — should store trimmed plain text with inner LF when posts and edits contain CRLF and CR
- [x] [정상] `VideoComments` — should display literal markup and line breaks when rendering multiline text
- [x] [정상] `create` — should reuse the original id and success count when a lost response is retried with equivalent normalized text
- [x] [정상] `create` — should create separate posts when a member changes keys or another member uses the same key
- [x] [정상] `edit` — should return 204 and advance version one to two without reordering when the author edits a root or reply
- [x] [정상] `VideoComments` — should mark the row 수정됨 in place when a save succeeds
- [x] [정상] `delete` — should return 204 twice and retain the last text author and first deletion time when the author or channel owner removes a root or reply
- [x] [정상] `VideoComments` — should offer only permitted actions and hide the post immediately on confirmation when deletion succeeds
- [x] [정상] `list` — should allow existing reply reads edits and deletion but no new writes when a deleted root still has replies
- [x] [정상] `VideoComments` — should drop the deleted root placeholder when its last visible reply is removed
- [x] [정상] `list` — should show timed and permanent limits without reasons but allow reading self deletion and other channel writes when restricted
- [x] [정상] `create` — should accept a fresh key when a restriction is released or expires
- [x] [정상] `VideoComments` — should replace writing and editing with timed or permanent notices and keep allowed deletes when the viewer is restricted
- [x] [정상] `RestrictMemberModal` — should warn about irreversible replay chat and donation hiding and retained comments when restricting a viewer
- [x] [정상] `StudioRestrictionsPage` — should warn about irreversible replay chat and donation hiding and retained comments when restricting a viewer in studio
- [x] [정상] `list` — should allow only owner reads and deletes and restore remaining posts on reopening when a video becomes private
- [x] [정상] `VideoComments` — should show 아직 댓글이 없습니다 when the root list is empty

### 경계

- [x] [경계] `list` — should page tied roots newest first and replies oldest first in twenty plus one when a cursor row is deleted and earlier rows are inserted
- [x] [경계] `list` — should return no cursor for twenty visible rows and a precise cursor for twenty one when deleted rows and fractional times are interleaved
- [x] [경계] `VideoComments` — should show 답글을 등록했습니다 and 더보기 when a new reply is beyond the expanded range
- [x] [경계] `create` — should accept one and five hundred visible characters and four thousand bytes when creating and editing
- [x] [경계] `create` — should return the same 201 id twice with one post and one success when two apps concurrently submit one key
- [x] [경계] `create` — should return only the initial id without resurrection when the post or its parent was deleted before retry
- [x] [경계] `VideoComments` — should ignore extra clicks and reuse only an uncertain key when retrying before changing input or target or starting a new post
- [x] [경계] `VideoCommentMapper` — should enforce required values references and member key uniqueness while allowing multiple unkeyed successes when rows reach Oracle
- [x] [경계] `create` — should commit five changes and reject one with 429 when two apps race six roots replies and edits across videos
- [x] [경계] `create` — should deny a sixth success just before sixty seconds and admit it at exactly sixty when an earlier post was deleted
- [x] [경계] `create` — should count only committed changes when rejections replays and failed writes precede the fifth success
- [x] [경계] `edit` — should commit one edit and return one 409 without text or author when two windows race the same version
- [x] [경계] `edit` — should return 404 before restriction then 403 before conflict and 409 before 429 when multiple edit checks fail
- [x] [경계] `edit` — should never revive or disclose a removed post when an edit races deletion in either order
- [x] [경계] `create` — should keep a masked root with its reply when the reply commits before concurrent root deletion
- [x] [경계] `create` — should return 409 without counting a reply when root deletion commits first during concurrent registration
- [x] [경계] `delete` — should purge visible and deleted threads and linked requests while retaining only recent member success times when direct video deletion races a write
- [x] [경계] `delete` — should leave no threads or linked requests and retain recent counts when quota eviction races a replay write
- [x] [경계] `VideoCommentCleanup` — should purge expired counts at sixty seconds and denials at twenty four hours in hourly batches of one thousand when live registrations and younger rows coexist
- [x] [경계] `create` — should replay 404 409 403 and 429 just before twenty four hours and reevaluate at expiry when cleanup has not run
- [x] [경계] `create` — should replay the original end or permanent notice when the current restriction has changed
- [x] [경계] `VideoPage` — should discard the old threads drafts and late responses when changing the video or member
- [x] [경계] `VideoComments` — should keep a confirmed deletion hidden when a previous list request finishes late

### 예외

- [x] [예외] `list` — should return 400 when a cursor is malformed or belongs to another video or parent
- [x] [예외] `create` — should return 404 when replying to another video or to a reply
- [x] [예외] `create` — should return 400 with a reason and no writes when post or edit text is missing blank five hundred one characters or four thousand one bytes
- [x] [예외] `VideoComments` — should show the specific reason by the retained input when blank text or character and byte limits reject a post or edit
- [x] [예외] `VideoCommentController` — should return 401 when a guest posts edits or deletes
- [x] [예외] `create` — should return 422 without changing the first record when reusing a key for a different body parent or video
- [x] [예외] `create` — should return 400 without recording a request when the key is missing or malformed
- [x] [예외] `VideoComments` — should show 잠시 후 다시 시도해 주세요 with the draft when a post or edit exceeds the limit
- [x] [예외] `edit` — should return 404 even for the channel owner when editing a post by someone else or targeting a missing or foreign post
- [x] [예외] `edit` — should return 400 without changes when the version is missing or zero
- [x] [예외] `VideoComments` — should fetch one latest post and retain the draft for resubmission when an edit conflicts
- [x] [예외] `delete` — should return 404 without changes when a stranger operator or root author deletes a reply by another member or targets another video
- [x] [예외] `list` — should omit removed replies and childless roots and return 404 without author or body on single reads when posts are deleted
- [x] [예외] `VideoComments` — should retain a dismissible draft and refusal above the list without resending when the parent disappears during submission
- [x] [예외] `create` — should reject posts and edits with 403 and the correct end or permanent notice when the channel restricts the member
- [x] [예외] `VideoComments` — should show the returned denial and refresh current permissions when a post retry or edit reports a restriction
- [x] [예외] `create` — should reject owner writes with 403 and other access with 404 including retries when a public video turns private
- [x] [예외] `list` — should return VIDEO_NOT_FOUND to the owner on every route when the video is saving failed deleting or missing
- [x] [예외] `VideoComments` — should clear the whole thread and drafts when a request reports VIDEO_NOT_FOUND
- [x] [예외] `create` — should return 503 with no changes or request records when member or video lock waits time out on create or edit
- [x] [예외] `create` — should return 503 without writes when restriction lookup fails on create or edit
- [x] [예외] `list` — should keep reads and authorized deletion but disable writing and editing with retry advice when only restriction lookup fails
- [x] [예외] `list` — should return 503 without posts when video access cannot be checked
- [x] [예외] `VideoComments` — should retain the draft and retry with the same registration key when a temporary failure leaves the result uncertain
- [x] [예외] `VideoPage` — should retry only the failed list and preserve loaded rows playback and replay chat when a page fails
- [x] [예외] `VideoComments` — should remove stale text and author when another window confirms deletion on refresh or after a conflict

### 검증 후 추가

- [x] [경계] `create` — should wait and commit after a short member lock and return 503 without writes when that lock outlasts five seconds
- [x] [경계] `edit` — should wait and commit after a short video lock and return 503 without writes when that lock outlasts five seconds
- [x] [예외] `VideoComments` — should immediately hide the parent text and author but keep the draft and unrelated posts when a reply reports parent deletion and the root refresh fails

- [x] [경계] `VideoComments` — should keep a deleted root masked with its existing replies when a stale single post lookup from an edit conflict finishes after a reply reports parent deletion

### 리뷰 후 추가

- [x] [경계] `VideoComments` — should hide the last reply and author when the viewer expands it then another root edit refreshes the parent with no replies
- [x] [경계] `VideoComments` — should retain version three for display and draft resubmission when a deferred conflict lookup returns version two after a new root refresh shows version three
- [x] [예외] `VideoComments` — should hide editing but keep deletion on expanded replies when a rejected root submission refreshes the list with an active restriction
- [x] [경계] `VideoComments` — should keep both unsent drafts independently dismissible when two pending replies receive parent deletion errors in sequence after both submits
- [x] [경계] `VideoComments` — should retain the reply draft and uncertain key when a lost reply response on the twentieth root is followed by a new root refresh and loading the displaced root again
- [x] [예외] `create` — should reject without storing or counting a change when a post or edit contains only a nonbreaking space

- [x] [경계] `VideoComments` — should reuse the second reply key when the first success is held across displacement and reopening of the twentieth root then released after the second reply loses its response
- [x] [예외] `VideoComments` — should offer a reply list retry without posting twice when the first reply succeeds but its initial refresh fails
- [x] [경계] `VideoComments` — should keep a newly displayed first reply when a root refresh triggered by editing another root is held with no replies and released after the reply refresh
- [x] [경계] `VideoComments` — should hide the expanded last reply and author when another window deletes it and edits the root before a conflict lookup returns the newer root with no replies
- [x] [경계] `VideoComments` — should retain the active restriction and hide reply editing when an unrestricted reply fetch is held until a rejected root submission refreshes the restriction
- [x] [경계] `VideoComments` — should restore root and reply writing when an initially restricted member opens a writable reply list after the restriction expires

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `VideoCommentController` — should return 401 when a guest posts edits or deletes | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:46,75`의 비인증 401과 나머지 경로 인증 요구. 같은 출처에서 정상 형식의 변경을 보낸다. | 기존 공통 설정 |
| [경계] `create` — should wait and commit after a short member lock and return 503 without writes when that lock outlasts five seconds | VideoMapper.xml:313 WAIT 5 | #191 Green 이전부터 사용 |
| [경계] `edit` — should wait and commit after a short video lock and return 503 without writes when that lock outlasts five seconds | VideoCommentMapper.xml:8 WAIT 5 | #191 Green |

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `frontend/src/components/RestrictMemberModal.test.tsx:28,30` | 지난 다시보기의 글도 가려지며 되돌릴 수 없습니다 | 지난 다시보기의 채팅과 후원 알림은 가려지며 되돌릴 수 없습니다 + 댓글 작성과 수정이 제한됩니다. 기존 댓글은 남습니다 | 사양 13·14절. 위 RestrictMemberModal 시나리오로 이름도 구체화한다. |
| `frontend/src/pages/StudioRestrictionsPage.test.tsx:78,80` | 지난 다시보기의 글도 가려지며 되돌릴 수 없습니다 | 지난 다시보기의 채팅과 후원 알림은 가려지며 되돌릴 수 없습니다 + 댓글 작성과 수정이 제한됩니다. 기존 댓글은 남습니다 | 사양 13·14절. 위 StudioRestrictionsPage 시나리오로 이름도 구체화한다. |

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `frontend/src/pages/VideoPage.test.tsx:13,43` | 영상 재생 테스트에서 새 댓글 API에 빈 목록 응답을 준비한다. 기존 단언은 유지한다. |
| `frontend/src/pages/WatchHistoryPage.test.tsx:34,56` | 시청 기록에서 영상으로 이동할 때도 새 댓글 API에 빈 목록 응답을 준비한다. 기존 단언은 유지한다. |

## AC 대조

확인 방법의 AC는 이슈의 인수 조건이다. 동시 요청과 중복 등록은 defect-repro 절차로 실제 Oracle에서 확인한다. 앱 두 쪽은 독립 서비스 인스턴스와 별도 DB 연결로 같은 데이터에 접근한다. 테스트 전체를 한 트랜잭션으로 감싸지 않는다. 요청 수만큼의 실행 스레드를 준비하고 출발 신호나 저장 직전 신호로 실행 순서를 통제한다. 방어 전후 동일 테스트의 응답별 건수·실제 저장량·오차·처리 시간을 기록한다. 거절 재현과 성공 집계의 시간 경계는 기준 시각을 고정해 검사한다. 5초는 잠금의 대기 상한이므로 풀리는 경우와 상한을 넘겨 실패하는 경우를 비교한다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 공개 다시보기·업로드를 비로그인으로 읽는다 | 테스트 | 두 종류 모두 채널 정보 아래 로그인 링크, 원댓글↓·답글↑, 동시각 번호와 시각 소수점, 각각 20개면 끝·21개면 20+1, 기준 삭제·앞쪽 추가 후 중복과 누락 없음, 영상·원댓글 범위 불일치 및 형식 오류 400.<br>[정상] `VideoPage` — should show twenty then one root and reply below the channel with a login link when a guest expands each public replay and upload list<br>[경계] `list` — should page tied roots newest first and replies oldest first in twenty plus one when a cursor row is deleted and earlier rows are inserted<br>[경계] `list` — should return no cursor for twenty visible rows and a precise cursor for twenty one when deleted rows and fractional times are interleaved<br>[예외] `list` — should return 400 when a cursor is malformed or belongs to another video or parent |
| 2. 회원이 등록하고 닉네임을 바꾼다 | 테스트 | 원댓글 최상단, 작성 시각과 현재 이름, 재조회 시 새 이름, 첫 답글 20개 또는 펼친 범위만 갱신, 밖이면 안내·더보기, 다른 영상·답글 대상 404.<br>[정상] `create` — should return 201 with only an id and read the current nickname and creation time when a member posts a root and a reply then renames<br>[정상] `VideoComments` — should show a new root first once with name and time when registration succeeds<br>[정상] `VideoComments` — should open target replies and refresh only the first or already expanded pages when a reply is posted<br>[경계] `VideoComments` — should show 답글을 등록했습니다 and 더보기 when a new reply is beyond the expanded range<br>[예외] `create` — should return 404 when replying to another video or to a reply |
| 3. 본문과 로그인 검사 | 테스트 | 작성·수정 모두 정리 후 0/1, 500/501자, 4,000/4,001바이트와 각 입력 오류 이유, 일반 글과 줄바꿈, 비회원 변경 401. a + U+0301을 1,999개 + b와 거기에 c를 붙인 두 입력을 쓴다.<br>[정상] `create` — should store trimmed plain text with inner LF when posts and edits contain CRLF and CR<br>[정상] `VideoComments` — should display literal markup and line breaks when rendering multiline text<br>[경계] `create` — should accept one and five hundred visible characters and four thousand bytes when creating and editing<br>[예외] `create` — should return 400 with a reason and no writes when post or edit text is missing blank five hundred one characters or four thousand one bytes<br>[예외] `VideoComments` — should show the specific reason by the retained input when blank text or character and byte limits reject a post or edit<br>[예외] `VideoCommentController` — should return 401 when a guest posts edits or deletes |
| 4. 등록을 중복 전송한다 | 테스트 | 같은 회원·번호 동시/분실 재시도 201과 같은 번호, 한 글·한 횟수, 글·원댓글 삭제 후 노출·복구 없음. 본문·원댓글·영상 변경 422, 번호 누락·형식 400. 새 번호·다른 회원은 별건.<br>[정상] `create` — should reuse the original id and success count when a lost response is retried with equivalent normalized text<br>[정상] `create` — should create separate posts when a member changes keys or another member uses the same key<br>[경계] `create` — should return the same 201 id twice with one post and one success when two apps concurrently submit one key<br>[경계] `create` — should return only the initial id without resurrection when the post or its parent was deleted before retry<br>[경계] `VideoComments` — should ignore extra clicks and reuse only an uncertain key when retrying before changing input or target or starting a new post<br>[경계] `VideoCommentMapper` — should enforce required values references and member key uniqueness while allowing multiple unkeyed successes when rows reach Oracle<br>[예외] `create` — should return 422 without changing the first record when reusing a key for a different body parent or video<br>[예외] `create` — should return 400 without recording a request when the key is missing or malformed |
| 5. 여러 영상의 직전 60초 성공을 합친다 | 테스트 | 두 앱의 작성·답글·수정 6건 중 5건 성공, 1건 429와 안내. 삭제해도 유지, 실패·거절·재시도 미포함. 가장 오래된 성공이 60초 직전/정확히 60초 전일 때 거부/허용.<br>[경계] `create` — should commit five changes and reject one with 429 when two apps race six roots replies and edits across videos<br>[경계] `create` — should deny a sixth success just before sixty seconds and admit it at exactly sixty when an earlier post was deleted<br>[경계] `create` — should count only committed changes when rejections replays and failed writes precede the fifth success<br>[예외] `VideoComments` — should show 잠시 후 다시 시도해 주세요 with the draft when a post or edit exceeds the limit |
| 6. 두 창에서 수정한다 | 테스트 | 처음 버전 1, 첫 수정 204·버전 2·순서 유지·수정됨, 둘째 409와 단건 최신 글·초안, 작성자·제한·버전·5회 순서, 삭제 경합과 비작성자 채널 주인 404, 누락·0 버전 400.<br>[정상] `edit` — should return 204 and advance version one to two without reordering when the author edits a root or reply<br>[정상] `VideoComments` — should mark the row 수정됨 in place when a save succeeds<br>[경계] `edit` — should commit one edit and return one 409 without text or author when two windows race the same version<br>[경계] `edit` — should return 404 before restriction then 403 before conflict and 409 before 429 when multiple edit checks fail<br>[경계] `edit` — should never revive or disclose a removed post when an edit races deletion in either order<br>[예외] `edit` — should return 404 even for the channel owner when editing a post by someone else or targeting a missing or foreign post<br>[예외] `edit` — should return 400 without changes when the version is missing or zero<br>[예외] `VideoComments` — should fetch one latest post and retain the draft for resubmission when an edit conflicts |
| 7. 삭제와 재삭제 | 테스트 | 작성자·해당 채널 주인 확인 후 두 번 모두 204, 타인·운영자·답글 작성자가 아닌 원댓글 작성자 404. 마지막 본문·작성자·삭제 시각 보존과 목록·단건·충돌 비노출.<br>[정상] `delete` — should return 204 twice and retain the last text author and first deletion time when the author or channel owner removes a root or reply<br>[정상] `VideoComments` — should offer only permitted actions and hide the post immediately on confirmation when deletion succeeds<br>[경계] `edit` — should never revive or disclose a removed post when an edit races deletion in either order<br>[예외] `delete` — should return 404 without changes when a stranger operator or root author deletes a reply by another member or targets another video<br>[예외] `list` — should omit removed replies and childless roots and return 404 without author or body on single reads when posts are deleted |
| 8. 답글 등록과 원댓글 삭제가 겹친다 | 테스트 | 답글 먼저면 삭제 안내만, canWrite=false·기존 답글 읽기/수정/삭제·마지막 답글 삭제 시 자리 제거. 삭제 먼저면 409·성공 횟수 불변·댓글 칸 상단에 안내와 입력 유지.<br>[정상] `list` — should allow existing reply reads edits and deletion but no new writes when a deleted root still has replies<br>[정상] `VideoComments` — should drop the deleted root placeholder when its last visible reply is removed<br>[경계] `create` — should keep a masked root with its reply when the reply commits before concurrent root deletion<br>[경계] `create` — should return 409 without counting a reply when root deletion commits first during concurrent registration<br>[예외] `VideoComments` — should retain a dismissible draft and refusal above the list without resending when the parent disappears during submission |
| 9. 활동 제한 | 테스트 | 기간·영구 안내, 열린 화면 작성·수정 403, 사유 비노출, 읽기·본인 삭제·다른 채널 허용. 해제·만료 뒤 새 등록, 두 화면의 경고.<br>[정상] `list` — should show timed and permanent limits without reasons but allow reading self deletion and other channel writes when restricted<br>[정상] `create` — should accept a fresh key when a restriction is released or expires<br>[정상] `VideoComments` — should replace writing and editing with timed or permanent notices and keep allowed deletes when the viewer is restricted<br>[정상] `RestrictMemberModal` — should warn about irreversible replay chat and donation hiding and retained comments when restricting a viewer<br>[정상] `StudioRestrictionsPage` — should warn about irreversible replay chat and donation hiding and retained comments when restricting a viewer in studio<br>[예외] `create` — should reject posts and edits with 403 and the correct end or permanent notice when the channel restricts the member<br>[예외] `VideoComments` — should show the returned denial and refresh current permissions when a post retry or edit reports a restriction |
| 10. 현재 영상 권한을 적용한다 | 테스트 | 비공개 주인 조회·삭제 및 작성·수정 403 VIDEO_COMMENT_CLOSED, 그 밖의 접근 404 VIDEO_NOT_FOUND 및 칸 초기화, 공개 당시 재시도 포함. 재공개 후 남은 글, 저장 중·실패·삭제 중·없는 영상은 주인도 거절.<br>[정상] `list` — should allow only owner reads and deletes and restore remaining posts on reopening when a video becomes private<br>[예외] `create` — should reject owner writes with 403 and other access with 404 including retries when a public video turns private<br>[예외] `list` — should return VIDEO_NOT_FOUND to the owner on every route when the video is saving failed deleting or missing<br>[예외] `VideoComments` — should clear the whole thread and drafts when a request reports VIDEO_NOT_FOUND |
| 11. 직접 삭제와 한도에 따른 자동 삭제 | 테스트 | 쓰기를 겹쳐 보이는 글·삭제한 글·답글·연결된 요청 모두 제거, 회원·성공 시각만 남아 60초 직전까지 집계. 횟수 60초·거절 24시간 각 직전과 정확한 경계, 1,000행과 1,001행 분할 정리, 살아 있는 영상의 등록 성공 보존.<br>[경계] `delete` — should purge visible and deleted threads and linked requests while retaining only recent member success times when direct video deletion races a write<br>[경계] `delete` — should leave no threads or linked requests and retain recent counts when quota eviction races a replay write<br>[경계] `VideoCommentCleanup` — should purge expired counts at sixty seconds and denials at twenty four hours in hourly batches of one thousand when live registrations and younger rows coexist |
| 12. 등록 거절을 재시도한다 | 테스트 | 같은 번호·내용으로 404·409·403·429를 24시간 직전까지 재현, 정확히 24시간이면 정리 전 새 판정. 최초 종료 시각·영구 안내와 현재 제한 재조회.<br>[경계] `create` — should replay 404 409 403 and 429 just before twenty four hours and reevaluate at expiry when cleanup has not run<br>[경계] `create` — should replay the original end or permanent notice when the current restriction has changed<br>[예외] `VideoComments` — should show the returned denial and refresh current permissions when a post retry or edit reports a restriction |
| 13. 장애 때 읽기와 변경 | 테스트 | 회원·영상 잠금 대기 5초 초과와 제한 판정 장애는 작성·수정 503, 글·기록 불변. 제한 조회만 실패하면 조회·허용된 삭제 유지와 재시도 안내, 영상 권한 불명은 503·글 미제공. 일시 오류 시 입력과 불확실한 등록 번호 유지.<br>[예외] `create` — should return 503 with no changes or request records when member or video lock waits time out on create or edit<br>[예외] `create` — should return 503 without writes when restriction lookup fails on create or edit<br>[예외] `list` — should keep reads and authorized deletion but disable writing and editing with retry advice when only restriction lookup fails<br>[예외] `list` — should return 503 without posts when video access cannot be checked<br>[예외] `VideoComments` — should retain the draft and retry with the same registration key when a temporary failure leaves the result uncertain |
| 14. 목록 실패와 늦은 결과 | 테스트 | 실패한 목록만 재시도하고 기존 글·재생·채팅 유지. 영상·회원 이동 시 과거 응답과 입력 차단, 삭제 즉시 숨김과 다른 화면의 확인 시점 숨김, 빈 목록 안내.<br>[정상] `VideoComments` — should show 아직 댓글이 없습니다 when the root list is empty<br>[경계] `VideoPage` — should discard the old threads drafts and late responses when changing the video or member<br>[경계] `VideoComments` — should keep a confirmed deletion hidden when a previous list request finishes late<br>[예외] `VideoPage` — should retry only the failed list and preserve loaded rows playback and replay chat when a page fails<br>[예외] `VideoComments` — should remove stale text and author when another window confirms deletion on refresh or after a conflict |

**커버리지:** AC 14개 / 시나리오 70개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 다른 회원의 등록 결과를 가져오거나 같은 번호가 충돌한다 | 시나리오 | [정상] `create` — should create separate posts when a member changes keys or another member uses the same key |
| 등록 번호가 없는 수정·횟수 행끼리 충돌하거나 허용하지 않는 행을 저장한다 | 시나리오 | [경계] `VideoCommentMapper` — should enforce required values references and member key uniqueness while allowing multiple unkeyed successes when rows reach Oracle |
| 계정을 바꿔도 이전 회원의 입력과 권한이 남는다 | 시나리오 | [경계] `VideoPage` — should discard the old threads drafts and late responses when changing the video or member |
| 버전 없는 요청이 최신 글을 덮어쓴다 | 시나리오 | [예외] `edit` — should return 400 without changes when the version is missing or zero |
| 본문이 화면에서 HTML로 해석된다 | 시나리오 | [정상] `VideoComments` — should display literal markup and line breaks when rendering multiline text |

AC 보강 제안은 회원별 등록 번호 격리와 번호 없는 여러 성공의 허용(4), 버전 누락·0 거절(6), 같은 영상에서 회원이 바뀌어도 이전 입력과 목록 격리(14)다. VD8 및 승인된 요청 형식에 근거한다. HTML을 일반 글로 보이는 동작은 AC 3을 구체화한다.

## Red 기록

두 실행기 모두 종료 코드 1이다. 서버 46개 중 45개는 서비스·컨트롤러의 not implemented, 아래 1개는 기존 동작으로 통과했다. 건너뛴 테스트는 없다. 화면은 40개 중 해당 이슈 24개가 실패했다. 부품 미구현 20개, 영상 화면의 댓글 누락 2개, 활동 제한 안내 불일치 2개다. 손대지 않은 기존 테스트 16개는 통과했다.

서버 실패 목록(위 시나리오 순번) — 2, 5, 7, 8, 9, 11, 13, 15, 16, 20, 22, 23, 25, 26, 27, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 45, 46, 47, 50, 51, 53, 54, 56, 57, 59, 61, 62, 64, 65, 66, 67

화면 실패 목록(위 시나리오 순번) — 1, 3, 4, 6, 10, 12, 14, 17, 18, 19, 21, 24, 28, 43, 44, 48, 52, 55, 58, 60, 63, 68, 69, 70

### 기존 구현으로 통과

- `should return 401 when a guest posts edits or deletes` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:46,75`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

시나리오 대조 — 시나리오 70 · 더한 테스트 70 · 시나리오에만 0 · 테스트에만 0 · 개수 불일치 0.

### 검증 후 추가 Red

- 서버 종료 0. 두 잠금은 이미 WAIT 5다. 실제 Oracle에서 빌드 결과물의 회원 잠금만 NOWAIT로 바꾸면 memberLock이 408ms, 영상만 바꾸면 videoLock이 21ms로 각각 실패했다(각 종료 1, 기대 4400~8900ms, 다른 잠금 테스트 통과). 두 번째 실행부터 processResources를 강제 실행해 앞선 결과의 재사용을 막았다. 원본 복구 후 양쪽 모두 짧은 대기 뒤 저장 1건, 긴 대기 뒤 503과 추가 저장 0건을 확인했다.
- 화면 종료 1. 재조회 대기 중 삭제된 본문1이 남아 VideoComments.test.tsx:417에서 실패했다. 나머지 22개 통과. 준비·단언 수정 없음.

- 재검증 후 화면 종료 1. 충돌한 수정의 단건 응답이 늦게 오면 삭제 안내가 본문 “삭제 전 조회”로 바뀌어 VideoComments.test.tsx:444에서 실패했다. 나머지 23개 통과.

### 리뷰 후 추가 Red

- 서버 종료 1. 공백만 등록해 400을 기대했으나 201로 저장됐다. 49개 중 이 1건 실패.
- 화면 종료 1. 답글 본문과 수정 버튼이 남고, 최신 3판·첫 초안·다시 펼친 미확정 답글 입력을 찾지 못해 29개 중 5개 실패. 테스트 수정 없음. 시나리오·수집 80개 일치.

- 재리뷰 후 화면 종료 1. 재시도 번호 불일치, 다시 시도 버튼·첫 답글 누락, 마지막 답글 잔존, 제한 문구·해제 후 작성칸 누락으로 35개 중 6개 실패. 준비·단언 수정 없음.

## Green 기록

- 서버 video·chat·common/error·common/security 410개 통과, 건너뜀 0개. 화면 api·components·pages 840개 통과, 건너뜀 0개. 댓글 시나리오 70개(서버 46, 화면 24) 모두 실행·통과했다. `check-scenarios`의 시나리오·추가 테스트·수집 수가 70으로 일치했다.
- 프론트 타입 검사와 댓글 API·부품·테스트의 Oxlint 검사 통과. 설정에 coverage 명령이 없어 코드 커버리지는 측정하지 않았다. 전체 검증은 보안 점검 단계에서 한다.
- V42는 외래 키 인덱스(댓글의 영상·원댓글·회원, 요청의 영상·회원·댓글)와 등록 번호가 있는 행의 조건부 고유 인덱스만 추가했다. 영상·회원 외래 키 인덱스의 뒷열에 VD8의 목록·성공 시각을 포함했다. 별도 조회용 인덱스는 없어 전후 실행 계획 측정 대상이 없다.
- 영상 삭제는 기존 `VideoMapper.deleteVideo`와 한도 초과 시 쓰는 `evict`부터 실제 `VideoCleanup.delete`까지 요청과 겹쳐 확인했다. 저장 한도 계산 자체는 이 경합의 대상에서 제외했다.

### 검증 중 수정

- 1차에 서버 6개, 화면 1개가 실패했다. 원댓글 대상 null의 형식과 성공 시각의 시간대를 바로잡고, 필수 열 오류 유형과 댓글 본문 대기 대상을 승인된 범위로 수정했다. 실패 파일 재실행은 서버 46개·화면 22개 모두 통과했다.
- 같은 영역 재실행에서 기존 `StudioVideosPage.test.tsx:74`가 9,999ms 시점에 “저장 중”을 찾지 못했다. 자동 진행되는 가상 시계를 쓰는 기존 테스트다. 코드·대기 시간을 바꾸지 않고 단독 11개, 이어 화면 영역 840개 모두 통과했다. 재현되지 않아 원인은 확정하지 않았다.

### 준비 코드 수정

- `frontend/src/pages/VideoPage.test.tsx:13` — 재생 확인 중 새 댓글 호출이 실제 네트워크를 쓰지 않도록 빈 목록 응답을 준비했다.
- `frontend/src/pages/WatchHistoryPage.test.tsx:10` — 시청 기록에서 이동한 영상에도 빈 댓글 목록 응답을 준비했다.
- `backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java:212,222` — 원댓글 parent_id의 null에 NUMERIC을 지정해 ORA-17004를 피하고, 시간대 없는 UTC 시각을 시간대 있는 열에 넣을 때 성공이 60초 범위에서 빠지던 준비 SQL에 UTC 시간대를 명시했다. 운영 코드와 판정 경계는 바꾸지 않았다.

### 별도 승인받은 테스트 수정

- `VideoCommentIntegrationTest.java:840,847` — 필수 열을 NULL로 바꾸는 두 검사에서 Oracle의 ORA-01407을 그대로 검사하고 Spring 예외 유형은 실제 나온 UncategorizedSQLException으로 변경했다. 외래 키·고유 제약의 단언은 그대로다.
- `frontend/src/pages/VideoComments.test.tsx:183` — 새 글과 입력칸의 문구가 같아 목록 갱신 전에 단언하던 검사를 댓글 본문 p가 나타날 때까지 기다리도록 바꿨다. 맨 위 한 건·닉네임·시각·전송 내용 단언은 그대로다.

### 동시성·중복 재현

실제 Testcontainers Oracle에서 같은 요청을 서로 다른 서비스·컨트롤러 인스턴스와 독립 연결로 보냈다. 앱 프로세스 두 대를 따로 띄우지는 않았다. 첫 회는 회원·영상 잠금과 등록 번호 고유 인덱스 및 수정 조건을 넣기 전이다. 다음은 같은 테스트에 방어를 적용한 결과다. 겹침은 첫 변경을 확정하기 전 두 번째 요청이 도착하게 했다. ms는 테스트에서 출발해 결과를 모을 때까지의 시간으로 서비스 응답 시간 측정값과 구분한다.

| 요청 | 방어 전 | 방어 후 | 잘못 반영된 건수 전 → 후 |
| --- | --- | --- | --- |
| 같은 번호 동시 등록 2건 | 201 두 번, 다른 번호, 글 2·성공 2, 23ms | 201 두 번, 같은 번호, 글 1·성공 1, 34ms | 1 → 0 |
| 두 영상에 원댓글·답글·수정 6건 | 201 네 번·204 두 번, 6회 성공, 39ms | 201 세 번·204 두 번·429 한 번, 5회 성공, 60ms | 1 → 0 |
| 같은 버전 수정 2건 | 204 두 번, 두 번 반영, 17ms | 204·409, 한 번 반영, 17ms | 1 → 0 |
| 삭제와 수정 2건, 삭제 먼저 | 수정 204, 삭제 후 수정 1, 510ms | 수정 404, 삭제 후 수정 0, 514ms | 1 → 0 |
| 원댓글 삭제와 답글 등록 2건, 등록 먼저 | 삭제 204, 답글 1, 22ms | 삭제 204, 답글 1, 523ms | 0 → 0 |
| 원댓글 삭제와 답글 등록 2건, 삭제 먼저 | 등록 201, 글·성공 각 1, 20ms | 등록 409, 글·성공 각 0, 515ms | 1 → 0 |
| 영상 직접 삭제와 쓰기 2건 | 등록 201, 글 4·성공 5, 87ms | 등록 404, 글 3·성공 4, 529ms | 1 → 0 |
| 다시보기 자동 삭제와 쓰기 2건 | 등록 201, 글 4·성공 5, 26ms | 등록 404, 글 3·성공 4, 513ms | 1 → 0 |

영상 두 경우의 글 수는 영구 삭제 직전이다. 삭제 후에는 글과 영상에 연결된 요청 각 0건, 회원 번호와 성공 시각만 4건이다.

### 검증 후 추가 Green

- 답글 등록이 원댓글 삭제로 거절되면 진행 중인 원댓글 조회를 취소하고 해당 원댓글을 즉시 가린 뒤 다시 읽는다. 화면 api·components·pages 841개 통과. 서버는 잠금 테스트만 추가해 원본 댓글 48개 통과. 시나리오 73개와 테스트 수 일치. 커버리지 명령 없음.

- 삭제 표시가 된 원댓글에는 수정 충돌 후 늦게 온 단건 응답을 반영하지 않는다. 답글 열람과 초안 보존을 포함해 화면 842개 통과. 시나리오 74개와 테스트 수 일치.

### 리뷰 후 추가 Green

- 서버 413개, 화면 847개 통과. 시나리오 80개와 테스트 수 일치. 준비 코드와 단언 변경 없음. 커버리지 명령 없음.

- 재리뷰 후 화면 853개·타입 검사·린트 통과. 시나리오 86개와 테스트 수 일치.

### 장치에 기대는 테스트

- should wait and commit after a short member lock and return 503 without writes when that lock outlasts five seconds — 회원 잠금 대기 `VideoMapper.xml:313`
- should wait and commit after a short video lock and return 503 without writes when that lock outlasts five seconds — 영상 잠금 대기 `VideoCommentMapper.xml:8`

- should return 401 when a guest posts edits or deletes — 비로그인 변경 인증 `SecurityConfig.java:76` (댓글 변경 경로만 허용해 확인)
- should enforce required values references and member key uniqueness while allowing multiple unkeyed successes when rows reach Oracle — 필수 열·외래 키와 조건부 고유 인덱스 `V42__video_comment.sql:5-12,21-27,36-39`
- should return the same 201 id twice with one post and one success when two apps concurrently submit one key — 등록 번호 고유 인덱스 `V42__video_comment.sql:36-39`와 번호 선점 `VideoCommentService.java:147`
- should commit five changes and reject one with 429 when two apps race six roots replies and edits across videos — 회원 잠금 `VideoCommentService.java:119` (영상 잠금이 있어도 두 영상에서 같은 회원이 겹친다)
- should commit one edit and return one 409 without text or author when two windows race the same version — 버전 대조 `VideoCommentService.java:186`와 버전 조건 `VideoCommentMapper.xml:71` (두 곳이 같은 충돌을 막는다)
- should never revive or disclose a removed post when an edit races deletion in either order — 영상 잠금 `VideoCommentService.java:120`
- should return 409 without counting a reply when root deletion commits first during concurrent registration — 영상 잠금 `VideoCommentService.java:120`
- should purge visible and deleted threads and linked requests while retaining only recent member success times when direct video deletion races a write — 영상 잠금 `VideoCommentService.java:120`
- should leave no threads or linked requests and retain recent counts when quota eviction races a replay write — 영상 잠금 `VideoCommentService.java:120`
- should return 503 with no changes or request records when member or video lock waits time out on create or edit — 회원·영상 잠금 `VideoCommentService.java:119-120` (5초 상한 `VideoMapper.xml:313`, `VideoCommentMapper.xml:8`)

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

서버 테스트는 `backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java`(T), 화면은 `frontend/src/pages/VideoComments.test.tsx`(F)다. 테스트명은 서버 메서드명과 화면 제목 첫 구절로 적었다. S는 `VideoCommentService.java`, Q는 `VideoCommentMapper.xml`, UI는 `VideoComments.tsx`다.

### AC 1 — 공개 영상에서 비회원이 원댓글과 답글을 더 본다

✅ 충족
- 테스트: T:230 tied, 255 size, 275 cursor, F:118 should show twenty then one root and reply.
- 구현: S:70–84, Q:30–48, CommentCursor.java:19–36, UI:117–141, VideoPage.tsx:137.
- 근거: 두 종류 영상에서 동시각 번호순, 양방향 정렬, 20/21행 및 1µs 차이, 기준 삭제·앞쪽 삽입 후 마지막 번호, 잘못된 범위·형식의 400, 로그인 링크와 채널 아래 순서를 대조했다.

### AC 2 — 등록 위치와 현재 닉네임을 확인한다

✅ 충족
- 테스트: T:414 renamed, 510 invalidParent, F:178 should show a new root first, 191 should open target replies, 214 should show 답글을 등록했습니다.
- 구현: Q:14–16, 23–28, S:157–161, UI:150–176, 196–200, 276–277.
- 근거: DB 시각·이름 변경 후 재조회, 다른 영상·답글 대상 404, 원댓글 맨 위 1개, 대상 답글의 기존 두 페이지 요청 순서, 범위 밖 안내·더보기를 확인했다.

### AC 3 — 입력 경계와 인증을 적용한다

✅ 충족
- 테스트: T:436 normalize, 480 limits, 521 invalidText, 538 guest, F:226 should display literal markup, 358 should show the specific reason.
- 구현: S:204–211, SecurityConfig.java:67,76, UI:211–214, 280–285, VideoComments.module.css:41.
- 근거: 작성·수정 0/1, 500/501자, 4000/4001바이트, LF 변환·일반 텍스트, 오류 안내·입력 보존과 세 변경의 401을 확인했다. 인증을 풀면 guest가 실패했다.

### AC 4 — 같은 번호를 두 앱에서 보내거나 다시 보낸다

✅ 충족
- 테스트: T:445 lost, 456 distinct, 493 deletedReplay, 546 reused, 561 badKey, 827 constraints, 941 duplicate, F:298 should ignore extra clicks.
- 구현: S:126–153, 169–175, 214–218, V42__video_comment.sql:5–12,21–27,36–39, UI:190–213.
- 근거: 동시 201 두 응답의 동일 번호와 DB 글·성공·요청 각 1개, 삭제 후 비노출, 번호·회원 분리, 본문·원댓글·영상 변경 422와 잘못된 번호 400을 확인했다. 고유 인덱스와 선점 각각 제거 시 실패했다.

### AC 5 — 여러 영상에 걸쳐 직전 60초에 다섯 건만 허용한다

✅ 충족
- 테스트: T:617 minute, 632 failedSave, 956 six, 1077 timeout, F:375 should show 잠시 후 다시 시도해 주세요.
- 구현: S:118–123, 133, 165, 181–190, Q:80–88,107.
- 근거: 여섯 요청 중 429 하나, 성공 다섯과 버전 합·DB 성공 수, 삭제 후 60초 직전 1µs와 정확한 경계, 거절·재전송·실제 INSERT 후 예외의 불산입을 확인했다. 회원 잠금 제거는 timeout이 두 번 모두 검출했고 six는 단독 재실행에서 검출했다.

### AC 6 — 같은 버전의 수정과 삭제가 겹친다

✅ 충족
- 테스트: T:718 edits, 741 precedence, 760 wrongTarget, 776 badVersion, 978 twoWindows, 994 editAndRemove, F:234 should mark the row, 389 should fetch one latest post.
- 구현: S:178–192, Q:53–56,68–72, UI:236–254,278.
- 근거: 버전 0/1, 1→2, 순서와 수정 표기, 204·409 각 하나, 성공한 본문과 최신 버전으로 초안 재전송, 작성자·제한·충돌·횟수의 우선순위 및 삭제 양쪽 순서를 확인했다.

### AC 7 — 권한에 따라 삭제하고 재삭제한다

✅ 충족
- 테스트: T:305 removed, 790 twice, 810 notAllowed, 994 editAndRemove, F:245 should offer only permitted actions.
- 구현: S:58–67,195–201, Q:34,41,51,73–78, UI:260–269,295–299.
- 근거: 취소·확인, 작성자와 채널 주인의 204 두 번, 최초 삭제 시각과 마지막 본문·작성자 유지, 운영자·타인·원댓글 작성자 거절과 조회·충돌 응답의 비노출을 확인했다.

### AC 8 — 원댓글 삭제와 답글 등록의 순서에 따라 처리한다

✅ 충족
- 테스트: T:289 survivingReply, 1014 replyFirst, 1025 removalFirst, F:264 should drop the deleted root, 402 should retain a dismissible draft.
- 구현: S:75–84, 119–120, 157–165, UI:82–86, 110–115, 151–156.
- 근거: 답글 먼저면 삭제 표시·작성 불가·기존 답글 변경과 마지막 자리 제거, 삭제 먼저면 409·성공 0회, 자리가 사라져도 상단 초안과 안내가 남는다. 후속 조회 실패까지 겹친 경우는 AC 14에 별도 판정했다.

### AC 9 — 활동 제한 범위와 안내를 반영한다

✅ 충족
- 테스트: T:326 limited, 468 released, 570 restricted, F:279 should replace writing, 419 should show the returned denial, RestrictMemberModal.test.tsx:28, StudioRestrictionsPage.test.tsx:78.
- 구현: S:96–107,136–138,163–165,185, UI:82–86,118–119, RestrictMemberModal.tsx:37–38, StudioRestrictionsPage.tsx:164–165.
- 근거: 기간·영구 안내, 403 및 현재 권한 재조회, 타 채널 허용, 자기 글 읽기·삭제, 해제·만료 후 새 등록, 두 화면의 채팅·후원 알림과 기존 댓글 안내를 확인했다.

### AC 10 — 비공개 전환 뒤 재시도에도 현재 권한을 적용한다

✅ 충족
- 테스트: T:345 privacy, 365 inaccessible, 587 privateRetry, F:436 should clear the whole thread.
- 구현: Q:4–13, S:110–123,143–147,197–199, UI:39,81,106.
- 근거: 주인 조회·삭제와 쓰기 403, 타인 404 및 입력·본문 초기화, 재공개 후 남은 글, 미완료·실패·삭제 중·없는 영상의 다섯 경로 거절을 확인했다.

### AC 11 — 직접 삭제와 한도 초과 시 글과 요청을 정리한다

✅ 충족
- 테스트: T:855 Storage.expiry, 1039 direct, 1043 eviction, 1046–1074 removeVideo.
- 구현: VideoCleanup.java:47–50, VideoCommentCleanup.java:15–20, Q:110–129, S:119–121.
- 근거: 경합 등록 404, 영상·글·연결 요청 0건, 회원과 성공 시각만 4건 유지 후 다른 영상에서 다섯째 허용·여섯째 거절, 60초와 24시간 직전 1µs 및 정각 정리, 1001행 분할과 기존 성공 보존을 확인했다.

### AC 12 — 24시간 동안 최초 거절을 재현한다

✅ 충족
- 테스트: T:653 Create.expiry, 688 originalRestriction, F:419 should show the returned denial.
- 구현: S:135–152,172–174, Q:89–99, UI:82–86.
- 근거: 404·409·403·429 최초 처리 시각이 24시간 1µs 전까지 불변이고 정확히 24시간에 교체된다. 최초 제한 종료 또는 영구 안내와 현재 제한 재조회를 확인했다.

### AC 13 — 잠금과 제한 판정 장애에서 안전하게 실패한다

⚠️ 부분 충족
- 테스트: T:380 unknownRestriction, 395 noAccessDecision, 605 unknownRestriction, 1077 timeout, F:450 should retain the draft.
- 구현: S:96–107,119–120,133,181–192,224–229, VideoMapper.xml:313, Q:8, UI:190–205.
- 근거: 503·글과 요청 불변, 제한 조회만 실패할 때 읽기·삭제, 권한 불명 시 비노출, 입력·번호 유지가 확인됐다. 두 잠금은 각각 WAIT 5다. 그러나 T:1084–1090은 두 요청이 끝날 때까지 걸린 시간 하나만 검사한다. `gradlew.bat test --tests "VideoCommentIntegrationTest*ConcurrentChanges.timeout"`에서 회원만 NOWAIT, 영상만 NOWAIT 각각 BUILD SUCCESSFUL이었다. 둘 다 바꿔야 488ms로 실패했다. 한쪽이 전혀 대기하지 않아도 다른 쪽의 대기가 가린다. 요청별로 짧게 잠갔다 풀었을 때 정상 완료와 상한 초과 시 503을 분리해 확인한다.

### AC 14 — 실패·이동·늦은 응답 중 삭제를 확인한 글을 숨긴다

❌ 미충족
- 테스트: F:147 should retry only the failed list, 292 should show 아직 댓글이 없습니다, 320 should discard the old threads, 343 should keep a confirmed deletion hidden, 402 should retain a dismissible draft, 466 should remove stale text.
- 구현: UI:30–48,60–89,97–121,130–141,151–156,231–233.
- 근거: `Get-Content -Encoding UTF8 frontend/src/pages/VideoComments.tsx`의 82–86행에서 답글 등록이 VIDEO_COMMENT_PARENT_DELETED로 거절되면 삭제를 확인하고도 안내만 띄운 뒤 목록을 재조회한다. 이 조회가 실패하면 기존 목록을 보존하는 130–138행과 156행이 삭제된 원댓글 본문과 작성자를 계속 표시한다. 수정 대상 404 때의 즉시 숨김(232행)과 다르다. F:402–417은 재조회 성공만 다룬다. Vitest 4파일 53개 통과, 이 조합은 코드 대조 판정이며 화면 재현은 하지 않았다. 삭제가 확정된 원댓글만 먼저 가리고 나머지 목록과 초안을 유지해야 한다.

### 요약

AC 14개 중 — ✅ 12 / ⚠️ 1 / ❌ 1

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `create` — should wait and commit after a short member lock and return 503 without writes when that lock outlasts five seconds
- [ ] [경계] `edit` — should wait and commit after a short video lock and return 503 without writes when that lock outlasts five seconds
- [ ] [예외] `VideoComments` — should immediately hide the parent text and author but keep the draft and unrelated posts when a reply reports parent deletion and the root refresh fails

### 가짜 테스트 목록

가짜 테스트 없음. (선택) T:956–975 six는 회원 잠금 제거 시 합동 실행에서 통과하고 단독에서 실패했다. 두 영상에서 횟수를 읽는 시점을 맞춰 잘못된 구현의 재현성을 높일 수 있다. 회원 잠금 자체는 T:1088이 매번 잡았다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 절차 확인. 이슈와 설정은 전달 본문 사용.
2. `git status -sb`, `Get-Date -Format yyyy-MM-dd`, `rg -n`(test-scenarios ②, 시나리오 절), `git diff --name-only main...HEAD` → 브랜치·날짜·경계·변경 파일 확인.
3. `Get-Content -Encoding UTF8`로 issue-191.md:173–195, S, Q, V42, T:1–265/266–515/516–777/778–1010/1011–끝 순으로 읽음 → AC 대조표, Oracle 단언과 변이 대상 확인.
4. `rg -n`으로 TestcontainersConfiguration, SecurityConfig, VideoMapper, dev-setup, build.gradle.kts, VideoCleanup, 시나리오 기록 확인. `Get-ChildItem backend -Name`, `Get-Command bash` → 별도 스키마와 JDK 21 Gradle 실행 경로 확인.
5. `Copy-Item`으로 임시 복사 후 `gradlew.bat test --console=plain --tests "VideoCommentIntegrationTest*…"` 실행. 최초 실패는 `../infra/nginx/nginx.conf` 누락. `Get-Content -Encoding UTF8 backend/build.gradle.kts`로 입력 확인 후 함께 복사했다. 이하 각 묶음은 실행 전 기대 실패 메서드를 출력하고 해당 필터만 사용했다.
6. 댓글 경로 허용 + 고유 인덱스 해제 → guest(인증 객체 없음), duplicate(번호 2와 1), constraints(예외 없음) 3/3 실패. DDL 5행 변경은 constraints 실패 후 단수형 출력 처리 오류로 중단했다.
7. 새 복사본에서 V42 NOT NULL 5·7·8·9·12·21행, FK 5·6·7·21·22·27행을 각각 단독 제거 → constraints 12회 모두 `Expecting code to raise a throwable`. 선점 제거 → duplicate 201 대신 503.
8. 회원 잠금 제거 → six 통과·timeout 503 대신 201. 영상 잠금 제거 → editAndRemove 404 대신 409, removalFirst 409 대신 201, direct·eviction 404 대신 201, timeout 503 대신 404로 5/5 실패.
9. 서비스와 SQL 버전 대조 모두 제거 + 거절 만료 처리 제거 → twoWindows [204,204], Create.expiry 201 대신 403. 등록 트랜잭션 제거 → failedSave 글 2건, Create.unknownRestriction 요청 2건(각 기대 1건). 양쪽 NOWAIT → timeout 488ms 실패.
10. `git diff --stat` → 비어 있음. 원본 `gradlew.bat test --rerun --tests "VideoCommentIntegrationTest*" --console=plain` → BUILD SUCCESSFUL.
11. 별도 복사본에서 회원 잠금 제거 단독 재실행 → six 429 기대 1건 실제 0건, timeout 503 대신 201. 영상만 NOWAIT, 회원만 NOWAIT → 각각 timeout 통과. `git diff --stat` 빈 결과 후 같은 원본 Gradle 재실행 및 `Get-Content -Raw -Encoding UTF8` 결과 XML 집계 → 46개 통과, 건너뜀 0.
12. `npx vitest run VideoPage.test.tsx VideoComments.test.tsx RestrictMemberModal.test.tsx StudioRestrictionsPage.test.tsx` → 4파일 53개 통과.
13. `Get-Content -Encoding UTF8`로 UI:1–285, F:1–242/243–끝 확인, `rg -n` video.md VD8 확인 후 UI:286–끝, videoComments.ts, CommentCursor.java, VideoCommentController.java 확인 → 응답·삭제 확인 경로 대조.
14. 제한 화면 검색은 PowerShell 중괄호 구문 오류 후 `rg -n -C 4`와 `-g`로 재실행 → 경고 두 곳과 단언 확인. `rg -n` VideoPage 및 CSS, `Get-Content -Encoding UTF8` VideoCommentCleanup.java → 배치·표시 확인.
15. `Remove-Item -LiteralPath`로 이번 검증 전용 임시 복사본 네 곳만 정리, `Test-Path` 모두 False. `git status -sb` → 시나리오 기록 전 변경 없음.

---

## AC 검증 (재검증 2026-12-29)

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 13 — 잠금과 제한 판정 장애에서 안전하게 실패한다

✅ 충족
- 테스트: VideoCommentIntegrationTest.java:380–409,605–614,911–935,1077–1141의 unknownRestriction 두 건, noAccessDecision, memberLock, videoLock, timeout. VideoComments.test.tsx:475–489의 should retain the draft and retry with the same registration key.
- 구현: VideoCommentService.java:53–68,96–123,133–164,181–201,224–229, VideoMapper.xml:313, VideoCommentMapper.xml:8, VideoComments.tsx:124–126,197–220,243–264.
- 근거: 회원·영상별 잠금을 500ms 후 풀면 등록 201·수정 204로 저장되고, 유지하면 각 요청의 503과 소요 시간, 글과 기록 불변을 따로 검사한다. 각 WAIT 5를 NOWAIT로 바꾸면 해당 검사만으로 1113행에서 실패한다. 제한 조회 장애 때 읽기와 본인 삭제만 허용하고 변경은 롤백한다. 영상 접근 판정 실패 시 목록·단건 503과 비노출, 연결 단절·503 후 같은 초안과 등록 번호 재전송을 검사한다.

### AC 14 — 실패·이동·늦은 응답 중 삭제를 확인한 글을 숨긴다

❌ 미충족
- 테스트: VideoComments.test.tsx:147–174,245–262,292–296,320–356,389–425,427–442,491–505. 실패한 답글 페이지만 재요청하고 재생 위치·채팅·기존 글을 유지한다. 영상·회원 이동, 빈 목록, 이전 목록의 늦은 응답, 삭제 확인 후 재조회 실패를 검사한다. 첫 검증에서 지적한 답글 거절 직후의 본문·작성자 노출은 402–425행이 잡는다.
- 구현: VideoPage.tsx:137, VideoComments.tsx:30–48,55–94,104–148,153–179,243–264. 답글 등록이 원댓글 삭제로 거절되면 재조회 전에 해당 글을 가린다. 그러나 수정 충돌 후 단건 조회는 254행에서 목록 취소와 별개로 실행된다.
- 근거: `Get-Content -Encoding UTF8 frontend/src/pages/VideoComments.tsx`에서 수정 저장 중에도 별도 답글 버튼을 누를 수 있다(158–175행). 기존 답글이 있는 원댓글에서 수정 충돌로 단건 조회가 시작되고, 다른 창에서 삭제한 뒤 답글 등록이 409로 거절되면 삭제 자리만 남는다(58,70,90–92행). 이때 삭제 전 단건 응답이 늦게 오면 255→76–78→68–69행이 같은 번호의 삭제 자리를 예전 글로 바꾼다. 163행에서 본문과 작성자가 다시 보인다. 삭제 자리에는 이전 단건 응답을 적용하지 않아야 한다. Vitest 23건은 통과했으나 343행은 늦은 목록, 389행은 즉시 성공한 단건, 491행은 단건 404만 다룬다. 이 조합은 코드 대조 판정이며 화면 재현은 하지 않았다.

### 요약

AC 2개 중 — ✅ 1 / ⚠️ 0 / ❌ 1

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `VideoComments` — should keep a deleted root masked with its existing replies when a stale single post lookup from an edit conflict finishes after a reply reports parent deletion

### 가짜 테스트 목록

대상에서 발견하지 못했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인. 이슈와 설정은 전달 본문 사용.
2. `git status --short --branch`, `Get-Date -Format yyyy-MM-dd`, `rg -n`(test-scenarios ②, 시나리오 절), `rg --files` → 작업 트리, 날짜, 경계와 파일 확인.
3. `Get-Content -Encoding UTF8`(issue-191.md:195–201,395–427), `rg -n`(테스트 이름과 WAIT 5), `Get-Content -Encoding UTF8`(VideoCommentIntegrationTest.java, VideoCommentService.java) → 대조표, 이전 판정, 실패 예상 검사와 구현 확인.
4. `gradlew.bat processResources --rerun test --tests 'VideoCommentIntegrationTest*ConcurrentChanges.<메서드>'`를 각 변이마다 실행. 회원 NOWAIT → memberLock(중단으로 첫 출력 유실), 영상 NOWAIT → videoLock 1113행 실패. 회원 잠금 생략 → memberLock·timeout 1109·1130행 실패. 영상 잠금 생략 → videoLock·timeout 1109·1131행 실패. 각 변이 직후 원복. 중단 후 동일 세션의 종료 출력에서 `git diff --exit-code` 0, 같은 Gradle 명령으로 세 메서드 함께 BUILD SUCCESSFUL 확인.
5. `git status --short --branch`, `Get-Date -Format yyyy-MM-dd`, `Get-Content -Encoding UTF8`(VideoComments.tsx, VideoComments.test.tsx) → 원복, 날짜, 화면 구현과 단언 확인.
6. 회원 NOWAIT로 4번의 memberLock 재실행 → 1113행 AssertionError, 1 test completed, 1 failed. 원복 후 `git diff --exit-code -- src/main` 0. 같은 Gradle 명령에 memberLock, *unknownRestriction, *noAccessDecision 필터 → BUILD SUCCESSFUL. `npx.cmd vitest run VideoComments.test.tsx` → 23 passed.
7. `git status -sb`, `rg -n`(VideoPage.tsx, PRD video.md:252,257), `Get-Content -Encoding UTF8`(VideoComments.test.tsx:389–401) → 변이 잔여 없음, 삭제 자리와 충돌 후 단건 조회 순서 대조.

나머지 AC는 첫 검증 판정을 유지한다.

---

## AC 검증 (2차 재검증 2026-12-29)

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 14 — 댓글 조회 실패·영상 이동·삭제 응답과 늦은 조회가 겹쳐도 읽던 상태를 유지하고 삭제된 글을 숨긴다

✅ 충족
- 테스트: `frontend/src/pages/VideoComments.test.tsx`의 `should retry only the failed list…`(147–174), `should show 아직 댓글이 없습니다…`(292–296), `should discard the old threads…`(320–341), `should keep a confirmed deletion hidden…`(343–356), `should remove stale text and author…`(514–528). 즉시 삭제(245–262), 원댓글 삭제 확인 뒤 재조회 실패(402–425), `should keep a deleted root masked with its existing replies when a stale single post lookup from an edit conflict finishes after a reply reports parent deletion`(427–448)도 확인했다.
- 구현: `frontend/src/pages/VideoPage.tsx:84–92,137–145`에서 재생기와 다시보기 채팅을 댓글과 별도로 둔다. `frontend/src/pages/VideoComments.tsx:30–52,104–105,127–147`에서 영상·회원·원댓글별 조회를 분리하고 입력을 초기화한다. 목록 실패 시 기존 글을 그리면서 실패한 목록에서만 재시도한다.
- 근거: 답글 다음 페이지가 실패하면 같은 커서만 재요청하고 기존 두 글, 같은 재생기와 재생 위치, 채팅 글이 남는다. 영상 이동 뒤 이전 목록이 끝나도 글과 입력이 섞이지 않는다. 삭제 성공이나 다른 창의 삭제 확인 시 이전 목록 조회를 취소하고 재조회 전 본문·작성자를 가린다(55–82,88–93,238–240,267–273행). 직전 재검증에서 발견한 단건 조회 경합은 68행이 이미 삭제된 항목을 그대로 두므로 254–255행의 늦은 응답으로 복구되지 않는다. 새 테스트는 삭제 안내가 나타난 뒤 단건 응답을 끝내고 기존 답글을 펼쳐 삭제 전 본문·닉네임이 없고 삭제 안내·답글·미전송 입력이 남는지 확인한다.

### 요약

AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

AC 14에서 발견하지 못했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 재검증 범위와 기록 형식 확인.
2. `git status -sb`, `rg -n '^## |^\| 14 |^### AC 14' docs/result/scenarios/issue-191.md` → feat/video/issue-191, 대조표와 이전 검증 위치 확인.
3. `rg -n '②|^## 6' C:\tdd-harness\skills\test-scenarios\SKILL.md` → 경계 판정 기준 확인.
4. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md` 200–205, 460–473행 → 대조표 5건과 이전 단건 조회 경합 확인.
5. `rg --files frontend/src | rg 'VideoComments|VideoPage'` → 관련 화면·테스트·스타일 파일 6개 확인.
6. `Get-Content -Encoding UTF8 frontend/src/pages/VideoComments.tsx` 1–300행 → 목록 분리·삭제 처리와 늦은 단건 응답 차단 확인.
7. `Get-Content -Encoding UTF8 frontend/src/pages/VideoComments.test.tsx` 1–174, 245–529행 → 실제 화면 단언과 응답 순서 확인.
8. `Get-Content -Encoding UTF8 frontend/src/pages/VideoPage.tsx` 80–149행 → 영상·회원 전달과 재생기·채팅 연결 확인.
9. `Set-Location frontend; npx.cmd vitest run VideoComments.test.tsx` → 1개 파일 24건 통과, 종료 코드 0. 변이 검사 대상 없음.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ 댓글·요청 기록 테이블, 시퀀스와 등록 번호 조건부 고유 인덱스 — backend/src/main/resources/db/migration/V42__video_comment.sql
- ✅ 목록·단건 GET, POST, PATCH, DELETE와 응답 — backend/src/main/java/com/livestream/video/VideoCommentController.java, VideoCommentService.java
- ✅ 커서·오류·저장·만료 정리 — backend/src/main/java/com/livestream/video/CommentCursor.java, InvalidCommentException.java, VideoCommentMapper.java, VideoCommentCleanup.java, backend/src/main/resources/mapper/video/VideoCommentMapper.xml
- ✅ VD8에서 정한 회원·영상 잠금과 VD3 영구 삭제 — backend/src/main/java/com/livestream/video/VideoCommentService.java, VideoCleanup.java
- ✅ 비회원 조회와 댓글 오류·제한 안내 — backend/src/main/java/com/livestream/common/security/SecurityConfig.java, common/error/ErrorCode.java, common/error/GlobalExceptionHandler.java
- ✅ 제한 조회와 종료 시각 재현 — backend/src/main/java/com/livestream/chat/ChatRestrictionService.java, ActiveRestriction.java
- ✅ 댓글 API·입력·목록·스타일과 재생 화면 연결 — frontend/src/api/videoComments.ts, frontend/src/pages/VideoComments.tsx, VideoComments.module.css, VideoPage.tsx, VideoPage.module.css
- ✅ 활동 제한 안내 — frontend/src/components/RestrictMemberModal.tsx, frontend/src/pages/StudioRestrictionsPage.tsx
- ✅ 승인한 제한 안내 기대값과 테스트 이름 변경 — frontend/src/components/RestrictMemberModal.test.tsx:28, frontend/src/pages/StudioRestrictionsPage.test.tsx:78
- ✅ 빈 댓글 목록 목만 추가, 기존 입력·이름·단언 유지 — frontend/src/pages/VideoPage.test.tsx:13, frontend/src/pages/WatchHistoryPage.test.tsx:10
- ✅ Oracle 준비 SQL에서 같은 부모 번호의 숫자 타입 지정 및 UTC 현재 시각 표현만 변경, 단언 유지 — backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java:212,222
- ✅ 승인한 ORA-01407 예외 타입과 본문 p 대기 조건, AC13·14 추가 시나리오 — backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java:840,847, frontend/src/pages/VideoComments.test.tsx:183

목록에 있으나 바뀌지 않음:
- 없음

### 🔴 1 — 마지막 답글이 사라진 것을 확인한 뒤에도 본문과 작성자가 남는다
- 위치: `frontend/src/pages/VideoComments.tsx:44,153-185`
- 상황: A 창에서 유일한 답글을 펼친 뒤 B 창에서 그 답글을 지운다. A에서 다른 원댓글을 수정해 원댓글 목록을 다시 받으면 해당 원댓글에 이제 답글이 없다고 온다. 그래도 A의 펼친 목록에는 지운 답글과 닉네임이 남는다.
- 근거: 원댓글의 `hasReplies`가 false로 바뀌어도 기존 답글 배열이 보기 버튼을 유지한다. 펼친 목록도 그대로 그린다. 답글 조회는 자동 실행되지 않는다. 단순히 false이면 항상 숨기면 방금 첫 답글을 등록한 경우도 사라진다. 원댓글을 새로 조회해 답글이 사라졌음을 확인했을 때만 기존 답글 조회를 취소하고 해당 목록을 비우거나 재조회한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should hide the last reply and author when the viewer expands it then another root edit refreshes the parent with no replies

### 🔴 2 — 늦은 수정 충돌 조회가 더 최신인 본문과 재저장 버전을 덮는다
- 위치: `frontend/src/pages/VideoComments.tsx:62-78,252-257`
- 상황: 1판 수정이 충돌해 2판을 단건 조회하고 그 응답을 보류한다. 다른 창이 3판을 저장하고 이 화면에서 별도 원댓글을 등록해 목록에 3판이 보이게 한다. 이제 2판 응답을 풀면 본문이 2판으로 돌아가고 재저장도 2판으로 보내 다시 충돌한다.
- 근거: 삭제 여부만 확인한 뒤 단건 응답으로 무조건 교체한다. 편집 상태에도 같은 버전을 넣는다. 더 높은 버전이 이미 있으면 본문과 재저장 기준 모두 그 버전을 유지하고 내 초안만 보존한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should retain version three for display and draft resubmission when a deferred conflict lookup returns version two after a new root refresh shows version three

### 🔴 3 — 현재 활동 제한이 확인돼도 펼친 답글에 수정 버튼이 남는다
- 위치: `frontend/src/pages/VideoComments.tsx:88-93,124-128,153-158,289-302`
- 상황: 본인 답글을 펼쳐 둔 회원이 제한을 받은 뒤 원댓글을 등록한다. 403 이후 새 원댓글 목록에 제한 기간이 표시되지만 기존 답글에는 수정이 계속 보인다. 누르면 수정 폼이 열리고 저장은 다시 403이다.
- 근거: 원댓글 등록에서 거절되면 원댓글 목록만 갱신한다. 답글의 수정은 예전 답글 데이터의 `canEdit`만 사용한다. 반대로 답글 목록에서 처음 온 `restrictionMessage`도 표시하지 않는다. 영상 전체의 최신 제한 상태를 작성·수정 표시와 안내에 반영하고 허용된 삭제는 유지한다. 삭제된 원댓글 아래의 개별 `canWrite=false`는 영상 전체 제한에서 제외한다.
- 제안 시나리오: - [ ] [예외] `VideoComments` — should hide editing but keep deletion on expanded replies when a rejected root submission refreshes the list with an active restriction

### 🔴 4 — 다른 글의 거절 안내가 닫지 않은 답글 초안을 지운다
- 위치: `frontend/src/pages/VideoComments.tsx:90-93,108-122`
- 상황: 다른 창에서 삭제된 두 원댓글에 각각 답글을 보내고 응답을 잠시 보류한다. 첫 409를 받아 원댓글 둘이 목록에서 사라지고 첫 초안은 상단에 남는다. 이 초안을 닫기 전에 두 번째 409를 풀면 첫 초안이 없어진다.
- 근거: 한 개의 `notice`를 모든 글이 공유해 후속 거절이 기존 초안을 덮는다. 거절된 입력은 개별적으로 복사·닫기가 가능하도록 보관하고 단순 제한 안내와 구분한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should keep both unsent drafts independently dismissible when two pending replies receive parent deletion errors in sequence after both submits

### 🔴 5 — 목록 경계에서 밀린 답글의 입력과 재시도 번호가 사라진다
- 위치: `frontend/src/pages/VideoComments.tsx:50-52,137-139,173-178,190-210`
- 상황: 원댓글 20개를 읽은 상태에서 20번째에 답글을 보내고 응답이 끊긴다. 같은 화면에서 새 원댓글을 등록하면 첫 20개 재조회로 이전 20번째가 빠진다. 더보기로 다시 찾아 답글을 열어도 입력이 없다. 처음 요청이 서버에서 성공했다면 사용자가 같은 글을 재입력해 보내는 순간 새 번호로 중복 등록된다.
- 근거: 입력과 불확실한 요청 번호가 화면에서 빠지는 `Composer`에만 저장된다. 같은 영상·회원·원댓글에서는 페이지 경계가 바뀌어도 초안과 번호를 함께 보존하고, 입력 변경·취소·성공 시 해제한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should retain the reply draft and uncertain key when a lost reply response on the twentieth root is followed by a new root refresh and loading the displaced root again

### 🔴 6 — 줄 바꿈 방지 공백만 붙여 넣어도 빈 글이 등록된다
- 위치: `backend/src/main/java/com/livestream/video/VideoCommentService.java:204-211`
- 상황: 웹에서 복사한 줄 바꿈 방지 공백(U+00A0) 한 글자를 본문으로 등록하거나 수정한다. 본문이 비어 보이지만 저장되고 성공 횟수도 하나 늘어난다.
- 근거: Java의 `strip()`은 U+00A0을 제거하지 않는다. 빈 문자열 검사를 통과하고 `MessageText.visibleLength`는 한 글자로 센다. 앞뒤 공백 정리 시 `Character.isSpaceChar`에 해당하는 공백도 처리하고 안쪽 줄바꿈은 유지한다.
- 제안 시나리오: - [ ] [예외] `create` — should reject without storing or counting a change when a post or edit contains only a nonbreaking space

### 🟡 1 — 작성과 수정이 회원별 한도를 따로 비교한다
- 위치: `backend/src/main/java/com/livestream/video/VideoCommentService.java:165,188`
- 근거와 방향: VD8이 정한 하나의 회원별 한도 5를 같은 조회와 비교식으로 두 번 쓴다. 한도 판정식을 한곳에 두고 등록 거절만 기록하는 분기는 유지한다.

### 요약

🔴 6 / 🟡 1 / ⚪ 0 · 범위 ❌ 0

### 판단하지 않은 것
- AC 충족 여부와 전체 테스트의 통과 여부는 앞 단계 담당이다. 이번 리뷰에서는 코드를 읽어 판정했고 제안 시나리오는 실행하지 않았다.
- 비밀값·의존성 취약점·로그의 개인정보는 별도 보안 점검 대상이다.
- 기존 공통 코드 자체는 이번 변경과의 연결 부분만 확인했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 판정·기록 형식 확인, 문서 끝에 판정만 기록
2. `git status --short --branch; Get-Date -Format yyyy-MM-dd; git diff main...HEAD --stat` — 브랜치·날짜와 변경 파일 확인, feat/video/issue-191, 2026-12-29, 28개 파일
3. `rg -n '^## ' docs/result/scenarios/issue-191.md` — 필요한 절 위치 확인, 기존 리뷰 절 없음
4. `rg -n '^## ' docs/result/prd/video.md` — 필요한 절 위치 확인, 기술 결정 42행
5. `rg -n '^## ' docs/conventions.md` — 필요한 절 위치 확인, 트래픽 5행·백엔드 13행·프론트 78행
6. `rg -n '준비 코드만 고칠 때' C:\tdd-harness\skills\tdd-green\SKILL.md -A 15` — 기존 테스트 준비 코드 변경 판정 기준 확인, 입력·단언 불변 기준
7. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Skip 8 -First 63` — 시그니처·범위 확인, 잠금 순서와 입력·권한 계약
8. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Skip 168 -First 14` — 승인된 단언·준비 변경 확인, 제한 안내와 목록 목 변경 허용
9. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Skip 205 -First 12` — 잠금·응답 순서 등 위험 확인, 회원별 격리·버전·본문 표시
10. `rg -n '^### ' docs/result/prd/video.md` — VD3·VD8 구간 확인, VD3 105행·VD8 208행
11. `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 104 -First 21` — VD3 영상 삭제 정책 확인, 영상 행 제거 전 댓글 삭제
12. `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 207 -First 98` — VD8 요청 처리·목록·화면·API 정책 확인, 제한·삭제·입력 유지 기준
13. `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 4 -First 94` — 트래픽 경로·계층·프론트 규칙 확인, 회원별 키와 오래된 응답 취소 기준
14. `git log --oneline main..HEAD; git diff --diff-filter=M main...HEAD -- "*test.tsx" "*Test.java"` — 기존 테스트 4개 변경과 Red 이후 커밋 확인, 안내 2개와 준비 2개
15. `git diff 3af8599..HEAD -- "*VideoCommentIntegrationTest.java" "*VideoComments.test.tsx"` — Red 이후 잠금 대기 분리·승인된 예외와 추가 시나리오 확인, 준비·승인 변경 외 기존 단언 변경 없음
16. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCommentService.java | ForEach-Object { $n++; "${n} $_" }` — 등록·버전·잠금·제한·멱등 처리 확인, 공백 처리 결함과 한도 중복
17. `$n=0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/video/VideoCommentMapper.xml | ForEach-Object { $n++; "${n} $_" }` — 목록 권한·횟수·삭제·정리 SQL 확인, 목록에서 권한 재확인, 삭제 순서 일치
18. `$n=0; Get-Content -Encoding UTF8 backend/src/main/resources/db/migration/V42__video_comment.sql | ForEach-Object { $n++; "${n} $_" }` — 조건부 인덱스 및 FK 확인, 키 없는 성공 행 허용
19. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCommentMapper.java | ForEach-Object { $n++; "${n} $_" }` — 매퍼 파라미터·반환 타입 확인, 회원·소유자 비교 타입 확인
20. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCommentController.java | ForEach-Object { $n++; "${n} $_" }` — HTTP 매핑·인증 입력 확인, GET 둘, 변경 셋
21. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/CommentCursor.java | ForEach-Object { $n++; "${n} $_" }` — 커서 형식 검증 확인, 영상·원댓글·시간·번호 포함
22. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/InvalidCommentException.java | ForEach-Object { $n++; "${n} $_" }` — 입력 오류 구분 확인, 별도 400 안내
23. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCommentCleanup.java | ForEach-Object { $n++; "${n} $_" }` — 만료 정리 주기·행 제한 확인, 매시간 1,000행 단위
24. `git diff --diff-filter=M main...HEAD -- backend/src/main frontend/src ":(exclude)*.test.tsx"` — 기존 서버·화면 변경, 공개 경로와 삭제 경계 확인, 조회만 공개, 삭제 트랜잭션에 댓글 포함
25. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/VideoComments.tsx | ForEach-Object { $n++; "${n} $_" }` — 입력·목록·충돌·삭제·오류 처리 및 늦은 응답 순서 확인, 화면 결함 5건
26. `$n=0; Get-Content -Encoding UTF8 frontend/src/api/videoComments.ts | ForEach-Object { $n++; "${n} $_" }` — 요청 번호 및 성공 응답 처리 확인, POST 키 전달
27. `$n=0; Get-Content -Encoding UTF8 frontend/src/pages/VideoComments.module.css | ForEach-Object { $n++; "${n} $_" }` — 본문 줄바꿈과 레이아웃 확인, pre-wrap 적용
28. `$n=0; Get-Content -Encoding UTF8 frontend/src/api/client.ts | ForEach-Object { $n++; "${n} $_" }` — 응답 본문 유실과 ApiError 분기 확인, 비성공 응답을 ApiError로 전달
29. `rg -n 'FLOAT_AS_INT|float-as-int|FloatAsInt|ACCEPT_FLOAT|[Cc]oercion|Jackson2ObjectMapper|ObjectMapperBuilder|LongDeserializer' backend/src/main` — 소수 번호·버전을 거부하는 공통 Jackson 설정 유무 확인, accept-float-as-int 비활성
30. `rg -n '^## |댓글 칸|원댓글|댓글 작성' docs/result/spec-fixed.md` — 사양 14절의 삭제·제한·목록 갱신 규칙 위치 확인, 816행부터
31. `Get-Content -Encoding UTF8 docs/result/spec-fixed.md | Select-Object -Index (830,832,833,834,835,843,845,846,847,848,849,850,851,852,853,856,857,858,859,860,862,863,864,865,866,867)` — 답글 갱신 범위와 입력 실패·제한 안내·글자 수 규칙 확인, 미확정 등록·임시 실패 및 삭제 표시 정책
32. `$n=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/common/text/MessageText.java | ForEach-Object { $n++; "${n} $_" }` — 보이는 글자 수 및 공백 판정 확인, BreakIterator 사용
33. `rg -n '재시도|재조회|갱신|실패|제한|답글' docs/result/scenarios/issue-191.md -g '*.md' | Where-Object { $_ -match '^(7[2-9]|[89]\d|1[0-5]\d|160):' }` — 대상 시나리오의 명시적 제한·재시도 규칙 확인, 102행의 범위 밖 안내
34. `rg -n 'lockMember|lockWatch|FOR UPDATE WAIT 5' backend/src/main/resources/mapper/video/VideoMapper.xml -C 2` — 재사용한 회원 잠금의 최대 대기 확인, WAIT 5
35. `rg -n 'ChannelRestrictedException|requireNotRestricted\(' backend/src/main/java` — 기존 오류 응답에 미치는 범위 확인, 기존 후원과 댓글에서 사용
36. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Index ((71..100)+(102..159))` — 기존 테스트 이름과 겹치지 않는 결함 재현 조건 검토, 기존 늦은 응답 시나리오와 추가 제안 구분

37. `Add-Content -LiteralPath docs/result/scenarios/issue-191.md -Encoding UTF8` — 따옴표로 감싼 원문을 리뷰 절로 덧붙임
38. `rg -n '^## 코드 리뷰|^### 🔴|^### 🟡|^🔴 6|^36\. ' docs/result/scenarios/issue-191.md` — 532행부터 리뷰 절과 판정 수 확인
39. `git diff --check -- docs/result/scenarios/issue-191.md` — 명령 기록 뒤 빈 줄을 확인해 이 기록을 이어 적음

### 결함 처리

- 🔴 1 고침 — 원댓글 목록에서 답글이 없음을 확인하면 해당 답글 캐시와 진행 중인 조회를 초기화한다.
- 🔴 2 고침 — 충돌 응답과 목록 중 최신 버전으로 표시하고 초안의 재저장 버전도 맞춘다.
- 🔴 3 고침 — 목록에서 확인한 활동 제한을 영상 전체에 반영하고 기존 답글의 삭제는 유지한다.
- 🔴 4 고침 — 거절된 답글의 초안은 닫기 전까지 각각 보관한다.
- 🔴 5 고침 — 영상·회원별 화면에서 대상마다 초안과 미확정 번호를 함께 보관하고 수정·취소·성공 때 번호를 해제한다.
- 🔴 6 고침 — 본문 양끝에 줄 바꿈 방지 공백도 제거한다. 공백만 보낸 작성과 수정은 저장과 횟수 반영 없이 거절한다.

---

## 코드 리뷰 (재리뷰 2026-12-29)

> `harness:code-reviewer` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ 등록·수정 공백 정리 — backend/src/main/java/com/livestream/video/VideoCommentService.java
- ✅ 답글 갱신·수정 충돌·제한 안내·초안과 요청 번호 보관 — frontend/src/pages/VideoComments.tsx
- ✅ 재리뷰 범위에 테스트 변경 없음. 이전 준비 변경도 빈 목록 목만 추가해 이름·입력·단언 유지 — frontend/src/pages/VideoPage.test.tsx:13, frontend/src/pages/WatchHistoryPage.test.tsx:10
- ✅ 이전 준비 변경은 같은 부모 번호의 숫자 바인딩과 UTC 시각 표현에 한정, 입력·단언 유지 — backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java:212,222
- ✅ 별도 승인된 예외 타입 변경은 ORA-01407 단언 유지, 목록 본문 대기는 p로 한정 — backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java:840,847, frontend/src/pages/VideoComments.test.tsx:183

목록에 있으나 바뀌지 않음:
- dc79454 이후에는 저장 구조, API 경로·응답, 컨트롤러·매퍼·정리 작업, 보안·오류·활동 제한 공통 코드와 제한 안내 화면, 재생 페이지·스타일·댓글 API, 관련 테스트가 바뀌지 않았다.

### 🔴 1 — 이전 등록의 늦은 응답이 새 답글의 재시도 번호를 지워 중복 등록할 수 있다
- 위치: `frontend/src/pages/VideoComments.tsx:128,159,211-232,242-245`
- 상황: 20번째 원댓글에 A를 등록하고 성공 응답만 보류한다. 새 원댓글을 등록해 20번째를 화면 밖으로 밀고 더보기로 다시 연다. 같은 원댓글의 답글 입력을 B로 바꿔 등록하고, 서버에서 B가 저장된 뒤 응답이 끊긴다. 이제 A의 성공 응답을 풀고 B를 재시도하면 새 번호로 B가 한 번 더 저장된다.
- 근거: 다시 열린 입력칸의 busy는 false다. 새 입력칸과 예전 요청은 부모별 Map을 공유한다. A의 성공 처리가 현재 보관된 번호를 확인하지 않고 B의 항목을 지운다. B의 입력은 새 입력칸에 그대로 남고 다음 등록에서 새 번호를 만든다. 성공·거절 응답이 자기 번호에 해당하는 항목만 지우거나 바꾸도록 한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should reuse the second reply key when the first success is held across displacement and reopening of the twentieth root then released after the second reply loses its response

### 🔴 2 — 첫 답글 등록 직후 조회가 실패하면 오류와 재시도 버튼이 사라진다
- 위치: `frontend/src/pages/VideoComments.tsx:62-65,161-166,187-205,224-228`
- 상황: 답글이 없는 글에 첫 답글 등록은 201로 성공하고 이어지는 답글 목록만 503으로 실패한다. 등록 폼은 닫히고 답글도 조회 실패 안내도 보이지 않는다.
- 근거: 이전 원댓글의 hasReplies는 false이고 첫 조회가 실패해 답글 data도 없다. expanded가 true여도 새 조건이 Rows를 그리지 않아 다시 시도할 수 없다. 조회 오류일 때도 해당 목록의 재시도 UI를 유지한다.
- 제안 시나리오: - [ ] [예외] `VideoComments` — should offer a reply list retry without posting twice when the first reply succeeds but its initial refresh fails

### 🔴 3 — 늦게 도착한 원댓글 목록이 방금 저장하고 확인한 첫 답글을 지운다
- 위치: `frontend/src/pages/VideoComments.tsx:39-49,62-65,187-205,224-228`
- 상황: 다른 원댓글을 수정한 뒤 시작된 원댓글 재조회에서 대상 글에 답글이 없는 응답을 보류한다. 대상 글에 첫 답글을 등록해 답글 목록에서 확인한 뒤 보류한 응답을 푼다. 새 답글과 답글 보기 버튼이 모두 사라진다.
- 근거: 등록 후에는 답글 조회만 취소·갱신하므로 앞선 원댓글 조회의 signal은 살아 있다. 과거의 hasReplies=false가 해당 답글 목록을 무조건 초기화한다. 원댓글 조회 시작 후 갱신된 답글은 오래된 목록으로 초기화하지 말고 필요하면 새로 확인한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should keep a newly displayed first reply when a root refresh triggered by editing another root is held with no replies and released after the reply refresh

### 🔴 4 — 충돌 후 단건 조회로 마지막 답글 삭제를 확인해도 작성자와 본문이 남는다
- 위치: `frontend/src/pages/VideoComments.tsx:43-48,74-93,187-205,282-287`
- 상황: 유일한 답글을 펼친 상태에서 다른 창이 그 답글을 삭제하고 원댓글을 수정한다. 이 창이 같은 원댓글을 수정해 409를 받고 단건 조회로 새 버전과 hasReplies=false를 받는다. 원댓글은 바뀌지만 지워진 답글과 닉네임이 계속 보인다.
- 근거: 답글을 비우는 동작은 목록 조회에만 있다. 충돌 처리에서 최신 원댓글을 채택해도 기존 답글 data가 있으면 계속 그린다. 채택된 단건 응답에도 목록과 같은 시점 비교 및 답글 정리를 적용한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should hide the expanded last reply and author when another window deletes it and edits the root before a conflict lookup returns the newer root with no replies

### 🔴 5 — 제한 전 시작한 답글 조회가 늦게 오면 현재 제한 안내가 사라지고 수정이 다시 열린다
- 위치: `frontend/src/pages/VideoComments.tsx:39-46,67-72,104-109,145-147,266,330`
- 상황: 본인 답글이 있는 글에서 답글 보기를 눌러 제한 전 응답을 보류한다. 그사이 회원이 제한되고 원댓글 등록이 403으로 거절돼 원댓글 재조회로 제한을 확인한다. 거절 안내를 닫고 보류한 답글 응답을 풀면 현재 제한 문구가 사라지고 본인 답글에 수정 버튼이 생긴다.
- 근거: 원댓글 재조회는 해당 답글이 여전히 존재하면 이전 답글 조회를 취소하지 않는다. 다른 목록에서 온 예전 null도 공통 제한 상태를 덮어쓴다. 제한 확인 시점보다 오래된 응답이 공통 쓰기 권한을 바꾸지 않게 한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should retain the active restriction and hide reply editing when an unrestricted reply fetch is held until a rejected root submission refreshes the restriction

### 🔴 6 — 제한 해제를 새로 확인해도 원댓글과 답글을 쓸 수 없다
- 위치: `frontend/src/pages/VideoComments.tsx:43,133,145-147,179,266`
- 상황: 활동 제한 중인 회원이 영상을 연 뒤 제한이 만료된다. 삭제되지 않은 원댓글의 답글 보기를 눌러 canWrite=true와 제한 없음 응답을 받는다. 안내만 사라지고 원댓글 입력칸과 해당 답글 작성 버튼은 모두 없다.
- 근거: 공통 안내는 새 응답을 쓰지만 두 입력칸은 제한 중 받은 원댓글 첫 페이지의 canWrite=false에 계속 막힌다. 제한 해제를 확인하면 이전 권한이 남은 목록을 갱신한다. 삭제된 원댓글 아래의 작성 금지는 별개로 유지한다.
- 제안 시나리오: - [ ] [경계] `VideoComments` — should restore root and reply writing when an initially restricted member opens a writable reply list after the restriction expires

**요약** — 🔴 6 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

**판단하지 않은 것**
- dc79454 이전 운영 코드와 첫 리뷰의 구조 항목은 수정 diff 밖이다. 테스트는 지시된 범위 대조만 했다.
- AC 충족 여부와 보안 점검은 별도 단계다. 위 상황은 코드 경로에 따른 판정이며 테스트 실행으로 재현하지 않았다.

**실행한 명령 목록**
- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 범위와 출력 형식 확인.
- `git status --short --branch; git diff dc79454...HEAD --stat; git log --oneline dc79454..HEAD` — 수정 브랜치와 범위 확인. 1968e45 한 커밋, 운영 파일 2개와 시나리오 문서다.
- `rg -n '^## ' docs/result/scenarios/issue-191.md` — 시그니처·위험·첫 리뷰 위치 확인.
- `$i=8; Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Skip 8 -First 55 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — VD8과 화면 입력 보존 규칙 확인.
- `$i=214; Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Skip 214 -First 12 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — 계정 격리·입력·저장 위험 확인.
- `$i=549; Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Skip 549 -First 60 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — 첫 리뷰의 여섯 결함과 수정 대상 확인.
- `rg -n '^## |^### .*VD[38]' docs/result/prd/video.md` — 댓글 기술 결정 위치 확인.
- `$i=207; Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 207 -First 98 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — VD8의 응답·권한·실패·재시도 규칙 확인.
- `rg -n '^## |계층|Controller' docs/conventions.md` — 계층·트래픽 규칙 위치 확인.
- `$i=4; Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 4 -First 94 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — 서비스 규칙과 화면 조회 취소 원칙 확인.
- `git diff dc79454...HEAD -- backend/src/main/java/com/livestream/video/VideoCommentService.java` — 공백 정리와 검증 경계 확인.
- `git diff dc79454...HEAD -- frontend/src/pages/VideoComments.tsx` — 제한·초안·답글 초기화·버전 비교 변경 확인.
- `$i=0; Get-Content -Encoding UTF8 frontend/src/pages/VideoComments.tsx | Select-Object -Skip 0 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — 응답 순서와 화면 표시 분기 추적.
- `git diff --diff-filter=M dc79454...HEAD -- backend/src/test 'frontend/src/*.test.*'; git log --oneline -10` — 재리뷰 구간 테스트 변경 없음과 이전 커밋 확인.
- `git diff -U1 main...HEAD -- frontend/src/pages/VideoPage.test.tsx` — 재생 페이지의 빈 목록 목만 추가.
- `git diff -U1 main...HEAD -- frontend/src/pages/WatchHistoryPage.test.tsx` — 시청 기록의 빈 목록 목만 추가.
- `git diff -U2 e96b346^ e96b346 -- backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java` — 운영 구현 커밋에는 통합 테스트 변경이 없었다.
- `git log --oneline -12 -- backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java; git log --oneline -6 e96b346` — 준비와 승인된 예외 변경 커밋 식별.
- `git diff -U2 3af8599 c7f3c29 -- backend/src/test/java/com/livestream/video/VideoCommentIntegrationTest.java` — 부모 번호·UTC 준비 변경과 ORA-01407 단언 유지 확인.
- `git diff -U1 3af8599 c7f3c29 -- frontend/src/pages/VideoComments.test.tsx` — 승인된 p 대기 한정 확인.
- `$i=27; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoCommentService.java | Select-Object -Skip 27 -First 108 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — 조회 권한, 삭제된 원댓글과 제한 안내의 차이 확인.
- `$i=177; Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md | Select-Object -Skip 177 -First 14 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — 승인 목록과 기존 테스트 준비 범위 확인.
- `rg -n '^## |준비 코드만 고칠 때' C:\tdd-harness\skills\tdd-green\SKILL.md` — 준비 코드 기준 위치 확인.
- `$i=113; Get-Content -Encoding UTF8 C:\tdd-harness\skills\tdd-green\SKILL.md | Select-Object -Skip 113 -First 14 | ForEach-Object { '{0}: {1}' -f (++$i), $_ }` — 단언·입력·테스트 이름 유지 기준 확인.
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-191.md -Tail 9` — 기존 결함 처리 기록 보존 위치 확인.
- `Add-Content -Encoding UTF8`와 `Select-String -Encoding UTF8` — 시나리오 문서에 재리뷰를 추가하고 기존 리뷰와 재리뷰 제목 확인.

### 결함 처리

- 🔴 1 고침 — 자신이 보낸 요청 번호가 현재 초안에 남아 있을 때만 등록 결과를 적용한다.
- 🔴 2 고침 — 첫 답글 조회가 실패해도 목록 다시 시도를 표시한다.
- 🔴 3 고침 — 원댓글 조회보다 늦게 시작한 답글 조회는 이전 원댓글 응답으로 초기화하지 않는다.
- 🔴 4 고침 — 충돌 후 채택한 단건 조회 결과로 마지막 답글 삭제를 확인하면 목록도 비운다.
- 🔴 5 고침 — 이전에 시작한 답글 조회가 더 최근 확인한 제한을 뒤집지 않는다.
- 🔴 6 고침 — 답글 목록에서 제한 해제와 작성 가능을 확인하면 원댓글·답글 입력도 허용한다.

## 리팩터

- 고친 것: VideoCommentService.java:40,166,189. 작성과 수정은 같은 회원의 직전 1분 성공 횟수를 합산한다. 두 경로의 한도 숫자가 달라지는 것을 막도록 상수 하나를 사용했다. 등록 거절만 기록하는 차이는 유지했다.
- 포기한 것과 테스트가 없어 보류한 대상 없음. 변경된 운영 파일 21개 범위에서 리뷰 지적을 반영했다.
- 기준선: 직전 서버 413개·화면 853개 통과. 변경 뒤 VideoCommentIntegrationTest 49개 통과.

## 보안 점검

- security-scope: 인증 경로 변경으로 스캔. Java 운영·테스트 컴파일, TypeScript 검사 통과. npm audit 0건, Trivy는 대장 적용 후 0건.
- 🔴 즉시 수정 0. 🟡 권장 수정 0. 운영 소스와 perf의 비밀값 패턴, 브랜치와 작업 트리의 .env 변경, 브라우저 노출 접두사를 검사했다. 새 개인정보 로그 없음. 기존 console 출력은 perf의 측정용이다.
- ⚪ 무시 가능 14건은 backend/.trivyignore.yaml 기존 예외다. 테스트 전용 commons-compress 2건과 대장에 명시한 실행 경로가 없는 Spring·Log4j·Reactor 관련 12건이다. 예외가 3건을 넘으며 2027-03-10 또는 해당 기능 도입 전에 재검토하고 패치 적용 후 제거한다. 새 예외는 없다.
- SecurityConfig.java:67,76의 공개 대상은 댓글 GET뿐이다. VideoCommentController.java:23–55는 세션에서 회원을 읽고 조회 응답을 저장하지 않게 한다. VideoCommentService.java:111–131,180–219에서 영상 접근·등록 번호·버전·본문을 확인한다. 오류에는 제한 안내나 검증 사유만 추가한다. 비밀번호와 세션 설정 변경 없음(BCrypt, HttpOnly, SameSite=Lax). 배포 환경 Secure 쿠키는 실측하지 않았다.

- 전체 서버 빌드와 테스트 1,921개 통과(건너뜀 0). 화면 전체 858개, 린트·빌드와 perf lint 통과. 기본 병렬 실행 두 번은 StudioVideosPage.test.tsx:74에서 9,999ms에 “저장 중”을 찾지 못해 1개 실패했다. 해당 파일 단독 11개 통과. 테스트·설정 파일 변경 없이 VITEST_MAX_WORKERS=2로 전체 검증을 다시 실행했다. 서버는 같은 코드의 Gradle 성공 결과를 재사용했다. 가상 시계가 자동 진행되는 기존 테스트이며 원인은 확정하지 않았다.
- MyPointsPage.tsx:148,159의 effect 경고 2개와 PostCSS from 옵션·500kB 초과 번들 경고가 남았다. E2E는 설정이 없어 실행하지 않았다.

전체 검증: {verify} 통과, 코드 지문 717e9b252d40697c420d199387b37ad99f17ec54

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
