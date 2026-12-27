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

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `claim` — should grant exactly one claim and increment attempts once when both workers select the same due row before either update (AC 2) | VideoMapper.xml:46–57 | #193 |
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
| 3. Given 앱이 다시 담는 중이거나 올린 직후 죽었다, When 선점이 만료된 뒤(5분) 다른 앱이 회차를 돈다, Then 저장을 끝내고 객체는 하나이며, 먼저 하던 앱이 늦게 낸 결과는 버려진다. 저장할 때마다 앱이 죽는 영상은 5번에서 `FAILED`로 멈춘다 | 테스트 | 13, 14, 15, 16 |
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
