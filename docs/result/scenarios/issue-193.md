# 이슈 #193 — 방송이 끝나면 다시보기가 채널 페이지에 올라오고 눌러서 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/193
> PRD: `docs/result/prd/video.md` · 사양 12절
> 담당: 미지정 · 선행: 없음
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR과 저장 구조

VD1·2는 방송별로 한 행에 진행 상태와 다음 작업을 보관한다. 이벤트 유실은 10초마다 한 앱이 대조해서 복구한다. VD4·5는 서버가 MP4를 다시 담고 브라우저가 저장소에서 직접 읽게 해 라이브 회선을 보호한다.

- `channel.replay_setting` 기본 AUTO. 방송 INSERT가 설정을 복사한다. 데모는 NONE, 이전 방송의 null도 제외한다. AUTO만 자동 공개하고 REVIEW는 비공개로 완료한다.
- `video`에 PRD 작은 결정의 열을 둔다. 재시도 기한이 늘어나지 않도록 최초 처리 기준 시각 `processing_base_at`을 별도로 두는 안을 제안한다. 다시보기는 방송 종료, #196 업로드는 최초 완료 통지 시각이다. 종류 REPLAY·UPLOAD, 상태 RECORDING → PROCESSING → READY 또는 FAILED. broadcast_id는 유일하며 업로드용 null 허용. video_tag는 channel_tag와 같은 순서와 제약을 쓴다. 공개 최신순·채널별·작업 대상 인덱스는 실행 계획 확인 후 적용한다.
- 시작 시 채널 정보를 복사하고 PROCESSING 전환 때 한 번 갱신한다. 녹화를 일찍 꺼도 방송 종료까지 RECORDING을 유지하고 종료 시각과 녹화 중지 시각을 구분한다.

### 타입과 흐름

- `BroadcastService.onAvailable(String path): void`, `onUnavailable(String path): void`, `reconcile(): void`에서 실제 변경 후 `RecordingService.started(long broadcastId): void`, `ended(long broadcastId): void`로 Spring 이벤트를 전달한다. 바깥 호출 실패가 방송을 취소하지 않게 분리한다.
- `RecordingService.reconcile(): void`는 Redis 잠금 아래 현재 방송과 경로를 비교한다. 행을 먼저 확정하고 `MediaMtxClient.startRecording(long channelId,long broadcastId): void`로 추가, 400이면 수정한다. `recordingPaths(): Map<Long,String>`에서 방송 폴더가 맞을 때만 `stopRecording(long channelId): void`를 실행한다. 404는 성공이다. VD1의 `/recordings/{방송ID}/%path/%s-%f` 경로와 공유 볼륨을 쓰고 녹화 폴더는 nginx에 노출하지 않는다.
- `VideoWorker.runOnce(): void`는 앱마다 10초에 한 건. `claim(Instant now): Optional<Claim>`, `Claim(long videoId,String token,Instant expiresAt)`. 선점(한 앱의 작업 권리) 때 횟수 증가, 5분 만료, 1분마다 갱신, 결과와 파일 확정 전 소유권 검사. 종료 후 10초부터 처리한다.
- `ReplayProcessor.process(Claim claim): void`는 out 제외 최장 원본을 `out/{token}.part`에 담는다. VD5의 faststart, 길이와 크기 검증 후 final.mp4로 바꾼다. 선택한 원본 파일 이름에서 얻은 시작 시각을 `video.recorded_from`(UTC 밀리초)에 커밋한 뒤 원본을 치운다. 완성본만 만들고 중단된 경우에도 시각을 확정하기 전에는 원본을 보존한다. 재개 시 완성본을 우선한다. 10% 위치의 640px JPEG 실패는 기본 그림으로 대체한다. 다시 담기 5분, 길이·이미지 각 30초 제한. 초과한 결과는 공개하지 않는다.
- `VideoStore.put(String key,Path file): void`, `size(String key): long`, `signGet(String key): SignedUrl`, `SignedUrl(String url,Instant expiresAt)`. AWS SDK 2.x로 22자 난수 키에 video/mp4를 한 번에 올리고 크기가 맞아야 공개한 뒤 폴더를 지운다. 연결 2초, 일반 10초, 올리기 10분, SDK 재시도 없음. 작업 소요만 기록한다.
- `VideoQueryService.channel(long channelId,int offset): VideoPage`, `detail(long videoId,Long memberId): VideoDetail`. GET 두 경로는 익명 가능, 200. offset 기본 0 이상, 최초 공개일·id 내림차순 20개. `VideoPage(List<VideoItem> items,boolean hasMore)`. `VideoItem(long id,VideoChannel channel,String title,VideoKind kind,Integer durationSeconds,long views,Instant publishedAt,List<String> tags,String imageName,boolean partial,Long liveViewers)`, `VideoChannel(long id,String name,String profileImage)`. liveViewers는 broadcast.viewers다. 이미지·시청자수·미확정 길이와 공개일은 null 허용. `VideoDetail(VideoItem video,Category category,String playbackUrl,Instant expiresAt)`. 상세는 캐시하지 않는다.

### 에러 케이스

잘못된 offset은 400 INVALID_INPUT, 볼 수 없으면 BusinessException(VIDEO_NOT_FOUND) 404. 녹화 없음은 NO_RECORDING, 저장 5회 실패는 STORE_FAILED. 저장소 장애는 재생 주소 갱신 1회 뒤 수동 재시도를 보인다.

### 컴포넌트 Props

`ChannelVideos({channelId:number})`, `VideoCard({video:VideoItem,channelName?:string})`, `VideoPage()`는 `/videos/{id}` 경로 id로 조회한다. #195까지 팔로잉의 기존 VideoSummary 입력도 구분해 받는다. `fetchChannelVideos(channelId:number,offset:number):Promise<VideoPage>`, `fetchVideo(id:number):Promise<VideoDetail>`. 상세는 제목·프로필·이름·팔로우·조회수·공개일·카테고리·태그와 기본 영상 조작을 제공한다.

### 착수 조건과 제외 범위

이미지 이름·크기를 알리고 허락을 받은 뒤 SeaweedFS, 실패 시 RustFS 순으로 시험한다. 고정 태그, 256MB 이내, 업로드·목록·삭제, 브라우저용 서명 PUT·부분 GET과 CORS(다른 출처 접근 허용) 통과가 조건이다. 두 후보 모두 실패하면 중단한다. 앱 내부 주소와 브라우저 주소를 나눈다. Testcontainers도 같은 이미지를 쓴다. 설정 누락 시 녹화가 꺼짐을 합칠 때 알린다. 실제 R2·채팅·한도·설정 화면·조회 집계는 제외한다. #194 전 배포 금지. 저장소와 ffmpeg 옵션은 실행 확인 전이다.

## 범위 확인

- 저장 구조: 테이블 `video`·`video_tag` 추가, `channel.replay_setting`(처음 값 `AUTO`)과 `broadcast.replay_setting`(`null` 허용) 열 추가(마이그레이션 번호는 구현할 때 main의 마지막 다음). Redis 키: 10초 회차의 잠금. Docker 볼륨 `recordings`·`video-images`와 로컬 저장소 볼륨. 저장소 객체 `videos/{22자}.mp4`
- API: `GET /api/videos/{id}`, `GET /api/channels/{id}/videos?offset=`(최신순) 추가. 새 오류 코드 `VIDEO_NOT_FOUND`(404)
- 고칠 기존 파일: `BroadcastService.java`(시작·종료 이벤트), `BroadcastMapper.java`·`BroadcastMapper.xml`, `MediaMtxClient.java`, `SecurityConfig.java`, `ErrorCode.java`, `application.yml`, `build.gradle.kts`(AWS SDK `s3`·`url-connection-client`)와 `gradle.lockfile`, `infra/mediamtx/mediamtx.yml`, `infra/nginx/nginx.conf`(`/video-images/`), `compose.yml`, `.env.example`, `backend/Dockerfile`(볼륨 폴더), `TestcontainersConfiguration.java`, `router.tsx`, `ChannelVideos.tsx`, `VideoCard.tsx`, `ChannelPage.tsx`, 관련 테스트

위 목록 안에서 구현한다. 신규 도메인 코드는 `com.livestream.video`, SQL은 `mapper/video`에 둔다. 마이그레이션 번호는 착수 시 main 기준으로 정한다.

## 테스트 시나리오

### 정상

테스트 1–11

- [x] [정상] `VideoPage` — should show title duration tags thumbnail and an anonymous player with seek controls when a two minute AUTO replay becomes ready
- [x] [정상] `VideoPage` — should show channel follow controls metadata and zero views without live tracking when a replay opens
- [x] [정상] `ChannelVideos` — should expand four to eight then twenty and load the next page in place without sorting controls when an offline channel has twenty one replays
- [x] [정상] `VideoStore` — should return partial MP4 bytes from the browser host when a signed one hour link is used for a range request
- [x] [정상] `reconcile` — should restore the correct recording within one round when start was missed or MediaMTX lost its configuration
- [x] [정상] `reconcile` — should begin saving once when the end event was missed
- [x] [정상] `runOnce` — should retry after 1 2 4 and 8 minutes and publish once when storage recovers before the fifth attempt
- [x] [정상] `ended` — should retain end time title category and tags when channel metadata changes during and after the broadcast
- [x] [정상] `detail` — should allow only the owner to play a private READY replay when the broadcast used REVIEW
- [x] [정상] `VideoPage` — should renew the link once and resume at the previous position when playback expires
- [x] [정상] `process` — should preserve the longest segment start time before source cleanup and mark partial when several recordings exist

### 경계

테스트 12–23

- [x] [경계] `runOnce` — should leave one video row and one object when two end signals race with both workers
- [x] [경계] `runOnce` — should reject a second claim at 299 seconds and resume at 300 with one object when the worker dies during remux or after upload
- [x] [경계] `runOnce` — should discard stale results and retain the new final file when the expired worker returns after takeover
- [x] [경계] `runOnce` — should keep the claim past five minutes when a running worker renews every minute
- [x] [경계] `runOnce` — should allow recovery after four crashes and stop at FAILED after five when every attempt dies
- [x] [경계] `reconcile` — should keep recording at 1799 seconds and stop only recording at 1800 when size stays below the limit
- [x] [경계] `reconcile` — should keep recording at 1499999999 bytes and stop only recording at 1500000000 when time stays below the limit
- [x] [경계] `process` — should cap playback at 1800 seconds and 1500000000 bytes and show 방송의 일부만 저장되었습니다 when either limit is crossed between rounds
- [x] [경계] `reconcile` — should leave the new path recording and keep distinct broadcast ids when the previous stream stops late after reconnect
- [x] [경계] `process` — should remove the row and folder at 59 seconds and publish at 60 when remux duration straddles one minute
- [x] [경계] `process` — should wait at nine seconds and start at ten when a broadcast has just ended
- [x] [경계] `process` — should keep the full label at a twenty second gap and mark partial at twenty one when recording began late

