# 이슈 #194 — 스튜디오에서 다시보기를 관리하고, 저장 공간이 차면 오래된 것부터 지워진다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/194
> PRD: `docs/result/prd/video.md` · 사양 12절
> 담당: 미지정 · 선행: #193
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR과 저장 구조

VD1·2·3. `video_quota`에는 REPLAY·UPLOAD·RECORDING 기준 행만 둔다. 남은 용량을 따로 기록하면 실패 후 어긋나므로 기준 행을 `FOR UPDATE WAIT 5`로 잠근 다음 다시 합산한다. 한도는 설정으로 관리하며 테스트는 축소한 값을 쓴다.

- `VideoQuotaService.reserveRecording(long broadcastId): boolean`은 녹화 중·저장 중·재시도 가능한 실패 등 서버에 원본이 남는 자리까지 6개로 제한한다. 실패는 RECORDING_LIMIT로 남기고 방송 중에도 보이되 다시 켜지 않는다.
- `reserveReplay(Claim claim,long bytes): boolean`은 읽을 수 있는 완성본만 처리한다. 전 채널 REPLAY 4,000,000,000바이트에 예약·삭제 중도 포함하고 재개한 자기 예약은 한 번만 센다. 부족하면 지우는 중인 양을 먼저 빼고 추가로 필요한 만큼만 READY를 생성일·id 오름차순으로 삭제 대기시킨다. 비공개도 대상이다. 실제 삭제 전에는 올리지 않고 선점과 이번 시도 횟수를 반환한다.
- `VideoWorker.runOnce(): void`는 DELETING 우선. `VideoCleanup.delete(Claim claim): void`가 객체·대표 이미지·남은 원본·태그·행 순으로 정리한다. 없는 객체는 성공, 장애면 1분부터 최대 10분 간격으로 반복한다. 시청 기록은 #195에서 추가한다.
- `VideoCleanup.sweep(Instant now): void`는 Redis 잠금으로 매시간 한 대가 파일 목록을 먼저 읽고 DB에서 필요 여부를 확인한다. DB 조회 실패 시 삭제하지 않는다. 소유자 없는 녹화 폴더와 2시간 이상 된 미사용 객체·그림만 정리한다. 방송 종료 후 24시간 도달 시 미완료 작업을 FAILED로 막고 파일 삭제 성공 후 크기를 0으로 돌린다. 재시도 가능 여부는 정리 실행 전에도 시각으로 판정한다.

### 타입과 요청

`StudioVideoService`는 로그인한 회원 번호로 채널을 찾는다. 경로는 아래 범위 표를 따른다.

- `list(long memberId,int offset): StudioVideoPage` → 200 `{items:StudioVideo[],hasMore:boolean}`. offset 기본 0 이상. 생성일·id 내림차순 20개. #193 VideoItem 필드에 `status:PROCESSING 또는 READY 또는 FAILED, isPublic:boolean, failureReason:string|null, retryable:boolean, createdAt:string, category:Category|null` 추가.
- `edit(long memberId,long id,VideoPatch patch): void` → 204 제안. READY만 가능. `{title?:string,categoryId?:number|null,tags?:string[],isPublic?:boolean}`. 생략은 유지, null 카테고리·빈 태그 목록은 해제한다. 제목은 양끝 공백 제거 후 1–50자, 태그는 완성형 한글·영숫자 1–15자, 5개까지, 대소문자 무시 중복 금지. 최초 공개 시각은 한 번만 채운다.
- `delete(long memberId,long id): void`, `retry(long memberId,long id): void` → 삭제 204, 재시도 204 제안. 재시도는 종료 후 24시간 미만 STORE_FAILED만 조건부로 PROCESSING 전환하고 횟수를 초기화한다.
- `ChannelService.updateReplaySetting(long memberId,ReplaySetting setting): ChannelResponse` → 200. `{setting:AUTO 또는 REVIEW 또는 NONE}`. 스튜디오 채널 조회와 변경 응답에 replaySetting을 넣고 공개 응답은 해당 필드를 생략한다. 방송 행의 설정은 바꾸지 않는다.

### 에러 케이스

BusinessException 기준 입력 400 INVALID_INPUT·CATEGORY_NOT_FOUND·TAG_DUPLICATED, 인증 401 UNAUTHENTICATED, 역할 403 FORBIDDEN. 타인·없는 영상 편집과 재시도 404 VIDEO_NOT_FOUND, 삭제 204. 저장 중·진행 중 삭제 및 미완료 편집 409 VIDEO_BUSY, 재시도 불가 409 VIDEO_NOT_RETRYABLE.

### 컴포넌트 Props

`StudioVideosPage()`, `VideoEditDialog({video:StudioVideo,onClose:()=>void,onSaved:()=>void})`, `StudioBroadcastPage()`. `fetchStudioVideos(offset:number):Promise<StudioVideoPage>`, `editVideo(id:number,patch:VideoPatch):Promise<void>`, `deleteVideo(id:number):Promise<void>`, `retryVideo(id:number):Promise<void>`, `saveReplaySetting(setting:ReplaySetting):Promise<ChannelResponse>`. 회원별 목록은 처리 중에만 10초마다 갱신한다. 삭제 확인 후 즉시 목록에서 빼고 관련 조회를 갱신한다.

### 제외 범위

업로드 버튼은 #196까지 숨긴다. 분석과 상단 고정 UI는 제거한다. 업로드 1GB는 기준 행만 준비한다.

## 범위 확인

- 저장 구조: 테이블 `video_quota`(행 `REPLAY`·`UPLOAD`·`RECORDING`) 추가. Redis 키: 1시간 정리 회차의 잠금
- API: `GET /api/studio/videos?offset=`, `PATCH /api/studio/videos/{id}`, `DELETE /api/studio/videos/{id}`, `POST /api/studio/videos/{id}/retry`, `PUT /api/studio/replay-setting` 추가. 스튜디오 채널 응답에 `replaySetting` 추가. 새 오류 코드 `VIDEO_BUSY`(409), `VIDEO_NOT_RETRYABLE`(409)
- 고칠 기존 파일: #193에서 만든 저장 작업과 회차, `ChannelService.java`·`ChannelMapper.java`·`ChannelMapper.xml`·`ChannelResponse.java`, `ErrorCode.java`, `application.yml`, `StudioVideosPage.tsx`, `StudioBroadcastPage.tsx`, `StudioDashboardPage.tsx`, `StudioSidebar.tsx`, `ChannelManagePage.tsx`, `router.tsx`, 관련 테스트. `StudioVideoAnalyticsPage.tsx`는 지운다
- 기대값을 바꿔도 되는 기존 테스트: `StudioSidebar.test.tsx`의 "동영상 분석" 링크, `StudioLiveAnalyticsPage.test.tsx`의 "동영상 분석" 화면. 사양에서 숨기기로 한 메뉴다

위 목록 안에서 구현한다. 신규 도메인 코드는 `com.livestream.video`, SQL은 `mapper/video`에 둔다. 마이그레이션 번호는 착수 시 main 기준으로 정한다.

## 테스트 시나리오

### 정상

테스트 1–11

- [x] [정상] `list` — should show only own processing public private and failed rows with metadata and status messages newest first when the studio opens
- [x] [정상] `StudioVideosPage` — should show the oldest replay deletion warning and hide upload and pin controls when management opens
- [x] [정상] `updateReplaySetting` — should save REVIEW privately and show it on the channel after publication when a broadcast ends under REVIEW
- [x] [정상] `StudioBroadcastPage` — should persist all three settings without a two day deletion notice when the owner reloads
- [x] [정상] `edit` — should show the edited title category and ordered tags without changing channel data when the owner edits a READY video
- [x] [정상] `edit` — should retain the first public date and ordering when a private video is published again
- [x] [정상] `delete` — should hide the video from every list immediately then remove object image tags and row when the owner confirms deletion
- [x] [정상] `delete` — should resume cleanup and return 204 again when storage recovers after repeated deletion
- [x] [정상] `StudioSidebar` — should show only live analytics under 분석 when the menu opens
- [x] [정상] `StudioLiveAnalyticsPage` — should keep video analytics unreachable and make no analytics request when the removed route opens
- [x] [정상] `delete` — should retain the video when the owner dismisses confirmation

### 경계

테스트 12–25

- [x] [경계] `list` — should return twenty then one without overlap and reject negative offset when the owner has twenty one videos
- [x] [경계] `StudioVideosPage` — should retain saving at 9999 ms and refresh at 10000 ms then stop polling when the last pending save completes
- [x] [경계] `updateReplaySetting` — should preserve the running broadcast and apply NONE only to the next one when a streamer changes settings during live
- [x] [경계] `edit` — should accept one and fifty characters when a title is supplied
- [x] [경계] `retry` — should restart once with attempts reset when two requests meet at 23 hours 59 minutes 59 seconds after broadcast end
- [x] [경계] `retry` — should hide retry return 409 VIDEO_NOT_RETRYABLE and clean the folder on sweep when exactly 24 hours have elapsed since broadcast end
- [x] [경계] `reserveReplay` — should keep both row and object sums within quota throughout and finish both saves when two workers compete near capacity through more than five waits
- [x] [경계] `reserveReplay` — should evict none at exact fit and only the oldest required READY replays at one byte over when private and public replays span channels
- [x] [경계] `reserveReplay` — should count pending deletion until removal without scheduling extra victims when two rounds see the same shortfall
- [x] [경계] `reserveRecording` — should start one recording only when two broadcasts compete with five occupied slots including pending saves and retryable failures
- [x] [경계] `reserveRecording` — should preserve both live streams and show 동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다 twice when both arrive with six slots taken
- [x] [경계] `sweep` — should delete only orphan folders and unused objects and images aged two hours while keeping those aged 7199 seconds when cleanup runs
- [x] [경계] `edit` — should preserve omitted fields and clear only category and tags when null category and empty tags are sent
- [x] [경계] `reserveReplay` — should retain the reservation until object removal succeeds when retry expires during a storage outage

### 예외

테스트 26–34

- [x] [예외] `edit` — should return 400 for empty blank and fifty one character titles when the owner edits a video
- [x] [예외] `delete` — should return 409 VIDEO_BUSY when state is RECORDING or PROCESSING or the failed broadcast is still live
- [x] [예외] `edit` — should preserve another channel and return 404 on edit and retry and 204 on delete when a different streamer submits the id
- [x] [예외] `list` — should return 401 to guests and 403 to ordinary members when studio video or replay setting endpoints are called
- [x] [예외] `retry` — should show the correct failure message without retry when recording was missing or the slot limit was reached
- [x] [예외] `reserveReplay` — should leave every older replay intact when remux fails or the result is unreadable
- [x] [예외] `sweep` — should preserve every file when database lookup fails after file listing
- [x] [예외] `edit` — should reject unknown category duplicate tags six tags and sixteen character tags but accept five distinct fifteen character tags when metadata changes
- [x] [예외] `reserveRecording` — should keep the skipped broadcast unrecorded when another slot opens later

### 검증 후 추가

- [x] [경계] `list` — should order by creation time before id and show public and retryable failure labels when newer videos have smaller ids
- [x] [정상] `delete` — should send one delete request and immediately hide the row when the owner confirms and the list refetch is pending
- [x] [경계] `retry` — should hide the retry button at expiry without reloading a failed-only list and send only one request on a double click before expiry
- [x] [예외] `retry` — should reject a nonfailed row with a retained STORE_FAILED reason when the status predicate alone distinguishes it from a failed row
- [x] [경계] `reserveReplay` — should serialize two reservations that fit separately but exceed the limit together and check both sums after each commit when the oldest row has a larger id
- [x] [경계] `reserveRecording` — should block the second quota read until the first commits when five slots are occupied and show the limit message for each rejected broadcast at six slots
- [x] [정상] `list` — should show public retryable failure and both recording limit messages when the studio opens
- [x] [경계] `list` — should return the broadcast end plus twenty four hours only for a retryable failure when the studio opens

### 리뷰 후 추가

