# 이슈 #196 — 스튜디오에서 동영상 파일을 올린다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/196
> PRD: `docs/result/prd/video.md` · 사양 12절
> 담당: 미지정 · 선행: #194
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR과 저장 구조

VD6·VD3·VD2. 브라우저가 저장소로 직접 올리고 서버가 실제 내용을 확인한 뒤에만 공개한다. `video`의 UPLOADING에만 채널별 유일 인덱스를 둔다. 브라우저 전송 중에는 목록에서 숨기고, 확인 중에는 스튜디오에만 표시한다.

- 먼저 #193의 로컬 저장소에서 서명한 크기와 `If-None-Match: *`(첫 쓰기만 허용)를 실제 확인해 PRD의 미확인 항목에 결과를 남긴다. CORS(허용하는 웹 출처와 요청)는 앱 출처 GET·PUT, Content-Type·If-None-Match·Range로 한정한다.
- `VideoUploadService.start(long memberId,UploadRequest request): UploadTicket`. POST uploads 201. `UploadRequest(String title,Long categoryId,List<String> tags,long sizeBytes,boolean replacePrevious)`. 제목은 양끝 공백 제거 후 1–50자, 카테고리·태그 선택, #194 규칙과 동일. 크기 1–314572800바이트, replacePrevious 기본 false. `UploadTicket(long videoId,String uploadUrl,Map<String,String> headers,Instant expiresAt)`. 한 시간 PUT 서명에 video/mp4·길이·첫 쓰기 조건을 묶는다. 브라우저는 파일 본문으로 길이를 정한다.
- `UploadRateLimiter.acquire(long channelId): Optional<String>`은 Redis 시각 기준 지난 24시간에 10회까지 요청별 표시를 남긴다. `release(long channelId,String token): void`는 공간·진행 중 거절분만 돌려준다. Redis 연결 실패 시 빈 결과로 횟수만 건너뛴다. 되돌리기 실패 시 해당 횟수가 남는다.
- `VideoQuotaService.reserveUpload(long channelId,long bytes): void`는 UPLOAD 기준 행 아래 1,000,000,000바이트를 확인한다. 대체 요청은 직전 행을 DELETING으로 바꾸고 같은 트랜잭션에서 새 행을 넣는다. 지우는 중인 양도 포함한다. 부족하면 전체를 되돌린다. 기존 READY 영상은 자동 삭제하지 않는다.
- `complete(long memberId,long videoId): void` → 202. 본인 UPLOADING만 PROCESSING으로 전환한다. 최초 완료 시각은 #193의 처리 전환 시각으로 고정한다(재시도·수정 시각과 분리). 완료 재전송은 새 작업을 만들지 않는다. #194 삭제 API로 취소하면 204, 미통지 시 시작 후 70분부터 10초 회차의 `expireUploads(Instant now): void`에서 회수한다. 시간당 고아 파일 정리와 구분한다.
- `UploadProcessor.process(Claim claim): void`는 저장소 크기와 서명 GET 일부를 사용해 ffprobe로 MP4·H.264·AAC 또는 무음·1800초 이하를 확인한다. 입력 형식·프로토콜을 제한하고 다른 주소나 로컬 파일 참조를 거절한다. 이미지도 같은 제한으로 만든다. 거절은 객체 삭제 후 예약 해제, FAILED 사유 유지. 장애는 #193 간격으로 5회까지, 수동 재시도 기한은 최초 완료 후 24시간이다.
- 첫 쓰기 조건이 작동하지 않으면 원본과 복사본 두 배 용량을 먼저 확보한 뒤 새 키에 복사한다. 최종본이 확인한 것과 같은지 다시 확인하고 원본 삭제 뒤 예약을 줄인다. 자리 대기는 실패로 세지 않는다. 크기를 강제할 수 없으면 검증 전 초과 저장 가능성이 남는다.

### 에러 케이스

BusinessException 기준 400 INVALID_INPUT·CATEGORY_NOT_FOUND·TAG_DUPLICATED 또는 VIDEO_TOO_LARGE, 401 UNAUTHENTICATED, 403 FORBIDDEN, 타인 완료 404 VIDEO_NOT_FOUND, 409 VIDEO_UPLOAD_IN_PROGRESS·VIDEO_STORAGE_FULL, 429 VIDEO_UPLOAD_LIMITED, 503 VIDEO_STORE_UNAVAILABLE. 취소는 #194 권한을 따른다. 형식 INVALID_FORMAT, 크기·시간 TOO_LARGE, 불일치·읽기 실패 UNREADABLE, 객체 없음 UPLOAD_MISSING은 재시도 불가다. 저장소 장애 STORE_FAILED만 기한 안에 가능하다.

### 컴포넌트 Props

`VideoUploadDialog({onClose:()=>void,onComplete:(videoId:number)=>void})`를 목록과 대시보드에서 연다. `startUpload(request:UploadRequest):Promise<UploadTicket>`, `putVideo(ticket:UploadTicket,file:File,onProgress:(percent:number)=>void):Promise<void>`, `completeUpload(id:number):Promise<void>`. 취소·화면 이탈 시 전송 중단과 삭제를 요청한다. 전송 성공 뒤에는 완료를 알리고 스튜디오 목록을 갱신한다. `VideoCard`는 UPLOAD에 다시보기·라이브 시청자수 표시를 붙이지 않는다. `prepare`는 직접 생성한 짧은 파일만 같은 절차로 넣는다.

### 제외 범위

실제 R2, 형식 변환, 여러 파일 동시 전송, 이어 올리기는 제외한다. 로컬 저장소의 서명 제약은 아직 확인하지 않았다.

## 범위 확인

- 저장 구조: 채널마다 `UPLOADING`을 하나만 두는 유니크 인덱스. Redis 키: 채널별 하루 올리기 횟수. 로컬 저장소의 CORS 설정
- API: `POST /api/studio/videos/uploads`, `POST /api/studio/videos/{id}/complete` 추가. `DELETE /api/studio/videos/{id}`가 올리기 취소도 맡는다. 새 오류 코드 `VIDEO_TOO_LARGE`(400), `VIDEO_STORAGE_FULL`(409), `VIDEO_UPLOAD_IN_PROGRESS`(409), `VIDEO_UPLOAD_LIMITED`(429), `VIDEO_STORE_UNAVAILABLE`(503)
- 고칠 기존 파일: #193의 저장 작업과 저장소 클라이언트, #194의 한도·삭제·정리 회차, `ErrorCode.java`, `application.yml`, `compose.yml`, `StudioVideosPage.tsx`, `StudioDashboardPage.tsx`, `VideoCard.tsx`, `demo/setup.mjs`, 관련 테스트

위 목록 안에서 구현한다. 신규 도메인 코드는 `com.livestream.video`, SQL은 `mapper/video`에 둔다. 마이그레이션 번호는 착수 시 main 기준으로 정한다.

## 테스트 시나리오

### 정상

테스트 1–6

- [x] [정상] `VideoUploadDialog` — should show progress and publish a playable channel video without replay badges only after verification when a titled two minute H264 AAC MP4 is uploaded
- [x] [정상] `process` — should publish a silent MP4 when H264 has no audio track
- [x] [정상] `VideoUploadDialog` — should cancel the previous upload and start a new one when 이전 것을 취소하고 올리기 is chosen with enough room
- [x] [정상] `start` — should leave the remaining allowance unchanged when the attempt is refused for space or an active upload
- [x] [정상] `delete` — should free the slot and permit restart within sixty seconds when the user cancels or closes the upload screen
- [x] [정상] `prepare` — should leave one generated short video per demo channel when setup runs twice

### 경계

테스트 7–22

- [x] [경계] `start` — should accept 1 and 50 character titles and default the title to the first 50 filename characters without extension when optional category and tags are omitted
- [x] [경계] `start` — should accept 314572800 bytes and reject one more with 400 VIDEO_TOO_LARGE when size crosses 300 MB
- [x] [경계] `process` — should publish at 1800 seconds and reject at 1801 with TOO_LARGE when duration crosses thirty minutes
- [x] [경계] `process` — should preserve the verified playback bytes when a second PUT uses the original ticket after publication
- [x] [경계] `reserveUpload` — should wait for double space then release the original reservation after deletion when conditional PUT is unsupported and the copy initially cannot fit
- [x] [경계] `start` — should return one 201 and one 409 VIDEO_UPLOAD_IN_PROGRESS when two starts race for one channel
- [x] [경계] `complete` — should return 202 twice and create one video when two completion notifications race
- [x] [경계] `start` — should allocate one exact fit and return 409 VIDEO_STORAGE_FULL without evicting existing videos when two channels race for the last slot
- [x] [경계] `reserveUpload` — should preserve the previous upload and reject replacement when pending deletion leaves the reservation one byte short
- [x] [경계] `start` — should allow the tenth start and reject the eleventh with 429 VIDEO_UPLOAD_LIMITED when cancelled and failed starts fall within 24 hours
- [x] [경계] `start` — should count a start at 86399 seconds and release it at 86400 when the rolling limit is reached
- [x] [경계] `expireUploads` — should keep the slot at 4199 seconds and reclaim it at 4200 when disconnect prevents cancellation
- [x] [경계] `sweep` — should delete abandoned objects within 24 hours when a late PUT finishes after explicit or automatic cancellation
- [x] [경계] `retry` — should allow retry at 86399 seconds and reject at 86400 without extending the deadline when time is measured from first completion
- [x] [경계] `start` — should reject zero bytes and issue a ticket for one byte pending inspection when declared size reaches the lower bound
- [x] [경계] `complete` — should prevent publication after cancellation and keep a single processing job if completion wins when cancellation races with completion

### 예외

테스트 23–33

- [x] [예외] `start` — should reject blank and 51 character titles and invalid metadata with 400 when a streamer starts an upload
- [x] [예외] `process` — should reject renamed files non H264 video and non AAC audio with INVALID_FORMAT when format inspection completes
- [x] [예외] `process` — should mark UNREADABLE on length mismatch and TOO_LARGE above the maximum when storage accepted a different byte count
- [x] [예외] `StudioVideosPage` — should show the matching reason without retry and release bytes immediately after object deletion when validation rejects a file
- [x] [예외] `process` — should reject without reading external URLs or local files when an input references another resource during probe or thumbnail extraction
- [x] [예외] `start` — should enforce bytes and one active upload while bypassing only frequency when Redis is down
- [x] [예외] `process` — should show 저장하지 못했습니다. 다시 시도해 주세요 after five failures and publish on retry when storage recovers before the deadline
- [x] [예외] `prepare` — should report the missing setting and return 503 VIDEO_STORE_UNAVAILABLE on start when storage is not configured
- [x] [예외] `complete` — should leave the upload untouched with 404 on complete and 204 on delete when another streamer uses its id
- [x] [예외] `process` — should show 올리지 못했습니다. 다시 시도해 주세요 without retry and free the reservation when completion arrives without an object
- [x] [예외] `putVideo` — should deny other origins and allow signed PUT and range GET from the app when the browser checks storage access

### 검증 후 추가