### 예외

테스트 24–33

- [x] [예외] `started` — should create no row or file and preserve live viewing when setting is NONE or null or demo or storage configuration is missing
- [x] [예외] `runOnce` — should hide the FAILED video with STORE_FAILED when the fifth upload fails
- [x] [예외] `detail` — should return 404 VIDEO_NOT_FOUND and show 볼 수 없는 동영상입니다 when the video is missing private processing recording or failed for a visitor
- [x] [예외] `VideoPage` — should show the unavailable message on 404 or the cause and 다시 시도 without looping when renewal or renewed playback fails
- [x] [예외] `VideoStore` — should omit signed URLs from both app and nginx logs when playback and storage requests succeed or fail
- [x] [예외] `process` — should fail with NO_RECORDING without retry when no source exists
- [x] [예외] `process` — should publish with a placeholder when thumbnail extraction fails
- [x] [예외] `process` — should withhold READY and preserve retry input when stored length differs from the final file
- [x] [예외] `started` — should preserve live viewing chat and donations when recording setup fails
- [x] [예외] `channel` — should reject negative offset with 400 and return the first public page at zero when offset is supplied

### 검증 후 추가

- [x] [경계] `claim` — should grant exactly one claim and increment attempts once when both workers select the same due row before either update (AC 2)
- [x] [예외] `started` — should preserve live viewing without recording paths or video rows when the real store is built with empty settings (AC 4)
- [x] [경계] `process` — should publish a partial playable object of at most 1500000000 bytes when a valid recording below 1800 seconds exceeds the byte limit between rounds (AC 5)
- [x] [경계] `ended` — should retain the new recording when the new stream replaces the path between the previous ownership read and stop request (AC 6)
- [x] [경계] `claim` — should reject a claim one second before and allow it exactly at each retry deadline of 1, 2, 4 and 8 minutes (AC 8)

### 리뷰 후 추가

- [x] [경계] `onUnavailable` — should reject chat as BROADCAST_ENDED when a latch blocks the recording path lookup after the broadcast end commits and a viewer sends before release
- [x] [예외] `process` — should publish the longest valid segment as partial with its own start time when a MediaMTX restart leaves an empty mp4 beside a two minute recording
- [x] [경계] `VideoPage` — should preserve playback at ninety seconds when onlineManager switches offline then online without a media error and the reconnect fetch settles
- [x] [경계] `VideoPage` — should renew again at ninety seconds when playback recovers after an expiry at twenty seconds then advances and the second signed link expires after another hour
- [x] [경계] `ChannelVideos` — should show each video once when a new replay is published after the first twenty load and the next offset returns the previous last item again

- [x] [경계] `runOnce` — should retain the chosen filename time and separate recording start and stop times when resuming during remux after rename after source removal or after upload

### 재리뷰 후 추가

- [x] [예외] `process` — should preserve both sources and the video for retry when a probe stub exits with code 137 only for the valid 120 second segment alongside a valid 20 second segment
- [x] [경계] `VideoPage` — should renew again at thirty seconds when the first expiry occurs at ninety seconds and the paused replacement seeks to twenty before playback resumes to thirty and another expiry is triggered after one hour

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `runOnce` — should retain the chosen filename time and separate recording start and stop times when resuming during remux after rename after source removal or after upload | ReplayProcessor.java:95–103, VideoMapper.xml:18–36,79–80 | #193 |
| [경계] claim — should grant exactly one claim and increment attempts once when both workers select the same due row before either update (AC 2) | VideoMapper.xml:46–57 | #193 |
| [예외] `started` — should preserve live viewing without recording paths or video rows when the real store is built with empty settings (AC 4) | S3VideoStore.java:29–52, RecordingService.java:50–51 | #193 |
| [경계] `process` — should publish a partial playable object of at most 1500000000 bytes when a valid recording below 1800 seconds exceeds the byte limit between rounds (AC 5) | ReplayProcessor.java:123–139 | #193 |
| [경계] `claim` — should reject a claim one second before and allow it exactly at each retry deadline of 1, 2, 4 and 8 minutes (AC 8) | VideoMapper.xml:46–57, VideoWorker.java:33–39 | #193 |

## 기대값이 바뀌는 기존 테스트

없음

## 준비 코드만 바뀌는 기존 테스트

방송 이벤트 발행기를 생성자에 추가하는 경우 다음 테스트에 발행기 대역을 넣는다. 단언은 유지한다.

- broadcast/BroadcastIntegrationTest.java:238,248,361,381,635,637
- broadcast/BroadcastServiceTest.java:48,171
- broadcast/ThumbnailRoundTest.java:151
- broadcast/ViewerCountIntegrationTest.java:606,643

## AC 대조

AC는 GitHub 순서다. 테스트 번호는 위 체크박스의 문서 순서(1부터)다. AC의 예시값은 그대로 재현한다. 시간은 제어 가능한 시계로, 경합은 두 실행이 같은 지점에 도달했는지 확인한 뒤 검증한다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. Given 전체 스택에서 자동 공개인 채널이 2분 방송했다, When 방송을 끝낸다, Then 5분 안에 채널 페이지 "이 채널의 동영상"에 제목·길이·태그·대표 이미지가 보이고, 비로그인으로 눌러 재생하며, 아직 받지 않은 뒷부분으로 바로 옮길 수 있다 | 테스트 + 수동 확인 | 1, 2, 3, 4, 33 · 실제 브라우저 재생은 아래 ‘로컬 재생 확인’ |
| 2. Given 진행 중 방송, When 종료 신호가 두 번 오고 앱 두 대가 함께 저장 작업을 돈다, Then `video` 행과 저장소 객체는 하나다 | 테스트 | 12 |
| 3. Given 앱이 다시 담는 중이거나 올린 직후 죽었다, When 선점이 만료된 뒤(5분) 다른 앱이 회차를 돈다, Then 저장을 끝내고 객체는 하나이며, 먼저 하던 앱이 늦게 낸 결과는 버려진다. 어디서 죽었든 `recorded_from`은 고른 녹화 파일 이름의 시각이다. 저장할 때마다 앱이 죽는 영상은 5번에서 `FAILED`로 멈춘다 | 테스트 | 13, 14, 15, 16, 44 |
| 4. Given 다시보기 설정이 `NONE`인 채널, 데모 채널, 저장소 설정이 비어 있는 앱, When 방송을 시작하고 끝낸다, Then 녹화 파일과 `video` 행이 생기지 않고 방송과 시청은 그대로 된다 | 테스트 | 24 |
| 5. Given 녹화를 켠 지 30분이 지났거나 파일이 1.5GB에 닿은 방송, When 10초 회차가 돈다, Then 녹화만 꺼지고 송출과 시청은 이어진다. 만든 영상은 30분·1.5GB를 넘지 않고 "방송의 일부만 저장되었습니다"가 보인다 | 테스트 | 17, 18, 19 |
| 6. Given 시작 이벤트를 놓쳤거나 방송 중에 MediaMTX가 다시 떠 녹화 설정이 사라졌다, When 10초 회차가 돈다, Then 녹화가 켜진다. 종료 이벤트를 놓친 방송도 회차가 저장을 시작한다. 같은 채널이 끝내고 바로 다시 시작했으면 앞 방송의 끄기가 새 방송의 녹화를 끄지 않는다 | 테스트 | 5, 6, 20 |
| 7. Given 녹화 길이가 59초인 방송과 60초인 방송, When 저장 작업이 돈다, Then 앞의 것은 녹화 폴더와 행이 지워지고 뒤의 것은 다시보기가 된다 | 테스트 | 21 |
| 8. Given 저장소에 닿지 못한다, When 저장 작업이 돈다, Then 1·2·4·8분 뒤 다시 하고, 그 사이 저장소가 돌아오면 다시보기가 하나 생긴다. 5번 실패하면 `FAILED`이고 시청자에게 보이지 않는다 | 테스트 | 7, 25 |
| 9. Given 방송 중에 제목·카테고리·태그를 바꿨다, When 방송이 끝나 종료 이벤트가 처리된 뒤 채널의 값을 또 바꾼다, Then 다시보기에는 방송이 끝날 때의 값이 남는다 | 테스트 | 8 |
| 10. Given 없는 동영상, 비공개, 저장 중, 저장 실패인 동영상, When 다른 사람이 연다, Then 모두 404 `VIDEO_NOT_FOUND`이고 화면에 "볼 수 없는 동영상입니다"가 보인다. 채널 주인은 저장이 끝난 자기 비공개 동영상을 본다 | 테스트 | 9, 26 |
| 11. Given 보고 있는 동영상의 서명 주소가 만료됐다, When 재생이 막힌다, Then 새 주소를 받아 보던 곳부터 이어진다. 저장소가 멈춰 있으면 이유와 "다시 시도"가 보인다. 앱 로그와 nginx 접속 기록에 서명 주소가 남지 않는다 | 테스트 | 10, 27, 28 |

**커버리지:** AC 11개 / 시나리오 33개 / 미커버 0개 / 테스트 아닌 확인 1개 (설계 기준, 실행 전)

## 로컬 재생 확인

화면 단위 테스트는 미디어 이벤트를 대신 발생시키므로 실제 디코딩과 재생 진행은 로컬 전체 스택에서 확인한다. 2분 송출 종료 시각을 기록하고 5분 안에 익명 창에서 채널 카드와 메타데이터를 확인한다. 재생 중 아직 받지 않은 뒷부분으로 이동해 부분 응답(206)과 재생 시각 증가를 확인한다. 영상 ID와 시각, 결과만 남기고 서명 주소는 제외한다.