- [x] [경계] `runOnce` — should keep stored bytes within quota when a latch blocks the fifth PUT before writing and the lease expires before deletion and a replacement save finish
- [x] [경계] `reserveReplay` — should preserve the second oldest replay when a latch pauses after the usage query and the owner commits deletion of the oldest replay before victim selection
- [x] [예외] `sweep` — should stop processing and preserve the reservation when object listing fails at the twenty four hour cutoff before the worker runs again
- [x] [경계] `VideoEditDialog` — should preserve private visibility when two dialogs open on a public video and the first saves privacy before the second submits only a title change
- [x] [경계] `StudioBroadcastPage` — should keep NONE selected when a deferred REVIEW response arrives after remounting and saving NONE
- [x] [예외] `updateReplaySetting` — should reject a numeric setting and retain REVIEW when the owner sends zero instead of a setting name
- [x] [경계] `VideoEditDialog` — should submit all fifty code points when the owner pastes twenty five emoji followed by twenty five Korean characters

### 재리뷰 후 추가

- [x] [경계] `runOnce` — should save both replays without consuming the fifth attempt on lock contention when a latch holds the first PUT and the second worker claims a video thirty two ids apart before release
- [x] [경계] `runOnce` — should mark the replay failed and retain its reservation before lease expiry when a latch pauses the size check until the clock reaches twenty four hours after a claim ten seconds earlier
- [x] [경계] `reserveReplay` — should keep the oldest replay ready when a latch pauses a claimed job before reservation and the clock crosses twenty four hours with the quota full before release
- [x] [경계] `StudioBroadcastPage` — should show NONE after both saves settle when a deferred tag response cancels the channel refetch started by saving NONE before the next polling tick

## 기존 구현으로 이미 동작하는 시나리오

검증 후 추가 중 목록 정렬·문구, 삭제 확인, 실패 사유가 남은 비실패 행 거절, 두 예약의 직렬화, 녹화 자리 경합은 Green에서 이미 구현됐다. 장치 의존 검사는 잠금과 상태 조건을 뺀 변이로 실패를 확인한다. 재시도 만료는 목록 응답의 추가 필드 `retryUntil`(재시도 가능 시 종료 시각 + 24시간, 그 외 null)을 사용한다. 처리 중에만 10초마다 조회하는 규칙을 지키며 목록을 열린 채로 둬도 만료를 반영한다. 목록·녹화 시나리오의 문구는 별도 화면 테스트로 확인한다.

## 기대값이 바뀌는 기존 테스트

- frontend/src/components/StudioSidebar.test.tsx:47,53 — 분석 링크 두 개 → 라이브 분석만 노출하고 동영상 분석 링크 부재를 단언한다.
- frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:575–582 — 동영상 분석 제목·빈 결과와 미호출 → 삭제한 경로에서 화면과 결과가 없고 라이브 분석 요청도 없음을 확인한다.
- channel/ChannelServiceTest.java:196–197 — 내 채널 전체 응답 비교에 기본 설정 AUTO를 추가한다. 공개 응답에는 설정이 없다.

## 준비 코드만 바뀌는 기존 테스트

ChannelResponse의 마지막 인자에 공개 응답은 null, 스튜디오 응답은 실제 설정을 넣는다. backend/src/test/java/com/livestream/channel 아래 ChannelControllerTest.java:79,92,132,276 · ChannelImageControllerTest.java:52 · ChannelOperatorControllerTest.java:41 · ChannelServiceTest.java:57,226. #193 작업 테스트는 구현 후 Red 전에 생성자 호출을 재대조한다.

## AC 대조

AC는 GitHub 순서다. 테스트 번호는 위 체크박스의 문서 순서(1부터)다. AC의 예시값은 그대로 재현한다. 시간은 제어 가능한 시계로, 경합은 두 실행이 같은 지점에 도달했는지 확인한 뒤 검증한다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. Given 저장 중·공개·비공개·저장 실패인 다시보기가 있는 채널, When 스튜디오 동영상 목록을 연다, Then 최신순 20개씩 상태와 문구가 보이고, 저장이 끝나면 새로고침하지 않아도 10초 안에 바뀐다. 다른 채널의 것은 보이지 않는다 | 테스트 | 1, 2, 12, 13 |
| 2. Given 다시보기 설정을 "확인 후 공개"로 바꾼 채널, When 방송을 끝낸다, Then 비공개로 저장되고, 스튜디오에서 공개로 바꾸면 채널 페이지에 보인다. 방송 중에 바꾼 설정은 다음 방송부터 적용된다 | 테스트 | 3, 4, 14 |
| 3. Given 저장이 끝난 다시보기, When 제목·카테고리·태그를 고친다, Then 동영상 화면에 바뀐 값이 보이고 채널의 값은 그대로다. 제목이 비었거나 50자를 넘으면 400이다. 비공개로 바꿨다 다시 공개해도 목록 순서는 처음 공개한 때 그대로다 | 테스트 | 5, 6, 15, 26 |
| 4. Given 저장이 끝난 다시보기, When 확인 창에서 지운다, Then 모든 목록에서 바로 사라지고, 객체·대표 이미지·행이 지워진다. 저장소가 멈춰 있으면 돌아온 뒤 지워진다. 다시 지워도 204이고, 저장 중이거나 방송이 아직 진행 중이면 409 `VIDEO_BUSY`다 | 테스트 | 7, 8, 27 |
| 5. Given 남의 동영상, When 고치거나 다시 시도하거나 지운다, Then 앞의 둘은 404, 지우기는 204이고 동영상은 그대로다. 비로그인은 401, 일반 회원은 403이다 | 테스트 | 28, 29 |
| 6. Given 저장에 실패한 지 24시간 안인 다시보기, When "다시 시도"를 두 번 누른다, Then 다시보기는 하나만 생긴다. 24시간이 지났으면 녹화 폴더가 지워지고 버튼이 없으며 API는 409 `VIDEO_NOT_RETRYABLE`이다 | 테스트 | 16, 17, 30 |
| 7. Given 다시보기 한도가 거의 찬 상태, When 앱 두 대에서 다시보기 두 개를 함께 저장한다, Then 어느 순간에도 행 크기의 합과 저장소에 있는 객체의 합이 한도를 넘지 않는다. 만든 지 오래된 것부터 필요한 만큼만 지워지고, 자리를 기다린 횟수와 관계없이 둘 다 저장된다 | 테스트 | 18, 19, 20 |
| 8. Given 새 영상을 다시 담지 못했다, When 저장 작업이 실패한다, Then 오래된 다시보기는 하나도 지워지지 않는다 | 테스트 | 31 |
| 9. Given 녹화 자리 6개가 찬 상태, When 두 방송이 함께 시작한다, Then 둘 다 녹화되지 않고 스튜디오에 "동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다"가 보이며 방송은 그대로 된다. 자리가 하나 남았으면 하나만 녹화된다 | 테스트 | 21, 22 |
| 10. Given 어느 행에도 속하지 않는 녹화 폴더, 2시간 지난 객체와 대표 이미지, When 정리 회차가 돈다, Then 그것들만 지워지고 쓰이는 파일은 남는다. DB를 읽지 못하면 아무것도 지우지 않는다 | 테스트 | 23, 32 |

**커버리지:** AC 10개 / 시나리오 34개 / 미커버 0개 / 테스트 아닌 확인 0개 (설계 기준, 실행 전)

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 삭제 실패 시 용량 이중 사용 | 시나리오 | [경계] `reserveReplay` — should retain the reservation until object removal succeeds when retry expires during a storage outage |
| 한도 초과 방송의 중간 녹화 | 시나리오 | [예외] `reserveRecording` — should keep the skipped broadcast unrecorded when another slot opens later |
| 부분 수정으로 다른 값 손실 | 시나리오 | [경계] `edit` — should preserve omitted fields and clear only category and tags when null category and empty tags are sent<br>[예외] `edit` — should reject unknown category duplicate tags six tags and sixteen character tags but accept five distinct fifteen character tags when metadata changes |
| 오삭제 | 시나리오 | [정상] `delete` — should retain the video when the owner dismisses confirmation |
| 제거한 분석 화면 잔존 | 시나리오 | [정상] `StudioSidebar` — should show only live analytics under 분석 when the menu opens<br>[정상] `StudioLiveAnalyticsPage` — should keep video analytics unreachable and make no analytics request when the removed route opens |

위 위험은 AC에 보강할 항목이다. 근거는 PRD와 사양 12절이다.

## Red 기록

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- `should leave every older replay intact when remux fails or the result is unreadable` — 실패 파일만 검사하면 기존 코드도 통과했다. ffprobe는 실제로 실행하고 ffmpeg만 실패시킨 뒤 정상 파일을 다시 넣어 그때만 삭제가 시작되는지 확인했다. 기존 코드에서 객체 합계 103222바이트가 100000바이트를 초과했다.
- 스튜디오 API 테스트 — 요청에 역할 권한과 Origin이 없어 403이었다. 실제 역할과 허용 출처를 넣은 뒤 미구현 경로의 404 또는 응답 코드 누락으로 실패했다.

### 실행 결과
- Gradle 종료 1. StudioVideoServiceTest 27개 전부 실패. ChannelServiceTest의 내 채널 조회는 설정 누락으로 실패. 나머지 기존 테스트 47개 통과.
- Vitest 종료 1. StudioSidebar 1개, StudioLiveAnalyticsPage 1개, StudioBroadcastPage 1개, StudioVideosPage 4개가 화면·경로 단언에서 실패. 기존 테스트 89개 통과.
- 시나리오 34개, 테스트 34개, 불일치 0개.

## Green 기록

- 채널·동영상 Gradle 테스트 382개 통과. Vitest 관련 9개 파일 141개 통과. 프론트 타입 검사 통과.
- 시나리오 34개 통과. coverage 명령 미설정.
- 첫 테스트 수정 커밋은 자동 검토에서 단언 약화 우려로 거절됐다. 해당 변경을 되돌리고 실제 404 화면과 스튜디오·공개 응답의 전체 필드, 녹화 제외 방송의 행 수·상태를 비교하는 단언으로 보강했다.

### 준비 코드 수정

- ChannelServiceTest.java:195 — 스튜디오 채널의 기본 AUTO 조회 응답을 준비했다.
- VideoIntegrationTest.java:124, StreamerApplicationReviewIntegrationTest.java:389 — 바뀐 생성자와 매퍼에 맞게 테스트 의존성을 연결했다.
- StudioVideoServiceTest.java:89 — 공개 영상 상세 응답의 재생 주소를 준비했다. 태그는 JSON 배열을 그대로 읽어 세 값과 순서를 모두 비교했다. 다른 클래스의 진행 중 방송이 있어 34번은 해당 채널의 녹화 시작 여부·행 수·실패 상태·사유를 확인했다.
- StudioLiveAnalyticsPage.test.tsx:578 — 삭제한 주소를 실제 라우터에서 열면 스튜디오 대신 404 화면과 일치하고 분석 요청은 없음을 확인했다.
- ChannelImageIntegrationTest.java:193 — 스튜디오 응답의 AUTO와 공개 응답의 null을 각각 확인하고 나머지 전체 필드를 비교했다.

### 장치에 기대는 테스트

- `should restart once with attempts reset when two requests meet at 23 hours 59 minutes 59 seconds after broadcast end` — backend/src/main/resources/mapper/video/VideoMapper.xml:231 retry의 상태 조건
- `should keep both row and object sums within quota throughout and finish both saves when two workers compete near capacity through more than five waits` — backend/src/main/resources/mapper/video/VideoMapper.xml:19 lockQuota의 FOR UPDATE WAIT 5
- `should evict none at exact fit and only the oldest required READY replays at one byte over when private and public replays span channels` — backend/src/main/resources/mapper/video/VideoMapper.xml:19 lockQuota의 FOR UPDATE WAIT 5
- `should count pending deletion until removal without scheduling extra victims when two rounds see the same shortfall` — backend/src/main/resources/mapper/video/VideoMapper.xml:19 lockQuota의 FOR UPDATE WAIT 5
- `should start one recording only when two broadcasts compete with five occupied slots including pending saves and retryable failures` — backend/src/main/resources/mapper/video/VideoMapper.xml:19 lockQuota의 FOR UPDATE WAIT 5
- `should preserve both live streams and show 동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다 twice when both arrive with six slots taken` — backend/src/main/resources/mapper/video/VideoMapper.xml:19 lockQuota의 FOR UPDATE WAIT 5
- `should keep the skipped broadcast unrecorded when another slot opens later` — backend/src/main/resources/mapper/video/VideoMapper.xml:19 lockQuota의 FOR UPDATE WAIT 5

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