- [x] [정상] `start` — should start a replacement and delete the previous object when both reservations fit
- [x] [경계] `insertUpload` — should reject a second UPLOADING row for the same channel even when both inserts bypass the service
- [x] [경계] `complete` — should preserve the first completion timestamp and reject completion after cancellation when both orders are forced
- [x] [경계] `deleteVideo` — should leave PROCESSING untouched when cancellation reaches the update after completion
- [x] [정상] `VideoUploadDialog` — should abort the transfer and send one keepalive DELETE when the user closes the dialog or pagehide fires
- [x] [경계] `delete` — should free the reserved bytes by 60 seconds even with earlier deletions waiting when a full upload is cancelled
- [x] [경계] `sweep` — should remove a late PUT before 24 hours elapse when the upload was cancelled or expired
- [x] [예외] `process` — should preserve the object and offer retry after five storage failures when ffprobe loses the connection after the size check

### 리뷰 후 추가

- [x] [경계] `process` — should publish a silent five minute H264 MP4 when the file contains 300 one second moof and mdat pairs
- [x] [경계] `sweep` — should remove the late object and retain UPLOAD_MISSING when the first signed PUT finishes after rejection and the clock advances by 24 hours
- [x] [예외] `process` — should keep TOO_LARGE and release the reservation when the first worker stops after deleting a 1801 second MP4 before rejectUpload and another claims it after 301 seconds
- [x] [예외] `VideoUploadDialog` — should retry completion for the original video without another start or PUT when the first completion commits but its response is lost and the user retries

- [x] [예외] `VideoUploadDialog` — should allow a fresh upload instead of repeating completion when the first completion fails offline and the retry returns VIDEO_NOT_FOUND after automatic cancellation
- [x] [예외] `process` — should keep TOO_LARGE without retry and release the reservation when four size checks fail and the fifth worker stops after deleting a 1801 second MP4 before rejectUpload and another worker runs after 301 seconds

### 취소·만료 회수 분리

- [x] [경계] `reclaimUploads` — should free the full reservation within sixty seconds when both servers are saving other videos and the user cancels
- [x] [경계] `reclaimUploads` — should free the full reservation within sixty seconds when both servers are saving other videos and the upload expires

## 기존 구현으로 이미 동작하는 시나리오

- [정상] `start` — should start a replacement and delete the previous object when both reservations fit
- [경계] `insertUpload` — should reject a second UPLOADING row for the same channel even when both inserts bypass the service
- [경계] `complete` — should preserve the first completion timestamp and reject completion after cancellation when both orders are forced
- [경계] `deleteVideo` — should leave PROCESSING untouched when cancellation reaches the update after completion
- [정상] `VideoUploadDialog` — should abort the transfer and send one keepalive DELETE when the user closes the dialog or pagehide fires
- [경계] `sweep` — should remove a late PUT before 24 hours elapse when the upload was cancelled or expired

## 기대값이 바뀌는 기존 테스트

없음

## 준비 코드만 바뀌는 기존 테스트

없음. #193–195에서 추가할 저장 작업·스튜디오 화면의 준비 데이터는 Red 전에 재대조한다.

## AC 대조

AC는 GitHub 순서다. 테스트 번호는 위 체크박스의 문서 순서(1부터)다. AC의 예시값은 그대로 재현한다. 시간은 제어 가능한 시계로, 경합은 두 실행이 같은 지점에 도달했는지 확인한 뒤 검증한다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. Given 2분짜리 MP4(H.264, AAC), When 스튜디오에서 제목을 정하고 올린다, Then 진행률이 보이고, 확인이 끝나면 공개되어 채널 페이지에서 재생된다. "다시보기" 표시는 없다. 소리가 없는 MP4도 된다 | 테스트 + 수동 확인 | 1, 2, 7, 23 · 실제 브라우저 재생은 아래 ‘로컬 재생 확인’ |
| 2. Given 확장자만 `.mp4`인 다른 파일, H.264가 아닌 MP4, 30분을 넘는 MP4, 신고한 크기와 다른 파일, When 올리기를 마친다, Then 공개되지 않고 객체가 바로 지워져 자리가 비며 스튜디오에 이유가 보이고 "다시 시도"는 없다. 300MB를 넘는 크기로 시작하면 400 `VIDEO_TOO_LARGE`다 | 테스트 | 8, 9, 24, 25, 26 |
| 3. Given 다른 주소나 서버의 파일을 가리키게 만든 영상 파일, When 서버가 확인한다, Then 그 주소와 파일을 읽지 않고 거절한다 | 테스트 | 27 |
| 4. Given 확인이 끝난 동영상, When 같은 서명 주소로 다른 파일을 올린다, Then 재생되는 영상은 바뀌지 않는다 | 테스트 | 10, 11 |
| 5. Given 한 채널, When 시작 요청을 동시에 두 번 보낸다, Then 하나만 시작되고 다른 하나는 409 `VIDEO_UPLOAD_IN_PROGRESS`다. "이전 것을 취소하고 올리기"를 누르면 이전 것이 지워지고 새로 시작된다. 완료를 두 번 알려도 동영상은 하나다 | 테스트 | 3, 12, 13 |
| 6. Given 업로드 자리가 파일 하나만큼 남았다, When 두 채널이 동시에 시작한다, Then 하나만 시작되고 다른 하나는 409 `VIDEO_STORAGE_FULL`이며 이미 있는 동영상은 지워지지 않는다 | 테스트 | 14, 15 |
| 7. Given 24시간 안에 10번 시작한 채널, When 또 시작한다, Then 429다. 취소한 것은 세고, 자리가 없거나 이미 올리는 중이라 거절된 것은 세지 않는다. Redis가 멈추면 횟수만 건너뛰고 나머지 한도는 지켜진다 | 테스트 | 4, 16, 17, 28 |
| 8. Given 올리는 중, When 취소하거나 화면을 닫는다, Then 1분 안에 자리가 비고 새로 올릴 수 있다. 연결이 끊겨 취소가 오지 못했으면 1시간 10분 뒤 자리가 빈다. 어느 쪽이든 올라간 파일은 24시간 안에 지워진다 | 테스트 | 5, 18, 19 |
| 9. Given 확인하는 동안 저장소가 멈췄다, When 저절로 다시 해도 5번 실패한다, Then "저장하지 못했습니다. 다시 시도해 주세요"가 보이고 24시간 안에 "다시 시도"로 끝낼 수 있다 | 테스트 | 20, 29 |
| 10. Given 데모 준비 스크립트, When 두 번 돌린다, Then 데모 채널마다 짧은 동영상이 하나씩만 있다. 저장소 설정이 비어 있으면 올리기는 503이고 스크립트는 그 이유를 알린다 | 테스트 | 6, 30 |

**커버리지:** AC 10개 / 시나리오 33개 / 미커버 0개 / 테스트 아닌 확인 1개 (설계 기준, 실행 전)

## 로컬 재생 확인

화면 단위 테스트는 미디어 이벤트를 대신 발생시키므로 실제 디코딩과 재생 진행은 로컬 전체 스택에서 확인한다. 스튜디오에서 직접 만든 2분짜리 유음·무음 MP4를 각각 올린다. 진행률, 검증 전 비노출, 공개 뒤 채널에서 다시보기 표시 없이 실제 재생되는지 확인한다. 영상 ID와 시각, 결과만 남기고 서명 주소는 제외한다.

결과: 2026-12-29 KST, localhost:8000의 Chrome headless에서 각각 120초 MP4를 확인했다. 완료를 알리기 전 공개 조회는 404였다. 공개 뒤 채널에서 제목을 확인하고 다시보기 표시 없는 카드를 눌러 실제 재생했다.

- 00:25:16 영상 1, 대시보드, H.264·AAC. 진행률 0% 확인, 2.13초까지 25프레임 재생.
- 00:25:24 영상 2, 동영상 목록, H.264·무음. 진행률 0→100%, 2.12초까지 26프레임 재생.
- 00:25:45 영상 3, 대시보드, H.264·AAC. 진행률을 끝까지 다시 확인해 0→100%, 2.17초까지 26프레임 재생.
- 확인에 쓴 영상 3개는 삭제 요청 204를 받았다. 임시 저장소 설정을 원복했다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 다른 채널의 파일 확정 | 시나리오 | [예외] `complete` — should leave the upload untouched with 404 on complete and 204 on delete when another streamer uses its id |
| 취소 후 공개 | 시나리오 | [경계] `complete` — should prevent publication after cancellation and keep a single processing job if completion wins when cancellation races with completion |
| 허용하지 않은 출처 접근 | 시나리오 | [예외] `putVideo` — should deny other origins and allow signed PUT and range GET from the app when the browser checks storage access |
| 객체 없는 완료 | 시나리오 | [예외] `process` — should show 올리지 못했습니다. 다시 시도해 주세요 without retry and free the reservation when completion arrives without an object |
| 빈 파일 예약 | 시나리오 | [경계] `start` — should reject zero bytes and issue a ticket for one byte pending inspection when declared size reaches the lower bound |

위 위험은 AC에 보강할 항목이다. 근거는 PRD와 사양 12절이다.

## Red 기록

- 재리뷰 후 추가 2건. 백엔드 종료 1, 다섯 번째 선점 중단 뒤 TOO_LARGE 대신 STORE_FAILED. 프런트 종료 1, 404 뒤 제목 입력이 비활성으로 남았다. 시나리오 대조 47건 일치.

- 리뷰 후 추가 4건. 백엔드 종료 1 (39건 중 3건 실패). 분할 영상 FAILED, 늦은 객체 잔존, TOO_LARGE 대신 UPLOAD_MISSING. 프런트 종료 1 (5건 중 1건 실패). 완료 응답 유실 후 시작 요청이 2건이었다. 시나리오 대조 45건 일치.

- 검증 후 추가 8건. 백엔드 종료 1 (36건 중 2건 실패). 이전 삭제 12건이 앞서면 60초에 취소 행이 1건 남았다. 범위 조회 성공 뒤 ffprobe가 503을 받으면 5번 중 1번만 시도했다. 프런트 종료 0 (4건). 기존 동작으로 선언한 6건 통과. 시나리오 대조 41건 일치.

- 백엔드 Gradle 종료 1. VideoUploadServiceTest 29건 모두 실패. 시작 요청의 201·400·409·503 대신 405. 프런트 Vitest 종료 1. VideoUploadDialog 3건·데모 2건은 미구현, StudioVideosPage 2건은 사유 문구가 없어 실패. 기존 9건 통과.
- 7·30·32는 화면과 API를 함께 검사한다. 시나리오 이름은 프런트에, API의 보강 검사는 JUnit 메서드 이름에 둔다.
- SeaweedFS 4.59의 서명 조건을 별도 확인하고 VD6에 기록했다. 실제 재생은 4단계에서 확인한다.
- check-scenarios.mjs 196 main 결과 시나리오 33 · 더한 테스트 33 · 시나리오에만 0 · 테스트에만 0 · 개수 불일치 0

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- Delete의 cancel 이름 충돌을 cancelActive로 고쳤다. 유음 영상 생성에서 ffmpeg 입력 순서와 MP3 표본 주파수를 44100Hz로 바로잡았다. 재실행에서 업로드 API 405로 실패했다.