결과: 통과. 2026-12-27 UTC 18:07:40–18:09:40 격리한 로컬 Compose 환경(앱 2대, SeaweedFS 4.59)에서 ffmpeg로 2분 송출했다. 18:09:54.997에 채널 2의 영상 1이 공개됐다. 송출 종료 직후 검증 스크립트의 유휴 연결이 끊겨 새 연결로 목록과 공개 시각을 확인했다. 익명 채널 카드에서 Video replay 193, 01:57, Replay·Video193을 확인했고 대표 이미지가 200이었다. 카드를 눌러 실제 재생하고 14.12초에서 104.97초로 옮겨 107.16초까지 재생되는 것을 확인했다. 별도 마지막 1024바이트 요청은 206과 1024바이트를 반환했다. 앱 두 대와 nginx 로그에서 서명 매개변수 노출 0건.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 손상된 파일 공개 | 시나리오 | [예외] `process` — should withhold READY and preserve retry input when stored length differs from the final file |
| 녹화 장애가 방송에 전파 | 시나리오 | [예외] `started` — should preserve live viewing chat and donations when recording setup fails |
| 일부 녹화와 원본 누락 오판 | 시나리오 | [정상] `process` — should preserve the longest segment start time before source cleanup and mark partial when several recordings exist<br>[경계] `process` — should keep the full label at a twenty second gap and mark partial at twenty one when recording began late<br>[예외] `process` — should fail with NO_RECORDING without retry when no source exists |
| 종료 직후 열린 파일 읽기 | 시나리오 | [경계] `process` — should wait at nine seconds and start at ten when a broadcast has just ended |
| 이미지 실패로 영상 소실 | 시나리오 | [예외] `process` — should publish with a placeholder when thumbnail extraction fails |

위 위험은 AC에 보강할 항목이다. 근거는 PRD와 사양 12절이다.

## 로컬 저장소 선택

SeaweedFS 4.59 mini, AWS SDK 2.61.7, 로컬 임시 버킷. PowerShell 옵션 인용과 준비 대기 후 통과했다. 256MiB 제한에서 요청 후 78.81MiB, 6바이트 PUT·HEAD·목록 1개·삭제 후 0개, 서명 GET bytes=1-2 → 206과 정확한 본문, CORS OPTIONS·서명 PUT 200, 동일 주소 조건부 재전송 412, 비서명 GET 403. RustFS는 시험하지 않았다.

## Red 기록

- 백엔드 Gradle 종료 1. VideoIntegrationTest 28개 모두 실패. 4·5·9는 미구현 예외, 그 외 25개는 방송 시작 때 녹화 이벤트가 전달되지 않아 검증에 실패했다.
- 프론트 Vitest 종료 1. VideoPage.test.tsx 5개 모두 실패. 1·2·10·27은 미구현 예외, 3은 예시 목록에 실제 영상1이 없다.
- check-scenarios: 시나리오 33 · 더한 테스트 33 · 시나리오에만 0 · 테스트에만 0 · 개수 불일치 0.

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
VideoIntegrationTest의 세션 저장소를 실제 빈의 제네릭 타입으로 주입하도록 수정했다. 수정 전 28개 모두 UnsatisfiedDependencyException, 수정 뒤 위와 같이 실패했다.

## Green 기록

### 테스트와 확인

- 백엔드 video·broadcast·common 493개 통과(건너뜀 0, VideoIntegrationTest 28개 포함). 프론트 pages·components·api 68개 파일 762개 통과(VideoPage 5개 포함). TypeScript 통과. oxlint 종료 0, 기존 MyPointsPage.tsx:148,159 경고 두 건. coverage 명령은 비어 있어 실행하지 않았다.
- 1차 컴파일 실패: AWS SDK 2.61.7에 RetryStrategy.none()이 없어 StandardRetryStrategy의 maxAttempts(1)을 썼다. 2차 25/28 통과, 저장 재시도 3개 실패: Oracle ORA-17004로 실패 사유 null에 jdbcType=VARCHAR를 지정했다. 3차 28/28 통과 후 관련 패키지 전체 재검증 통과.
- Docker compose config, MediaMTX 1.21.4 설정 추가·수정·삭제, 실제 ffmpeg 재포장 및 1800초 자르기, SDK 업로드와 서명 재생은 검증했다. 1.5GB 경계는 희소 파일로 녹화 중단을 확인했다. 실제 1.5GB 송출·여섯 방송 동시 녹화는 확인 안 함.
- 미디어 변환은 기존 ffmpeg·ffprobe를 이용한다. 저장소는 직접 서명 구현을 피하고 VD4의 AWS SDK를 썼다. 설정 누락 시 녹화하지 않는다. 채팅 조회와 한도는 이 이슈에 포함하지 않는다.

### 장치에 기대는 테스트

- should leave one video row and one object when two end signals race with both workers — V36__create_video.sql:36 uk_video_broadcast 유일 제약, VideoMapper.xml:57 acquire의 due 조건.
- should reject a second claim at 299 seconds and resume at 300 with one object when the worker dies during remux or after upload — VideoMapper.xml:48 선점 만료 조건.
- should discard stale results and retain the new final file when the expired worker returns after takeover — VideoMapper.xml:74 job의 claim_token 조건.
- should keep the claim past five minutes when a running worker renews every minute — VideoMapper.xml:68 만료 갱신.
- should allow recovery after four crashes and stop at FAILED after five when every attempt dies — VideoMapper.xml:57 attempts 상한.

- should grant exactly one claim and increment attempts once when both workers select the same due row before either update (AC 2) — VideoMapper.xml:57 acquire의 due 조건.
- should retain the new recording when the new stream replaces the path between the previous ownership read and stop request (AC 6) — RecordingService.java:99 잠금 안의 경로 재확인.

### 인덱스 확인

별도 Oracle Free 23.26.4, 영상 50,000행(채널 100개, 저장 대기 8행). DBMS_STATS 갱신 후 각 인덱스 전·후로 같은 조건을 6회씩 실행했다. 첫 회 제외 5회 V$SQL elapsed_time 차이 중위값, DBMS_XPLAN.DISPLAY_CURSOR ALLSTATS LAST의 최하위 노드 A-Rows. 실행 계획 원본은 작업 폴더 backend/build/probe/plans2.log다.

| 조건 | 전 → 후 | 시간(μs) | 출력 행 |
| --- | --- | --- | --- |
| 채널 3 공개 최신순 21개 | TABLE ACCESS FULL → INDEX RANGE SCAN DESCENDING IX_VIDEO_CHANNEL | 1526 → 184 | 499 → 21 |
| 공개 최신순 21개 | TABLE ACCESS FULL → INDEX RANGE SCAN DESCENDING IX_VIDEO_PUBLIC | 4328 → 162 | 49992 → 21 |
| 저장할 첫 행 | TABLE ACCESS FULL → INDEX RANGE SCAN IX_VIDEO_WORK | 2678 → 120 | 8 → 8 |

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

아래 T는 `backend/src/test/java/com/livestream/video/VideoIntegrationTest.java`, F는 `frontend/src/pages/VideoPage.test.tsx`다. 테스트 이름은 Java 메서드명 또는 위 시나리오 번호로 표시한다.

### AC 1 — Given 자동 공개 2분 방송, When 종료, Then 5분 내 목록·익명 재생·탐색

✅ 충족
- 테스트 ✅ 1–4, 33(F:51,64,106, T:636 range, 618 offset). 카드 링크와 상세 화면 정보, 공개 목록, 서명 요청의 206과 해당 바이트를 확인한다.
- 구현은 VideoMapper.xml:102–119, ChannelVideos.tsx:15,37, VideoCard.tsx:23,38, VideoPage.tsx:45–69, S3VideoStore.java:76–85에서 확인했다.
- 수동 확인 ✅ 이 문서 137–139행. 종료 14.997초 뒤 공개, 제목·01:57·두 태그·이미지 200, 익명 재생 14.12→104.97→107.16초, 별도 끝부분 206을 기록했다. 브라우저 재실행 없이 기록으로 판정했다.

### AC 2 — Given 방송 중, When 중복 종료와 두 작업자 경합, Then 행과 객체 각 하나

⚠️ 부분 충족
- 테스트 concurrent(T:365–395)는 행 하나, READY, 같은 키로 PUT 한 번, 양수 크기와 중복 삽입 거절을 검사한다.
- 구현은 V36__create_video.sql:36과 VideoMapper.xml:46–57. 두 실행은 작업 시작 직전에만 만난다. 같은 행을 둘 다 조회한 뒤 UPDATE하는 순서가 보장되지 않고 두 번 선점해도 후속 소유권 검사로 PUT은 한 번일 수 있다.
- 아래 변이 1은 실패했지만 2는 BUILD SUCCESSFUL이었다. 잘못된 중복 선점을 검출하지 못했다.

### AC 3 — Given 작업 중 사망, When 5분 경과, Then 인계·늦은 결과 폐기·5회 중단

✅ 충족
- takeover, late, heartbeat, crashLimit(T:398–461). 업로드 전후 299초 거절과 300초 인계, 같은 키의 객체, 이전 작업자의 파일·토큰 변경 및 업로드 차단, 매분 갱신과 5번째 만료 후 FAILED를 확인한다.
- VideoWorker.java:26–62, VideoMapper.xml:46–99, ReplayProcessor.java:39–45,70–82,100–111에서 선점·갱신·파일 교체와 완료 전 소유권 검사를 확인했다. 변이 3–6 모두 검출했다.

### AC 4 — Given NONE·데모·저장소 미설정, When 방송 시작과 종료, Then 녹화 없이 시청 유지

⚠️ 부분 충족
- exclusions(T:211–232)는 실제 NONE과 데모에서 live 응답, 녹화 경로·폴더·행 부재를 검사한다. 미설정 분기는 T:90–94에서 설정을 채우고 T:224에서 configured()만 false로 대체한다.
- BroadcastMapper.xml:7–8, RecordingService.java:50–51,68–69,89–90은 제외한다. 빈 값 감지는 S3VideoStore.java:29–36,51–52에 있으나 아래 설정 검색에서 실제 빈 값을 전달한 검증은 확인되지 않았다.

### AC 5 — Given 30분 또는 1.5GB, When 회차 실행, Then 녹화만 중단하고 제한된 영상과 안내 표시

⚠️ 부분 충족
- duration, bytes, verifyStop(T:280–309)는 1799/1800초와 1499999999/1500000000바이트에서 경로 제거와 live 응답을 검사한다. F:61은 안내 문구를 확인한다.
- RecordingService.java:116–135, ReplayProcessor.java:84–86,123–139, VideoPage.tsx:62에 제한과 표시가 있다. Get-Content로 확인한 cap(T:498–506)의 유일한 입력은 64×64 단색 1801초(T:168–175)다. 크기 테스트의 빈 파일은 저장하지 않는다. 용량 초과 영상을 줄여 공개하는 경로는 검증되지 않았다.

### AC 6 — Given 누락·재기동·재연결, When 회차 또는 이전 종료 실행, Then 복구하고 새 녹화 유지

