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

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `VideoCommentController` — should return 401 when a guest posts edits or deletes | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:46,75`의 비인증 401과 나머지 경로 인증 요구. 같은 출처에서 정상 형식의 변경을 보낸다. | 기존 공통 설정 |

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

### 장치에 기대는 테스트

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