## Green 기록

- 재리뷰 후 추가 2건 포함 시나리오 47건. 백엔드 VideoUploadServiceTest 40건, 프런트 VideoUploadDialog 6건, 타입 검사와 변경 파일 oxlint 통과. check-green-tests.mjs 종료 0. 재선점에서 거절 사유 조건을 빼면 interruptedFifthAttempt가 실패했다. 조건을 복원했다.

- 리뷰 후 추가 4건 포함 시나리오 45건. 백엔드 동영상 패키지 143건, 프런트 18건, 타입 검사와 변경 파일 oxlint 통과. check-green-tests.mjs 종료 0.

- 검증 후 추가 8건 포함 시나리오 41건. 백엔드 동영상 패키지 140건과 프런트 VideoUploadDialog 4건 통과. 기존 시청 기록의 정렬 테스트 2건이 한 번 실패했으나 해당 클래스와 패키지 재실행은 통과했다. check-green-tests.mjs 종료 0. 취소 대기 우선순위를 조정하고 ffprobe의 입력 형식 오류만 즉시 거절한다.

- 33개 시나리오 통과. 백엔드 동영상 패키지 133건, 프런트 동영상·대시보드·데모 36건 통과. 프런트 타입 검사와 변경 파일 oxlint 통과. 전체 검증은 6단계에서 한 번 실행한다. 커버리지 명령은 미설정이다.
- SeaweedFS 4.59에서 최초 PUT과 재전송, 서명한 길이, CORS, 부분 GET을 확인했다. 2분 유음·무음 MP4와 1800·1801초 경계를 ffmpeg로 만들어 검사했다. 브라우저 재생은 4단계에서 확인한다.
- 1차 실패는 MP4 참조 이름을 읽고 버퍼 위치를 넘기지 않은 문제, 복사 시 MyBatis의 단일 인자 이름 누락, 파일 선택 시 브라우저 기본 검증과 제출 조건 중복이었다. 수정 후 동영상 카드의 업로드 영상 길이를 스튜디오와 같은 분·초 형식으로 맞췄다.
- ffprobe는 외부 참조를 무시할 수 있어 서명 GET의 범위 요청으로 MP4의 참조 항목을 먼저 검사한다. 사용 중인 SDK는 객체 읽기만 제공하며, 별도 MP4 파서 의존성은 추가하지 않았다.

### 준비 코드 수정

- VideoUploadDialog.test.tsx:66 목 호출 목록을 vi.mocked로 타입 지정해 TS2339를 해결했다. 호출 목록과 기대값은 같다.

- VideoUploadServiceTest.java:488 기존 공개 영상 12건의 완료 시각을 채워 실제 READY 행과 일치시켰다. 누락 시 12건도 미완료 취소로 분류됐다. 단언은 그대로다.

- VideoIntegrationTest.java:127,507 동시 작업자의 생성자에 업로드 처리기를 추가했다.
- VideoUploadServiceTest.java:72 테스트용 버킷에 앱 출처를 지정했다.
- VideoUploadDialog.test.tsx:51 진행률에서 멈추는 Promise를 프로젝트의 ES2023에 맞췄다.

### 장치에 기대는 테스트

- should reject a second UPLOADING row for the same channel even when both inserts bypass the service — V40__video_upload.sql:1 채널별 유일 인덱스
- should preserve the first completion timestamp and reject completion after cancellation when both orders are forced — VideoMapper.xml:41 완료 상태 조건
- should leave PROCESSING untouched when cancellation reaches the update after completion — VideoMapper.xml:292 삭제 상태 조건
- should free the reserved bytes by 60 seconds even with earlier deletions waiting when a full upload is cancelled — VideoMapper.xml:147 취소 우선순위

- should return one 201 and one 409 VIDEO_UPLOAD_IN_PROGRESS when two starts race for one channel — VideoQuotaService.java:74–76 진행 중 확인, V40__video_upload.sql:1 채널별 유일 인덱스
- should allocate one exact fit and return 409 VIDEO_STORAGE_FULL without evicting existing videos when two channels race for the last slot — VideoQuotaService.java:73 UPLOAD 기준 행 잠금
- should preserve the previous upload and reject replacement when pending deletion leaves the reservation one byte short — VideoUploadService.java:48–54 대체와 신규 예약을 묶는 트랜잭션
- should return 202 twice and create one video when two completion notifications race — VideoMapper.xml:39–43 상태 조건부 변경
- should prevent publication after cancellation and keep a single processing job if completion wins when cancellation races with completion — VideoMapper.xml:39–43 완료 상태 조건과 deleteVideo의 상태 조건
- should allow the tenth start and reject the eleventh with 429 VIDEO_UPLOAD_LIMITED when cancelled and failed starts fall within 24 hours — UploadRateLimiter.java:23–25 Redis Lua 판정과 기록



---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — Given 2분짜리 MP4(H.264, AAC), When 스튜디오에서 제목을 정하고 올린다, Then 진행률이 보이고, 확인이 끝나면 공개되어 채널 페이지에서 재생된다. "다시보기" 표시는 없다. 소리가 없는 MP4도 된다

✅ 충족
- 테스트: `should show progress and publish a playable channel video without replay badges only after verification when a titled two minute H264 AAC MP4 is uploaded` (VideoUploadDialog.test.tsx:49), `silent` (VideoUploadServiceTest.java:501), 제목 `title`·`invalid` (263, 348)
- 구현: VideoUploadDialog.tsx:57–72, videoUpload.ts:24–39, VideoCard.tsx:46, UploadProcessor.java:96–103, VideoMapper.xml:69–74
- 근거: 화면에서 제목·50%·완료 통지 순서를 확인했다. 무음 영상은 확인 전 목록이 비고 처리 후 120초 공개다. 수동 확인은 이 문서의 로컬 재생 확인 124–133행에서 유음·무음 모두 0→100%, 공개 전 404와 공개 뒤 다시보기 표시 없이 각각 26프레임 재생을 확인했다.

### AC 2 — Given 확장자만 `.mp4`인 다른 파일, H.264가 아닌 MP4, 30분을 넘는 MP4, 신고한 크기와 다른 파일, When 올리기를 마친다, Then 공개되지 않고 객체가 바로 지워져 자리가 비며 스튜디오에 이유가 보이고 "다시 시도"는 없다. 300MB를 넘는 크기로 시작하면 400 `VIDEO_TOO_LARGE`다

✅ 충족
- 테스트: `upper`, `duration`, `formats`, `size`, `rejected` (VideoUploadServiceTest.java:275, 512, 545, 553, 237), `should show the matching reason without retry and release bytes immediately after object deletion when validation rejects a file` (StudioVideosPage.test.tsx:51)
- 구현: VideoUploadService.java:39, UploadProcessor.java:83–103, Mp4Inspection.java:44–64, VideoMapper.xml:52–55, StudioVideosPage.tsx:20–24, 149
- 근거: 314572800/314572801바이트, 1800/1801초 양쪽을 확인했다. 잘못된 형식과 길이 불일치는 비공개, 실패 사유, 재시도 불가, 객체 없음, 0바이트를 함께 검증한다. 화면은 사유별 문구와 버튼 부재를 확인한다.

### AC 3 — Given 다른 주소나 서버의 파일을 가리키게 만든 영상 파일, When 서버가 확인한다, Then 그 주소와 파일을 읽지 않고 거절한다

✅ 충족
- 테스트: `should reject without reading external URLs or local files when an input references another resource during probe or thumbnail extraction` (VideoUploadServiceTest.java:563–591)
- 구현: Mp4References.java:24–52, 62–67, Mp4Inspection.java:33–37, 83–86
- 근거: 외부 URL과 로컬 파일을 각각 dref에 넣고 거절과 외부 서버 요청 0건을 확인했다. 로컬 파일 읽기 횟수는 직접 세지 않는다. 두 입력 모두 검사와 썸네일 생성 이전에 자체 파일 참조 외의 dref를 거절한다.

### AC 4 — Given 확인이 끝난 동영상, When 같은 서명 주소로 다른 파일을 올린다, Then 재생되는 영상은 바뀌지 않는다

✅ 충족
- 테스트: `should preserve the verified playback bytes when a second PUT uses the original ticket after publication` (VideoUploadServiceTest.java:527), `copy` (627), `cors` (654)
- 구현: S3VideoStore.java:150–156, UploadProcessor.java:27–35, 67–80, VideoQuotaService.java:83–90
- 근거: 실제 SeaweedFS에 같은 길이의 다른 파일로 다시 PUT하면 412이고 재생 주소의 바이트는 원본과 같다. 복사 경로는 두 배에서 1바이트 부족할 때 대기하고 자리가 나면 새 이름으로 공개한 뒤 원본을 제거했다. PRD video.md:176에 서명 조건 확인 기록이 있다.

### AC 5 — Given 한 채널, When 시작 요청을 동시에 두 번 보낸다, Then 하나만 시작되고 다른 하나는 409 `VIDEO_UPLOAD_IN_PROGRESS`다. "이전 것을 취소하고 올리기"를 누르면 이전 것이 지워지고 새로 시작된다. 완료를 두 번 알려도 동영상은 하나다

⚠️ 부분 충족
- 테스트: `sameChannel`, `replaceFull`, `duplicate`, `cancelRace` (VideoUploadServiceTest.java:283, 302, 382, 393), `should cancel the previous upload and start a new one when 이전 것을 취소하고 올리기 is chosen with enough room` (VideoUploadDialog.test.tsx:73)
- 구현: VideoUploadService.java:48–58, 68–73, VideoQuotaService.java:73–76, V40__video_upload.sql:1, VideoMapper.xml:27–46, 288–290
- 근거: 201과 409, 202 두 번과 선점 한 건, 자리 부족 시 이전 행 유지까지 확인했다. 화면은 교체 요청만 확인한다. 서버에서 교체 성공 후 이전 객체가 지워지는 사례는 빠졌다. 유일 인덱스와 완료·삭제 상태 조건을 각각 제거해도 관련 테스트가 통과했다. 완료 중복은 최초 완료 시각을 다시 기록해도 잡지 못한다.

### AC 6 — Given 업로드 자리가 파일 하나만큼 남았다, When 두 채널이 동시에 시작한다, Then 하나만 시작되고 다른 하나는 409 `VIDEO_STORAGE_FULL`이며 이미 있는 동영상은 지워지지 않는다

✅ 충족
- 테스트: `should allocate one exact fit and return 409 VIDEO_STORAGE_FULL without evicting existing videos when two channels race for the last slot` (VideoUploadServiceTest.java:291), `replaceFull` (302)
- 구현: VideoQuotaService.java:72–79, VideoMapper.xml:18–25, VideoUploadService.java:48–58
- 근거: 999999999바이트가 찬 상태에서 두 채널이 각각 1바이트를 요청한다. 201과 409, 기존 READY 한 건, DELETING 0건을 검증한다. 잠금만 제거한 재검사에서 둘 다 201이었다.