기준 커밋은 `7619ecd1`이다. 아래에서 B는 `backend/src/main/java/com/livestream/video/`, T는 `backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java`, M은 `backend/src/main/resources/mapper/video/VideoMapper.xml`, F는 `frontend/src/pages/`다. 테스트 이름은 시나리오 대조표의 번호와 실제 메서드 이름을 함께 적었다.

### AC 1 — 저장 중·공개·비공개·저장 실패인 다시보기가 있는 채널에서 스튜디오 목록을 열면 자기 영상만 최신순 20개씩 보이고 10초 안에 저장 완료가 반영된다

⚠️ 부분 충족
- 테스트: 1 `own` (T:229), 12 `paging` (T:258), 2·13 `should show the oldest replay deletion warning…`와 `should retain saving at 9999 ms…` (F/StudioVideosPage.test.tsx:41,50). 30번도 실패 문구 확인에 사용했다.
- 구현: `StudioVideoService.list` (B/StudioVideoService.java:26), `studio` (M:197–203), `statusText`와 `VideoList` (F/StudioVideosPage.tsx:13–18,31–40,110,128).
- 근거: 소유자와 상태를 걸러 생성 시각·id 내림차순으로 21개를 읽고 20개와 다음 페이지 여부를 반환한다. 다른 채널과 녹화 중인 행이 빠지고 21개가 20개와 1개로 갈리는 것을 확인했다. 화면은 9999ms까지 저장 중이고 10000ms에 재조회한다. 테스트는 1ms를 더 진행한 뒤 비공개 전환을 확인한다.
- 갭: T:140–148,229–270의 생성 시각은 전부 같다. id만 정렬해도 통과한다. 화면의 공개 문구와 재시도 가능한 실패 문구도 단언하지 않는다. `rg -n "retryable|retryVideo|삭제|확인|공개|저장 중|저장하지" frontend/src/pages/StudioVideosPage.test.tsx` 결과에는 비공개와 재시도 불가 문구만 있었다. 원본 Gradle 27개와 Vitest 57개 통과.

### AC 2 — 확인 후 공개로 방송을 마치면 비공개로 저장되고 공개로 바꾸면 채널에 보인다. 방송 중 바꾼 설정은 다음 방송부터 적용된다

✅ 충족
- 테스트: 3 `review` (T:290), 14 `next` (T:311), 4 `should persist all three settings…` (F/StudioBroadcastPage.test.tsx:1061).
- 구현: `saveReplaySetting` 호출과 라디오 (F/StudioBroadcastPage.tsx:271,336), `ChannelController` (backend/src/main/java/com/livestream/channel/ChannelController.java:39), `ChannelMapper.xml` (backend/src/main/resources/mapper/channel/ChannelMapper.xml:92–96), `BroadcastMapper.xml` (backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:7–8), `ready`와 `channel` (M:125–129,234–236).
- 근거: 화면은 세 설정을 각각 전송하고 다시 열었을 때 선택값을 확인한다. 실제 방송 시작 때 설정을 복사한다. REVIEW로 종료한 영상을 작업자가 저장한 뒤 공개 전에는 채널 응답이 비어 있고 공개 후에는 같은 id가 나온다. 진행 중 NONE으로 바꾸면 두 방송은 AUTO, NONE 순이며 영상은 첫 방송 한 건이다.

### AC 3 — 저장한 다시보기의 제목·카테고리·태그를 고치면 영상에만 반영된다. 빈 제목과 50자 초과는 400이고 재공개해도 처음 공개한 순서를 지킨다

✅ 충족
- 테스트: 5 `metadata` (T:328), 6 `published` (T:345), 15 `length` (T:361), 26 `invalidTitle` (T:388).
- 구현: `VideoEditDialog` (F/VideoEditDialog.tsx:22–29,45–67), `VideoPatch` (B/VideoPatch.java:18–30), `StudioVideoService.edit/validate` (B/StudioVideoService.java:38–65), `edit`과 `channel` (M:210–225,234–236).
- 근거: 실제 PATCH 뒤 스튜디오와 영상 상세의 제목, 카테고리, 태그 순서 및 채널 원본을 대조한다. 1·50자는 저장하고 빈 문자열·공백·51자는 400과 원래 제목을 확인한다. 재공개 시 기존 공개일을 유지하고 두 영상의 순서를 비교한다.

### AC 4 — 확인 창에서 삭제하면 즉시 목록에서 사라지고 객체·대표 이미지·행이 지워진다. 장애 복구 후에도 삭제되고 반복은 204, 저장 중이나 방송 중이면 409 VIDEO_BUSY다

⚠️ 부분 충족
- 테스트: 7 `remove` (T:436), 8 `outage` (T:458), 27 `busy` (T:479), 11 `should retain the video when the owner dismisses confirmation` (F/StudioVideosPage.test.tsx:69).
- 구현: `VideoList.remove`와 확인 창 (F/StudioVideosPage.tsx:48–60,133–137), `StudioVideoService.delete` (B/StudioVideoService.java:67–74), `deleteVideo` (M:226–229), `VideoCleanup.delete/removeFiles` (B/VideoCleanup.java:35–57).
- 근거: 삭제 요청 직후 스튜디오·채널·상세에서 사라지고 작업자 실행 뒤 객체·이미지·폴더·태그·행이 없음을 확인한다. 저장소 오류 후 59초에는 객체가 남고 60초에 사라진다. 삭제 중과 삭제 후에도 204다. 녹화 중·저장 중·방송 중 실패 행은 409다.
- 갭: 화면에서 취소만 누른다. 확인을 눌러 삭제 요청이 나가고 성공 직후 목록에서 빠지는 동작은 검증하지 않았다. 위 AC 1의 `rg` 결과는 F/StudioVideosPage.test.tsx:71–77의 삭제 창 열기와 취소, 호출 0건이다. 원본 Vitest 57개 통과.

### AC 5 — 남의 영상 수정·재시도는 404, 삭제는 204이고 원본이 남는다. 비로그인은 401, 일반 회원은 403이다

✅ 충족
- 테스트: 28 `other` (T:398), 29 `auth` (T:273).
- 구현: `SecurityConfig` (backend/src/main/java/com/livestream/common/security/SecurityConfig.java:73), `StudioVideoController` (B/StudioVideoController.java:9–37), `StudioVideoService` (B/StudioVideoService.java:38–84), `lockVideo` (M:205–208).
- 근거: 실제 인증 경로에서 목록·수정·삭제·재시도·설정의 401과 403을 검사한다. 다른 스트리머의 요청은 소유자 조건에 걸려 수정·재시도 404, 삭제 204다. 원래 제목·실패 상태·시도 횟수와 객체가 남는지 확인한다.

### AC 6 — 24시간 안에 재시도를 두 번 눌러도 영상 하나만 생기고 만료되면 폴더가 지워지고 버튼이 사라지며 API는 409 VIDEO_NOT_RETRYABLE이다

⚠️ 부분 충족
- 테스트: 16 `restart` (T:500), 17 `expired` (T:526), 30 `should show the correct failure message without retry…` (F/StudioVideosPage.test.tsx:82).
- 구현: `StudioVideoService.retry` (B/StudioVideoService.java:76–84), `studio/lockVideo/retry` (M:197–208,230–232), `VideoCleanup.sweep` (B/VideoCleanup.java:60–76), `VideoList` (F/StudioVideosPage.tsx:36–38,61–64,113–114).
- 근거: PRD VD2의 기준인 방송 종료 후 86399초에 재시도 두 건 중 하나만 성공하고 횟수가 0으로 돌아가며 READY 한 행과 객체 하나가 남는다. 86400초에는 재시도 불가, API 409, 정리 후 폴더 삭제를 확인한다. 만료 비교를 `>=`로 바꾸자 `expired`가 409 대신 204를 받아 실패했다.
- 갭: 실패 항목만 있는 목록을 열어 둔 채 기한이 지나면 재조회가 멈춰 버튼이 남는다. 화면 테스트는 처음부터 재시도 불가인 항목만 사용한다. 위 AC 1의 `rg` 결과에서 재시도 클릭은 0건이다. 상태 조건만 제거한 변이도 27개 모두 통과했다. 첫 요청에서 실패 사유도 NULL로 바뀌어 다음 요청이 `STORE_FAILED` 조건에 걸린다. 중복 요청 차단은 확인했지만 상태 조건 단독의 효과는 검증하지 못했다.

### AC 7 — 두 작업자가 한도 근처에서 함께 저장해도 행과 객체 합계가 한도를 넘지 않고 오래된 영상부터 필요한 만큼만 지운 뒤 둘 다 저장한다

⚠️ 부분 충족
- 테스트: 18 `concurrent` (T:543), 19 `fit` (T:574), 20 `pending` (T:594), 보강 25 `expiredReservation` (T:614).
- 구현: `VideoQuotaService.reserveReplay` (B/VideoQuotaService.java:39–62), `lockQuota/usage/oldest/evict/waitForSpace` (M:18–48), `ReplayProcessor.save` (B/ReplayProcessor.java:112–123), `VideoCleanup.delete` (B/VideoCleanup.java:35–48).
- 근거: 기준 행을 잠그고 삭제 중인 크기까지 합산한다. 부족하면 생성 순서로 필요한 만큼만 삭제 예정으로 바꾸고 시도 횟수를 돌린다. 예약 성공 뒤 업로드한다. 100000바이트에 정확히 맞으면 유지하고 1바이트 초과면 가장 오래된 비공개 영상만 삭제 대상으로 삼는다. 6회 대기 후 두 영상 모두 READY다. 정확히 맞을 때도 거절하는 변이에서 `fit`과 `pending`이 실패했다.
- 갭: T:202–211은 작업 시작만 맞춘다. T:543–570은 두 작업이 같은 사용량을 읽을 상황을 보장하지 않는다. T:96–104,214–218은 객체 저장과 회차 종료 때 합계를 확인한다. 두 예약이 커밋된 직후의 행 합계는 별도로 확인하지 않는다. 잠금 제거 시 `concurrent`, `fit`, `pending` 모두 통과했다. 특히 T:575–611은 순차 호출이다. 생성 시각도 모두 같아 id 순서와 구별할 수 없다.

### AC 8 — 다시 담기 실패 시 오래된 다시보기를 하나도 지우지 않는다

✅ 충족
- 테스트: 31 `broken` (T:633).
- 구현: `ReplayProcessor.save` (B/ReplayProcessor.java:76–95,112–117), `VideoQuotaService.reserveReplay` (B/VideoQuotaService.java:47–57).
- 근거: 실제 입력 길이 검사 뒤 ffmpeg 실행을 실패시키고 읽을 수 없는 결과 파일도 넣는다. 두 번 모두 기존 영상이 READY이고 객체가 남는다. 깨진 파일을 지운 뒤 정상 처리할 때만 삭제 예정으로 바뀐다. 최종 파일 길이와 크기를 읽은 뒤에만 한도 검사를 부른다.

### AC 9 — 녹화 자리 6개가 차면 동시에 시작한 두 방송은 계속 송출되고 둘 다 녹화 없이 지정 문구를 보인다. 한 자리만 남으면 하나만 녹화한다

