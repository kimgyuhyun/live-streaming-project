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

## 기존 구현으로 이미 동작하는 시나리오

없음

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
