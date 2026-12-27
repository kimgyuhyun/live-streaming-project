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

## 기존 구현으로 이미 동작하는 시나리오

없음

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

결과: 미실행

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

### 인덱스 확인

별도 Oracle Free 23.26.4, 영상 50,000행(채널 100개, 저장 대기 8행). DBMS_STATS 갱신 후 각 인덱스 전·후로 같은 조건을 6회씩 실행했다. 첫 회 제외 5회 V$SQL elapsed_time 차이 중위값, DBMS_XPLAN.DISPLAY_CURSOR ALLSTATS LAST의 최하위 노드 A-Rows. 실행 계획 원본은 작업 폴더 backend/build/probe/plans2.log다.

| 조건 | 전 → 후 | 시간(μs) | 출력 행 |
| --- | --- | --- | --- |
| 채널 3 공개 최신순 21개 | TABLE ACCESS FULL → INDEX RANGE SCAN DESCENDING IX_VIDEO_CHANNEL | 1526 → 184 | 499 → 21 |
| 공개 최신순 21개 | TABLE ACCESS FULL → INDEX RANGE SCAN DESCENDING IX_VIDEO_PUBLIC | 4328 → 162 | 49992 → 21 |
| 저장할 첫 행 | TABLE ACCESS FULL → INDEX RANGE SCAN IX_VIDEO_WORK | 2678 → 120 | 8 → 8 |