⚠️ 부분 충족
- 테스트: 21 `last` (T:670), 22 `full` (T:686), 34 `skipped` (T:707), 화면 문구 30 (F/StudioVideosPage.test.tsx:82).
- 구현: `RecordingService` (B/RecordingService.java:58–61), `VideoQuotaService.reserveRecording` (B/VideoQuotaService.java:27–35), `occupiedSlots/begin` (M:18–24,54–60), `statusText` (F/StudioVideosPage.tsx:17).
- 근거: 5자리 사용 시 녹화 시작 호출은 한 번이다. 6자리 사용 시 두 채널 모두 live이고 녹화 호출은 0회다. 각 소유자의 실패 사유는 RECORDING_LIMIT이며 재시도가 불가능하다. 한도 비교를 `<=`로 바꾸자 세 테스트 모두 실패했다. 잠금을 빼면 `last`에서 두 방송 모두 RECORDING이 되어 실패했다.
- 갭: `full`과 `skipped`는 잠금을 빼도 통과했다. 가득 찬 상태와 이후 자리 해제만으로는 동시 점유를 구별할 수 없다. `last`도 T:202–211의 시작 장벽만 사용한다. 화면 문구는 F/StudioVideosPage.test.tsx:86–90의 한 항목에서만 확인한다. 잠금 변이에서 27개 중 `last`만 실패했다.

### AC 10 — 정리 회차가 고아 폴더와 2시간 지난 미사용 객체·대표 이미지만 지운다. DB 조회 실패 시 모두 남긴다

✅ 충족
- 테스트: 23 `orphan` (T:728), 32 `dbFailure` (T:756).
- 구현: `VideoScheduler.sweep` (B/VideoScheduler.java:54–58), `VideoCleanup.sweep/purgeOrphans` (B/VideoCleanup.java:60–83,93–114), `retainedFiles` (M:172–177).
- 근거: 7199초와 7200초의 객체·이미지를 비교하고 사용 중인 파일과 폴더의 보존을 확인한다. 객체 목록을 읽은 뒤 DB 조회에 실패하도록 하고 호출 순서와 세 종류의 파일이 남았는지 검사한다. 파일 목록과 DB 조회가 모두 끝난 뒤 삭제를 시작한다.

### 요약

AC 10개 중 — ✅ 5 / ⚠️ 5 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `list` — should order by creation time before id and show public and retryable failure labels when newer videos have smaller ids
- [ ] [정상] `delete` — should send one delete request and immediately hide the row when the owner confirms and the list refetch is pending
- [ ] [경계] `retry` — should hide the retry button at expiry without reloading a failed-only list and send only one request on a double click before expiry
- [ ] [예외] `retry` — should reject a nonfailed row with a retained STORE_FAILED reason when the status predicate alone distinguishes it from a failed row
- [ ] [경계] `reserveReplay` — should serialize two reservations that fit separately but exceed the limit together and check both sums after each commit when the oldest row has a larger id
- [ ] [경계] `reserveRecording` — should block the second quota read until the first commits when five slots are occupied and show the limit message for each rejected broadcast at six slots

### 가짜 테스트 목록

지정된 테스트에서 가짜 테스트는 발견하지 않았다. 변이에서 살아남은 테스트의 단언 범위는 AC 6·7·9에 적었다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인.
2. `rg -n '^## |^### AC' docs/result/scenarios/issue-194.md`, `rg -n '②|6\. GitHub' C:/tdd-harness/skills/test-scenarios/SKILL.md`, `git status -sb`, `git diff --name-only main...HEAD`, `Get-Date -Format yyyy-MM-dd` → 경계 규칙, 브랜치, 변경 파일, 날짜 확인. 기존 AC 검증 절 없음.
3. `Get-Content -Encoding UTF8`로 시나리오 115–180행 조회, `rg -n`으로 VideoIntegrationTest의 테스트명, M의 잠금·재시도, PRD 절 검색, `Get-Command bash` → AC 10개와 장치 확인.
4. `rg -n`으로 T의 메서드와 Gradle·개발 설정 검색, `Get-Content -Encoding UTF8`로 StudioVideoService와 VideoQuotaService 조회 → 테스트 27개와 소유권·용량 조건 확인.
5. `Get-Content -Encoding UTF8`로 T:498–725와 PRD:37–114 조회, `rg -n`으로 테스트 Oracle 설정과 매퍼 경로 검색, `Get-Command git,java,gradle -ErrorAction SilentlyContinue` → VD1–3과 테스트 실행 경로 확인.
6. `Get-Content -Encoding UTF8`로 build.gradle.kts, T:51–226, docs/dev-setup.md 첫 10행 조회, `rg -n`으로 화면 테스트 검색, `Get-ChildItem backend/gradle/wrapper`, `git ls-files backend/gradle/wrapper` → 테스트 구성과 래퍼 확인.
7. `rg -n`으로 화면 테스트 및 테스트 설정 검색, `git rev-parse HEAD`, `git ls-files backend/gradlew.bat`, `Get-Command ffmpeg`, `Get-Content -Encoding UTF8`로 M:230–234 조회 → 기준 커밋과 변이 대상 확인.
8. `git archive --format=tar --output=$archive 7619ecd1d1b4d4a707bf4ffff31c62d82ae4b058 backend infra/nginx/nginx.conf`, `tar -xf $archive -C $root` → 임시 복사본에서 각 변이를 따로 적용하고 매번 복원했다. JDK 21로 `.\gradlew.bat --offline test --tests 'StudioVideoServiceTest*' --console=plain` 실행 후 `Get-ChildItem`과 `Get-Content -Raw -Encoding UTF8`로 테스트 XML 확인. 예상 실패는 상태 조건 제거 시 `restart`, 잠금 제거 시 `concurrent/fit/pending/last/full/skipped`였다. 실제 결과는 각각 종료 0, 27개 통과와 종료 1, `last`만 실패였다. `git diff -- backend/src/main/resources/mapper/video/VideoMapper.xml` 출력 없음. 원본 종료 0, 27개 통과.
9. `Get-Content -Encoding UTF8`로 T:229–366,388–497,728–790 조회 → 목록·설정·수정·삭제·권한·정리 단언 확인.
10. `Get-Content -Encoding UTF8`로 M:1–60,130–242와 VideoCleanup 조회, `rg -n`으로 VideoWorker·ReplayProcessor·RecordingService의 작업 경로와 설정 복사·한도 검색 → 삭제·재시도·녹화 경로 확인.
11. `Get-Content -Encoding UTF8`로 StudioVideosPage, 해당 테스트, VideoEditDialog, StudioBroadcastPage.test.tsx:1060–1100 조회, `rg -n`으로 VideoPatch·VideoScheduler 검색 → 화면 문구·버튼·시간 조건 확인.
12. `Get-Content -Encoding UTF8`로 시나리오:50–100, M:61–129, ReplayProcessor:51–125 조회, `rg -n`으로 화면 API·StudioVideoController·PRD 검색 → 시나리오 이름과 실제 호출 대조.
13. `rg -n`으로 VideoQuotaService·VideoScheduler·SecurityConfig·S3VideoStore·videos.ts·V36__create_video.sql 검색 → 한도 경계와 보안·저장 경로 확인.
14. 8번과 같은 임시 복사 및 Gradle 명령으로 경계 변이를 각각 실행했다. 예상대로 만료 비교 변경은 `expired` 1건, 용량 비교 변경은 `fit/pending` 2건, 자리 비교 변경은 `last/full/skipped` 3건 실패로 각각 종료 1이었다. `git diff --`로 매퍼와 VideoQuotaService의 변경이 없음을 확인했다. 원본 종료 0, 27개 통과. 두 임시 복사본은 실행 후 정리했다.
15. frontend에서 `.\node_modules\.bin\vitest.cmd run StudioVideosPage.test.tsx StudioBroadcastPage.test.tsx` → 종료 0, 2개 파일 57개 통과.
16. `rg -n`으로 StudioVideosPage.test.tsx·StudioVideo.java·T의 단언과 경합 조건 검색, `git status -sb`, `git diff --stat` → 기록 전 추적 파일 변경 없음. 미추적 #195·196 문서는 제외했다.

### 검증 후 보강 기록

- Red에서 Gradle 32개 중 만료 시각 누락으로 1개, Vitest 7개 중 연속 클릭이 두 번 요청을 보내 1개 실패했다. 처음에는 Mockito가 추상 매퍼의 직접 호출을 거부해 경합 테스트 2건의 준비 코드를 SqlSessionTemplate의 실제 매퍼로 교체했다. 나머지 6개 시나리오는 구현된 동작을 확인했다.
- Green에서 동영상 패키지 Gradle 종료 0, 화면 테스트 60개 통과. 시나리오 42개와 테스트 42개 일치, Green 테스트 변경 검사 종료 0.
- 2개 트랜잭션이 같은 한도 행에서 경쟁하도록 맞춘 뒤 합계 조회를 제어한다. 한도 행 잠금의 효과는 두 예약 및 다섯 자리 경합으로 검증한다. 순차·가득 찬 자리 사례는 각각 삭제 순서·반복 회차·거절과 재개 방지 검증이다. 재시도 상태 조건은 실패 사유를 보존한 삭제 대기 행으로 구별한다.

---

## AC 검증 (재검증 2026-12-28)

> `harness:ac-verifier` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

기준 커밋은 `0c6f23c`다. 첫 검증의 B, T, M, F 경로 표기를 쓴다. P는 F/StudioVideosPage.tsx, S는 F/StudioVideosPage.test.tsx다. 103–110행의 추가 시나리오와 319–321행의 Green 결과를 대조했다. 첫 검증의 경계 변이 결과를 재사용했다.

### AC 1 — 자기 채널의 저장 중·공개·비공개·저장 실패 다시보기가 최신순 20개씩 표시되고 저장 완료가 새로고침 없이 10초 안에 반영된다

⚠️ 부분 충족
- 테스트: `ListVideos.order/own/paging` (T:265–317), `should show public retryable failure and both recording limit messages when the studio opens` (S:69–81), `should retain saving at 9999 ms and refresh at 10000 ms then stop polling when the last pending save completes` (S:50–65), 비공개 문구 (S:41–48).
- 구현: `StudioVideoService.list` (B/StudioVideoService.java:29–33), `studio` (M:197–203), `statusText/VideoList` (P:13–18,31–39,134,152–153).
- 근거: id가 작은 영상의 생성 시각을 1초 늦게 두고 먼저 표시되는지 확인한다. 다른 채널과 녹화 중인 행을 제외하고 네 상태를 반환한다. 21개는 중복 없이 20개와 1개로 나뉜다. 공개와 재시도 가능한 저장 실패 문구를 직접 확인해 첫 검증의 정렬·문구 누락을 해소했다.
- 갭: `rg -n 'should '`로 S의 7개 테스트를 찾고 `Get-Content -Encoding UTF8`로 S:50–65와 P:31–39를 확인했다. PRD 239행의 10초마다 재조회는 구현했다. 9999ms에는 저장 중이고 10000ms에 재조회를 시작한다. 테스트는 1ms를 더 진행해 10001ms에 비공개를 확인한다. 직전 응답 직후 저장이 끝나면 다음 응답 시간만큼 화면 반영이 10초를 넘을 수 있다. 화면 반영까지가 기준이면 조회 간격에 응답·표시 시간을 확보하고 10000ms에 화면 상태를 단언하는 것을 권한다.

### AC 4 — 확인 창에서 삭제하면 즉시 목록에서 빠지고 객체·대표 이미지·행이 지워진다. 장애 복구 후에도 삭제되고 반복은 204, 저장 중이나 방송 중이면 409 VIDEO_BUSY다

✅ 충족
- 테스트: `should send one delete request and immediately hide the row when the owner confirms and the list refetch is pending` 및 취소 (S:85–106), `Delete.remove/outage/busy` (T:484–540).
- 구현: `VideoList.remove` 및 확인 창 (P:54–71,157–160), `StudioVideoController.delete` (B/StudioVideoController.java:29–31), `StudioVideoService.delete` (B/StudioVideoService.java:71–76), `deleteVideo` (M:226–229), `VideoCleanup.delete/removeFiles` (B/VideoCleanup.java:35–57).
- 근거: 확인을 누르면 해당 id로 한 번만 요청한다. 다음 조회가 끝나지 않아도 기존 제목이 사라지고 빈 목록이 보인다. 취소 시 호출은 0건이다. 서버는 삭제 예정으로 바꿔 스튜디오·채널·상세에서 즉시 제외한다. 작업 후 객체·이미지·폴더·태그·행이 사라진다. 장애 뒤 59초에는 객체가 남고 60초에 지워진다. 삭제 중과 삭제 후 반복은 204다. 저장 중·녹화 중·방송 중 실패 행은 409 VIDEO_BUSY다.