### AC 7 — Given 24시간 안에 10번 시작한 채널, When 또 시작한다, Then 429다. 취소한 것은 세고, 자리가 없거나 이미 올리는 중이라 거절된 것은 세지 않는다. Redis가 멈추면 횟수만 건너뛰고 나머지 한도는 지켜진다

✅ 충족
- 테스트: `daily`, `rolling`, `refused`, `offline` (VideoUploadServiceTest.java:314, 325, 251, 359)
- 구현: UploadRateLimiter.java:20–27, 36–54, VideoUploadService.java:46–64, VideoQuotaService.java:73–79
- 근거: 취소 9건과 실패 1건 뒤 429다. Redis 시각 기준 86399초에는 거절, 86400초에는 허용한다. 진행 중과 공간 부족 거절 뒤에는 최초 1건만 남는다. Redis 연결 실패를 주입해도 진행 중과 공간 부족은 각각 409다.

### AC 8 — Given 올리는 중, When 취소하거나 화면을 닫는다, Then 1분 안에 자리가 비고 새로 올릴 수 있다. 연결이 끊겨 취소가 오지 못했으면 1시간 10분 뒤 자리가 빈다. 어느 쪽이든 올라간 파일은 24시간 안에 지워진다

⚠️ 부분 충족
- 테스트: `cancelActive`, `timeout`, `late` (VideoUploadServiceTest.java:425, 442, 460)
- 구현: VideoUploadDialog.tsx:27–48, 63–72, videoUpload.ts:42–44, VideoUploadService.java:77–78, VideoScheduler.java:48–50, 64–75, VideoCleanup.java:35–54, 64–72, 112–113
- 근거: 직접 DELETE하고 10초 뒤 작업을 돌려 객체 삭제와 재시작을 확인했다. 4199/4200초 만료와 두 취소 방식의 늦은 PUT은 3시간 후 정리한다. 화면 닫기·pagehide에서 DELETE를 보내는 단언이 없다. 한 회차에 한 건씩 처리하므로 삭제 대기가 길면 1분 안에 용량을 반환하는지 확인할 수 없다. 60초와 24시간의 경계 근거도 없다.

### AC 9 — Given 확인하는 동안 저장소가 멈췄다, When 저절로 다시 해도 5번 실패한다, Then "저장하지 못했습니다. 다시 시도해 주세요"가 보이고 24시간 안에 "다시 시도"로 끝낼 수 있다

⚠️ 부분 충족
- 테스트: `retry`, `window` (VideoUploadServiceTest.java:596, 481), `should show public retryable failure and both recording limit messages when the studio opens` (StudioVideosPage.test.tsx:117), 만료 및 중복 클릭 (158)
- 구현: VideoWorker.java:38–45, StudioVideoService.java:36–37, 86–89, VideoMapper.xml:292–294, StudioVideosPage.tsx:24, 149–150, Mp4Inspection.java:89–94
- 근거: 크기 조회에 다섯 번 예외를 주입한 경우와 복구 후 공개, 최초 완료 기준 86399/86400초, 화면 문구와 버튼을 확인했다. 크기 조회 뒤 ffprobe가 저장소 연결 실패로 비정상 종료하면 UNREADABLE로 분류되어 UploadProcessor.java:90–93에서 삭제를 시도한다. 저장소 장애가 검사 중에 발생하는 경우까지 재시도하는지 확인해야 한다.

### AC 10 — Given 데모 준비 스크립트, When 두 번 돌린다, Then 데모 채널마다 짧은 동영상이 하나씩만 있다. 저장소 설정이 비어 있으면 올리기는 503이고 스크립트는 그 이유를 알린다

✅ 충족
- 테스트: `should leave one generated short video per demo channel when setup runs twice` 및 `should report the missing setting and return 503 VIDEO_STORE_UNAVAILABLE on start when storage is not configured` (prepareVideo.test.ts:9, 33), `disabled` (VideoUploadServiceTest.java:371)
- 구현: demo/setup.mjs:122, demo/prepareVideo.mjs:3–29, VideoUploadService.java:38
- 근거: 채널마다 호출하는 준비 함수를 같은 세션에서 두 번 실행해 생성 1건과 PUT 1건을 확인했다. ffmpeg로 5초 영상을 만든다. 503과 코드 전달을 서버·준비 함수에서 각각 확인했다. 전체 데모 스크립트는 실행하지 않았다.

### 요약

AC 10개 중 — ✅ 7 / ⚠️ 3 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [정상] `start` — should start a replacement and delete the previous object when both reservations fit
- [ ] [경계] `insertUpload` — should reject a second UPLOADING row for the same channel even when both inserts bypass the service
- [ ] [경계] `complete` — should preserve the first completion timestamp and reject completion after cancellation when both orders are forced
- [ ] [경계] `deleteVideo` — should leave PROCESSING untouched when cancellation reaches the update after completion
- [ ] [정상] `VideoUploadDialog` — should abort the transfer and send one keepalive DELETE when the user closes the dialog or pagehide fires
- [ ] [경계] `delete` — should free the reserved bytes by 60 seconds even with earlier deletions waiting when a full upload is cancelled
- [ ] [경계] `sweep` — should remove a late PUT before 24 hours elapse when the upload was cancelled or expired
- [ ] [예외] `process` — should preserve the object and offer retry after five storage failures when ffprobe loses the connection after the size check

### 가짜 테스트 목록

발견하지 않았다. AC 5의 교체 성공과 AC 8의 화면 닫기는 테스트 이름보다 실제 단언의 범위가 좁다. 위 시나리오로 보완한다.

### 변이 검사

HEAD의 backend와 infra/nginx/nginx.conf를 임시 폴더에 추출했다. 아래는 실행 전 지정한 실패 대상과 실제 결과다. 이름은 VideoUploadServiceTest의 메서드다. 묶음마다 파일을 복원했다.

| 묶음 | 제거한 장치 또는 변경 | 실패 예상 | 결과 |
| --- | --- | --- | --- |
| A | 진행 중 확인, 완료 상태 조건, 4200초를 4201초로 변경, 재시도 기한 조건 | sameChannel, cancelRace, timeout, window | cancelRace만 통과. 개별 재실행도 동일 |
| B | 유일 인덱스, 삭제 상태 조건, 일일 횟수 판정, 5회 실패를 6회로 변경 | sameChannel, cancelRace, daily, retry | 앞 두 건 통과. 개별 재실행도 동일 |
| C | UPLOAD 기준 행 잠금, 고아 정리 기준을 24시간으로 변경, 거절 횟수 복구 | lastSlot, late, refused | lastSlot만 통과. 개별 재실행은 모두 실패. 잠금 제거 시 201 두 건 |
| D | 교체를 별도 트랜잭션으로 커밋, Redis 기록, 삭제 후 행 제거 | replaceFull, daily, cancelActive | 모두 실패 |
| E | 용량 비교, 중복 완료 인정 | lastSlot, replaceFull, refused, offline, duplicate | 모두 실패 |
| F | 24시간 이전 기록 제거, 완료 상태 조건 | rolling, duplicate | duplicate만 통과. 개별 재실행도 동일 |
| G | 완료 상태 조건 | window | 통과. 두 번째 완료 통지 없이 기한만 확인하는 테스트다 |

A의 진행 중 확인 제거 시 중복 키 예외로 실패했다. B의 인덱스 제거는 서비스가 먼저 막았다. A와 B의 경합은 시작 지점만 맞추므로 완료·삭제 순서를 강제하지 않는다. F에서는 두 번의 UPDATE를 허용해도 행과 작업 수가 하나다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 규칙 확인.
2. `rg -n "^## " docs/result/scenarios/issue-196.md`, `rg -n "②|6. GitHub" C:\tdd-harness\skills\test-scenarios\SKILL.md` → AC와 경계 규칙 확인.
3. `git status -sb`, `git diff --name-only main...HEAD`, `Get-Date -Format yyyy-MM-dd` → feat/video/issue-196, 변경 파일과 2026-12-29 확인.
4. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-196.md`에서 105–134, 43–92행 → AC 10개, 재생 기록, 시나리오 33개 확인.
5. `rg -n 'should |void |@DisplayName'`으로 VideoUploadServiceTest.java, VideoIntegrationTest.java, `rg -n "should |it\("`으로 prepareVideo.test.ts, VideoUploadDialog.test.tsx, StudioVideosPage.test.tsx 확인. `rg -n "upload|Upload|retry|deleteVideo|quota|UPLOADING" backend/src/main/resources/mapper/video/VideoMapper.xml` → 상태 변경 위치 확인.
6. `Get-Content -Encoding UTF8`로 V40__video_upload.sql, VideoUploadServiceTest.java 55–500행, VideoUploadService.java, VideoQuotaService.java, UploadRateLimiter.java, VideoScheduler.java, VideoMapper.xml 18–78·283–307행 확인 → 요청·경합·정리 단언 대조.
7. `Get-Command ffmpeg,java,node,git`, `rg --files -g "*mutat*" C:/tdd-harness`, `Get-ChildItem backend -Name`, `Get-ChildItem "$HOME/.jdks" -Name`, `Get-Command docker,tar`, `Get-Content -Encoding UTF8 backend/build.gradle.kts` → PATH에 java는 없고 liberica-21.0.7 및 실행 도구 확인.
8. `rg -n`으로 StudioVideoService.java의 delete·retry, VideoWorker.java의 claim·attempt, TestcontainersConfiguration.java의 Oracle 재사용 확인. VideoQuotaServiceTest.java는 경로 없음. `Get-Content -Encoding UTF8`으로 VideoUploadServiceTest.java 501–681행, StudioVideoService.java 28–94행 확인. `docker ps --format "{{.Image}}"` → 샌드박스에서 접근 거절.
9. `rg -n`으로 VideoCleanup.java, UploadProcessor.java, frontend/package.json, StudioVideosPage.tsx의 처리·테스트 경로 확인. `Get-Content -Encoding UTF8`으로 VideoUploadDialog.tsx, videoUpload.ts, prepareVideo.test.ts, prepareVideo.mjs, VideoUploadDialog.test.tsx 42–100행, StudioVideosPage.test.tsx 47–64·117–131·158–179행 확인. `rg -n`으로 demo/setup.mjs, S3VideoStore.java, VideoCard.tsx의 연결 확인.
10. `git archive --format=tar --output="$checkRoot/archive.tar" HEAD backend infra/nginx/nginx.conf`, `tar -xf "$checkRoot/archive.tar" -C $checkRoot`, `.\gradlew.bat --offline test --tests 'VideoUploadServiceTest*' --console=plain` → 임시 사본 원본 통과.
11. `Get-Content -Encoding UTF8`으로 Mp4Inspection.java, Mp4References.java, VideoCleanup.java 34–116행, demo/setup.mjs 107–125행 확인. `rg -n`으로 video.md의 VD3·VD6, VideoMapper.xml의 상태, StudioDashboardPage.tsx의 업로드 연결 확인.
12. 임시 사본에서 `Get-Content -Raw -Encoding UTF8` 또는 `[IO.File]::ReadAllText`로 읽고 `[IO.File]::WriteAllText`로 변이·복원. `.\gradlew.bat --offline test --console=plain`에 대상별 `--tests 'VideoUploadServiceTest*메서드명'`을 붙여 A 실행 → 4건 중 3건 실패. `Get-ChildItem build/test-results/test -Filter 'TEST*xml'` 및 XML 확인.
13. A 개별 재실행을 준비할 때 필터 생성 오류로 대상이 비어 전체 테스트가 4회 실행됐다. 변이가 없는 임시 사본이었다. `Get-ChildItem`으로 샌드박스 임시 폴더 경로를 확인했으나 없었고 실제 임시 폴더에서 XML을 확인했다. 마지막 회차 1815건 중 14건 실패. `Get-ChildItem ... -Filter '*.xml'`과 `Get-Content -Encoding UTF8 -Raw`으로 실패 확인 → 사본에 없는 mediamtx.yml과 perf SQL 때문에 13건, VideoDiscoveryTest의 최근 시청 101번째 기록 단언 1건. 전체 실행은 판정에 쓰지 않았다.
14. 빈 필터이면 중단하도록 수정. 12번과 같은 명령으로 A 개별 4회, B·C·D·E·F·G, B 개별 4회, C 개별 3회, F 개별 2회 실행 → 위 변이 표와 같다.
15. `git diff --stat`, `rg -n`으로 AC 검증 절 유무, VideoUploadController.java, S3VideoStore.java, StudioVideoServiceTest.java, frontend/src의 테스트, demo/setup.mjs 확인. `Get-Content -Encoding UTF8 docs/result/prd/video.md` 154–175행 확인. 프론트 테스트의 pagehide·cancelUpload·replacePrevious·VIDEO_UPLOAD_IN_PROGRESS 검색은 VideoUploadDialog.test.tsx:74, 81 두 건이다.
16. `Get-FileHash`로 첫 파일의 줄바꿈 차이 발견. `Get-Content -Raw -Encoding UTF8`로 CRLF를 LF로 맞춰 7개 파일 대조 → 전부 동일. `.\gradlew.bat --offline test --tests 'VideoUploadServiceTest*' --console=plain --rerun-tasks`와 XML 집계 → 29건 통과.
17. frontend에서 `npm test -- VideoUploadDialog.test.tsx StudioVideosPage.test.tsx prepareVideo.test.ts` → 3파일 16건 통과.
18. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-196.md` 177–185, 111–120행 → 지정 장치와 AC 문구 확인.

