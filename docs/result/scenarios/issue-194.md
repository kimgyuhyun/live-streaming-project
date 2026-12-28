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