### AC 6 — 24시간 안에 재시도를 두 번 눌러도 다시보기는 하나만 생긴다. 만료되면 폴더와 버튼이 사라지고 API는 409 VIDEO_NOT_RETRYABLE이다

✅ 충족
- 테스트: `ListVideos.deadline` (T:254–260), `Retry.restart/nonfailed/expired` (T:548–594), `should hide the retry button at expiry without reloading a failed-only list and send only one request on a double click before expiry` (S:110–130), 재시도 불가 문구 (S:132–142).
- 구현: `StudioVideo.from` (B/StudioVideo.java:17), `StudioVideoService.retry` (B/StudioVideoService.java:79–87), `studio/lockVideo/retry` (M:197–208,230–232), `VideoCleanup.sweep` (B/VideoCleanup.java:60–76), `VideoList` (P:40–52,73–88,137–138).
- 근거: 방송 종료 후 86399초에 두 요청 중 한 건만 성공하고 시도 횟수가 0으로 돌아간다. 작업 후 READY 한 행과 객체 하나가 남는다. 86400초에는 409와 정리 후 폴더 삭제를 확인한다. 서버가 재시도 가능한 행에만 종료 후 24시간을 전달한다. 실패 항목만 있는 화면에서 연속 클릭은 한 번만 전송된다. 만료 1ms 전에는 버튼이 있고 만료 시 추가 조회 없이 사라진다.
- 변이: `restart`는 상태와 실패 사유가 함께 바뀌는 중복 요청을 검증한다. `nonfailed`는 STORE_FAILED를 남긴 채 DELETING으로 바꾸고 409 및 상태·횟수 보존을 확인한다. M:232에서 상태 조건만 빼자 409 대신 204로 실패했다. 첫 검증에서 만료 비교를 바꿨을 때는 `expired`가 실패했다.

### AC 7 — 한도 근처에서 두 저장이 겹쳐도 행과 객체 합계가 한도를 넘지 않고 오래된 것부터 필요한 만큼만 지우며 대기 횟수와 관계없이 둘 다 저장된다

✅ 충족
- 테스트: `ReserveReplay.serialize/concurrent/fit/pending/expiredReservation` (T:602–711), `checkQuota/contendForQuota` (T:97–102,216–241).
- 구현: `VideoQuotaService.reserveReplay` (B/VideoQuotaService.java:38–62), `lockQuota/usage/oldest/evict/reserve/waitForSpace` (M:18–48), `ReplayProcessor.save` (B/ReplayProcessor.java:113–123), `VideoCleanup.delete` (B/VideoCleanup.java:35–48).
- 근거: 두 트랜잭션이 같은 기준 행에 도달하도록 맞추고 실제 합계를 읽은 직후 대기시킨다. 99940바이트에 50바이트씩 예약하면 한 건만 예약되고 생성 시각이 더 이른 큰 id의 40바이트 영상만 삭제 예정이 된다. 각 예약 반환 직후 행과 객체 합계를 검사한다. 객체는 테스트 저장소에서 쓰기 직후 검사한다. 예약이 커밋된 뒤에만 업로드한다. 6회 대기에도 시도 횟수가 늘지 않고 두 영상이 모두 READY가 된다.
- 변이: M:19의 잠금을 빼자 `ReserveReplay.serialize`에서 행 합계 100040바이트가 시험 한도 100000바이트를 넘어 실패했다. `fit/pending`은 순차 호출로 정확히 맞을 때와 1바이트 초과, 삭제 대기 중 중복 삭제 방지를 검증한다. 첫 검증의 용량 비교 변이에서 두 테스트가 실패했다.

### AC 9 — 녹화 자리 6개가 차면 두 방송은 계속 송출되고 녹화 없이 각각 지정 문구가 보인다. 한 자리만 남으면 하나만 녹화한다

✅ 충족
- 테스트: `ReserveRecording.serialize/last/full/skipped` (T:753–817), `should show public retryable failure and both recording limit messages when the studio opens` (S:69–81).
- 구현: `RecordingService` (B/RecordingService.java:60,83), `VideoQuotaService.reserveRecording` (B/VideoQuotaService.java:26–35), `lockQuota/occupiedSlots/begin` (M:18–24,54–60), `statusText` (P:17).
- 근거: 5자리에서 두 방송이 경쟁하면 6자리, RECORDING 한 건과 FAILED 한 건, 녹화 호출 한 번이다. 6자리에서는 두 채널 모두 live이며 녹화 호출은 0회다. 각 소유자 목록의 사유는 RECORDING_LIMIT이고 재시도는 불가하다. 화면에서 “동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다”가 두 번 보인다. 뒤에 자리가 나도 제외한 방송은 녹화하지 않는다.
- 변이: M:19의 잠금을 빼자 `ReserveRecording.serialize`에서 6자리 대신 7자리가 점유돼 실패했다. 첫 검증의 자리 비교 변이는 `last/full/skipped`가 잡았다. `full/skipped`는 가득 찬 상태의 거절과 이후 재개 방지를 확인한다.

### 요약

AC 5개 중 — ✅ 4 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `list` — should display the completed replay by 10000 ms when saving finishes just after the previous response and the next request takes time

### 가짜 테스트 목록

지정된 테스트에서 가짜 테스트는 발견하지 않았다. AC 1의 화면 표시 시점은 위 판정에 반영했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 재검증 절차 확인.
2. `rg -n`으로 시나리오 절, 경계 규칙 ② 검색, `git status --short --branch`, `git log -4 --oneline`, `rg --files`로 동영상 관련 파일 검색 → feat/video/issue-194, 0c6f23c, 미추적 #195·196 제외.
3. `Get-Content -Encoding UTF8`로 시나리오 126–350행 조회 → 대조표·첫 변이 결과·보강 Green 기록 확인.
4. `rg -n`으로 T의 메서드, M의 잠금·재시도와 S의 테스트명 검색, `Get-Date -Format yyyy-MM-dd`, `git rev-parse HEAD`, 경계 규칙 검색 → 2026-12-28, 0c6f23c, 변이 대상 2개 확인.
5. `Get-Content -Encoding UTF8`로 T:204–320,481–715,750–820,52–165 조회 → 실제 매퍼와 테스트 저장소, 시간 경계, 예약 후 합계 확인. 예상 실패는 상태 조건 제거 시 `Retry.nonfailed`, 잠금 제거 시 `ReserveReplay.serialize`와 `ReserveRecording.serialize`다.
6. `git archive --format=tar --output=$archive 0c6f23c backend infra/nginx/nginx.conf`, `tar -xf $archive -C $root` → 임시 복사본에서 서로 다른 경로의 두 변이를 한 번씩 적용했다. JDK 21로 `.\gradlew.bat --offline test --tests 'StudioVideoServiceTest*.serialize' --tests 'StudioVideoServiceTest*.nonfailed' --console=plain` → 종료 1, 예상한 3건만 실행해 모두 실패했다. 원본 바이트 복원 뒤 `git -C C:/live-streaming-project diff -- backend/src/main/resources/mapper/video/VideoMapper.xml` 출력 없음. 같은 명령에서 첫 필터를 `StudioVideoServiceTest*`로 바꿔 원본 전체 실행 → 종료 0, 32개 통과. 각 결과는 `Get-ChildItem`과 `Get-Content -Raw -Encoding UTF8`로 테스트 XML을 확인했다. 임시 복사본을 정리했다.
7. `Get-Content -Encoding UTF8`로 P, S, StudioVideoService, VideoQuotaService, M:18–60,193–236 조회 → 상태 문구와 시간·삭제·예약 조건 확인.
8. `rg -n`으로 동영상 구현, videos.ts, application.yml, M의 기한·삭제·예약·녹화 경로 검색, `git diff --stat`, `git diff -- backend/src/main/resources/mapper/video/VideoMapper.xml` → 4GB·6자리 설정 확인, 추적 파일 변경 없음.
9. `Get-Content -Encoding UTF8`로 시나리오 101–111행, VideoCleanup:35–82, ReplayProcessor:101–128 조회 → 추가 8개 시나리오, 파일 삭제와 예약 후 업로드 확인.
10. `rg -n`으로 video.md, spec-fixed.md, StudioVideoController, RecordingService 검색 → 10초 재조회, 24시간 기준, 204 응답 및 녹화 시작 경로 확인.

나머지 AC는 첫 검증 판정을 유지한다.

### 갭 판단

AC 1은 승인된 PRD의 저장 중 표시와 시나리오 13에 따라 10초 안에 재조회를 시작하고 응답 후 화면을 갱신하는 기준을 적용한다. 9999ms에 저장 중, 10000ms에 조회 시작, 10001ms에 비공개 표시를 확인했다. 응답·렌더링 시간까지 10초 이내로 보장하려면 승인된 주기 변경이 필요해 이번 범위에서 제외한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ 저장 구조 video_quota의 REPLAY·UPLOAD·RECORDING, 원본 해제 표시와 작업·목록 인덱스 — backend/src/main/resources/db/migration/V37__video_quota.sql
- ✅ 매시간 정리 잠금 video:cleanup:lock — VideoScheduler.java
- ✅ GET /api/studio/videos, PATCH·DELETE /api/studio/videos/{id}, POST /api/studio/videos/{id}/retry — StudioVideoController.java, StudioVideoService.java, StudioVideo.java, StudioVideoPage.java, VideoPatch.java
- ✅ PUT /api/studio/replay-setting 및 스튜디오 응답 replaySetting — ChannelController.java, ReplaySetting.java, ReplaySettingRequest.java, ChannelResponse.java, ChannelService.java, ChannelMapper.java, ChannelMapper.xml
- ✅ VIDEO_BUSY·VIDEO_NOT_RETRYABLE 및 한도 설정 — ErrorCode.java, application.yml
- ✅ #193 녹화·저장·삭제 작업과 회차 — RecordingService.java, ReplayProcessor.java, VideoWorker.java, VideoScheduler.java, S3VideoStore.java, VideoStore.java, VideoMapper.java, VideoMapper.xml, VideoQuotaService.java, VideoCleanup.java
- ✅ 동영상 관리 및 다시보기 설정 — StudioVideosPage.tsx, VideoEditDialog.tsx, StudioBroadcastPage.tsx
- ✅ 업로드·상단 고정·동영상 분석 제거 — StudioDashboardPage.tsx, ChannelManagePage.tsx, StudioSidebar.tsx, router.tsx, StudioVideoAnalyticsPage.tsx
- ❌ 목록 밖: 기존 채널 컨트롤러에 설정 경로 추가 — backend/src/main/java/com/livestream/channel/ChannelController.java
- ❌ 목록 밖: 기존 채널 API 모듈에 설정 타입과 저장 호출 추가 — frontend/src/api/channels.ts
- ❌ 목록 밖: 기존 동영상 API 모듈에 스튜디오 타입과 호출 추가 — frontend/src/api/videos.ts
- ❌ 목록 밖: 기존 동영상 목록 스타일 수정 — frontend/src/pages/StudioVideosPage.module.css
- ✅ 생성자 인자·목 준비 및 매퍼 위임만 변경 — ChannelControllerTest.java, ChannelImageControllerTest.java, ChannelOperatorControllerTest.java, StreamerApplicationReviewIntegrationTest.java, VideoIntegrationTest.java
- ✅ 공개 응답 생성자에 null 추가 및 승인한 내 채널 AUTO 기대값 — ChannelServiceTest.java:57,197–198,227
- ✅ 동영상 분석 링크 부재와 삭제 경로의 404 화면 확인으로 변경 — StudioSidebar.test.tsx, StudioLiveAnalyticsPage.test.tsx
- ✅ 방송 설정 목과 별도 시나리오 추가 — StudioBroadcastPage.test.tsx
- ✅ 이번 이슈에서 새로 만든 테스트 — StudioVideoServiceTest.java, StudioVideosPage.test.tsx
- ❌ 기존 테스트 기대값: backend/src/test/java/com/livestream/channel/ChannelImageIntegrationTest.java:193
- ❌ 기존 테스트 기대값: backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java:383
- ❌ 기존 테스트 기대값: backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java:386
- ❌ 기존 테스트 기대값: backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java:813