---

## AC 검증 (재검증 2026-12-29)

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 5 — Given 한 채널, When 시작 요청을 동시에 두 번 보낸다, Then 하나만 시작되고 다른 하나는 409 `VIDEO_UPLOAD_IN_PROGRESS`다. "이전 것을 취소하고 올리기"를 누르면 이전 것이 지워지고 새로 시작된다. 완료를 두 번 알려도 동영상은 하나다

✅ 충족
- 테스트: `sameChannel`, `uniqueChannel`, `replace`, `replaceFull`, `firstCompletion`, `staleDelete`, `duplicate`, `cancelRace` (VideoUploadServiceTest.java:318, 254, 268, 337, 417, 433, 442, 453), `should cancel the previous upload and start a new one when 이전 것을 취소하고 올리기 is chosen with enough room` (VideoUploadDialog.test.tsx:109)
- 구현: VideoUploadDialog.tsx:56–63, 80–83, VideoUploadService.java:48–58, 68–73, VideoQuotaService.java:72–79, V40__video_upload.sql:1, VideoMapper.xml:27–46, 291–292, VideoCleanup.java:35–54
- 근거: 동시 시작은 201과 409 한 번씩이다. 서비스 밖에서 두 번째 행을 넣어도 중복 키로 거절된다. 화면은 교체 버튼을 누르면 replacePrevious를 보낸다. 서버는 기존 3바이트 객체가 있는 상태에서 새 4바이트 업로드를 발급하고 삭제 작업 뒤 이전 객체와 행을 없애 4바이트만 남긴다. 1바이트 부족할 때는 이전 행을 유지한다. 중복 완료 두 건은 202이고 선점은 한 번이다. 1초 뒤 다시 알려도 최초 시각을 유지한다. 취소 먼저면 완료 404, 완료 먼저면 뒤늦은 삭제 UPDATE가 0행이다. 첫 검증에서 빠졌던 교체 성공과 순서별 단언을 추가해 확인했다.

### AC 8 — Given 올리는 중, When 취소하거나 화면을 닫는다, Then 1분 안에 자리가 비고 새로 올릴 수 있다. 연결이 끊겨 취소가 오지 못했으면 1시간 10분 뒤 자리가 빈다. 어느 쪽이든 올라간 파일은 24시간 안에 지워진다

⚠️ 부분 충족
- 테스트: `should abort the transfer and send one keepalive DELETE when the user closes the dialog or pagehide fires` (VideoUploadDialog.test.tsx:53), `queuedCancellation`, `cancelActive`, `timeout`, `beforeDeadline`, `late` (VideoUploadServiceTest.java:485, 502, 519, 537, 554)
- 구현: VideoUploadDialog.tsx:27–48, videoUpload.ts:42–44, VideoUploadService.java:77–78, VideoMapper.xml:24–25, 49–50, 146–148, VideoScheduler.java:48–50, 64–75, VideoWorker.java:31–50, VideoCleanup.java:35–54, 64–72, 112–113, ReplayProcessor.java:146–153, S3VideoStore.java:65–69
- 근거: 취소 버튼과 pagehide 각각 전송 중단 한 번, keepalive DELETE 한 번, 완료 통지 0건을 확인했다. 기존 삭제 12건이 앞서도 10초마다 작업을 직접 실행하면 60초에 취소 행이 사라지고 다시 시작된다. 4199초에는 유지하고 4200초에 만료 처리와 삭제를 차례로 직접 호출하면 재시작된다. 두 방식 모두 늦은 PUT이 3시간 및 86399초에 정리된다. 실제 정리는 2시간 지난 고아 객체를 매시간 지운다.
- 남은 갭: 실제 저장 작업은 한 건이 끝난 뒤 10초를 기다린다. 두 서버가 모두 60초 넘게 걸리는 다시보기 저장 중이면 취소 우선순위가 있어도 그동안 새 삭제를 선점하지 못한다. 다시보기 변환은 5분, 저장소 PUT은 10분까지 기다린다. 만료 회차도 별도 주기로 DELETING만 설정하며 삭제 전까지 용량에 포함된다. `rg -n 'VideoScheduler|VideoWorker|runOnce\(|queuedCancellation|timeout\(' backend/src/test/java/com/livestream/video -g '*Test.java'`에서 해당 테스트는 VideoUploadServiceTest.java:485, 519였다. 두 테스트 모두 작업이 비어 있는 시각에 직접 실행했다. 취소·만료 회수에 별도 실행 경로를 두고 저장 중에도 기한 내 재시작되는지 검증한다.

### AC 9 — Given 확인하는 동안 저장소가 멈췄다, When 저절로 다시 해도 5번 실패한다, Then "저장하지 못했습니다. 다시 시도해 주세요"가 보이고 24시간 안에 "다시 시도"로 끝낼 수 있다

✅ 충족
- 테스트: `probeOffline`, `retry`, `window` (VideoUploadServiceTest.java:595, 735, 575), `should show public retryable failure and both recording limit messages when the studio opens` 및 `should hide the retry button at expiry without reloading a failed-only list and send only one request on a double click before expiry` (StudioVideosPage.test.tsx:117, 158)
- 구현: Mp4Inspection.java:33–43, 89–99, UploadProcessor.java:83–103, VideoWorker.java:38–45, StudioVideoService.java:36–37, 86–89, VideoMapper.xml:263–264, 295–296, StudioVideosPage.tsx:24, 50–53, 80–94, 149–150
- 근거: 실제 MP4의 크기와 범위 조회는 성공하고 ffprobe 요청에만 로컬 서버가 503을 반환했다. 0·60·180·420·900초에 실패 5건, STORE_FAILED, 재시도 가능, 객체와 용량 유지를 확인했다. 주소를 복구해 재시도하면 READY다. 크기 조회 장애도 복구 뒤 공개된다. ffprobe의 잘못된 입력만 즉시 거절하고 이 전송 오류는 저장 작업에서 재시도한다. 최초 완료 후 86399초에 허용하고 86400초에 409다. 화면에서 지정 문구, 중복 클릭 한 번 전송, 만료 시 버튼 제거를 확인했다.

### 요약

AC 3개 중 — ✅ 2 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `delete` — should free the full reservation by 60 seconds when both workers are still saving replays
- [ ] [경계] `expireUploads` — should permit restart at 4200 seconds when the cancellation request is lost and the save cycle is busy

### 가짜 테스트 목록

발견하지 않았다. AC 8의 직접 작업 호출은 작업 간 대기와 실행 시간을 검증하지 않는다.

### 장치에 기대는 테스트

- should reject a second UPLOADING row for the same channel even when both inserts bypass the service — V40__video_upload.sql:1 채널별 유일 인덱스
- should preserve the first completion timestamp and reject completion after cancellation when both orders are forced — VideoMapper.xml:41 완료 상태 조건
- should leave PROCESSING untouched when cancellation reaches the update after completion — VideoMapper.xml:292 삭제 상태 조건
- should free the reserved bytes by 60 seconds even with earlier deletions waiting when a full upload is cancelled — VideoMapper.xml:147 취소 우선순위

- should return one 201 and one 409 VIDEO_UPLOAD_IN_PROGRESS when two starts race for one channel — VideoQuotaService.java:74–76 진행 중 확인, V40__video_upload.sql:1 채널별 유일 인덱스
- should allocate one exact fit and return 409 VIDEO_STORAGE_FULL without evicting existing videos when two channels race for the last slot — VideoQuotaService.java:73 UPLOAD 기준 행 잠금
- should preserve the previous upload and reject replacement when pending deletion leaves the reservation one byte short — VideoUploadService.java:48–54 대체와 신규 예약을 묶는 트랜잭션
- should return 202 twice and create one video when two completion notifications race — VideoMapper.xml:39–43 상태 조건부 변경
- should prevent publication after cancellation and keep a single processing job if completion wins when cancellation races with completion — VideoMapper.xml:39–43 완료 상태 조건과 deleteVideo의 상태 조건
- should allow the tenth start and reject the eleventh with 429 VIDEO_UPLOAD_LIMITED when cancelled and failed starts fall within 24 hours — UploadRateLimiter.java:23–25 Redis Lua 판정과 기록

### 변이 검사

추가 장치만 임시 사본에서 한 묶음으로 바꿨다. 실행 전 지정한 다섯 테스트만 실패했고 나머지 31건은 통과했다.