❌ 미충족
- recover, recoverEnd, reconnect(T:253–276,312–321)는 복구와 새 방송 시작 후 이전 종료를 순차 실행한다. VideoScheduler.java:34–40 및 RecordingService.java:88–125에서 회차 복구를 확인했다.
- Get-Content 결과 RecordingService.java:81–85는 경로 조회 후 별도 호출로 삭제한다. 이전 방송 경로를 읽은 직후 새 방송이 같은 채널 경로를 교체하면(MediaMtxClient.java:138–145) 이전 작업은 채널 번호만으로 새 설정을 삭제한다(148–150). 다음 회차 복구까지 새 녹화가 끊길 수 있다. 코드에서 확인한 실행 순서로 실제 경합 재현은 하지 않았다.

### AC 7 — Given 59초와 60초, When 저장, Then 짧은 영상 삭제와 60초 공개

✅ 충족
- minLength(T:509–519)는 59초의 행·폴더 부재와 60초 READY·길이를 확인한다. offset(T:618–629)은 60초 공개 목록을 확인한다.
- ReplayProcessor.java:84–94,110–112 및 VideoMapper.xml:83–90,98–100이 실제 길이로 나눈다.

### AC 8 — Given 저장소 장애, When 재시도, Then 1·2·4·8분 대기와 복구 또는 5회 실패 후 비노출

⚠️ 부분 충족
- retry, exhausted(T:347–363,464–476)는 네 예약 시각, 정시 실행, 복구 후 행 하나, 5회 실패와 목록 제외를 확인한다.
- VideoWorker.java:33–39와 VideoMapper.xml:46–57,92–96이 예약과 선점을 처리한다. Get-Content 결과 T:353–360은 시계를 매번 정시까지 바로 옮긴다. 예약 직전 선점 거부는 검사하지 않는다. T:522–527의 9/10초는 첫 저장 대기만 다룬다.

### AC 9 — Given 방송 중 메타데이터 변경, When 종료 후 재변경, Then 종료 값 유지

✅ 충족
- snapshot(T:328–340)은 방송 중과 종료 후 값을 달리하고 중복 종료 후 제목·카테고리·태그가 종료 값인지 검사한다.
- RecordingService.java:68–78, VideoMapper.xml:28–44는 RECORDING 상태에서 전환된 경우에만 태그를 재복사한다.

### AC 10 — Given 비공개·없는 영상·미완료·실패, When 타인 조회, Then 동일한 404와 소유자 예외

✅ 충족
- privateVideo, hidden(T:587–611), F:92–102에서 소유자 재생 주소, 타인과 익명의 404 코드, 화면 문구를 확인한다.
- VideoMapper.xml:111–119, VideoQueryService.java:27–28, VideoPage.tsx:28에서 READY와 소유권 필터 및 오류 표시를 확인했다.

### AC 11 — Given 서명 만료, When 재생 오류, Then 위치 복원·재시도 안내·서명 비기록

✅ 충족
- F:75–102에서 새 주소로 37초 복원, 반복 오류 시 자동 요청 중단, 원인과 재시도 버튼을 확인한다. redaction(T:656–669)은 앱 로그와 nginx 설정을 확인한다. 이 문서 139행에 실제 로그 노출 0건도 기록됐다.
- VideoPage.tsx:28–60, S3VideoStore.java:76–85, nginx.conf:7–11,55에서 주소 재발급, 재생 오류 처리 및 로그 형식을 확인했다.

### 요약

AC 11개 중 — ✅ 6 / ⚠️ 4 / ❌ 1

### 추가 시나리오 제안

- [ ] [경계] `claim` — should grant exactly one claim and increment attempts once when both workers select the same due row before either update (AC 2)
- [ ] [예외] `started` — should preserve live viewing without recording paths or video rows when the real store is built with empty settings (AC 4)
- [ ] [경계] `process` — should publish a partial playable object of at most 1500000000 bytes when a valid recording below 1800 seconds exceeds the byte limit between rounds (AC 5)
- [ ] [경계] `ended` — should retain the new recording when the new stream replaces the path between the previous ownership read and stop request (AC 6)
- [ ] [경계] `claim` — should reject a claim one second before and allow it exactly at each retry deadline of 1, 2, 4 and 8 minutes (AC 8)

### 가짜 테스트 목록

발견하지 않았다. 위 부분 충족 테스트는 일부 조건을 실제로 검증한다.

### 실행한 명령 목록

작업 루트는 C:/live-streaming-project/.claude/worktrees/video-batch. 파일 읽기는 Get-Content -Encoding UTF8을 사용했다.

1. Get-Content -Raw -Encoding UTF8 C:/tdd-harness/agents/ac-verifier.md → 검증 절차 확인.
2. git status -sb, Get-Date -Format yyyy-MM-dd, rg -n '^## ' 시나리오, rg -n '②|^### 6' test-scenarios/SKILL.md, git diff --name-only main...HEAD → 시나리오만 수정 중, 경계 기준과 파일 파악.
3. Get-Content 순서대로 issue-193.md 115–140, T 1–315와 316–584, VideoMapper.xml, VideoWorker.java, V36__create_video.sql, TestcontainersConfiguration.java → AC 대조, 변이 위치와 실행별 스키마 확인.
4. Get-Command ffmpeg, git diff --name-only main...HEAD → 실행 파일과 F 확인.
5. backend에서 JDK 21로 gradlew.bat processResources → 성공. 공통 SQL 경로를 통과하므로 변이는 개별 실행했다. build/resources/main 복사본만 바꾸고 매번 원복했다. 아래 각 행은 gradlew.bat test -x processResources --tests 'VideoIntegrationTest*' 실행 순서와 사전 예상, 실제 출력이다.

| 변이 | 실패 예상 | 결과 |
|---|---|---|
| 1. V36 36행 유일 제약 제거 | concurrent | 28 tests completed, 1 failed (concurrent) |
| 2. XML 57행 acquire의 due 제거 | concurrent | BUILD SUCCESSFUL, exit=0 |
| 3. XML 48행 만료 조건 제거 | takeover, heartbeat | 28 tests completed, 2 failed (예상 일치) |
| 4. XML 74행 job 토큰 제거 | late | 28 tests completed, 1 failed (late) |
| 5. XML 68행 만료 시각 유지 | heartbeat | 28 tests completed, 1 failed (heartbeat) |
| 6. XML 57행 attempts 상한 제거 | crashLimit | 28 tests completed, 1 failed (crashLimit) |

6. git diff --stat → 시나리오만 변경. gradlew.bat test --tests 'VideoIntegrationTest*' → 원복 후 BUILD SUCCESSFUL.
7. Get-Content 순서대로 T 585–끝, ReplayProcessor.java, RecordingService.java, F, VideoPage.tsx → 공개 범위·미디어·재생 단언 및 구현 확인.
8. rg -n으로 MediaMtxClient, video 패키지, broadcast 매퍼, nginx.conf, ChannelVideos와 VideoCard의 경로·설정·로그·카드 검색 → 채널별 삭제와 10초 회차 확인.
9. Get-Content S3VideoStore.java, MediaMtxClient.java 138–177 → 미설정 판별과 조회·삭제 분리 확인.
10. frontend에서 npx.cmd vitest run VideoPage.test.tsx → Tests 5 passed (5).
11. Get-Content issue-193.md 48–97 → 33개 이름 대조. rg -n 'configured\(|S3VideoStore|app.video.endpoint|next_attempt_at' backend/src/test/java/com/livestream → T:90,224,356,589 네 건. git status -sb → 시나리오만 수정 중.

## 검증 후 추가 Red 기록

Oracle·MediaMTX·SeaweedFS에서 VideoIntegrationTest 33개 중 1개 실패. 추가 5개 중 AC 6은 이전 종료가 녹화 경로를 읽은 뒤 다른 앱이 새 방송 경로를 설치한 것을 확인하고 래치를 풀었다. 2개 실행(종료 1, 새 시작 1)에서 새 경로 손실 1건, 0.154초. 실패 출력은 "33 tests completed, 1 failed", overlappingReconnect, VideoIntegrationTest.java:383 AssertionError였다. 기존 28개는 통과했다. 프론트 변경 없음. check-scenarios 38개 대조, 누락·이름 차이 0.

### 기존 구현으로 통과
AC 2·4·5·8은 위 기존 구현 표의 네 건이다. AC 5는 155초 80Mbps 영상의 실제 크기가 1,500,000,000바이트를 넘는지 확인하고 저장 뒤 100초 지점 디코딩까지 통과했다.

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

## 검증 후 추가 Green 기록

- 채널 경로의 생성·교체·삭제를 같은 공유 볼륨 파일 잠금 아래로 모았다. 대기 중 달라진 경로는 지우지 않는다. 앱들이 같은 호스트의 recordings 볼륨을 공유하는 VD1 조건에서만 유효하다. Java FileChannel과 같은 JVM의 ReentrantLock을 함께 사용해 앱 간 잠금과 프로세스 내 중복 잠금을 구분했다. 채널 수만큼 잠금 파일을 만들지 않도록 32개로 나눴다.
- 같은 실제 DB·MediaMTX 환경에서 종료 1건과 새 시작 1건이 겹쳤을 때 새 녹화 경로 손실 1건(0.154초) → 0건(0.172초). VideoIntegrationTest 33개 통과. 저장 경계 영상은 38.943초에 검증했다. 프론트 변경 없음. check-green-tests 통과. coverage 설정 없음.
- 추가 AC 대조: 2 → 34, 4 → 35, 5 → 36, 6 → 37, 8 → 38.

---

## AC 검증 (재검증 2026-12-28)

> `harness:ac-verifier` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

0480c40 기준. T는 backend/src/test/java/com/livestream/video/VideoIntegrationTest.java다. 추가 대조는 이 문서 350행을 따른다.

### AC 2 — 진행 중 방송에 종료 신호 두 번과 저장 작업 두 개가 겹쳐도 행과 객체는 하나다