기존 코드 수정 목록에 없는 네 파일은 요청된 API와 화면에 직접 쓰인다. 파일 범위를 확인할 때 함께 승인할 수 있다. ChannelImageIntegrationTest는 공개 조회와 이미지 교체 응답의 전체 일치 단언을 스튜디오 조회와 공개 응답의 별도 비교로 바꿨다. StudioVideoServiceTest는 main에 없지만 지정받은 준비 코드 확인을 위해 최초 Red와도 대조했다. 태그 두 곳은 같은 세 값의 순서를 비교하는 방식으로 단언을 교체했다. 녹화 호출 검사는 모든 채널에서 해당 채널로 좁히고 행 수와 상태 단언을 추가했다. 세 변경은 준비 코드 기준으로 표시했다. 시나리오의 승인된 기대값 항목과 별도로 각 변경의 의도를 확인하면 된다.

### 🔴 1 — 삭제한 영상의 늦은 업로드가 저장 한도 밖에 남는다
- 위치: `backend/src/main/java/com/livestream/video/ReplayProcessor.java:115–121`, `backend/src/main/resources/mapper/video/VideoMapper.xml:93–109,145–153`, `backend/src/main/java/com/livestream/video/VideoCleanup.java:35–44`
- 상황: 5번째 저장 시도에서 1GB를 예약하고 객체 업로드를 시작한다. 선점 갱신이 끊겨 5분이 지난 뒤 다른 앱이 실패로 바꾸고 주인이 삭제한다. 삭제 작업이 객체와 행을 지우고 다른 영상이 4GB를 채운 뒤 첫 업로드가 완료되면 객체 합이 5GB다.
- 근거: 업로드 직전의 소유 확인은 진행 중인 PUT을 막지 못한다. S3VideoStore.java:56–60의 호출 제한은 10분이다. 만료 처리와 삭제는 이 호출보다 먼저 끝날 수 있다. 뒤늦은 ready는 0행이고 원래 작업은 객체를 남긴다. 고아 객체의 정리는 2시간 뒤부터 가능하다. VD3의 한도를 지키려면 늦은 쓰기까지 끝났음을 확인한 뒤 예약을 풀어야 한다.
- 제안 시나리오: - [ ] [경계] `runOnce` — should keep stored bytes within quota when a latch blocks the fifth PUT before writing and the lease expires before deletion and a replacement save finish

### 🔴 2 — 수동 삭제와 자동 정리가 겹치면 오래된 영상이 하나 더 지워진다
- 위치: `backend/src/main/java/com/livestream/video/VideoQuotaService.java:41–57`, `backend/src/main/java/com/livestream/video/StudioVideoService.java:70–76`, `backend/src/main/resources/mapper/video/VideoMapper.xml:26–39,226–229`
- 상황: 한도 100에 오래된 A 20, B 80이 있고 새 영상 20을 저장한다. 합계 조회 뒤 주인이 A를 삭제하고 커밋하면 B까지 삭제된다.
- 근거: 수동 삭제는 REPLAY 기준 행을 잠그지 않는다. 합계에서 삭제 중인 양은 0이고 다음 조회에서는 A가 이미 빠졌다. 부족분 20을 그대로 쓰므로 B를 삭제 대상으로 잡는다. VD3에 맞춰 삭제 전환과 부족분 산정을 같은 잠금으로 직렬화하면 A만 지운다.
- 제안 시나리오: - [ ] [경계] `reserveReplay` — should preserve the second oldest replay when a latch pauses after the usage query and the owner commits deletion of the oldest replay before victim selection

### 🔴 3 — 저장소 목록 장애로 24시간 지난 저장 작업이 계속된다
- 위치: `backend/src/main/java/com/livestream/video/VideoCleanup.java:60–83`, `backend/src/main/resources/mapper/video/VideoMapper.xml:84–96,158–161`
- 상황: 방송 종료 24시간이 된 작업이 저장 공간을 기다리는 중이다. 정리 회차에서 객체 목록 조회만 실패하고 이후 저장 작업은 정상으로 돌아오면 만료된 영상이 저장되고 공개될 수 있다.
- 근거: 목록 조회 예외가 failExpired보다 먼저 회차를 끝낸다. 다음 작업의 선점은 기한을 검사하지 않는다. VD2의 만료 상태 전환을 파일 정리와 분리하면 저장소 장애에도 작업을 중단하고 예약은 실제 삭제까지 유지할 수 있다.
- 제안 시나리오: - [ ] [예외] `sweep` — should stop processing and preserve the reservation when object listing fails at the twenty four hour cutoff before the worker runs again

### 🔴 4 — 제목만 수정해도 다른 탭에서 비공개로 바꾼 영상이 다시 공개된다
- 위치: `frontend/src/pages/VideoEditDialog.tsx:15–29`, `backend/src/main/resources/mapper/video/VideoMapper.xml:210–218`
- 상황: 공개 영상의 수정 창을 두 탭에서 연다. 첫 탭에서 비공개로 저장하고 두 번째 탭에서 제목만 바꾸면 채널에 영상이 다시 나타난다.
- 근거: 수정 창은 처음 읽은 공개 여부와 카테고리·태그를 제목과 함께 보낸다. 서버는 보낸 필드를 모두 반영한다. 수정 창에서 바꾼 필드만 보내면 시그니처의 생략 규칙으로 다른 탭의 변경을 보존할 수 있다.
- 제안 시나리오: - [ ] [경계] `VideoEditDialog` — should preserve private visibility when two dialogs open on a public video and the first saves privacy before the second submits only a title change

### 🔴 5 — 늦은 설정 응답이 새 설정을 화면에서 덮는다
- 위치: `frontend/src/pages/StudioBroadcastPage.tsx:270–277,334–340`
- 상황: 확인 후 공개를 저장한 직후 다른 화면으로 이동한다. 첫 요청은 서버에 반영됐지만 응답만 늦는다. 방송하기에 다시 들어가 다시보기 없음을 저장하고 첫 응답이 도착하면 화면에는 확인 후 공개가 선택된다. 그 사이 방송을 시작하면 녹화되지 않는다.
- 근거: 저장 중 비활성화는 해당 화면 인스턴스에만 적용된다. 이전 요청의 성공 처리도 같은 회원 키에 응답을 넣는다. docs/conventions.md 프론트 컨벤션에 따라 겹칠 수 있는 변경은 저장 응답 대신 다시 조회한다.
- 제안 시나리오: - [ ] [경계] `StudioBroadcastPage` — should keep NONE selected when a deferred REVIEW response arrives after remounting and saving NONE

### 🔴 6 — 숫자로 보낸 설정이 자동 공개로 저장된다
- 위치: `backend/src/main/java/com/livestream/channel/ReplaySettingRequest.java:5`, `backend/src/main/java/com/livestream/channel/ReplaySetting.java:3–4`, `backend/src/main/java/com/livestream/channel/ChannelService.java:28–31`
- 상황: 확인 후 공개인 채널에서 PUT에 `{"setting":0}`을 보내면 200으로 AUTO가 저장된다. 다음 방송은 자동 공개된다.
- 근거: Jackson은 정수를 enum 순번으로 읽는다. application.yml:9–11은 소수의 정수 변환만 막고 @NotNull은 변환된 AUTO를 통과시킨다. 시그니처에 명시한 문자열 세 값만 받도록 입력 타입부터 검사한다.
- 제안 시나리오: - [ ] [예외] `updateReplaySetting` — should reject a numeric setting and retain REVIEW when the owner sends zero instead of a setting name

### 🔴 7 — 화면에서 50자 제목을 입력하면 뒤쪽이 잘린다
- 위치: `frontend/src/pages/VideoEditDialog.tsx:45–48`, `backend/src/main/java/com/livestream/video/StudioVideoService.java:53–57`
- 상황: 제목 칸에 😀 25개와 한글 25자를 붙여 넣으면 뒤의 한글이 잘린 채 저장된다.
- 근거: 브라우저의 maxLength는 UTF-16 단위로 세므로 이모지 25개에서 50에 도달한다. 서버는 코드 포인트 50개를 허용한다. 입력을 잘라내는 대신 서버와 같은 기준으로 길이를 검사한다.
- 제안 시나리오: - [ ] [경계] `VideoEditDialog` — should submit all fifty code points when the owner pastes twenty five emoji followed by twenty five Korean characters

### 🟡 1 — 삭제 작업의 같은 행을 연달아 두 번 읽는다
- 위치: `backend/src/main/java/com/livestream/video/VideoWorker.java:34`, `backend/src/main/java/com/livestream/video/VideoCleanup.java:35–37` / VD2의 선점 작업 분기에서 같은 deletion 조회를 두 번 쓴다. 첫 조회 결과를 삭제 작업에 넘기고 최종 삭제의 선점 검사는 유지한다.

### 요약
🔴 7 / 🟡 1 / ⚪ 0 · 범위 ❌ 8

### 판단하지 않은 것
- AC 충족과 테스트 실행 결과는 별도 검증 단계에서 판정한다. 이번 리뷰는 코드와 diff를 읽어 판단했다.
- 신규 테스트의 시나리오 충족 여부는 검토 대상에서 제외했다. 준비 코드의 단언 변경만 최초 Red와 비교했다.
- 보안 점검과 이슈 밖 기능은 해당 단계에서 다룬다. #195·196 문서는 읽지 않았다.