| 변경 | 실패 예상 | 실제 실패 |
| --- | --- | --- |
| 유일 인덱스를 일반 인덱스로 변경 | uniqueChannel | 257행, 두 번째 삽입 성공 |
| 완료 UPDATE에서 UPLOADING 조건 제거 | firstCompletion | 424행, 최초 시각이 1초 뒤로 변경 |
| 삭제 UPDATE에서 상태 조건 제거 | staleDelete | 436행, 변경 0행 대신 1행 |
| 취소 우선순위 제거 | queuedCancellation | 496행, 60초에 취소 행 1건 잔존 |
| ffprobe의 오류 코드 판별 제거 | probeOffline | 624행, 5회 대신 1회 실패 후 종료 |

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 재검증 규칙 확인.
2. `rg -n "^## "`으로 시나리오 절, `rg -n "②"`로 test-scenarios 경계 규칙, `rg --files | rg`로 대상 경로 확인. `git status --short --branch`, `Get-Date -Format yyyy-MM-dd` → feat/video/issue-196, 2026-12-29.
3. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-196.md | Select-Object -Skip 120` → 첫 판정과 추가 장치 확인.
4. `rg -n`으로 VideoUploadServiceTest.java, VideoUploadDialog.test.tsx의 테스트 이름과 VideoMapper.xml의 상태 조건, `rg --files | rg`로 마이그레이션·검사·화면 파일 확인.
5. `Get-Content -Encoding UTF8`으로 VideoUploadServiceTest.java 107–271·272–636행, V40__video_upload.sql, Mp4Inspection.java, 시나리오 43–103행, TestcontainersConfiguration.java, VideoUploadServiceTest.java 55–105행, VideoUploadDialog.test.tsx 49–119행 → 추가 8건과 테스트 전용 저장소 확인.
6. `Get-Content -Encoding UTF8`으로 videoUpload.ts, VideoUploadService.java, VideoCleanup.java 33–122행, VideoUploadDialog.tsx 1–85행, VideoScheduler.java 40–92행, VideoMapper.xml 27–51·139–157·290–299행 → 교체·취소·정리 조건 확인.
7. `rg -n`으로 video.md, VideoQuotaService.java, application.yml, StudioVideosPage.tsx 및 테스트, StudioVideoService.java 확인. `git diff --name-only main...HEAD | rg 'Video|video|Mp4|Upload'`, `Get-Content -Encoding UTF8`으로 VideoWorker.java와 UploadProcessor.java 54–115행, `Get-Command ffprobe,ffmpeg,tar,node` → 대상 변경과 도구 확인.
8. `Join-Path $env:TEMP`와 `New-Item -ItemType Directory` → 샌드박스 임시 경로 접근 거절. 로컬 Temp에 임시 폴더 생성 후 `git archive --format=tar --output="$checkRoot/archive.tar" HEAD backend infra/nginx/nginx.conf`, `tar -xf "$checkRoot/archive.tar" -C $checkRoot` → 사본 준비.
9. 사본에서 `Get-Content -Raw -Encoding UTF8`, `[IO.File]::ReadAllBytes`, `[IO.File]::WriteAllText`로 위 5개 변경 후 `.\gradlew.bat --offline test --tests 'VideoUploadServiceTest*' --console=plain` → 36건 중 예상한 5건만 실패. `Get-ChildItem build/test-results/test -Filter 'TEST*VideoUploadServiceTest*xml'`과 XML 확인 후 `[IO.File]::WriteAllBytes`로 복원.
10. `git diff --stat` → 변경 없음. `Get-Content -Encoding UTF8`으로 StudioVideosPage.test.tsx 158–180행, VideoUploadServiceTest.java 734–753행, application.yml 26–29행 대조. `Get-ChildItem`과 XML 확인 → 빈 상위 스위트 1개 포함 11개 파일. 초기 PowerShell 객체 개수 37 대신 스위트별 tests 합계를 사용했다. `Get-Content -Raw -Encoding UTF8`으로 줄바꿈을 맞춰 사본과 원본 3파일 대조 → 전부 동일.
11. `.\gradlew.bat --offline test --tests 'VideoUploadServiceTest*' --console=plain --rerun-tasks` → 복원 후 성공. frontend에서 `npm test -- VideoUploadDialog.test.tsx StudioVideosPage.test.tsx` → 15건 통과.
12. `rg -n`으로 StudioVideosPage.tsx, Mp4References.java, 시나리오, VideoMapper.xml, VideoScheduler.java, S3VideoStore.java 확인. `Get-ChildItem`과 `Get-Content -Raw -Encoding UTF8`으로 XML의 tests를 `Measure-Object -Sum` → 36건 통과.
13. `rg -n`으로 ReplayProcessor.java, VideoConfiguration.java, S3VideoStore.java, spec-fixed.md, VideoMapper.xml, 동영상 테스트의 작업 경로 검색. `Get-Content -Encoding UTF8`으로 ReplayProcessor.java 142–161행, S3VideoStore.java 60–81행, VideoMapper.xml 24–26행 → 저장 작업 시간과 삭제 전 용량 포함 확인.
14. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-196.md | Select-Object -Skip 200 -First 11` → Green의 장치 목록 10건 대조.

나머지 AC는 첫 검증 판정을 유지한다.

### 갭 판단

- AC 8의 두 서버 동시 장기 저장 중 취소·만료 회수는 PRD VD2의 서버마다 한 번에 한 작업이라는 결정에 따라 별도 실행 경로를 추가하는 범위 밖이다. 작업자가 10초마다 실행 가능한 경우에는 60초 이내 반환을 확인했다. 두 작업자가 동시에 막혀도 1분을 보장하려면 취소·만료에 독립 처리 경로를 허용하는 설계 변경이 필요하다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ 채널별 UPLOADING 유일 인덱스 — V40__video_upload.sql:1
- ✅ 서명 조건 미지원 시 복사본과 원본을 함께 추적하는 열(시그니처의 복사 경로) — V40__video_upload.sql:3, VideoMapper.xml
- ✅ 채널별 24시간 시작 횟수와 거절분 반환 — UploadRateLimiter.java, VideoUploadService.java
- ✅ 앱 출처의 GET·PUT 및 허용 헤더 — compose.yml, application.yml, S3VideoStore.java
- ✅ POST /api/studio/videos/uploads 201 및 POST /api/studio/videos/{id}/complete 202 — VideoUploadController.java, UploadRequest.java, UploadTicket.java, VideoUploadService.java
- ✅ DELETE /api/studio/videos/{id}의 UPLOADING 취소 — StudioVideoService.java, VideoMapper.java, VideoMapper.xml
- ✅ VIDEO_TOO_LARGE 400, VIDEO_STORAGE_FULL·VIDEO_UPLOAD_IN_PROGRESS 409, VIDEO_UPLOAD_LIMITED 429, VIDEO_STORE_UNAVAILABLE 503 — ErrorCode.java
- ✅ #193 저장 작업과 저장소 클라이언트, #194 한도·삭제·정리 — VideoWorker.java, VideoScheduler.java, VideoCleanup.java, VideoQuotaService.java, VideoMapper.java, VideoMapper.xml, S3VideoStore.java, VideoStore.java, application.yml
- ✅ 업로드 검사 및 대표 이미지 — UploadProcessor.java, Mp4Inspection.java, Mp4References.java
- ✅ 스튜디오 진입·전송·상태 문구와 업로드 카드 — StudioVideosPage.tsx, StudioDashboardPage.tsx, VideoCard.tsx, VideoUploadDialog.tsx, videoUpload.ts
- ❌ 목록 밖: 기존 스튜디오 목록 스타일에 헤더 버튼 최소 높이 추가 — frontend/src/pages/StudioVideosPage.module.css:18
- ✅ 데모 파일 생성 및 업로드 — demo/setup.mjs, demo/prepareVideo.mjs
- ✅ 기존 작업자 생성자에 처리기 주입, 기존 단언 유지 — VideoIntegrationTest.java:127,507
- ✅ 기존 테스트에 거절 사유와 재시도 버튼 부재 사례 추가 — StudioVideosPage.test.tsx:51
- ✅ 이번 이슈의 테스트 준비에서 CORS 출처, 이전 공개 영상의 완료 시각, 대기 Promise 변경. 단언·테스트 이름·입력 상황 유지 — VideoUploadServiceTest.java:72,488, VideoUploadDialog.test.tsx:51
- ✅ 신규 업로드·데모 테스트 — VideoUploadServiceTest.java, VideoUploadDialog.test.tsx, prepareVideo.test.ts

### 🔴 1 — 분할된 정상 MP4를 형식 오류로 지운다
- 위치: `backend/src/main/java/com/livestream/video/Mp4References.java:17,29–31`, `UploadProcessor.java:90–93,99–107`
- 상황: 1초 단위로 300개 조각을 만든 5분짜리 무음 H.264 MP4를 올린다. 각 조각에 moof와 mdat가 하나씩 있으면 정상 영상도 INVALID_FORMAT으로 거절되고 파일이 삭제된다.
- 근거: scan은 모든 상자에 하나의 512개 한도를 적용한다. 조각 부분만 600개다. 513번째에서 ffprobe 전에 예외를 던진다. VD6의 형식·길이 조건을 만족해도 같은 결과다. 외부 참조 검사를 유지하면서 상자 수만으로 형식을 판정하지 않도록 읽기 범위를 조정한다.
- 제안 시나리오: - [ ] [경계] `process` — should publish a silent five minute H264 MP4 when the file contains 300 one second moof and mdat pairs

### 🔴 2 — 객체가 없다는 실패를 기록한 뒤 도착한 파일이 정리에서 계속 빠진다
- 위치: `backend/src/main/resources/mapper/video/VideoMapper.xml:52–55,226–241`, `backend/src/main/java/com/livestream/video/VideoCleanup.java:70–73,102–113`, `UploadProcessor.java:104–105`
- 상황: PUT을 보류하고 완료를 먼저 알린다. 작업자가 UPLOAD_MISSING과 0바이트를 기록한 뒤 1시간 안에 처음 PUT을 끝낸다. 24시간 후에도 실제 파일이 용량 집계 밖에 남는다.
- 근거: rejectUpload는 실패 사유를 남기면서 object_name을 유지한다. retainedFiles가 모든 행의 이름을 반환하므로 purgeOrphans는 그 객체를 매번 건너뛴다. expiredFiles는 STORE_FAILED만 고른다. 사양 12절의 미완료 파일 정리와 VD3의 용량 계산을 지키려면 재시도할 수 없는 0바이트 실패 행의 파일을 정리 대상에 넣는다.
- 제안 시나리오: - [ ] [경계] `sweep` — should remove the late object and retain UPLOAD_MISSING when the first signed PUT finishes after rejection and the clock advances by 24 hours

### 🔴 3 — 거절 파일을 지운 직후 중단되면 실패 사유가 바뀐다
- 위치: `backend/src/main/java/com/livestream/video/UploadProcessor.java:90–93,99–107`, `VideoWorker.java:40–45`, `backend/src/main/resources/mapper/video/VideoMapper.xml:52–55,150–154`
- 상황: 30분을 넘는 MP4를 확인해 지운 직후 앱이 종료된다. 선점 만료 뒤 다른 앱이 이어받으면 스튜디오에 크기·시간 초과 대신 올리지 못했다는 문구가 나온다.
- 근거: 삭제가 끝날 때까지 거절 이유는 메모리에만 있다. 다음 작업은 크기 조회에서 MissingObject를 받아 UPLOAD_MISSING을 기록한다. VD2의 재개와 VD6의 사유를 함께 지키려면 삭제 전에 거절 이유를 기록하고, 삭제를 마친 뒤 예약을 해제한다.
- 제안 시나리오: - [ ] [예외] `process` — should keep TOO_LARGE and release the reservation when the first worker stops after deleting a 1801 second MP4 before rejectUpload and another claims it after 301 seconds