✅ 충족
- 테스트: T:479–497 concurrent, T:405–428 sameCandidate (#34).
- 구현: V36__create_video.sql:36, VideoMapper.xml:28–35,46–57, VideoWorker.java:49–56, ReplayProcessor.java:105–110.
- 종료와 작업을 각각 두 번 경합시킨 뒤 READY 한 행, 같은 키로 업로드 한 번, 실제 객체 크기 양수와 중복 삽입 거절을 확인한다. 두 조회가 같은 ID를 반환할 때까지 갱신을 막은 뒤 DB와 일치하는 토큰 하나와 시도 횟수 1을 단언한다. 첫 검증 319행에서 유일 제약 제거를 검출했다. 당시 놓친 선점 조건 제거를 이번에 #34가 검출했다.

### AC 4 — NONE·데모·저장소 미설정 상태로 방송을 시작하고 끝내면 녹화 없이 시청할 수 있다

✅ 충족
- 테스트: T:210–259 exclusions, missingSettings (#35).
- 구현: BroadcastMapper.xml:7–8, VideoMapper.xml:5–9,18–23, S3VideoStore.java:29–36,51–53, RecordingService.java:58–59,75–76,122–123.
- 데모는 NONE으로 저장되고 녹화 대상에서 제외된다. 빈 설정으로 실제 저장소와 녹화 서비스를 구성해 시작을 위임하고 종료 처리도 호출한다. 채널 조회 200과 live=true, MediaMTX 녹화 경로 없음, 종료 후 폴더 없음과 0행을 확인한다. 시청 확인 범위는 라이브 상태 API다.

### AC 5 — 30분 또는 1.5GB에 도달한 뒤 회차가 녹화만 끄고 제한 이내의 영상과 부분 저장 안내를 제공한다

✅ 충족
- 테스트: T:306–336 duration·bytes, T:583–610 byteLimit (#36), T:628–637 cap, VideoPage.test.tsx:50–62.
- 구현: VideoScheduler.java:34–36, RecordingService.java:147–165, ReplayProcessor.java:21–22,84–86,105–110,123–139, VideoPage.tsx:62.
- 1799/1800초와 1499999999/1500000000바이트에서 경로 유지와 제거를 구분하며 live=true가 남는다. 1801초 입력과 별개로 155초짜리 실제 한도 초과 MP4를 저장해 READY, 부분 저장 표시, 60–154초, 저장 객체 1–1500000000바이트와 100초 지점 ffmpeg 실행 성공을 본다. 화면에서 “방송의 일부만 저장되었습니다”를 확인한다.

### AC 6 — 시작·종료 유실과 설정 소실은 회차가 복구하고 직전 방송의 종료는 새 녹화를 보존한다

✅ 충족
- 테스트: T:279–304 recover·recoverEnd, T:338–349 reconnect, T:354–385 overlappingReconnect (#37).
- 구현: VideoScheduler.java:34–36, RecordingService.java:75–118,121–155.
- 시작 누락과 실제 경로 삭제 후 녹화 경로 복구, 종료 누락 후 두 회차에도 PROCESSING 한 행을 확인한다. 이전 경로 조회를 멈추고 다른 서비스에서 새 방송 경로를 설치한 뒤 종료를 재개한다. 경로 변경을 같은 잠금 아래 재확인하여 삭제 요청이 없고 새 경로가 남는다. 잠금 안 재확인을 제거하면 #37이 실패했다.

### AC 8 — 저장소 장애 시 1·2·4·8분 뒤 재시도하고 복구 시 하나를 공개하며 다섯 번 실패하면 숨긴다

✅ 충족
- 테스트: T:430–465 retryDeadlines (#38)·retry, T:565–578 exhausted.
- 구현: VideoWorker.java:26–39,49–56, VideoMapper.xml:46–57,83–97,111–119.
- 각 기한 1초 전 선점 거절과 시도 횟수 불변, 정확한 기한에 다음 시도를 확인한다. 네 번 실패 후 실제 저장은 READY 한 행, 다섯 번째도 실패하면 FAILED와 STORE_FAILED, 공개 목록은 빈 배열이다.

### 요약

AC 5개 중 — ✅ 5 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음.

### 실행한 명령 목록

1. Get-Content ac-verifier.md, git status -sb, git show --stat -1, Get-Date, rg -n issue-193.md → 작업 트리와 0480c40, 이전 결과 위치 확인.
2. Get-Content test-scenarios/SKILL.md | Select-String '②', Get-Content issue-193.md 128–147,315–350 → 인접 경계 규칙, 대조표와 이전 변이 및 33건 Green 기록 확인.
3. git ls-files와 Get-Content로 RecordingService.java, VideoMapper.xml, T 85–390 및 405–711 확인 → 보호 조건과 실제 테스트 단언 대조.
4. Get-ChildItem backend/build, rg -n backend/build.gradle.kts, git status -sb → 복사본 실행 경로 확인.
5. backend에서 Copy-Item src/main build/tmp/ac193recheck -Recurse -Force 후 복사본의 acquire due 제거 → sameCandidate 실패 예상, 종료 시 잠금 안 경로 재확인 제거 → overlappingReconnect 실패 예상. 두 테스트의 변이 지점이 겹치지 않아 묶었다.
6. JDK 21로 gradlew.bat -I build/tmp/ac193recheck/change.gradle test --tests '*VideoIntegrationTest$RunOnce.sameCandidate' --tests '*VideoIntegrationTest$Ended.overlappingReconnect' → 2 tests completed, 2 failed. T:425와 T:383에서 각각 예상대로 실패했다.
7. Copy-Item으로 복사본 원복, git diff --stat → 출력 없음. 같은 두 테스트를 gradlew.bat test로 원본에서 실행 → BUILD SUCCESSFUL. Get-ChildItem 및 Get-Content 결과 XML 두 건 모두 failures=0. 다른 테스트는 이번에 다시 실행하지 않았다.
8. Get-Content ReplayProcessor.java 25–175, VideoWorker.java, rg -n backend/src/main 및 frontend/src, git status -sb → 상한과 재시도, 10초 회차와 안내 문구 확인. 추적 파일 변경 없음.
9. Get-Content S3VideoStore.java 20–56, VideoPage.test.tsx 35–63 → 빈 설정과 화면 문구 단언 확인.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ video·video_tag, channel·broadcast 설정, 승인된 recorded_from·processing_base_at — backend/src/main/resources/db/migration/V36__create_video.sql
- ✅ 채널별 목록 GET /api/channels/{channelId}/videos?offset=, 상세 GET /api/videos/{videoId} — VideoController.java, VideoPage.java, VideoItem.java, VideoDetail.java
- ✅ 비로그인 조회와 VIDEO_NOT_FOUND — SecurityConfig.java, ErrorCode.java
- ✅ 방송 시작·종료 알림, 설정 복사, 녹화 경로 제어와 승인된 %s-%f — BroadcastService.java, BroadcastMapper.xml, MediaMtxClient.java
- ✅ 10초 대조의 Redis 잠금과 해제, 채널 경로 교체 시 recordings 볼륨의 파일 잠금 — VideoScheduler.java, RecordingService.java
- ✅ 설정과 videos/{22자}.mp4 저장 — application.yml, S3VideoStore.java
- ✅ 채널 목록·카드·동영상 화면 경로 — ChannelPage.tsx, ChannelVideos.tsx, VideoCard.tsx, router.tsx
- ✅ 저장소·볼륨·이미지 경로·의존성 관련 파일 변경 여부 — compose.yml, .env.example, backend/Dockerfile, infra/mediamtx/mediamtx.yml, infra/nginx/nginx.conf, backend/build.gradle.kts, backend/gradle.lockfile
- ✅ 기존 테스트 수정 없음, 두 테스트 파일은 신규 — VideoIntegrationTest.java, VideoPage.test.tsx

멈춤 조건은 별도 절이 없어 conventions의 트래픽 경로와 장치에 대조했다. 채널 페이지의 추가 조회와 녹화 잠금은 이슈에서 정한 기능이다. 기존 채팅 전송 경로의 코드는 바뀌지 않았으나 방송 종료 순서가 미친 영향은 🔴 1에 적었다.

목록에 있으나 바뀌지 않음:
- BroadcastMapper.java, TestcontainersConfiguration.java

### 🔴 1 — 방송 종료 후 녹화 서버의 응답을 기다리는 동안에도 채팅이 전송된다
- 위치: `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:195-205`, `video/RecordingService.java:53-55,75-85,94-101`
- 상황: 방송 종료가 DB에 반영되고 녹화 설정 조회가 지연된다. 아직 연결된 시청자가 이때 보낸 채팅은 종료 안내 대신 다른 시청자에게 전달된다. 이미 집계가 끝난 뒤의 채팅이다.
- 근거: 새 동기 이벤트는 chat:live 삭제보다 먼저 실행되고 조회 두 번과 삭제까지 기다릴 수 있다. ChatService.java:36-38,100-102는 이 키가 있으면 방송 종료로 거절하지 않고 참여자를 추가하고 발행한다. Redis가 정상이어도 발생한다. 녹화 쪽 외부 호출을 기다리기 전에 기존 방송 종료 처리를 마쳐야 한다.
- 제안 시나리오: - [ ] [경계] `onUnavailable` — should reject chat as BROADCAST_ENDED when a latch blocks the recording path lookup after the broadcast end commits and a viewer sends before release

### 🔴 2 — 재기동 때 손상된 조각 하나가 정상 녹화까지 저장 실패로 만든다
- 위치: `backend/src/main/java/com/livestream/video/ReplayProcessor.java:53-68,155-165`, `VideoWorker.java:33-39`
- 상황: MediaMTX가 파일을 막 생성한 채 중단되어 빈 mp4가 남고, 재기동 후 같은 방송의 정상 녹화가 2분 더 쌓인다. 정상 구간을 일부 저장할 수 있는데도 다섯 번 모두 실패한다.
- 근거: 모든 원본을 차례로 읽으며 하나라도 ffprobe가 실패하면 최장 구간 선택 전체가 중단된다. 다음 회차도 같은 파일을 다시 읽는다. VD2의 최장 구간 선택은 읽을 수 있는 원본들로 해야 하며, 손상된 조각을 건너뛴 경우도 일부 저장 표시가 필요하다.
- 제안 시나리오: - [ ] [예외] `process` — should publish the longest valid segment as partial with its own start time when a MediaMTX restart leaves an empty mp4 beside a two minute recording

### 🔴 3 — 네트워크만 재연결돼도 재생 중인 영상이 처음으로 돌아간다
- 위치: `frontend/src/pages/VideoPage.tsx:17-26,45-59`
- 상황: 90초까지 보고 영상 버퍼가 남은 상태에서 잠깐 오프라인이 됐다가 복구된다. 영상 오류가 없었는데도 상세 조회가 다시 끝나면 영상이 0초에서 재생된다.
- 근거: main.tsx:9의 기본 QueryClient는 재연결 시 오래된 쿼리를 다시 요청한다. 이 화면은 창 포커스 재조회만 껐다. dataUpdatedAt이 바뀌면 video를 새로 만들고, 새 video는 오류 때만 저장하는 position의 초깃값 0으로 이동한다. 자동 재조회가 정상 플레이어를 교체하지 않도록 해야 한다.
- 제안 시나리오: - [ ] [경계] `VideoPage` — should preserve playback at ninety seconds when onlineManager switches offline then online without a media error and the reconnect fetch settles

### 🔴 4 — 한 번 복구한 뒤 다시 주소가 만료되면 갱신하지 않고 이전 위치로 되감는다
- 위치: `frontend/src/pages/VideoPage.tsx:33-36,51-59`
- 상황: 20초에서 첫 주소가 만료되어 갱신 후 정상 재생한다. 90초에서 오래 일시정지한 뒤 새 주소까지 만료되면 곧바로 저장소 장애가 표시된다. 다시 시도를 누르면 20초로 돌아간다.
- 근거: renewed는 수동 재시도에서만 초기화된다. 두 번째 오류에서는 현재 위치를 저장하기 전에 반환한다. 새 주소로 실제 재생이 진행된 경우에는 다음 장애에 다시 한 번 갱신할 수 있어야 한다. 새 주소도 즉시 실패하는 경우의 무한 재시도 차단은 유지해야 한다.
- 제안 시나리오: - [ ] [경계] `VideoPage` — should renew again at ninety seconds when playback recovers after an expiry at twenty seconds then advances and the second signed link expires after another hour

### 🔴 5 — 목록을 펼치는 사이 새 다시보기가 공개되면 같은 카드가 두 번 보인다
- 위치: `frontend/src/components/ChannelVideos.tsx:13-17,32-35`, `backend/src/main/resources/mapper/video/VideoMapper.xml:113-115`
- 상황: 최신순 21개 중 21번부터 2번까지 첫 묶음을 받고, 22번이 공개된 후 다음 묶음을 불러온다. offset 20의 결과는 2번과 1번이다. 화면에는 2번 카드가 연달아 두 번 나타난다.
- 근거: 묶음 사이에 순위가 변해도 pages를 그대로 flatMap하고 같은 id의 항목을 모두 그린다. 서버 offset은 받은 건수 기준으로 유지하면서 표시할 카드의 중복을 제거할 수 있다.
- 제안 시나리오: - [ ] [경계] `ChannelVideos` — should show each video once when a new replay is published after the first twenty load and the next offset returns the previous last item again

### 🟡 1 — 회원에 따라 달라지는 동영상 상세 조회 키에 회원 번호가 없다
- 위치: `frontend/src/pages/VideoPage.tsx:20-26`. conventions의 프론트 컨벤션은 회원별 조회 키에 회원 ID를 요구한다. 비공개 동영상 상세는 주인 여부에 따라 200과 404가 갈린다. 다른 탭에서 계정이 바뀌었음을 이 탭이 확인하면 조회도 해당 회원 기준으로 전환되도록 키를 구분한다. VD4가 허용한 기존 주소의 유효 시간 자체는 결함으로 보지 않았다.

### ⚪ 1 — 공개일의 시간대 기준이 분명하지 않다
- `frontend/src/components/VideoCard.tsx:21`, `frontend/src/pages/VideoPage.tsx:67`은 시각 문자열에서 앞 열 자리만 쓴다. 2026-12-27T16:00:00Z는 한국 시간 28일이지만 27일로 표시한다. 사양에 동영상 공개일의 시간대를 명시하지 않아 기록으로 남긴다.

### 요약
🔴 5 / 🟡 1 / ⚪ 1 · 범위 ❌ 0

### 판단하지 않은 것
- #194의 저장 한도·정리 회차와 #195의 nginx 목록 캐시·조회수·이어 보기는 후속 이슈다.
- srcGlobs 밖 인프라·의존성 파일은 변경 범위만 대조했다. 비밀값·취약점·로그 점검은 보안 리뷰에 맡긴다.
- 테스트 실행과 AC 판정은 앞 단계 소관이다. 제안한 재현 순서는 코드로 검토했으며 실행 검증하지 않았다.

### 실행한 명령 목록
- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 범위·기록 절차 확인
- `Get-Date -Format yyyy-MM-dd; git status --short --branch; git diff main...HEAD --stat` — 브랜치와 날짜, 변경 범위 확인. #193, 시나리오만 미커밋, 42개 파일
- `rg -n '^## ' docs/result/scenarios/issue-193.md` — 시나리오 절과 기존 리뷰 유무 확인. 첫 리뷰
- `rg -n '^##' docs/result/prd/video.md` — PRD 결정 위치 확인. VD1·2·4·5와 작은 결정
- `rg -n '^##' docs/conventions.md` — 컨벤션 절 위치 확인. 트래픽·백엔드·프론트·미디어
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 0 -First 47` — 승인 범위와 시그니처 확인. 녹화·저장·조회 흐름
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 114 -First 13` — 기존 기대값 확인. 변경 없음
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 153 -First 12` — 위험 확인. 조각 처리·방송 보호 포함
- `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 32 -First 61` — 녹화·작업 재개 기준 확인. 방송별 한 행과 최장 원본
- `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 114 -First 39` — 재생·파일 기준 확인. 한 번 갱신, 60초와 상한
- `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 196 -First 43` — API와 작은 결정 확인. 목록 20개와 서명 상세
- `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 4 -First 41` — 멈춤 조건과 계층 확인. 트래픽 경로·서비스·매퍼
- `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 77 -First 53` — 프론트 규칙 확인. 회원별 키 구분
- `git diff --diff-filter=M main...HEAD -- 'backend/src/test' 'frontend/src/**/*.test.*' 'frontend/e2e' ; git diff --diff-filter=M main...HEAD -- backend/src/main` — 기존 테스트와 백엔드 수정 대조. 기존 테스트 변경 없음, 종료 이벤트 순서 확인
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/RecordingService.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 녹화 동기 처리와 경로 교체 보호 확인. 파일 잠금 안에서 재확인
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/video/VideoMapper.xml | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 권한·선점·상태 전이·정렬 확인. 공개 또는 주인 조회, offset 사용
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/ReplayProcessor.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 최장 원본·완성본 확인. 조각 하나의 탐색 오류로 처리 중단
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoWorker.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 선점 갱신과 실패 확인. 다섯 번에서 종료
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoScheduler.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 예약 작업 확인. 대조 잠금과 앱별 저장
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/S3VideoStore.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 클라이언트 확인. 설정 누락 판별과 한 시간 서명
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/resources/db/migration/V36__create_video.sql | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 저장 구조와 제약 확인. 방송 유일 제약과 태그 표
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoMapper.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — SQL 연결 확인. 작업·결과·조회 매핑
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/Claim.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 선점 값 확인. id·토큰·만료
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/SignedUrl.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 주소 응답 확인. 만료 포함
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoChannel.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 채널 정보 확인. 프로필 포함
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoConfiguration.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 설정 바인딩 확인. UTC 시계
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoController.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 경로·캐시 확인. 상세 no-store
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoDetail.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 상세 응답 확인. 분류와 재생 주소
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoItem.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 항목 변환 확인. 태그 분리
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoKind.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 종류 확인. REPLAY·UPLOAD
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoPage.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 목록 응답 확인. items·hasMore
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoQueryService.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 조회 처리 확인. offset 음수 거절과 공개 범위
- `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/video/VideoStore.java | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 저장소 경계 확인. 업로드·크기·서명
- `git diff --diff-filter=M main...HEAD -- frontend/src` — 기존 화면 변경 확인. 목록 합치기·카드·이동
- `$i=0; Get-Content -Encoding UTF8 frontend/src/pages/VideoPage.tsx | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 재생 복구 확인. 재연결과 두 번째 만료 문제
- `$i=0; Get-Content -Encoding UTF8 frontend/src/api/videos.ts | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 조회 요청 확인. offset과 상세 주소
- `$i=0; Get-Content -Encoding UTF8 frontend/src/pages/VideoPage.module.css | ForEach-Object {'{0,4} {1}' -f (++$i), $_}` — 화면 스타일 확인. 플레이어·실패 상태
- `rg -n 'new QueryClient|refetchOnReconnect|queryClient\.(clear|removeQueries|invalidateQueries)|useMe\(' frontend/src -g '!*.test.*' | Select-Object -First 90` — 기본값과 캐시 갱신 확인. 기본 QueryClient
- `rg -n "queryClient|useQuery|member|logout|signOut" frontend/src/layouts/RootLayout.tsx` — 레이아웃 회원 처리 검색. 일치 없음
- `rg -n "logout|signOut|\['me'\]|\.clear\(\)" frontend/src -g '!*.test.*' | Select-Object -First 65` — 계정 전환 검색. Header의 회원 조회와 로그아웃
- `Get-Content -Encoding UTF8 frontend/src/components/Header.tsx | Select-Object -Skip 24 -First 34` — 로그아웃 확인. 현재 탭에서 조회 초기화
- `rg -n "Pattern|TAG|tag\.|tags\." backend/src/main/java/com/livestream/channel -g '*.java' | Select-Object -First 45` — 태그 입력 확인. 특수문자 검증
- `git diff --name-status --diff-filter=M main...HEAD; rg -n '동영상|video|channel' docs/result/build-order.md | Select-Object -Last 12` — 기존 수정 파일 및 후속 순서 확인. 기존 테스트 변경 없음, 승인 루프
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 47 -First 58` — 승인 시나리오 확인. 갱신 직후 재실패와 이후 만료 구분
- `rg -n 'Asia/Seoul|toLocaleDateString|publishedAt\.slice|dateTime=.*slice\(0, 10' frontend/src --glob '!*.test.*' | Select-Object -First 35; rg -n 'shouldFetchOnReconnect|shouldFetchOn\(|refetchOnReconnect' frontend/node_modules/@tanstack/query-core/src/queryObserver.ts` — 날짜 처리와 재연결 설정 확인. 날짜 문자열 절단
- `rg -n -C 3 'refetchOnReconnect ===|onOnline\(\)|shouldFetchOnReconnect\(|value !== false && isStale' frontend/node_modules/@tanstack/query-core/src -g 'query*.ts'` — 설치된 쿼리의 재연결 동작 확인. 기본 자동 재조회
- `rg -n '시간대|한국 시간|한국 시각|KST|UTC|공개일|공개한 날짜|동영상 카드' docs/result/spec-fixed.md | Select-Object -First 20` — 사양의 공개일 확인. 영상 날짜의 시간대 미지정
- `rg -n 'tag|channel.*title|name\s+VARCHAR2|started_at|ended_at' backend/src/main/resources/db/migration -g '*channel*.sql' -g '*broadcast*.sql' | Select-Object -First 45` — 기존 열과 비교. 제목·태그 길이 일치
- `Get-Content -Encoding UTF8 docs/result/spec-fixed.md | Select-Object -Skip 669 -First 26` — 시청 권한과 실패 안내 확인. 기존 주소 한 시간 허용
- `rg -n 'Live|reconcile|Available|Unavailable|publish\(|closeChat|chatParticipants|onEnd|stop' backend/src/main/java/com/livestream/broadcast/BroadcastService.java` — 방송 종료 호출 순서 확인. publish 이후 채팅 정리
- `rg -n 'chat:live|liveKey\(|CHAT_LIVE|broadcastMapper|findLive' backend/src/main/java/com/livestream/chat | Select-Object -First 38` — 채팅 상태 검사 위치 확인. ChatService
- `rg -n 'LIVE_CHANNEL_KEY_PREFIX|live|send\(|publish|broadcastId|script' backend/src/main/java/com/livestream/chat/ChatService.java` — 전송 스크립트 확인. Redis 키 전달
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatService.java | Select-Object -Skip 41 -First 64` — 발행 결과 확인. 참여자 등록과 발행
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatService.java | Select-Object -Skip 28 -First 13` — 방송 종료 거절 확인. 두 번째 키 검사
- `rg -n '종료|chat:live' docs/result/prd/chat.md | Select-Object -First 12` — 채팅 PRD 확인. 종료 시 키 삭제
- `rg -n '멈춤 조건|트래픽 경로|기존 테스트|목록 밖' C:/tdd-harness/skills/tdd-auto-loop/SKILL.md` — 자율 루프의 범위 문구 검색. 일치 없음
- `rg -n '멈춤 조건|트래픽 경로|기존 테스트|목록 밖|범위 ❌' C:/tdd-harness/skills/tdd-loop/SKILL.md` — 승인 루프의 범위 문구 검색. 일치 없음
- `rg -n -m1 '멈춤 조건:|트래픽 경로와 장치' docs/result/scenarios -g 'issue-1*.md' | Select-Object -Last 6` — 기존 검토의 멈춤 조건 기재 방식 확인. 승인 범위 대조
- `rg -n '영상|비디오|녹화|다시보기|동영상' docs/result/issues.md | Select-Object -Last 10` — 후속 이슈 확인. 업로드는 #196
- `rg -n 'nginx|캐시' docs/result/issues.md | Select-Object -Last 6` — 캐시 적용 시점 확인. #195에서 적용

### 결함 처리

- 🔴 1 — 고침: 테스트 실패 확인 후 채팅을 닫은 다음 녹화 종료를 요청한다. 채팅 정리 예외에도 종료를 전달한다.
- 🔴 2 — 고침: 테스트 실패 확인 후 길이 판독 실패 조각을 건너뛴다. 사용 가능한 원본이 없거나 명령이 시간 초과하면 재시도한다.
- 🔴 3 — 고침: 테스트 실패 확인 후 네트워크 재연결 시 자동 재조회를 끈다.
- 🔴 4 — 고침: 테스트 실패 확인 후 영상이 복구 위치를 지나 재생되면 다음 오류 때 주소를 갱신할 수 있게 한다.
- 🔴 5 — 고침: 테스트 실패 확인 후 목록에서 동영상 ID가 같은 카드를 하나로 합친다.

## 리뷰 후 추가 Red 기록

- 백엔드 VideoIntegrationTest 36개 중 2개 실패. 종료 커밋 후 녹화 조회를 막았을 때 채팅이 BROADCAST_ENDED 대신 SENT였다. 빈 조각이 있으면 READY 대신 PROCESSING이었다.
- 프런트 VideoPage.test.tsx 8개 중 3개 실패. 재연결 때 요청이 2번, 두 번째 만료 때 세 번째 URL 없음, 중복 카드 2개였다. 총 수집 수 44개 일치.

### 기존 구현으로 통과
- 44번. 중단 시점별 시각 보존은 원본 제거 전 stamp와 재개 코드로 통과했다.

### 선언했지만 실패 (일반 Red로 처리)
- 없음

### Red에서 고친 테스트
- 채팅 반환 타입이 다른 패키지에 비공개라 결과를 Object로 받아 code 필드의 기대값을 검증했다.

## 리뷰 후 추가 Green 기록

- 방송·동영상 패키지 백엔드 474개, pages·components 프런트 750개 통과. 시나리오와 신규 테스트 각 44개 일치. Green에서 테스트 변경 없음.

---

## AC 검증 (AC 3 재검증 2026-12-28)

> `harness:ac-verifier` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 3 — Given 앱이 다시 담는 중이거나 올린 직후 죽었다, When 선점이 만료된 뒤(5분) 다른 앱이 회차를 돈다, Then 저장을 끝내고 객체는 하나이며, 먼저 하던 앱이 늦게 낸 결과는 버려진다. 어디서 죽었든 `recorded_from`은 고른 녹화 파일 이름의 시각이다. 저장할 때마다 앱이 죽는 영상은 5번에서 `FAILED`로 멈춘다

✅ 충족

- 테스트 — `backend/src/test/java/com/livestream/video/VideoIntegrationTest.java:442–478`의 `should retain the chosen filename time and separate recording start and stop times when resuming during remux after rename after source removal or after upload`. 60초와 120초 원본 중 긴 파일 `1700000090-789123.mp4`의 시각을 고정값 1700000090789ms로 대조한다. 임시 파일만 있음, 완성본 이름 변경 직후, 원본 삭제 후 업로드 전, 실제 업로드 직후의 네 상태에서 300초 후 READY와 DB의 세 시각을 각각 확인한다. 프로세스 강제 종료 대신 파일 상태와 업로드 전후 예외로 중단을 재현한다.
- 구현 — `backend/src/main/java/com/livestream/video/ReplayProcessor.java:49–90,102–126`은 원본을 정렬하고 가장 긴 유효 파일을 고른다. 완성본이 있어도 아직 시각을 기록하지 않았으면 남은 원본에서 파일명 시각을 밀리초로 잘라 저장한 뒤 원본을 지운다. 이미 기록했으면 그 값을 유지한다. `backend/src/main/resources/mapper/video/VideoMapper.xml:71–90`에서 시각 조회, 현재 선점자만 기록, READY 전환 시 보존을 확인했다.
- 기존 조건 — 같은 테스트 파일 574–637행의 takeover, late, heartbeat, crashLimit이 299초 거절과 300초 인계, 동일 객체 키, 옛 작업자 결과 폐기, 갱신, 네 번 만료 후 다섯 번째 선점과 다섯 번째 만료 후 FAILED를 확인한다. 같은 매퍼 46–90행과 처리기 39–44,81–89,112–119행에 조건이 있다. 선점 변이 3–6은 첫 검증 252행의 검출 기록을 유지한다.
- 추가 변이 — 실행 전 예상 실패는 `RunOnce.recordingTimeOnResume` 한 건. 처리기 102행에서 이미 기록된 시각을 방송 시작 시각으로 덮어쓰자 `AssertionFailedError at VideoIntegrationTest.java:472`, `36 tests completed, 1 failed`로 예상과 일치했다. 원복 후 36건 통과.

### 요약

AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

해당 범위에서 발견하지 못했다.

### 실행한 명령 목록

작업 위치는 `C:/live-streaming-project/.claude/worktrees/video-batch`다. AC는 전달된 이슈 본문을 사용했다.

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인.
2. `git status -sb`, `git log -1 --oneline`, `rg -n '^## |^### AC 3|^\| 3 |recorded_from' docs/result/scenarios/issue-193.md` → feat/video/issue-193, 7759489, 대조표 147행 확인.
3. `Get-Content -Encoding UTF8 C:\tdd-harness\skills\test-scenarios\SKILL.md | Select-String '②' -Context 0,6` → 이웃한 경계 기준 확인.
4. `rg -n … backend/src/*/java/**/ -g '*.java'` → Windows 경로 오류 123. `rg -n … docs/result/scenarios/issue-193.md` → 기존 선점 시나리오와 검증 위치 확인.
5. `rg -n … backend/src -g '*.java'`, `rg --files backend/src | Select-String 'VideoMapper.xml|ReplayProcessor.java'` → 테스트와 구현 경로 확인.
6. `Get-Content -Encoding UTF8 …/VideoIntegrationTest.java | Select-Object -Skip 566 -First 151` → 선점·갱신·중단 상한과 파일 선택 단언 확인.
7. `Get-Content -Encoding UTF8 …/ReplayProcessor.java` → 파일 교체와 시각 저장 순서 확인.
8. `Get-Content -Encoding UTF8 …/VideoIntegrationTest.java | Select-Object -Skip 435 -First 54` → 중단 지점 네 곳과 시각 단언 확인.
9. `Get-Content -Encoding UTF8 …/VideoMapper.xml | Select-Object -Skip 45 -First 66`, `Get-Command ffmpeg`, `git diff --stat` → 선점·저장 SQL, 실행 파일, 변경 없음 확인.
10. `Get-Content -Encoding UTF8 -Raw`와 `[IO.File]::WriteAllText`로 위 변이 적용 후 backend에서 JDK 21로 `./gradlew.bat test --tests 'VideoIntegrationTest*'`, `Get-ChildItem build/test-results/test/TEST-*VideoIntegrationTest*.xml` 및 XML 집계 → 종료 1, 예상한 한 건만 실패.
11. `[IO.File]::WriteAllText`로 원복 후 `git diff --exit-code -- backend/src/main/java/com/livestream/video/ReplayProcessor.java` → 종료 0.
12. `./gradlew.bat test --tests 'VideoIntegrationTest*'` 및 같은 XML 집계 → 종료 0, 36건 모두 통과, 건너뜀 없음.
13. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 251 -First 4`, `git status --short` → 기존 변이 검출 기록, 작업 트리 변경 없음 확인.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰 (재리뷰 2026-12-28)

> `harness:code-reviewer` 출력 원문 (2026-12-28). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ 방송 종료 시 채팅을 먼저 닫고 녹화 종료 전달 — BroadcastService.java
- ✅ 이번 이슈에서 추가한 녹화 저장 처리의 조각 선택 — ReplayProcessor.java
- ✅ 이번 이슈에서 추가한 동영상 화면의 재연결·주소 갱신 — VideoPage.tsx
- ✅ 채널 동영상의 표시 중복 제거 — ChannelVideos.tsx

`c323eaf..7759489`에는 새 저장 구조, API·응답 변경, 기존 테스트 변경이 없다. conventions의 트래픽 경로와 장치 중 새로 추가한 경로나 장치도 없다.

목록에 있으나 바뀌지 않음:
- 이번 수정 구간에서 테이블·열·볼륨·Redis 잠금·객체 이름, 두 GET API와 오류 코드, BroadcastMapper.java·xml, MediaMtxClient.java, SecurityConfig.java, ErrorCode.java, application.yml, build.gradle.kts, gradle.lockfile, mediamtx.yml, nginx.conf, compose.yml, .env.example, backend/Dockerfile, TestcontainersConfiguration.java, router.tsx, VideoCard.tsx, ChannelPage.tsx, 관련 테스트는 바뀌지 않았다.

### 🔴 1 — 검사 도구가 강제 종료되면 정상 녹화까지 삭제된다
- 위치: `backend/src/main/java/com/livestream/video/ReplayProcessor.java:63-67,94-100,176`
- 상황: 같은 방송에 정상인 20초와 120초 조각이 있다. 메모리 부족으로 120초 조각을 검사하는 ffprobe만 강제 종료되고 앱과 다음 미디어 명령은 정상 동작한다. 20초 조각만 선택되어 1분 미만 정리 대상이 되며 DB 행과 120초 원본까지 모두 사라진다.
- 근거: 종료 코드가 0이 아니면 모두 MediaCommandFailed로 바뀐다. 137처럼 프로세스가 강제로 종료된 경우도 손상된 조각으로 간주해 건너뛴다. 원본의 손상을 확인하지 못한 검사 실패는 VD2의 재시도 대상으로 남겨야 한다. 파일이 비었거나 형식을 읽지 못하는 조각만 제외한다.
- 제안 시나리오: - [ ] [예외] `process` — should preserve both sources and the video for retry when a probe stub exits with code 137 only for the valid 120 second segment alongside a valid 20 second segment

### 🔴 2 — 주소 갱신 뒤 앞부분으로 돌려 보면 다음 만료 때 복구할 수 없다
- 위치: `frontend/src/pages/VideoPage.tsx:52-63`
- 상황: 90초에서 주소를 갱신한 뒤 자동 재생이 차단된 브라우저에서 20초로 되돌려 30초까지 정상 재생한다. 한 시간 이상 멈춰 뒀다 다음 구간 요청이 만료로 실패하면 곧장 저장소 장애가 표시된다. 다시 시도를 누르면 30초가 아닌 90초로 이동한다.
- 근거: 새 주소에서 재생한 시간이 이전 오류 위치보다 커져야 renewed가 초기화된다. 앞부분을 정상 재생해도 이전 위치를 넘기 전까지는 두 번째 오류에서 위치 저장과 재조회 모두 건너뛴다. VD4에 따라 새 주소로 실제 재생이 재개되면 앞뒤 이동과 무관하게 다음 오류를 한 번 복구해야 한다.
- 제안 시나리오: - [ ] [경계] `VideoPage` — should renew again at thirty seconds when the first expiry occurs at ninety seconds and the paused replacement seeks to twenty before playback resumes to thirty and another expiry is triggered after one hour

### 요약
🔴 2 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

기존 다섯 재현 순서는 코드상 해소됐다. 위 두 건은 조각 제외와 갱신 상태 초기화에 추가된 조건에서 발생한다.

### 판단하지 않은 것
- 기존 리뷰의 회원별 쿼리 키와 공개일 시간대는 이번 수정 구간 밖이라 재판정하지 않았다.
- AC 충족 및 보안 검토는 별도 단계다. 테스트와 강제 종료, 브라우저 재현은 실행하지 않았다.

### 실행한 명령 목록
- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 대상, 판정 기준, 기록 형식 확인
- `git status -sb; git rev-parse --short HEAD; git diff c323eaf...HEAD --stat` — 브랜치 feat/video/issue-193, HEAD 7759489, 시나리오 문서에 기존 작업 중 변경 확인. 비교 범위는 운영 코드 네 파일과 시나리오 문서이며 기존 테스트 변경 없음
- `rg -n '^## ' docs/result/scenarios/issue-193.md` — 시그니처, 위험, 기존 리뷰와 재검증 위치 확인
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 8 -First 31` — 녹화 원본 선택, 시작 시각 보존, 재생 재시도 확인
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 164 -First 12` — 손상·일부 저장·원본 누락 위험 확인
- `rg -n '^### (🔴|🟡|⚪|구현자)' docs/result/scenarios/issue-193.md` — 기존 지적의 위치 확인
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 453 -First 37` — 기존 결함 다섯 건의 입력과 실패 결과 확인
- `rg -n '^## |^### VD' docs/result/prd/video.md` — 기술 결정 위치 확인
- `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 32 -First 61` — VD1·2의 이벤트 처리, 최장 조각, 재시도 조건 확인
- `Get-Content -Encoding UTF8 docs/result/prd/video.md | Select-Object -Skip 114 -First 39` — VD4·5의 재생 복구 및 검사 실패 처리 확인
- `rg -n '^## |^### .*계층' docs/conventions.md` — 관련 규칙 위치 확인
- `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 4 -First 104` — 트래픽 경로, 계층, 쿼리 규칙 확인
- `git diff -U1000 c323eaf...HEAD -- backend/src/main/java/com/livestream/broadcast/BroadcastService.java` — 채팅을 닫은 후 finally에서 녹화 종료 전달 확인
- `git diff -U1000 c323eaf...HEAD -- backend/src/main/java/com/livestream/video/ReplayProcessor.java` — 검사 도구의 비정상 종료를 건너뛰고 짧은 결과를 삭제하는 경로 확인
- `git diff -U1000 c323eaf...HEAD -- frontend/src/pages/VideoPage.tsx` — 재연결 자동 조회 중단과 복구 상태 초기화 조건 확인
- `git diff -U1000 c323eaf...HEAD -- frontend/src/components/ChannelVideos.tsx` — 서버 offset 유지와 카드 ID 중복 제거 확인
- `rg -n 'partial|recorded_from|stamp|ready|job' backend/src/main/resources/mapper/video/VideoMapper.xml` — 시작 시각과 일부 저장 표시는 stamp, 일부 표시는 ready에서도 보존됨
- `rg -n 'duration\(source\)|MediaCommandFailed|deleteRecursively|deleteIfExists|mapper.stamp|Files.move|length = seconds|if \(seconds <' backend/src/main/java/com/livestream/video/ReplayProcessor.java` — 비정상 종료 분기 및 행·원본 삭제 위치 확인
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-193.md | Select-Object -Skip 433 -First 20` — 이슈 전체의 기존 범위 판정과 수정 범위 구분
- `rg -n 'currentTime|renewed.current|refetchOnReconnect' frontend/src/pages/VideoPage.tsx` — 재생 위치와 재시도 상태가 바뀌는 줄 확인
- PowerShell의 따옴표로 감싼 here-string과 `[System.IO.File]::AppendAllText` — 기존 문서 끝에 이 절만 추가.

### 재리뷰 후 추가 Red 기록

- 45번. 정상 120초 조각을 검사할 때만 프로세스가 코드 137로 종료되는 대역으로 재현했다. 처리 뒤 원본 경로가 사라져 실패했다.
- 46번. 90초에서 갱신하고 20초로 돌아가 30초까지 재생한 뒤 오류를 내면 세 번째 주소가 없어 실패했다.

### 결함 처리

- 🔴 1 — 고침: 테스트 실패 확인 후 ffprobe에서 확인한 손상 코드(AVERROR_INVALIDDATA)와 길이 없음만 조각 제외 대상으로 좁혔다. 강제 종료 시 원본 둘 다 남고 다음 회차에 정상 120초 조각이 공개된다.
- 🔴 2 — 고침: 테스트 실패 확인 후 재생 위치와 상관없이 playing 이벤트로 갱신 성공을 확인한다. 즉시 실패 시에는 반복하지 않는다.

### 재리뷰 후 추가 Green 기록

- VideoIntegrationTest 37개와 VideoPage.test.tsx 9개 통과. 테스트 변경 없음. ffprobe의 빈 MP4 판독 결과는 종료 코드 1, error=code 출력 -1094995529.

## 리팩터

- VideoPage.tsx:21–25 컨벤션 불일치. 비공개 영상에 대한 본인과 타인 응답을 구분해야 하므로 상세 조회 키에 회원 번호를 추가했다. Header에서 얻는 회원 정보를 구독하고 최초 조회 중에는 기다린다. 별도 회원 요청 없음.
- 변경 파일을 중복·이름·책임·복잡도·컨벤션으로 검토했다. 포기하거나 테스트 부재로 제외한 개선 항목 없음. 공개일 표기 시간대는 제품 기준이 정해지지 않아 유지했다.
- 직전 Green 46개 통과 기준, 영향 테스트 VideoPage.test.tsx 9개 통과. stash 없음.

## 보안 점검

- 🔴 즉시 수정 없음. compileJava·compileTestJava와 tsc -b 통과. npm audit과 Trivy gradle.lockfile 검사에서 예외 적용 후 발견 0건.
- 🟡 권장 수정 없음. VideoMapper.xml:111–119에서 완료 영상에 공개 여부와 소유자 조건 적용. VideoQueryService.java:17–26에서 음수 offset 차단과 접근 확인 후 서명. 상세는 no-store이고 저장소가 직접 받는 서명 URL은 앱과 nginx 요청 로그에 쓰지 않는다. 인증·쿠키 설정 및 비밀번호 저장 변경 없음. 입력은 숫자 타입과 바인딩 SQL, 앱 오류는 내부 정보 없이 반환한다.
- ⚪ backend/.trivyignore.yaml:2 이하 기존 예외 14건(2027-03-10 재검토). 운영에서 사용하지 않는 기능 또는 테스트 의존 경로로 기존 근거 유지. .env.example:51–55에는 로컬 접속 위치와 버킷 기본값만 있고 두 자격 증명은 비어 있다. .env 변경·비밀 접두사·시크릿 공개 변수 및 변경 코드의 개인정보 로그 없음. compose.yml:128은 저장소 포트를 루프백에만 연다.

### 전체 회귀 확인

- 첫 실행 1716개 중 36개 실패. HikariPool-3 종료 직후 공유 Redis가 닫혀 Currently not connected가 발생했다. 테스트 컨텍스트 캐시를 32에서 64로 늘렸다. 공유 컨테이너가 컨텍스트보다 오래 살아야 하므로 캐시 한도에 다시 도달하면 수명 관리가 필요하다.
- 두 번째 실행은 위 연결 실패가 사라지고 4개 실패. 녹화 설정이 217개(3페이지)인 상태에서 테스트가 첫 100개만 읽었다. VideoIntegrationTest.paths가 모든 페이지를 확인하도록 고쳤다. 단언 변경 없음. 두 수정 모두 영향 테스트 46개 통과 후 전체를 다시 실행했다.
- 최종 Gradle build 1716개 통과(건너뜀 0), 프런트 lint·build와 Vitest 70파일 771개 통과, perf lint 위반 0개. MyPointsPage의 effect 경고 2건과 PostCSS·번들 크기 경고가 남았다.

전체 검증: {verify} 통과, 코드 지문 a2edf09ab6612cd2eba384e4373638ddf643bde1

## 🟡 처리

- 코드 리뷰 🟡 1: 고침