### 실행한 명령 목록
1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md`로 판정·기록 규칙을 확인했다.
2. `git diff main...HEAD --stat`, `git status --short --branch`로 49개 파일과 작업 브랜치, 시나리오 문서의 변경 상태를 확인했다. `rg -n "^## "`로 issue-194.md·video.md·conventions.md, `rg -n "준비 코드만 고칠 때|^## "`로 tdd-green/SKILL.md의 절을 찾았다. `Get-Date -Format yyyy-MM-dd`는 2026-12-28이다.
3. `Get-Content -Encoding UTF8`과 `Select-Object -Skip ... -First ...`로 issue-194.md 9–49·116–156, tdd-green/SKILL.md 114–134, video.md 33–243와 출력에서 잘린 104–135, conventions.md 5–98을 읽어 범위·시그니처·위험·VD1~3·계층 규칙을 확인했다. `git diff --diff-filter=M main...HEAD -- "*Test.java" "*.test.tsx"`로 기존 테스트의 단언을 대조했다.
4. `Get-Content -Encoding UTF8 <파일> | ForEach-Object`로 변경 파일별 행 번호와 코드를 확인했다. 순서대로 VideoQuotaService.java, VideoCleanup.java, VideoWorker.java, ReplayProcessor.java, RecordingService.java, VideoScheduler.java, VideoMapper.xml, VideoMapper.java, StudioVideoService.java, StudioVideoController.java, VideoPatch.java, StudioVideo.java, StudioVideoPage.java, S3VideoStore.java, VideoStore.java, V37__video_quota.sql, ChannelController.java, ChannelMapper.java, ChannelResponse.java, ChannelService.java, ReplaySetting.java, ReplaySettingRequest.java, StudioVideosPage.tsx, VideoEditDialog.tsx, videos.ts, channels.ts, StudioVideosPage.module.css를 읽었다. 저장 예약, 삭제, 만료, 부분 수정, 공개 설정 경로를 확인했다.
5. `git diff main...HEAD -- <파일들>`로 StudioBroadcastPage.tsx, StudioDashboardPage.tsx, ChannelManagePage.tsx, StudioSidebar.tsx, router.tsx, StudioVideoAnalyticsPage.tsx의 화면·경로 변경과 application.yml, ChannelMapper.xml, ErrorCode.java의 설정·SQL·오류 변경을 확인했다. `rg -n`으로 방송 페이지·채널 관리·대시보드의 채널 키, 시나리오의 준비 코드 기록을 확인했다.
6. `git log --oneline main..HEAD`에서 Red 커밋을 확인했다. `git diff c960a4d..HEAD -- backend/src/test/java/com/livestream/video/StudioVideoServiceTest.java`에서 준비 코드와 단언을 대조했다. `git diff main...HEAD -- <파일들>`로 ReplayProcessor.java, RecordingService.java, VideoWorker.java의 변경 구간을 확인했다.
7. `rg -n`으로 V3* 마이그레이션과 스튜디오 레이아웃을 찾았다. Windows에서 와일드카드와 잘못 지정한 레이아웃 경로가 실패해 `rg -n ... backend/src/main/resources/db/migration -g "V3*.sql"`과 `rg -n ... frontend/src -g "!*.test.tsx"`로 기존 열·제약 및 화면의 회원 정보 전달과 조회 키를 확인했다. 시나리오와 StudioVideoServiceTest.java의 녹화·삭제·만료 문장을 검색했다. `git diff main...HEAD -- backend/src/main/resources/mapper/video/VideoMapper.xml`로 변경된 SQL 조건을 구분했다.
8. `rg -n`으로 StudioVideoServiceTest.java의 테스트명과 녹화 호출 검사를 찾고 `git diff c960a4d..HEAD -- frontend/src/pages/StudioVideosPage.test.tsx`로 추가 단언을 확인했다. V36__create_video.sql의 저장 열, main.tsx·ChannelVideos.tsx·VideoPage.tsx의 조회 설정, ConfirmModal.tsx의 확인 동작을 검색했다. `Get-Content -Encoding UTF8`로 StudioVideoServiceTest.java 800–820행을 확인했다.
9. `rg -n`으로 V36__create_video.sql, conventions.md, spec-fixed.md, BroadcastService.java, StudioBroadcastPage.tsx의 상태·제목·이벤트·회원 키를 확인했다. `Get-Content -Encoding UTF8`로 spec-fixed.md 617–680행을 읽어 녹화 자리, 저장 한도, 실패 문구를 확인했다. `rg -n`으로 StudioVideoServiceTest.java와 StudioVideosPage.test.tsx의 준비 코드·만료 단언, ChannelVideos.tsx와 VideoPage.tsx의 조회 키를 확인했다.
10. `rg -n`으로 issue-194.md의 저장 위험, StudioBroadcastPage.tsx의 조회 취소와 갱신, StudioVideosPage.test.tsx의 수정·삭제·재시도 단언을 검색했다. `rg -n -i`로 backend/src/main의 Jackson 설정과 enum 변환을 확인했다. `rg -n`으로 시나리오의 설정 입력, main.tsx의 조회 기본값, VideoMapper.xml의 만료 조건을 확인했다. App.tsx 경로는 없었다.
11. `Get-Content -Encoding UTF8`로 application.yml 1–18행을 읽고 `rg -n`으로 gradle.lockfile의 Jackson 버전, 시나리오 제목, ChannelController.java·StudioBroadcastPage.tsx의 설정 경로, client.ts의 요청·오류 처리를 확인했다.
12. `rg -n`으로 BroadcastService.java의 이벤트 발행, video.md의 결정, issue-194.md의 변경 기록을 검색했다. `git diff --name-only main...HEAD -- backend/src/main frontend/src`로 운영 파일 목록을 확인했다. `rg -n`으로 VideoWorker.java의 선점, VideoMapper.xml의 원본 해제, StudioVideoServiceTest.java의 단언 표기, spec-fixed.md의 제목 기준, issue-194.md의 마지막 제목, VideoCleanup.java의 삭제 호출을 확인했다.
13. `Add-Content -Encoding UTF8`로 이 문서에 리뷰를 추가하고 `rg -n`으로 제목과 판정 수를 확인했다.

### 범위 판단

기존 채널 컨트롤러, 채널·동영상 API 모듈과 동영상 목록 스타일은 #194의 설정·관리 기능을 연결하는 파일로 인정한다. 이미지 교체 테스트는 공개·스튜디오 응답의 설정 차이를 검사하면서 나머지 필드를 모두 비교한다. 태그 순서 두 곳과 채널별 녹화 상태 한 곳은 이번 이슈가 처음 만든 테스트의 단언 보강이다. 8건 모두 범위 안이다.

### 결함 처리

- 🔴 1 고침. 5번째 PUT 도중 선점이 만료되고 삭제 후 대체 예약을 잡으면 한도 100000바이트에 103222바이트가 남았다. 공유 녹화 볼륨의 영상별 슬롯을 PUT과 객체 삭제가 함께 잠근다. 잠금을 못 잡은 삭제는 다음 회차에 재시도한다. 저장량 초과가 3222에서 0바이트로 줄고 삭제 후에만 대체 예약이 성공한다.
- 🔴 2 고침. 동시 수동 삭제 1건과 저장 1건에서 삭제 대상 2건이 됐다. 수동 삭제도 REPLAY 기준 행을 먼저 잠가 한 건만 삭제된다.
- 🔴 3 고침. 저장소 조회 실패 시 24시간 지난 작업은 PROCESSING에 남았다. 다음 선점과 공개 시점에 기한을 확인해 FAILED로 전환하고 객체와 예약은 정리 때까지 보존한다.
- 🔴 4 고침. 제목만 바꾸면 변경한 제목만 보내 다른 탭의 비공개 설정을 보존한다.
- 🔴 5 고침. 늦은 설정 응답이 새 설정을 덮어썼다. 성공 후 회원별 채널을 다시 조회한다.
- 🔴 6 고침. 숫자 0을 받아 자동 공개로 바꿨다. 설정 이름 문자열만 받아 숫자는 400으로 거절한다.
- 🔴 7 고침. 50자 중 이모지 25개만 남았다. 브라우저의 UTF-16 길이 제한을 제거하고 서버가 코드 포인트를 검사한다.

### 리뷰 후 재검증

- Red에서 Gradle 36개 중 4개, Vitest 63개 중 3개 실패. jsdom의 대화상자 열기 모의 구현에 open 속성을 넣어 실제 제목 수정과 붙여넣기 단언에서 실패하는 것을 확인했다.
- Green에서 선점 호출에 만료 기준을 전달하도록 StudioVideoServiceTest.java의 claim 준비 코드만 수정했다. 채널·동영상 Gradle 종료 0, Vitest 63개 통과, 시나리오 49개와 테스트 49개 일치. Green 테스트 변경 검사 종료 0.
- 장치 제거 전후 비교는 리뷰 직후 Red와 Green에 같은 재현 시나리오를 실행한 결과다.

---

## 코드 리뷰 (재리뷰 2026-12-28)

> `harness:code-reviewer` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 저장·삭제·만료 처리 및 공유 녹화 볼륨의 잠금 — ReplayProcessor.java, VideoCleanup.java, VideoObjectLock.java, VideoWorker.java, VideoMapper.java, VideoMapper.xml, StudioVideoService.java
- ✅ 다시보기 설정 입력 및 저장 뒤 재조회 — ReplaySettingRequest.java, StudioBroadcastPage.tsx
- ✅ 동영상 부분 수정과 제목 길이 — VideoEditDialog.tsx
- ✅ 공개 응답의 생성자 인자와 내 채널 AUTO 준비·승인된 기대값 — ChannelServiceTest.java
- ✅ 생성자 의존성 및 매퍼 위임 추가, 단언 유지 — VideoIntegrationTest.java, StreamerApplicationReviewIntegrationTest.java
- ✅ 작업 선점 인자에 만료 기준 추가, 1행 단언 유지 — StudioVideoServiceTest.java
- ✅ 승인된 동영상 분석 화면 제거 후 경로와 요청 확인 — StudioLiveAnalyticsPage.test.tsx
- ✅ 최초 범위 판단에서 인정한 공개·스튜디오 응답 비교 — ChannelImageIntegrationTest.java

917c1a6..9b626c4의 테스트 변경은 0건이다. 앞선 준비 코드도 대조했다. ChannelImageIntegrationTest의 기존 전체 응답 비교는 공개·스튜디오의 설정을 따로 단언하고 나머지 필드를 모두 비교하는 방식으로 바뀌었다. StudioVideoServiceTest는 최초 Red 이후 태그 값·순서 비교를 명시했고 녹화 미시작 검사를 해당 채널로 좁혀 행 수·상태·사유를 확인한다. 앞선 범위 판단을 적용했다. 77f7cd4..917c1a6에서는 선점 호출의 인자만 바뀌었다.

### 첫 리뷰 7건 재확인

1. 같은 영상의 PUT과 삭제가 같은 잠금을 쓴다. 잠금 안에서 선점 표시를 다시 읽으며 삭제가 잠금을 못 얻으면 행과 예약을 남긴다. 첫 리뷰의 늦은 PUT 순서는 막힌다. 다른 영상의 잠금 충돌은 아래 🔴 1에 적었다.
2. 수동 삭제와 자동 정리가 REPLAY 기준 행부터 잠근다. 합계 조회와 삭제 대상 선택 사이에 수동 삭제가 끼어들 수 없다.
3. 목록 조회가 실패해도 기한이 지난 작업은 다음 선점에서 FAILED가 된다. READY에도 기한 조건이 생겼다. 이미 선점한 작업은 아래 🔴 2·3의 경로가 남는다.
4. 수정 창을 열 때 보관한 영상과 다른 필드만 보낸다. 제목만 바꾼 탭이 다른 탭의 공개 여부를 덮지 않는다.
5. 늦은 설정 응답은 캐시에 값을 쓰지 않고 회원별 채널을 다시 읽는다. 다른 입력이 그 조회를 취소하는 경우는 아래 🔴 4에 적었다.
6. 설정은 문자열인지 먼저 검사하고 enum 이름과 정확히 일치해야 한다. 숫자 0은 저장 전에 거절된다.
7. 제목 입력의 UTF-16 길이 제한이 사라졌다. 이모지 25개와 한글 25자가 온전히 전송되고 서버가 코드 포인트를 센다.

### 🔴 1 — 다른 영상과 잠금이 겹치면 업로드를 시도하지 않고 저장 실패가 된다
- 위치: `backend/src/main/java/com/livestream/video/VideoObjectLock.java:13–26`, `backend/src/main/java/com/livestream/video/ReplayProcessor.java:115–118`, `backend/src/main/java/com/livestream/video/VideoWorker.java:36–41`
- 상황: 영상 1의 PUT이 진행 중이다. 충분한 공간이 있고 영상 33의 다섯 번째 저장 시도에서 저장소가 정상이다. 두 번째 앱이 영상 33을 올리려 하면 PUT 호출 없이 스튜디오에 저장 실패가 표시된다.
- 근거: ID를 32로 나눈 나머지가 같으면 서로 다른 객체도 같은 슬롯을 쓴다. 잠금을 못 잡으면 IOException이 발생하고 작업자는 이미 늘린 횟수 5를 보고 FAILED로 끝낸다. VD2의 실패 횟수에 다른 영상의 작업이 포함된다. 같은 영상의 PUT·삭제를 직렬화하면서 슬롯 대기는 시도 횟수를 돌려주고 재예약하도록 처리한다.
- 제안 시나리오: - [ ] [경계] `runOnce` — should save both replays without consuming the fifth attempt on lock contention when a latch holds the first PUT and the second worker claims a video thirty two ids apart before release

### 🔴 2 — 기한을 넘겨 업로드가 끝나면 저장 중 상태와 삭제 거절이 이어진다
- 위치: `backend/src/main/java/com/livestream/video/ReplayProcessor.java:119–127`, `backend/src/main/resources/mapper/video/VideoMapper.xml:84–103,125–132`, `backend/src/main/java/com/livestream/video/VideoWorker.java:29–44`
- 상황: 정리 회차가 방송 종료 23시간 59분에 끝나고 23시간 59분 50초에 작업을 선점한다. PUT과 크기 확인이 24시간에 끝난다. 작업자가 돌아온 뒤에도 화면은 저장 중이고 삭제는 409다.
- 근거: READY 갱신이 기한 조건으로 0행이면 작업자는 성공 분기를 건너뛰고 갱신을 멈춘다. 실패 전환이나 선점 해제가 없다. 다음 작업은 선점 만료까지 해당 행을 읽지 못한다. 처음 잡은 5분 선점이면 4분 50초가 남는다. VD2에 따라 여전히 내 선점인 만료 작업은 즉시 FAILED로 전환하고 정리 전까지 예약을 유지한다.
- 제안 시나리오: - [ ] [경계] `runOnce` — should mark the replay failed and retain its reservation before lease expiry when a latch pauses the size check until the clock reaches twenty four hours after a claim ten seconds earlier

### 🔴 3 — 이미 기한이 지난 작업이 다른 다시보기를 삭제 대상으로 만든다
- 위치: `backend/src/main/java/com/livestream/video/VideoWorker.java:52–58`, `backend/src/main/java/com/livestream/video/ReplayProcessor.java:113–124`, `backend/src/main/java/com/livestream/video/VideoQuotaService.java:41–57`, `backend/src/main/resources/mapper/video/VideoMapper.xml:93–106,125–132`
- 상황: 한도가 찬 상태에서 종료 24시간 직전에 새 영상을 선점한다. 대표 이미지 생성 도중 24시간을 넘기고 정리 회차는 아직 돌지 않았다. 이 작업은 공개할 수 없는데도 오래된 영상이 목록에서 사라지고 다음 회차에 지워진다.
- 근거: 추가된 기한 검사는 선점과 공개에만 있다. 선점 표시가 남은 작업은 만료 후에도 예약 트랜잭션에서 READY 행을 DELETING으로 바꾸고 선점을 반환한다. 다음 선점은 기한을 이유로 실패한다. VD2의 만료 조건을 VD3의 삭제 대상 선정 전에도 확인해 기한이 지난 작업은 정리 대상으로만 남긴다.
- 제안 시나리오: - [ ] [경계] `reserveReplay` — should keep the oldest replay ready when a latch pauses a claimed job before reservation and the clock crosses twenty four hours with the quota full before release

### 🔴 4 — 방송 태그 저장이 다시보기 설정 조회를 취소하면 이전 설정이 다시 선택된다
- 위치: `frontend/src/pages/StudioBroadcastPage.tsx:48–50,270–272,330–335,357–362,443–450`
- 상황: 자동 공개 상태에서 태그 저장 응답을 늦춘다. 다시보기 없음을 저장한 뒤 새 채널 조회가 진행 중일 때 태그 응답이 도착한다. 저장 중 표시가 풀려도 자동 공개가 선택돼 있고 다음 방송은 녹화되지 않는다.
- 근거: 설정 저장 뒤 조회가 값을 반영하는 유일한 경로다. 태그와 카테고리 저장은 같은 회원 키의 조회를 취소한 뒤 해당 필드만 갱신한다. 설치된 TanStack Query의 cancelQueries는 기본적으로 조회 전 상태로 되돌린다. 다음 5초 조회까지 설정이 어긋난다. 겹치는 변경이 끝난 뒤에도 회원별 채널의 최종 조회가 완료되도록 갱신 방식을 통일한다.
- 제안 시나리오: - [ ] [경계] `StudioBroadcastPage` — should show NONE after both saves settle when a deferred tag response cancels the channel refetch started by saving NONE before the next polling tick

### 요약

🔴 4 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

### 판단하지 않은 것

- AC 충족과 테스트 실행 결과는 별도 검증에서 판정한다. 이번 재리뷰는 수정 diff와 호출 경로를 읽어 판단했다.
- 최초 범위 판단은 재개하지 않았다. 지정된 준비 코드의 단언만 비교했다.
- 첫 리뷰의 🟡 1, 보안 점검, #195·196 문서는 이번 재리뷰 범위 밖이다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md`로 판정·기록 규칙을 확인했다.
2. `git diff 917c1a6..9b626c4 --stat`, `git status --short --branch`로 11개 파일과 브랜치를 확인했다. `rg -n`으로 issue-194.md, video.md, conventions.md, tdd-green/SKILL.md의 시그니처·위험·규칙 절을 찾았다.
3. `Get-Content -Encoding UTF8`과 `Select-Object -Skip ... -First ...`로 issue-194.md 442–530행을 읽어 첫 리뷰와 처리 기록을 확인했다.
4. `git diff 917c1a6..9b626c4 -- backend/src/main frontend/src`로 운영 변경을 읽었다. `git diff --diff-filter=M main...9b626c4`에 지정한 기존 테스트 5개와 `git diff c960a4d..9b626c4 -- '*StudioVideoServiceTest.java'`로 단언을 대조했다. `git log --oneline -10`으로 수정 순서를 확인했다. 출력에서 잘린 VideoIntegrationTest.java 구간은 같은 diff의 26–41번째 줄로 확인했다.
5. `Get-Content -Encoding UTF8`로 issue-194.md 9–40·126–135·155–166·190–198행, tdd-green/SKILL.md 114–134행, video.md 37–114행, conventions.md 5–86행을 읽었다. 변경 기준과 VD1~3, 부분 수정·조회 갱신 규칙을 확인했다.
6. `Get-Content -Encoding UTF8`로 VideoWorker.java, VideoCleanup.java, VideoQuotaService.java, ReplayProcessor.java, StudioVideoService.java, VideoMapper.xml 22–233행, StudioVideosPage.tsx, VideoEditDialog.tsx를 읽었다. `rg -n`으로 StudioBroadcastPage.tsx의 채널 키를 찾고 `Get-Content -Encoding UTF8`로 VideoPatch.java를 읽었다. `rg -n`으로 compose.yml·application.yml의 볼륨, V36__create_video.sql의 선점 열, video 패키지의 호출을 확인했다.
7. `rg -n`으로 StudioBroadcastPage.tsx의 갱신 주기, VideoScheduler.java의 정리, V36__create_video.sql의 ID, issue-194.md의 기한, S3VideoStore.java의 저장·삭제, VideoObjectLock.java의 잠금, ChannelController.java의 설정 요청을 확인했다. `Get-Content -Encoding UTF8`로 S3VideoStore.java 45–73행과 StudioBroadcastPage.tsx 351–367행을 읽었다.
8. `rg -n`으로 작업자·저장·예약·스튜디오의 호출, VideoMapper.xml의 조건, StudioBroadcastPage.tsx의 입력과 갱신, main.tsx의 조회 기본값, StudioBroadcastPage.test.tsx의 설정 사례, StudioVideo.java의 상태 관련 문구를 확인했다. `rg -n`으로 설치된 query-core의 queryClient.ts와 query.ts에서 조회 취소 시 복원 동작을 확인하고 방송 페이지와 시나리오의 마지막 절을 찾았다.
9. `git diff 917c1a6..9b626c4 -- '*Test.java' '*.test.tsx'`는 빈 결과였다. `git diff 77f7cd4..917c1a6 -- '*StudioVideoServiceTest.java'`에서 선점 호출 인자만 달라진 것을 확인했다.
10. `rg -n`으로 VideoObjectLock.java, VideoCleanup.java, VideoWorker.java, issue-194.md, ReplaySettingRequest.java, VideoEditDialog.tsx, application.yml의 관련 줄을 확인했다. `git diff --name-only 917c1a6..9b626c4 -- backend/src/main frontend/src`로 운영 파일 10개를 확인했다.
11. `git diff -U0 --diff-filter=M main...9b626c4 -- '*VideoIntegrationTest.java'`로 생성자와 의존성만 변경됐음을 확인했다. `rg -n`으로 VideoScheduler.java의 회차 간격과 StudioBroadcastPage.tsx의 태그·카테고리 갱신을 확인했다.
12. `Add-Content -Encoding UTF8`로 재리뷰를 덧붙이고 `rg -n`으로 제목과 판정 수를 확인했다.