### 🔴 4 — 완료 응답만 유실되면 화면에서 같은 파일을 다시 올려 두 번 공개할 수 있다
- 위치: `frontend/src/pages/VideoUploadDialog.tsx:57–85,131–133`, `backend/src/main/resources/mapper/video/VideoMapper.xml:39–46,290–293`
- 상황: 첫 완료 요청을 서버가 반영한 뒤 응답만 끊는다. 화면에서 같은 파일로 다시 올리기를 누르면 별도 영상이 생기고 두 건 모두 공개된다.
- 근거: catch는 전송 실패와 완료 응답 유실을 똑같이 처리해 기존 식별자를 버리고 삭제를 보낸다. PROCESSING은 삭제 조건에서 빠지고 다음 제출은 새 시작 요청이다. 이미 완료한 식별자에 대한 재통지는 서버가 허용하므로 완료 응답이 불확실할 때 같은 식별자로 재확인한다.
- 제안 시나리오: - [ ] [예외] `VideoUploadDialog` — should retry completion for the original video without another start or PUT when the first completion commits but its response is lost and the user retries

### 🟡 1 — 교체 시작에서 같은 한도 행을 두 번 잠근다
- `backend/src/main/java/com/livestream/video/VideoUploadService.java:48–54`, `VideoQuotaService.java:71–78,93–95` / VD3의 한도 확인과 기존 행 전환이 두 서비스에 나뉜다. 하나의 트랜잭션에서 UPLOAD 잠금을 한 번 잡고 교체와 합계 검사를 순서대로 실행한다.

### ⚪ 1 — 두 작업자가 장기 저장 중일 때의 취소·만료 회수
- `VideoScheduler.java:48–51,72–74`, `VideoMapper.xml:48–50,144–149`, `VideoCleanup.java:35–42` / AC 8 재검증의 갭 판단을 따른다. 만료 회차가 DELETING으로 바꿔도 실제 공간은 삭제 작업이 끝나야 빈다. 양쪽 작업자가 모두 막힌 동안의 시간 보장은 VD2의 앱당 한 작업과 함께 설계에서 판단할 사항이다. 별도 실행 경로는 이번 범위 밖이다.

### 요약
🔴 4 / 🟡 1 / ⚪ 1 · 범위 ❌ 1

### 판단하지 않은 것
- AC 전체 충족과 실측 시간은 AC 검증 담당이다. 위 재현은 코드에서 추론했고 실행하지 않았다.
- 비밀값·의존성 취약점·로그 개인정보는 보안 점검 범위다. 실제 R2는 이슈에서 제외했다.
- 새 테스트의 품질과 변경 밖 동작은 리뷰 범위 밖이다. 기존 테스트의 변경과 준비 코드만 대조했다.

### 실행한 명령 목록
- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` → 판정과 기록 규칙 확인.
- `git diff main...HEAD --stat`, `git branch --show-current`, `Get-Date -Format yyyy-MM-dd` → 36개 파일, feat/video/issue-196, 2026-12-29 확인.
- `rg -n '^## |^### .*VD|준비 코드만 고칠 때'`를 issue-196.md, video.md, conventions.md, tdd-green/SKILL.md에 각각 실행 → 필요한 절 위치와 기존 리뷰 절 부재 확인.
- `Get-Content -Encoding UTF8`와 `Select-Object -Skip … -First …` → issue-196.md 9–42·113–120·151–162행, video.md 63–178행, conventions.md 5–98행, tdd-green/SKILL.md 114–129행에서 범위·위험·결정·준비 코드 기준 확인.
- `git diff --diff-filter=M main...HEAD -- backend/src/test frontend/src/**/*.test.tsx`, `git log --oneline main..HEAD`, `rg -n`으로 issue-196.md의 준비 코드와 VD2 검색 → 기존 단언과 준비 코드 수정 커밋 확인.
- `git show --format=short e432a31 d17007d 1f3ff7e -- backend/src/test frontend/src/pages/VideoUploadDialog.test.tsx` → CORS, Promise, 완료 시각 준비 변경 확인.
- `git diff main...HEAD --`로 application.yml·compose.yml·ErrorCode.java 및 StudioVideosPage.module.css·StudioVideosPage.tsx·StudioDashboardPage.tsx·VideoCard.tsx를 각각 대조 → 5개 오류, 저장소 설정, 기존 CSS 수정 확인.
- `Get-Content -Encoding UTF8`로 파일별 행 번호 확인 → VideoUploadService, VideoUploadController, UploadRequest, UploadTicket, UploadRateLimiter, StudioVideoService, VideoQuotaService, VideoStore, VideoWorker, VideoScheduler, VideoCleanup의 예약·회수 흐름 확인.
- 같은 명령으로 UploadProcessor, Mp4Inspection, Mp4References, S3VideoStore → 검사 제한과 삭제 순서 확인.
- 같은 명령으로 VideoMapper.java, VideoMapper.xml, V40__video_upload.sql → 상태 조건·파일 보존·인덱스 확인.
- 같은 명령으로 VideoUploadDialog.tsx, videoUpload.ts, StudioVideosPage.tsx, videoFormat.ts, prepareVideo.mjs, VideoPatch.java → 완료 실패·재제출·문구·데모·제목 처리 확인.
- `rg -n`으로 DB 마이그레이션의 영상 제약 검색, `git diff main...HEAD -- demo/setup.mjs`, `rg -n`으로 setup.mjs의 호출·화면 시간·client.ts 오류·spec-fixed.md 업로드 검색 → 데모 진입과 응답 처리 확인. PowerShell에서 Video* 경로 검색이 실패해 다음 검색에서 -g로 수정.
- `Get-Content -Encoding UTF8`로 issue-196.md 43–103행 → 기존 재현 시나리오 확인.
- `rg -n`으로 frontend/src/pages의 Video*.tsx, WatchHistoryService.java, client.ts, backend/src/main의 스케줄러, issue-196.md의 데모 검색 및 `git diff main...HEAD -- backend/src/main/resources/mapper/video/VideoMapper.xml` → 시간 표시 및 SQL 변경 대조.
- `Get-Content -Encoding UTF8`로 spec-fixed.md 636–659행 → 업로드·저장·실패 규칙 확인.
- `rg -n`으로 issue-196.md의 검사·취소, application.yml의 스케줄링, ReplayProcessor.java와 VideoPage.tsx의 길이, video.md의 작은 결정 검색 → 기존 검증과 분할 파일 조건 확인.
- `Get-Content -Encoding UTF8`로 issue-196.md 374–385행 → 재검증 제안 확인.
- `rg -n`으로 issue-196.md의 파일 목록, V36·V37의 제약과 기준 행, VideoObjectLock.java, StudioVideosPage.module.css와 VideoUploadDialog.tsx, common/security의 스튜디오 경로 검색 → 실제 변경 파일과 권한 대조.
- `Get-Content -Encoding UTF8`로 issue-196.md 428–445행 → AC 8 갭 판단과 문서 끝 확인.
- `Add-Content -Encoding UTF8`로 issue-196.md에 코드 리뷰 기록을 추가한다.

### 범위 판단

- StudioVideosPage.module.css의 새 업로드 버튼 최소 높이는 목록 진입점의 버튼 정렬에 직접 필요한 변경으로 유지한다.

### 결함 처리

- 🔴 1 고침 / 분할 MP4의 상위 상자 수 제한을 제거하고 16KiB씩 읽어 300개 조각의 공개를 확인했다.
- 🔴 2 고침 / 0바이트 업로드 실패 행의 뒤늦은 객체를 정리한다.
- 🔴 3 고침 / 선점 조건으로 거절 이유를 먼저 기록하고 삭제 재개 시 같은 사유를 유지한다.
- 🔴 4 고침 / 완료 응답을 못 받으면 같은 영상의 완료만 다시 요청한다.


---

## 코드 리뷰 (재리뷰 2026-12-29)

> `harness:code-reviewer` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ 분할 MP4의 외부 참조 검사와 범위 읽기 — Mp4References.java
- ✅ 업로드 거절 사유 기록·선점 재개, 0바이트 실패 행의 뒤늦은 객체 정리 — UploadProcessor.java, VideoMapper.java, VideoMapper.xml
- ✅ 완료 응답 유실 시 같은 영상의 완료 재전송 — VideoUploadDialog.tsx
- ✅ 기존 테스트 변경 없음. 지정된 준비 커밋에서 작업자 주입, CORS 출처, 앞선 공개 영상의 완료 시각, 대기 Promise와 목 타입을 대조했다. 호출 목록의 기대값은 [[42], [42]] 그대로다 — VideoIntegrationTest.java:127,507, VideoUploadServiceTest.java:72,488, VideoUploadDialog.test.tsx:51,66

목록에 있으나 바뀌지 않음:
- 재리뷰 기준 2e6b7e1 이후 마이그레이션, Redis, CORS, API와 응답, 오류 코드, 설정, 데모, 기존 화면 진입점·카드, 테스트 변경 없음.

### 🔴 1 — 만료된 업로드에 다시 시도를 눌러도 같은 404만 반복한다
- 위치: `frontend/src/pages/VideoUploadDialog.tsx:56–84,107–143`, `backend/src/main/java/com/livestream/video/VideoUploadService.java:69–78`, `backend/src/main/resources/mapper/video/VideoMapper.xml:39–50`
- 상황: PUT은 끝나고 완료 요청이 서버에 닿기 전에 연결이 끊긴다. 창을 둔 채 시작 후 70분이 지나 만료 회차가 취소한 다음 다시 시도를 누르면 서버가 404 VIDEO_NOT_FOUND를 보낸다. 화면은 계속 완료 확인을 다시 시도하라고 안내하며 파일과 제목을 잠근다. 창을 닫아 다시 열어야 새로 올릴 수 있다.
- 근거: 완료 전 취소된 행에는 processing_base_at이 없다. 완료 UPDATE와 완료 이력 조회가 모두 실패한다. client.ts:36은 404를 ApiError로 전달하지만 새 sent 분기는 오류 종류와 관계없이 active를 유지한다. 다음 제출은 같은 ID의 완료만 보낸다. 확정된 VIDEO_NOT_FOUND에서는 해당 ID를 버리고 새 시작을 허용한다. 응답이 유실된 경우에는 같은 ID를 유지한다.
- 제안 시나리오: - [ ] [예외] `VideoUploadDialog` — should allow a fresh upload instead of repeating completion when the first completion fails offline and the retry returns VIDEO_NOT_FOUND after automatic cancellation

### 🔴 2 — 다섯 번째 선점에서 거절 파일을 지운 뒤 앱이 멈추면 저장 실패로 바뀐다
- 위치: `backend/src/main/java/com/livestream/video/UploadProcessor.java:43–45,94–102`, `VideoWorker.java:56–63`, `backend/src/main/resources/mapper/video/VideoMapper.xml:52–59,154–164,267–269,299–301`
- 상황: 저장소가 첫 네 번의 크기 조회에 실패하고 다섯 번째에 1801초 영상을 확인한다. TOO_LARGE를 기록하고 객체를 지운 직후 앱을 종료한다. 301초 뒤 다른 앱이 이어받으면 이미 지운 영상이 STORE_FAILED로 바뀌고 스튜디오에 다시 시도가 나온다. 예약도 남는다. 다시 시도하면 없는 객체를 검사해 UPLOAD_MISSING으로 바뀐다.
- 근거: 새 markRejected가 거절 사유를 저장해도 attempts가 5이면 acquire가 막혀 deleteRejected에 도달하지 않는다. expire는 기록한 사유를 덮고 size_bytes를 유지한다. 일반 실패 처리도 다섯 번째에는 COALESCE의 첫 값이 STORE_FAILED다. VD2의 검사 횟수 제한과 VD6의 거절 파일 정리를 구분해 기록된 거절은 삭제 및 예약 해제만 이어가도록 한다.
- 제안 시나리오: - [ ] [예외] `process` — should keep TOO_LARGE without retry and release the reservation when four size checks fail and the fifth worker stops after deleting a 1801 second MP4 before rejectUpload and another worker runs after 301 seconds

### 요약
🔴 2 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

### 판단하지 않은 것
- 기준 커밋 이전의 목록 CSS, 한도 잠금, 장기 작업 중 취소 지연은 이번 수정 범위 밖이다. 기존 리뷰와 범위 판단에 남겼다.
- 테스트 실행, 브라우저·저장소 실동작과 전체 검증은 재리뷰에서 제외했다. 위 두 시나리오는 코드 경로를 따라 확인한 결과다.

### 실행한 명령 목록
- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` → 리뷰 기준 확인.
- `git diff 2e6b7e1...HEAD --stat`, `git status --short --branch` → feat/video/issue-196에서 운영 파일 5개와 시나리오 문서 1개 확인.
- `rg -n '^## '`로 시나리오, video PRD, conventions의 절을 찾고 `rg -n '준비 코드만 고칠 때'`로 Green 기준을 찾았다.
- `Get-Content -Encoding UTF8`와 `Select-Object -Skip/-First`로 시나리오 9–42, 120–127, 158–169행, PRD 33–243행, conventions 5–98행, Green 114–128행을 읽었다. PRD에서 출력이 잘린 95–174행을 다시 확인했다.
- `git diff 2e6b7e1...HEAD -- backend/src/main frontend/src`, `git diff --diff-filter=M 2e6b7e1...HEAD`에 테스트 파일 패턴 지정 → 운영 코드 5개와 테스트 변경 없음 확인. `rg -n`으로 준비 기록과 이전 리뷰 위치를 찾고 `Get-Content -Encoding UTF8`로 시나리오 452–507행을 읽었다.
- `Get-Content -Encoding UTF8` 및 `ForEach-Object`로 Mp4References, UploadProcessor, VideoWorker, VideoCleanup, VideoMapper.xml, VideoMapper.java, VideoUploadDialog.tsx의 행 번호와 처리 흐름을 확인했다.
- `rg -n`으로 마이그레이션 제약과 StudioVideosPage의 실패 표시를 찾고 같은 행 번호 명령으로 Mp4Inspection과 videoUpload.ts를 읽었다. 화면 호출부 검색은 경로 와일드카드 오류로 실패했다. `rg -n -C 6 -F 'id="ready"'`로 잘린 SQL을 확인하고 `git log --format='%h %s' 2e6b7e1..HEAD`로 수정 커밋 1건을 확인했다.
- `rg -n 'VideoUploadDialog|onComplete=' frontend/src/pages -g 'Studio*Page.tsx'`로 호출부 확인. `Get-Content -Encoding UTF8`로 client.ts의 오류 처리, `rg -n`으로 VideoUploadService의 완료 조건과 시나리오의 재시도 규칙을 확인했다. 테스트 3개를 직접 지정한 `git diff --diff-filter=M 2e6b7e1...HEAD`도 비어 있었다.
- `Get-Content -Encoding UTF8`로 시나리오 191–216행, `git log -n 20 --format='%h %s' 2e6b7e1`과 `git show --stat --oneline 2e6b7e1`로 준비 커밋을 확인했다. `rg -n`으로 StudioVideoService와 spec-fixed.md의 실패 처리 위치를 찾았다.
- `git show --format=oneline`에 1cbb009, e432a31, d17007d, 1f3ff7e, 2e6b7e1을 각각 지정해 세 테스트의 준비 변경을 대조했다. `Get-Content -Encoding UTF8`로 spec-fixed.md 639–677행을 확인했다.
- `rg -n`으로 VIDEO_NOT_FOUND와 두 업로드 테스트의 조건을 확인했다. `git diff 2e6b7e1...HEAD --check -- backend/src/main frontend/src` → 공백 오류 없음.
- `Get-Content -Encoding UTF8`로 시나리오 문서의 끝, `git rev-parse --short HEAD`로 12b3363 확인. `rg -n`으로 VideoScheduler와 VideoUploadService의 만료 시각, UploadProcessor와 VideoMapper.xml의 거절 사유, StudioVideosPage의 완료 처리를 확인했다.
- `rg -n`으로 S3VideoStore의 삭제와 시나리오 기록을 확인했다. StudioVideo*.java 경로 검색은 실패해 `-g 'StudioVideo*.java'`로 재검색했다. `rg -n`으로 다섯 번째 시도와 만료 테스트, `git status --short --branch`로 기록 전 작업 상태를 확인했다.