### 결함 처리

- 🔴 1 고침. 같은 슬롯에서 두 번째 영상의 다섯 번째 시도가 PUT 없이 실패했다. 충돌 시 횟수를 돌리고 10초 뒤 다시 시도해 두 영상이 모두 READY가 됐다.
- 🔴 2 고침. 24시간에 결과를 쓰지 못해 PROCESSING에 남은 작업은 자기 선점이면 즉시 FAILED로 전환한다. 정리 전까지 예약 크기와 객체는 유지한다.
- 🔴 3 고침. 기한이 지난 작업이 오래된 영상을 삭제 대상으로 잡았다. 기준 행과 작업을 잠근 뒤 만료를 확인하고 대상 선택을 중단한다.
- 🔴 4 고침. 태그·카테고리 저장이 설정 조회와 겹치면 취소 뒤 해당 회원의 채널을 다시 조회한다. 태그 반영과 NONE 선택을 함께 확인했다.
- Red에서 Gradle 39개 중 3개와 Vitest 대상 1개가 실패했다. Green에서 동영상 패키지 Gradle 종료 0, Vitest 64개 통과, 시나리오·테스트 53개 일치, Green 테스트 변경 검사 종료 0.

## 리팩터

- 중복 조회 제거. VideoWorker.java:34에서 읽은 삭제 정보를 VideoCleanup.java:35로 전달한다. 삭제마다 같은 행을 다시 읽던 비용을 줄이고 최종 선점 확인은 유지한다.
- 기준선은 재리뷰 조치 후 동영상 패키지 통과다. 변경 후 동일 패키지 Gradle 종료 0. 포기한 항목 없음.

## 보안 점검

- 🔴 0 / 🟡 0 / ⚪ 2. Java 운영·테스트 컴파일과 TypeScript 타입 검사, npm audit 및 Trivy 0.70.0 감사 모두 종료 0. 예외 적용 후 신규 취약점 0건.
- ⚪ 1 — backend/.trivyignore.yaml의 기존 예외 14건은 2027-03-10까지 유효하다. 대장의 의존 경로·수용 근거·재검토 조건을 유지한다. 예외가 3건을 넘으므로 기존 대장의 재검토일에 각 도달 경로를 다시 확인한다.
- ⚪ 2 — perf/donation-common.js:12는 실행 환경에서 테스트 비밀번호를 읽고 perf/donation-load.js:5는 주석의 자리 표시다.
- 비밀값 리터럴·알려진 접두사·브라우저 노출 접두사·커밋 또는 작업 중인 .env 변경 없음. application.yml:47–48,60–61에서 HttpOnly·Lax와 서버 환경변수 참조를 확인했다. VideoCleanup.java:44,78,82는 영상 번호와 예외 종류만 기록한다.
- StudioVideoController와 ChannelController는 인증 회원을 사용한다. VideoPatch와 ReplaySettingRequest에서 입력 종류를 검사하고 서비스에서 소유권·제목·태그를 확인한다. 오류는 공통 처리기로 JSON 코드와 메시지를 반환한다.

- 전체 회귀 첫 실행에서 공유 스키마의 이전 방송까지 녹화 대조 대상이 되어 1755개 중 33개가 실패했다. VideoIntegrationTest와 StudioVideoServiceTest의 준비·정리에 기존 방송의 녹화 설정을 임시로 분리하고 복원하는 VideoTestFixtures를 추가했다. 동영상·방송 패키지 재실행 통과.
- 다음 실행에서 백엔드 전체가 통과했고 프론트 783개 중 만료 경계 테스트 1개가 실패했다. StudioVideosPage.test.tsx의 모의 시계를 실제 경과 시간과 분리해 999ms와 1000ms를 정확히 재현했다. 관련 64개 재실행 통과. 테스트 단언 변경 없음.
- 최종 Gradle 빌드 통과. 직전 실행과 동일한 백엔드 결과 재사용, 1755개 실패·오류·건너뜀 0. 프론트 린트와 빌드 통과, 71개 파일 783개 통과. MyPointsPage의 기존 경고 2건과 번들 크기 경고가 있다. perf lint 위반 0. 🟡 결정 검사 종료 0.

전체 검증: {verify} 통과, 코드 지문 4610aa30983dd17a1f452bb325c0e629215a26c9

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