### 결함 처리

- 🔴 1 고침 / 만료 404는 파일과 제목 입력을 다시 열고 새 업로드를 시작할 수 있다.
- 🔴 2 고침 / 기록된 거절 사유가 있으면 다섯 번째 선점 만료 뒤에도 삭제와 예약 해제를 이어 간다.

## 리팩터

- 고친 것: VideoUploadService.java:48–54, VideoQuotaService.java:72–79. 교체와 한도 확인이 두 서비스에서 기준 행을 두 번 잠갔다. 한 트랜잭션에서 잠금을 한 번 잡고 기존 업로드 전환과 합계 확인을 함께 처리한다. 저장 한도를 확인하는 순서를 한곳에 둔다.
- 포기한 것: 없음.
- 손대지 않은 것: 대상 후보 이외의 변경 파일.
- 테스트: 기준선 VideoUploadServiceTest 40건과 VideoUploadDialog 6건 통과. 변경 뒤 VideoUploadServiceTest·VideoIntegrationTest·StudioVideoServiceTest 통과.

## 보안 점검

- 🔴 즉시 수정 0건, 🟡 권장 수정 0건.
- ⚪ 기존 예외 14건. backend/.trivyignore.yaml:1 이하의 적용 경로와 만료일(2027-03-10)을 확인했다. Spring 뷰·인증·Reactor 호출과 Log4j 직렬화는 해당 경로가 없고 commons-compress는 테스트 전용이다. 예외는 3건을 넘는다.
- ⚪ 기존 perf 출력은 측정 결과와 실행 상태를 기록한다. 이번 운영 코드에는 console 출력이 없다.
- Java 컴파일·프런트 타입 검사 통과. npm audit 0건, Trivy 0.70.0 gradle.lockfile 감사 0건(예외 적용).
- 비밀값 리터럴·알려진 접두사·브라우저 노출 접두사·.env 변경 없음. application.yml:47–48 HttpOnly·Lax, member.md:175 확인. UploadRateLimiter.java:45,54는 예외 종류만 기록한다. S3VideoStore.java:144–158은 저장소 예외를 공통 오류로 바꾼다. SecurityConfig.java:74는 스튜디오 역할을 검사하고 VideoUploadController.java:19,25는 로그인 회원과 요청 DTO를 받는다. UploadRequest와 VideoUploadService에서 크기·제목·분류·태그를 검사한다.

전체 검증: {verify} 한 번 실행. 백엔드 build 1826건 통과, 프런트 lint·build 통과(기존 MyPointsPage 경고 2건과 번들 크기 경고). 프런트 810건 중 809건 통과. StudioVideosPage.test.tsx:74의 기존 9999ms 폴링 검사에서 '저장 중'을 찾지 못했다. 이 브랜치에서 폴링 로직과 해당 테스트는 변경하지 않았다. 해당 파일만 재실행해 11건 모두 통과했다. perf-guard.mjs lint 별도 실행 위반 0. 흔들리는 테스트를 단독 재실행한 결과이므로 코드 지문을 기록하지 않는다.

변경된 API 두 대와 nginx를 다시 빌드했다. 로컬 저장소 설정 원복 후 로그인 200, 업로드 시작 503 VIDEO_STORE_UNAVAILABLE을 확인했다.

## 🟡 처리

- 코드 리뷰 🟡 1: 고침

## AC 8 재검증 — 취소·만료 회수 분리

판정 ✅. VD2의 예외로 완료 통지 전 취소·교체·만료된 업로드만 별도 10초 회차에서 지운다. 두 앱이 같은 행을 고르더라도 선점에 성공한 쪽만 삭제한다. 사용자 삭제로 넘어간 공개 영상과 처리 중 영상은 이 회차의 대상에서 제외한다.

Oracle·Redis·SeaweedFS 통합 테스트에서 두 작업이 모두 저장소의 크기 확인에 도달한 뒤 멈췄다. 취소와 만료 각각 60초까지 10초 단위로 두 회차를 동시에 실행했다. 수정 전 두 경우 모두 1,000,000,000바이트가 남아 실패했다. 수정 후 999,999,997바이트로 줄었고, 객체 삭제 한 번과 3바이트 재시작을 확인했다. 두 저장 작업은 재시작 이후에 풀었다.

로컬 API 두 대와 nginx를 통해 35,308바이트 영상 세 개로 한도를 채웠다. 두 앱의 ffprobe 실행을 각각 23초 지연시키고 두 프로세스가 모두 실행 중임을 확인했다. 만료는 시험 영상의 시작 시각만 70분 전으로 조정했다. 아래 시간은 취소 요청 또는 시각 조정 직전부터 예약 해제 확인과 재시작 201까지 걸린 시간이다. 두 경우 모두 재시작 후에도 두 앱이 검사 중이었다.

| 조건 | 영상 ID | 재시작 ID | 경과 |
| --- | ---: | ---: | ---: |
| 취소 | 6 | 7 | 9.073초 |
| 만료 | 10 | 11 | 5.610초 |

시험 영상을 지우고 예약 합계가 0인 것을 확인했다. 임시 설정을 원복하고 API 두 대를 다시 빌드했다. localhost:8000의 카테고리 조회는 200이었다. 저장소 장애나 삭제 대기 누적 시에는 1분을 넘길 수 있다.

변경 후 VideoUploadServiceTest·VideoIntegrationTest·StudioVideoServiceTest 118건 통과. 전체 검증은 다시 실행하지 않았다. 앞선 전체 검증의 프런트 실패 1건은 해당 파일 재실행에서 통과했다.
