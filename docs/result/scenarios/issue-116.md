# 이슈 #116 — 메인 방송 카드에 방송 화면 썸네일이 보이고 5분마다 바뀐다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/116
> PRD: `docs/result/prd/channel.md` (C4·C5)
> 상태: 시나리오 승인

## 시그니처

PRD channel C4에 따라 Spring이 썸네일 회차를 완료한 뒤 10초를 기다린다(`fixedDelay`). 이름으로 지정한 전용 스케줄러를 써서 3초 시청자 집계와 1분 방송 대조가 썸네일 회차의 완료를 기다리지 않게 한다. 대상 조회는 기존 `BroadcastMapper.findLiveBroadcasts()`를 사용하고 방송 시작 시각은 기존 규칙에 맞춰 UTC로 읽는다.

```java
// com.livestream.broadcast
class ThumbnailScheduler {
    void run();
}

class ThumbnailRound {
    Optional<RoundResult> run();
    List<LiveBroadcast> selectTargets(List<LiveBroadcast> live, Instant now);
    List<String> ffmpegCommand(long channelId, Path output);
    boolean captureFrame(long channelId, Path output);

    record RoundResult(int targets, int successes, int failures, long elapsedMs) {}
}

class ThumbnailFiles {
    Optional<Instant> lastModified(long channelId);
    boolean replace(long channelId, FrameWriter writer);
    void delete(long channelId);
    void deleteOffline(Set<Long> liveChannelIds);

    interface FrameWriter {
        boolean write(Path temporaryFile);
    }
}

// BroadcastService의 기존 진입점에서 ThumbnailFiles를 호출한다.
private void end(long channelId);
public void reconcile();
```

- `run`은 `thumbnail:round:lock`을 `SET NX`(키가 비어 있을 때만 저장)와 임의 소유자 토큰, 60초 만료로 획득한다. 잠금이 이미 있으면 빈 결과를 반환한다. 획득하면 대상·성공·실패 수와 소요 시간(ms)을 한 줄에 남기고, 종료 시 Redis에서 토큰을 비교해 자신의 잠금을 해제한다.
- `selectTargets`는 파일이 없거나 이번 방송 시작 시각보다 오래된 채널을 시작 시각 순으로 앞에 둔다. 남은 자리에 파일 수정 시각이 5분 이상 지난 채널을 오래된 순으로 넣는다. 회차당 최대 20개, 동시 처리 최대 4개다.
- `captureFrame`은 `rtmp://mediamtx:1935/live/{채널ID}`에서 가로 640px JPEG 한 장을 뽑는다. 10초 안에 끝나지 않으면 프로세스 종료를 확인하고 실패로 센다. 한 장이 실패해도 회차의 다른 대상은 계속 처리한다.
- `replace`는 같은 폴더의 임시 파일 경로를 `FrameWriter`에게 주고, 성공한 결과를 `live/{채널ID}.jpg`로 원자적으로 이동한다. 이동으로 공개하므로 nginx는 완성된 JPEG를 읽는다. 실패하면 이전 파일을 보존하고 임시 파일을 지운다.
- `end`는 해당 채널 파일을 삭제한다. `reconcile`은 방송 상태를 대조한 뒤 진행 중 채널을 기준으로 남은 파일을 정리한다. 파일 작업 오류는 방송 상태 처리와 썸네일 작업의 결과를 구분해 기록한다.

### 카드와 정적 주소

```typescript
function LiveCard({ live, to, channelId }: {
  live: LiveCardData
  to?: string
  channelId?: number
}): ReactElement
```

PRD channel C5에 따라 `HomePage`는 기존 방송 응답의 `channelId`를 전달한다. 이미지 로드 오류가 나거나 채널 ID가 없으면 기존 기본 그림을 표시한다. 방송 목록 API 계약을 유지한다.

Docker 볼륨 `thumbnails`를 `api-1`·`api-2`에 읽기·쓰기로, nginx에 읽기 전용으로 붙인다. nginx는 `^/thumbnails/live/[1-9][0-9]*\.jpg$`에 `Cache-Control: no-cache`를 붙인다. 경로에 해당 파일이 없거나 썸네일 주소 형식이 다르면 404를 반환한다. 썸네일 정적 응답에 API 요청 한도를 적용하지 않는다.

이미지 자동 표시는 메인 인기 LIVE에 한정한다. 직접 업로드, 여러 크기, 열린 화면의 자동 갱신, 전체 방송·팔로잉·시청 기록 화면과 전용 컨테이너는 후속 범위다.

### 측정 설계

배포 전 구조 확인으로 ADR-C4의 회차당 20개, 동시 4개, 잠금 만료 60초를 확인한다. `templates/pre-deploy-run.sh`를 복사한 `perf/thumbnail-run.sh`에서 `perf-guard preflight --stage pre-deploy --budget-min 30`으로 선언한다. 주기 작업의 프로세스 수와 시간을 읽으므로 k6는 사용하지 않는다. 스모크 다음에 준비 시간 검사(`prep-ratio`, 목표 600초)를 돌린다.

아래 시간은 예산을 잡기 위한 추정이다. #42 기록의 스택 기동부터 판정까지 4분 34초와 관측 181.7초는 참고치다. #116은 nginx 빌드, 데모 채널 생성, 영상 인코딩이 추가되므로 스모크에서 실제 비용을 기록한다. 기동 4분과 채널 23개·영상 준비 1분 30초를 한 번 배정한다. 개발 환경을 유지하면서 호스트 HTTP 포트를 `127.0.0.1:18000`으로 바꾸는 데 동의받았다. 측정 스택은 별도 Compose 프로젝트·네트워크·볼륨을 사용하며 Oracle·Redis·MediaMTX의 호스트 포트를 공개하지 않는다. 채널 키와 테스트 영상은 개발 스택의 입력 파일과 분리한다.

| 회차 | 목적 및 입력 | 횟수 | 고정비 | 회차 준비 | 예열 | 측정 구간 | 합계 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 스모크 | 데모 3개, 썸네일 회차 1회 및 수집기 확인 | 1 | 15초 | 15초 | 0초 | 최대 60초 | 1분 30초 |
| 목표 | 데모 3개 + 1080p 30fps 6Mbps 20개, 구조 기준 판정 | 1 | 40초 | 10초 | 10초 | 10분 | 11분 |
| 수정 후 비교 | 구조 결함을 고쳤을 때 목표와 동일 조건(`compare after`) | 조건부 1 | 40초 | 10초 | 10초 | 10분 | 11분 |

기동·준비와 함께 정상 회차 합계는 18분이다. 장당 CPU 표본 5장에 30초, 정리와 기록에 30초를 더해 기본 19분을 예상한다. 재측정을 하면 최대 30분이며, 수정·재빌드도 누적 시간에 포함한다. 수정 후 같은 조건의 10분을 예산에 담을 수 없으면 회차를 줄여 판정하는 대신 확보하지 못한 비교값을 기록한다. 첫 시작 시각을 보존해 재시작에도 예산에 포함하고, 누적 45분을 넘으면 진행 중인 측정과 남은 회차를 중단한다.

측정용 송출은 움직이는 영상 30초를 키프레임 2초 간격으로 한 번 인코딩한 뒤 `-c copy`로 반복한다. 목표 구간에 회차 로그, 두 API의 ffmpeg 프로세스 합계(1초 간격), API·MediaMTX의 `docker stats` CPU·메모리를 모은다. 장당 CPU는 목표 구간과 따로 API 컨테이너에서 `time`으로 5장을 잰다. 표본 손실이나 송출·로그 수집 실패는 판정 불가로 기록한다.

합격 기준은 이슈 본문의 두 조건을 적용한다.

- 1초마다 센 두 API 컨테이너의 ffmpeg 프로세스 수 합계가 모든 표본에서 4 이하다.
- 모든 회차의 소요 시간이 60,000ms 이하다.

| 결과 | 조치 |
| --- | --- |
| 두 조건 통과 | 조건과 결과를 기록하고 이슈를 마무리한다. |
| 동시 실행이 4개를 넘거나 회차가 60초를 넘음 | 구조 결함을 이 이슈에서 고치고 같은 조건으로 한 번 재측정한다. 최초 목표 회차와 수정 후 회차의 조건과 결과를 나란히 기록한다. |
| 1,000개 환산 한 바퀴가 5분을 넘음 | 환산값과 원인을 기록하고 `ADR 변경: 없음`으로 `backlog` 재측정 이슈 하나를 연다. |
| 판정 불가 | 원인과 확보하지 못한 값을 기록한다. |

`perf/issue-116/README.md`에 조건, 도구 버전과 대상 커밋, 결과표, 합격 기준 판정, 1,000개 환산(초당 장 수·한 바퀴 시간·CPU), 적용한 조치를 남긴다. 동일 PC에서 측정 송출·앱과 기존 개발 스택이 CPU·메모리를 나눠 쓴다는 한계도 적는다. 시나리오 승인 뒤 실제 측정에 들어가기 전 이 계획과 합격 기준을 별도로 승인받는다.

## 테스트 시나리오

### 정상

- [x] [정상] `selectTargets` — should place missing thumbnails before refreshes and order missing channels by broadcast start
- [x] [정상] `selectTargets` — should order refreshes by oldest thumbnail first when all thumbnails are at least five minutes old
- [x] [정상] `ffmpegCommand` — should read the RTMP path for channel 21 and request one 640 pixel wide JPEG
- [x] [정상] `replace` — should keep the old JPEG readable until the complete new file is published from the same directory
- [x] [정상] `run` — should publish both successful thumbnails when one of three captures fails
- [x] [정상] `onUnavailable` — should delete the channel thumbnail when the MediaMTX unavailable hook ends a broadcast
- [x] [정상] `reconcile` — should delete only the offline channel thumbnail after reconciling live channels
- [x] [정상] `HomePage` — should render the thumbnail URL for channel 21 on its popular live card

### 경계

- [x] [경계] `selectTargets` — should exclude a thumbnail aged four minutes and fifty-nine seconds and one just below five minutes
- [x] [경계] `selectTargets` — should include a thumbnail exactly five minutes old
- [x] [경계] `selectTargets` — should put a file dated before the current broadcast ahead of a six minute old refresh
- [x] [경계] `selectTargets` — should keep a fresh thumbnail when its file time is exactly the broadcast start or just after it
- [x] [경계] `run` — should capture all 19 eligible broadcasts when the round is below its limit
- [x] [경계] `run` — should capture all 20 eligible broadcasts when the round meets its limit
- [x] [경계] `run` — should capture exactly 20 eligible broadcasts when 21 or 25 are eligible
- [x] [경계] `run` — should allow four overlapping three-second captures and queue the fifth until one finishes
- [x] [경계] `run` — should skip all captures when another server owns the round lock
- [x] [경계] `run` — should acquire the owner-token lock for 60 seconds and release it upon completing its own round
- [x] [경계] `run` — should preserve the replacement owner's lock when the first owner's lease expires mid-round
- [x] [경계] `captureFrame` — should succeed when the process completes within the ten-second wait
- [x] [경계] `LiveCard` — should render the default thumbnail when no channel id is supplied

### 예외

- [x] [예외] `captureFrame` — should terminate and wait for the process to exit when it is still running after ten seconds
- [x] [예외] `run` — should count a timed-out capture as a failure and leave no new thumbnail for that target
- [x] [예외] `replace` — should preserve the previous JPEG bytes when the frame writer fails after writing to the temporary file
- [x] [예외] `replace` — should remove the temporary file when the frame writer fails
- [x] [예외] `reconcile` — should keep thumbnail files when the MediaMTX availability request fails
- [x] [예외] `HomePage` — should show the default thumbnail on the popular live card after its image fails to load

### 리뷰 후 추가

- [x] [예외] `run` — should reject a previous broadcast frame when its capture pauses before writing and the same channel ends and starts a new broadcast
- [x] [예외] `run` — should skip captures when the first owner is released from a blocked live query after its lease expires and the replacement owner has entered four captures
- [x] [예외] `reconcile` — should preserve a live thumbnail when reconciliation pauses after reading live channel ids and a new broadcast publishes its thumbnail before the scan resumes
- [x] [정상] `main` — should create a fresh smoke run without touching committed evidence when the checkout already contains a completed measurement

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `LiveCard` — should render the default thumbnail when no channel id is supplied | `frontend/src/components/LiveCard.tsx:24` | #41 기본 그림, `frontend/src/pages/LivesPage.tsx:73` 호출에서도 사용 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 파일 없음이 6분 된 파일보다 우선 | 테스트 | `selectTargets` — should place missing thumbnails before refreshes and order missing channels by broadcast start. 6분은 갱신 대기 파일의 예시값이다. |
| 2. 4분 59초는 제외 | 테스트 | `selectTargets` — should exclude a thumbnail aged four minutes and fifty-nine seconds and one just below five minutes. |
| 3. 정확히 5분은 포함 | 테스트 | `selectTargets` — should include a thumbnail exactly five minutes old. `should order refreshes by oldest thumbnail first when all thumbnails are at least five minutes old`에서 5분 직후와 더 오래된 파일을 확인한다. |
| 4. 이번 방송 시작 전 파일이 6분 된 파일보다 우선 | 테스트 | `selectTargets` — should put a file dated before the current broadcast ahead of a six minute old refresh. 시작 1분 전과 시작 직전 파일을 확인한다. `should keep a fresh thumbnail when its file time is exactly the broadcast start or just after it`에서 비교 경계를 확인한다. |
| 5. 대상 25개 중 20개만 실행 | 테스트 | `run` — should capture exactly 20 eligible broadcasts when 21 or 25 are eligible. 별도 시나리오에서 19개·20개 모두 처리하는지 확인한다. |
| 6. 대상 20개, 장당 3초일 때 동시 최대 4개 | 테스트 + 측정 기록 | `run` — should allow four overlapping three-second captures and queue the fifth until one finishes. 처음 세 작업이 진행 중이고 네 번째가 실제 진입했음을 확인한 뒤 다섯 번째 시작을 감시한다. 20개 전부 종료할 때까지 실제 동시 수를 확인한다. `측정 설계`에서 두 API의 합계를 1초 간격으로 관측한다. |
| 7. 다른 서버가 보유한 잠금으로 회차 건너뜀 | 테스트 | `run` — should skip all captures when another server owns the round lock. |
| 8. 잠금 만료 후 다른 서버 잠금 보존 | 테스트 | `run` — should preserve the replacement owner's lock when the first owner's lease expires mid-round. 실제 Redis에서 첫 회차를 중간에 멈추고 테스트에서만 첫 키의 만료 시각을 앞당긴다. 키 만료와 두 번째 토큰 획득을 확인한 뒤 첫 회차를 끝내고 두 번째 토큰과 TTL이 유지되는지 본다. 60초 설정은 별도의 획득·해제 시나리오에서 확인한다. |
| 9. 채널 21은 RTMP 입력 | 테스트 | `ffmpegCommand` — should read the RTMP path for channel 21 and request one 640 pixel wide JPEG. 21은 예시값이다. |
| 10. 10초 초과 프로세스 종료와 실패 집계 | 테스트 | `captureFrame` — should succeed when the process completes within the ten-second wait, should terminate and wait for the process to exit when it is still running after ten seconds. 둘 다 프로세스의 제한 대기에 정확히 10초를 전달하는지 확인하고, 제한 시점까지 끝나지 않은 프로세스는 종료와 회수를 확인한다. `run` — should count a timed-out capture as a failure and leave no new thumbnail for that target. |
| 11. 실패하면 이전 파일과 바이트 보존, 임시 파일 없음 | 테스트 | `replace` — should preserve the previous JPEG bytes when the frame writer fails after writing to the temporary file, should remove the temporary file when the frame writer fails. |
| 12. 한 장 실패해도 같은 회차의 두 파일 갱신 | 테스트 | `run` — should publish both successful thumbnails when one of three captures fails. 이전 바이트를 넣어 두고 두 결과 각각의 새 바이트를 확인한다. |
| 13. 종료 알림으로 해당 파일 삭제 | 테스트 | `onUnavailable` — should delete the channel thumbnail when the MediaMTX unavailable hook ends a broadcast. 기존 내부 훅으로 알림을 보내고 실제 임시 폴더의 파일이 사라졌는지 확인한다. |
| 14. 1분 대조에서 방송 중이 아닌 파일만 삭제 | 테스트 | `reconcile` — should delete only the offline channel thumbnail after reconciling live channels. 대조의 서비스 진입점을 호출해 두 파일의 존재 여부를 확인한다. |
| 15. 정상 nginx 주소 HTTP 200과 `Cache-Control: no-cache` | 수동 확인 | `nginx 응답과 볼륨 권한`에서 실제 nginx와 공유 볼륨으로 확인한다. 21은 경로의 예시 채널 ID다. |
| 16. 앞자리 0·임시 파일·폴더 요청은 모두 404 | 수동 확인 | `nginx 응답과 볼륨 권한`에서 앞자리 0 파일과 임시 파일이 실제 볼륨에 있어도 각 HTTP 요청이 404인지 확인한다. |
| 17. 메인 카드가 채널 21의 주소를 그림 | 테스트 | `HomePage` — should render the thumbnail URL for channel 21 on its popular live card. 21은 예시값이다. |
| 18. 이미지 오류가 나면 기본 그림으로 대체 | 테스트 | `HomePage` — should show the default thumbnail on the popular live card after its image fails to load. 실제 렌더된 이미지에 브라우저 오류 이벤트를 발생시킨다. |
| 19. 데모 3개 모두 송출 시작 30초 뒤 HTTP 200 | 수동 확인 | `데모 송출 시작·종료`의 시작 확인. 승인된 격리 호스트 포트 18000에서 측정 스모크의 HTTP 증거를 함께 사용한다. |
| 20. 데모 하나 종료 후 1분 뒤 해당 썸네일 404 | 수동 확인 | `데모 송출 시작·종료`의 종료 확인. 승인된 격리 호스트 포트 18000에서 측정 구간과 분리해 확인한다. |
| 21. 승인된 23개·10분 측정과 결과별 행동 기록 | 측정 기록 | `측정 설계`의 목표 회차 결과와 합격 기준·해당 조치를 `perf/issue-116/README.md`에 기록한다. |

**커버리지:** AC 21개 / 자동화 시나리오 27개 / 미커버 0개 / 테스트 아닌 확인 6개(AC 6 보조 관측, AC 15·16·19·20 수동, AC 21 측정).

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 첫 회차가 늦게 끝나 다른 서버의 새 잠금을 지움 | 시나리오 | AC 8에서 교체 토큰이 실제로 획득됐음을 확인하고 종료 순서를 재현한다. |
| 실패한 프레임이나 미완성 파일이 공개됨 | 시나리오 | AC 11의 실패 보존 및 정리에 더해 `replace`의 완료 전·후 파일 검증으로 C4의 원자 공개 의도를 확인한다. |
| MediaMTX 응답 오류가 모든 썸네일 삭제로 이어짐 | 시나리오 | `reconcile`의 가용 방송 조회 실패 시 이전 파일 보존을 확인한다. 기존 대조도 MediaMTX 오류를 그대로 전달한다. |
| 종료 직후 마친 작업이 이미지를 다시 씀 | 시나리오 | AC 14에 행이 이미 종료된 채널의 파일을 넣어 다음 대조에서 정리되는지 확인한다. PRD C4의 복구 경로다. |
| 임시 파일이 API에만 읽혀 nginx가 JPEG를 못 읽음 | 수동 확인 | 격리 스택에서 UID 10001의 쓰기와 nginx worker의 HTTP 읽기를 각각 확인한다. |

## 수동 확인

### nginx 응답과 볼륨 권한

1. 격리된 Compose 프로젝트에서 API 이미지의 ffmpeg 버전, 같은 기반과 빌드 조건에서 설치 전후의 이미지 크기, API 프로세스의 UID와 `/thumbnails/live` 쓰기 여부를 확인한다. 같은 볼륨이 두 API에는 읽기·쓰기로, nginx에는 읽기 전용으로 연결됐는지 mount 정보로 확인한다.
2. 측정용 볼륨에서 정상 JPEG를 넣고 실제 nginx를 통해 요청한다. HTTP 200, `Cache-Control: no-cache`, JPEG 본문을 확인한다. 앞자리 0 이름과 임시 파일을 볼륨에 따로 넣고 `/thumbnails/live/021.jpg`, `/thumbnails/live/.21.jpg.tmp`, `/thumbnails/`가 각각 404인지 확인한다. 테스트 파일은 확인 후 격리된 볼륨에서만 정리한다.
3. 버전·크기 증가분과 권한 결과를 이 문서에 기록하고 GitHub #116에 남긴다.

### 데모 송출 시작·종료

1. 격리 스택에서 Compose 데모 프로필로 데모 3개를 띄운다. 송출 시작 시각과 채널 ID를 기록한다. 시작 뒤 30초에 `127.0.0.1:18000`의 각 `/thumbnails/live/{채널ID}.jpg`가 모두 200인지 확인한다. 이슈의 호스트 포트 8000은 개발 스택이 사용 중이므로 승인된 격리 포트로 대체한다.
2. 수동 확인용 스택에서 데모 한 채널의 송출만 다시 연결되지 않게 멈추고 종료 시각을 기록한다. 1분 시점에 그 채널은 404이고 다른 두 채널은 200인지 확인한다. 목표 측정은 별도의 측정 구간에서 세 채널을 모두 송출한 상태로 진행한다.
3. 수동 확인의 HTTP 상태와 시각을 이 문서에 남긴다. 컨테이너를 정리할 때 볼륨은 보존한다.

## Red 기록

- JDK 21의 Gradle에서 #116 전용 JUnit 클래스 네 개를 실행했다. 결과 XML 기준 실행 24개, 의도한 실패 24개, 건너뜀 0개다. `ThumbnailRound`·`ThumbnailFiles`의 `UnsupportedOperationException: not implemented`가 21개다. 종료 훅과 대조 시나리오 3개는 지워져야 할 파일이 남아 단언에서 실패했다. MediaMTX 오류 시나리오는 파일이 보존되는 것을 확인한 뒤, 대조가 다시 성공할 때 파일을 지우는 단언에서 실패했다.
- Vitest에서 #116 전용 테스트 3개를 실행했다. 새 테스트 2개는 URL 단언의 실제 값이 `undefined`였고, 이미지 오류 이벤트를 발생시킬 `<img>`가 없어 실패했다. 아래 기존 기본 그림 1개가 통과했다. 이름 필터로 제외한 기존 HomePage 테스트가 14개다.
- `node C:/tdd-harness/scripts/check-scenarios.mjs 116 main`에서 시나리오 27개, 추가 테스트 27개, 시나리오에만 있는 이름 0개, 테스트에만 있는 이름 0개, 개수 불일치 0개를 확인했다.
- Redis 테스트는 Testcontainers의 Redis 8.8.4에 연결했다. Red에서는 회차 스텁에서 실패하므로 토큰 교체 순서 진입과 락 해제 검증은 Green에서 확인한다. 락을 제거해 테스트가 다시 실패하는지 확인하는 변이 검사는 실행 가능한 회차 구현이 생긴 뒤 수행한다.

### 기존 구현으로 통과

- `should render the default thumbnail when no channel id is supplied` — `frontend/src/components/LiveCard.tsx:24`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

의도와 다른 실패나 예상 밖의 통과 없음. 첫 실행 후 Redis 테스트가 대상 조회까지 도달했는지와 교체 소유자의 남은 TTL이 연장되지 않았는지 단언을 추가했다. 수명주기 테스트는 Spring 테스트 빈을 만들 때 임시 경로가 준비됐는지 확인하도록 보강했다. 재실행에서도 세 클래스는 스텁에서, 수명주기 테스트는 파일 단언에서 실패했다.

## Green 기록

- JDK 21 Gradle에서 신규 JUnit 24개와 기존 `BroadcastServiceTest` 21개를 실행해 통과했다. Vitest에서 `HomePage.test.tsx`와 `LiveCard.test.tsx` 17개가 통과했으며 이 중 3개가 #116 시나리오다. 하네스 시나리오 대조 27개, 불일치 0개다. Red 커밋 이후 테스트 파일을 수정하지 않았다. 하네스 커버리지 명령은 미설정이다.
- Redis 변이 검증에서 잠금 해제 시의 소유자 토큰 비교를 제거하자 만료 뒤 새로 획득한 잠금이 삭제되어 테스트가 실패했다. 토큰 비교를 복구한 뒤 신규·기존 JUnit 45개를 다시 실행해 통과했다.
- 프론트 TypeScript·Vite 빌드와 린트가 완료됐다. 기존 `OverlayTtsPage.tsx`의 effect 상태 갱신 lint 경고와 Vite 번들 크기 경고가 남았다.
- `perf/thumbnail-run.sh`의 Git Bash 문법과 perf lint, 실제 Compose CLI의 격리 오버레이 파싱을 확인했다. 가짜 Docker 출력으로 프로세스 집계·표본 누락 처리·회차 로그 파싱·600초 시간 구간 계산을 확인했다. 개발 스택의 8000·1521·6379·1935·8888 포트는 그대로 두고, 격리 프로젝트는 `127.0.0.1:18000`만 호스트에 공개하도록 구성했다. 격리 포트가 비어 있는 것도 확인했다.

### 이미지·볼륨·nginx 독립 검증

- `linux/amd64`에서 같은 현재 백엔드 소스와 Boot JAR 빌드 레이어를 사용했다. 비교한 두 이미지의 런타임 기반은 `eclipse-temurin:21.0.13_9-jre-noble`이다. 기존 Dockerfile과 변경 Dockerfile을 각각 빌드해 Docker `.Size`를 비교했다. **153,701,779 → 317,540,965 bytes**, **+163,839,186 bytes(156.25 MiB)**였다. 설치된 Ubuntu 패키지는 `ffmpeg 7:6.1.1-3ubuntu5`이고 `ffmpeg -version`은 `6.1.1-3ubuntu5`를 표시했다.
- 격리 Docker 볼륨을 새 API 이미지의 일회용 컨테이너 두 개에 순서대로 `/thumbnails` 읽기·쓰기로 마운트했다. 두 컨테이너 모두 `app`의 UID `10001`·GID `999`로 실행됐다. 첫 컨테이너의 디렉터리는 `10001:999 / 0755`, 시험 JPEG는 `10001:999 / 0644`였다. 두 번째 컨테이너에서 같은 JPEG를 읽고 `10001:999 / 0644`로 새 확인용 파일을 썼다.
- `nginx:1.30.7-alpine` 독립 컨테이너에 현재 nginx 설정과 같은 시험 볼륨을 읽기 전용으로 마운트했다. `nginx -t`가 통과했고, `live/21.jpg`의 HTTP 응답은 200, `Content-Type: image/jpeg`, `Cache-Control: no-cache`였으며 원본과 응답 바이트가 일치했다. 앞자리 0 파일과 임시 파일을 볼륨에 넣은 상태에서 `/thumbnails/live/021.jpg`, `/thumbnails/live/.21.jpg.tmp`, `/thumbnails/`는 모두 404였다. nginx 컨테이너에서 마운트에 대한 쓰기가 거부됐다.
- 독립 검증에는 실제 데모 방송과 사용자 개발 스택을 사용하지 않았다.

### 승인 후 수동 확인과 측정

- 유효 스모크에서 데모 3개와 HTTP 200·`Cache-Control: no-cache`를 확인했다. 이어진 23개·600초 목표는 프로세스 표본 489/600만 남아 동시 실행 상한을 판정할 수 없었다. 전체 기록 106회 중 최대는 44,588ms이며, 20개 대상인 그 회차는 20장 성공했다. 별도 장당 CPU 5장과 당시 자원·회차 기록, 실패한 수집기와 수정본의 해시를 `perf/issue-116/README.md`에 남겼다.
- 목표와 장당 CPU 측정 종료 후 격리 데모를 수동 재시작했다. 세 채널의 실제 발행 후 30.024~30.127초에 HTTP 200을 직접 확인했다. 채널 2만 멈춘 뒤 60.012초에 그 주소는 404였고, 다른 두 채널은 60.036초·60.064초에 각각 200이었다. 두 확인은 18000에서 진행했고 개발 스택과 볼륨은 유지했다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-04). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 파일이 없으면 6분 지난 파일보다 먼저 고른다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:66`에서 6분 지난 채널을 입력의 첫 자리에 넣고, 파일이 없는 두 채널이 각각 더 이른 방송 시작 순으로 그보다 앞서는지 확인한다.
- 구현 `ThumbnailRound.java:73`에서 파일 유무로 그룹을 나누고 그룹 안에서 시각을 비교한다.

### AC 2 — 4분 59초 지난 파일을 제외한다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:86`에서 4분 59초와 5분 직전 1ms인 파일을 함께 제외한다.
- 구현 `ThumbnailRound.java:74`와 `:80`의 현재 시각에서 5분을 뺀 기준을 확인했다.

### AC 3 — 정확히 5분 지난 파일을 포함한다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:96`이 정확히 5분을, `:76`이 5분 직후 1ms와 더 오래된 파일의 포함 및 순서를 확인한다. 직전 경계는 `:86`에 있다.
- 구현 `ThumbnailRound.java:80`에서 기준과 같은 시각까지 포함한다.

### AC 4 — 방송 시작 1분 전 파일은 파일 없음과 같이 우선한다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:105`에서 제시된 1분 전 사례와 시작 직전 사례를 6분 지난 파일 앞에 두고, `:117`에서 시작과 일치하거나 직후인 파일을 유지하는 경계를 확인한다.
- 구현 `ThumbnailRound.java:76`–`:82`에서 현재 방송 시작 전의 수정 시각을 기존 파일로 인정하지 않는다.

### AC 5 — 대상 25개에서 20개만 뽑는다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:132`, `:138`, `:144`에서 19·20·21·25 대상의 실제 결과 파일 목록과 대상 수를 확인한다(`:232`).
- 구현 `ThumbnailRound.java:57`과 `:83`에서 선정된 상위 20개만 작업으로 제출된다.

### AC 6 — 3초 가짜 뽑기 대상 20개에서 동시 작업이 4개를 넘지 않는다

⚠️ 부분 충족 — AC 원문의 테스트는 충족, 승인된 대조표의 추가 실측 근거는 미충족.
- 테스트 `ThumbnailRoundTest.java:156`이 네 작업의 실제 진입, 해제 전 다섯 번째 작업 미진입, 작업별 3초 소요, 20개 완료와 관측 최대 4를 확인한다. 이 테스트의 기존 JUnit XML에서 해당 클래스 6개 전체 실패 0을 확인했다. 구현 `ThumbnailRound.java:29`–`:31`, `:113`–`:128`에서 고정 작업자 네 개를 확인했다. **가짜 뽑기 조건에 한정한 GitHub AC 문장 자체는 충족한다.**
- 측정 유효 **실패**. `perf/issue-116/target/progress.tsv:3` 종료 2, `salvage-progress.tsv:2`의 수집기 지연 중단. `Import-Csv`로 목표 프로세스 표본을 독립 집계해 489/600, 최대 4임을 확인했다.
- 제품 합격 기준 **판정 불가**. 누락된 111개 표본에서의 초과 여부는 알 수 없다. `docs/result/scenarios/issue-116.md:147`에 건 테스트와 측정의 두 근거 중 두 API 실측 근거는 미충족이므로 절차상 부분 충족이다. 관측 구간이나 기준은 변경하지 않았다. 이슈의 승인된 판정 불가 분기로 재측정을 요구하지 않는다.

### AC 7 — 다른 서버가 잠금을 보유하면 뽑지 않는다

✅ 충족
- 테스트 `ThumbnailRoundRedisTest.java:69`에서 실제 Redis에 다른 토큰을 넣은 뒤 결과 없음, DB 조회 없음, 원래 토큰 보존을 함께 확인한다.
- 구현 `ThumbnailRound.java:50`–`:57`에서 NX 실패는 대상 조회 앞에서 종료된다.

### AC 8 — 만료 뒤 다른 서버가 잡은 잠금을 이전 회차 종료가 지우지 않는다

✅ 충족
- 테스트 `ThumbnailRoundRedisTest.java:100`에서 첫 회차의 키 소멸, 두 번째 토큰 획득 및 다름을 확인한 다음에만 첫 회차를 끝낸다. 이후 두 번째 토큰과 양의 TTL을 탐색해 실제 만료 순서를 확인한다. `:83`에서 실사용 TTL 60초와 소유자의 정상 해제를 확인한다.
- 구현 `ThumbnailRound.java:33`–`:38`, `:68`–`:69`에서 Redis 스크립트가 토큰 비교와 삭제를 함께 수행한다. 구현 단계 기록(`docs/result/scenarios/issue-116.md:212`)은 비교 제거 시 실패하고 복구 후 통과했음을 남겼다. 이 단계에서 변이를 다시 실행하지 않았다.

### AC 9 — 채널 21의 입력이 고정된 내부 RTMP 경로다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:252`가 채널 21의 RTMP 입력과 한 장, 가로 640px, 결과 경로를 확인한다.
- 구현 `ThumbnailRound.java:86`–`:89`에서 `-i`에 내부 RTMP 경로 하나를 전달한다.

### AC 10 — 10초 안에 끝나지 않으면 프로세스를 종료하고 실패로 센다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:269`와 `:284`가 정확히 10초로 제한 대기하는지 확인한다. 그 대기에 성공한 경우와 대기 초과 후 실제 종료 호출·회수 순서에 해당하는 두 반환을 각각 확인한다. `:200`은 캡처 실패가 성공 0·실패 1과 파일 부재로 이어지는지 확인한다.
- 구현 `ThumbnailRound.java:92`–`:110`에서 최대 10초를 기다리고 초과 시 프로세스를 종료·회수한다. `:62`–`:64`가 실패를 실패 수에 반영한다.

### AC 11 — 실패하면 이전 바이트를 보존하고 임시 파일을 남기지 않는다

✅ 충족
- 테스트 `ThumbnailFilesTest.java:41`, `:53`이 임시 파일에 부분 바이트를 써 버린 실패로 각각 기존 바이트 보존, 임시 파일 부재를 확인한다. `:24`는 완성 전후 실제 내용도 확인한다.
- 구현 `ThumbnailFiles.java:42`–`:63`의 같은 폴더 임시 파일, 성공 때만 원자적 이동, 실패 후 임시 파일 삭제를 확인했다.

### AC 12 — 셋 중 한 장이 실패해도 나머지 두 파일을 새 내용으로 바꾼다

✅ 충족
- 테스트 `ThumbnailRoundTest.java:214`는 세 기존 파일을 만들고 채널 2만 실패시킨 뒤 채널 1·3의 새 바이트를 각각 확인한다.
- 구현 `ThumbnailRound.java:58`–`:64`, `:113`–`:128`에서 각 파일의 결과가 독립적으로 완료되고 합산된다.

### AC 13 — 종료 알림이 오면 해당 채널 파일을 삭제한다

✅ 충족
- 테스트 `ThumbnailLifecycleTest.java:54`가 실제 내부 컨트롤러 경로에 POST를 보내고 204 및 실제 파일 삭제를 확인한다.
- 구현 `BroadcastHookController.java:25`, `BroadcastService.java:115`–`:119`에서 해당 종료 경로가 `ThumbnailFiles.delete`까지 도달한다.

### AC 14 — 1분 대조에서 방송 중이 아닌 채널의 파일만 삭제한다

✅ 충족
- 테스트 `ThumbnailLifecycleTest.java:70`이 실제 파일 두 개를 만든 뒤 방송 상태 대조를 호출해 종료 채널 파일 삭제와 방송 중 채널 파일 보존을 확인한다. `:84`가 MediaMTX 확인 실패 때의 파일 보존을 확인한다.
- 구현 `BroadcastReconciler.java:27`–`:30`이 1분마다 호출하며 `BroadcastService.java:76`–`:95`는 대조 후 방송 중 채널을 다시 읽어 삭제 대상을 결정한다. `ThumbnailFiles.java:70`–`:79`는 그 채널 집합에 없는 JPEG를 삭제한다.

### AC 15 — 정상 JPEG 응답은 200이고 Cache-Control은 no-cache다

✅ 충족
- 수동 근거 `docs/result/scenarios/issue-116.md:220`의 `live/21.jpg` 볼륨 시험에 응답 200, 정해진 헤더, 동일 JPEG 바이트가 기록돼 있다. `perf/issue-116/smoke/http.tsv:2`의 실제 송출 파일도 이를 뒷받침한다.
- 구현 `compose.yml:113`의 읽기 전용 볼륨 및 `infra/nginx/nginx.conf:71`–`:74`의 정상 경로와 캐시 설정을 확인했다.

### AC 16 — 앞자리 0, 임시 파일, 썸네일 폴더 요청은 모두 404다

✅ 충족
- 수동 근거 `docs/result/scenarios/issue-116.md:220`에 앞자리 0 파일 및 임시 파일이 실제로 있어도 세 주소 모두 404였다는 결과가 기록돼 있다.
- 구현 `infra/nginx/nginx.conf:71`–`:81`은 양의 숫자 경로만 정적으로 열고 나머지 썸네일 주소를 404로 처리한다.

### AC 17 — 메인 인기 LIVE 카드에 채널 21의 썸네일 주소를 렌더링한다

✅ 충족
- 테스트 `HomePage.test.tsx:57`에서 인기 LIVE에 표시된 카드를 찾고 실제 `img`의 `src`를 검사한다. 지정 Vitest 파일 2개를 독립 실행해 테스트 17개 통과를 확인했다.
- 구현 `HomePage.tsx:71`이 기존 채널 ID를 전달하고 `LiveCard.tsx:21`, `:33`–`:40`이 이미지 주소를 사용한다.

### AC 18 — 썸네일 로드 오류 뒤 기본 그림을 표시한다

✅ 충족
- 테스트 `HomePage.test.tsx:66`이 메인 카드 이미지에 `error`를 발생시키고 기본 그림이 표시되며 실패한 이미지가 남지 않는지 확인한다.
- 구현 `LiveCard.tsx:27`–`:40`이 오류 상태에서 실패한 이미지를 제거하고 기본 그림을 표시한다.

### AC 19 — 데모 세 채널은 발행 30초 뒤 모두 200이다

✅ 충족
- 수동 근거 `perf/issue-116/manual/before-restart.tsv:2`–`:4`에서 기존 파일 404, `demo-start-http.tsv:2`–`:4`에서 실제 발행 후 30.024~30.127초에 모두 200을 확인했다. 30초의 직접 근거는 스모크 재수집이 아닌 별도 수동 시작 검증에서 남겼다.
- 시나리오 문서 `:186`과 측정 기록 `perf/issue-116/README.md:5`–`:6`에 기존 개발 스택의 8000과 충돌하지 않도록 승인받아 18000으로 확인한 절차가 있다.

### AC 20 — 데모 한 채널의 송출을 멈추고 1분이 지나면 해당 주소는 404다

✅ 충족
- 수동 근거 `perf/issue-116/manual/before-single-stop.tsv:2`–`:4`와 `demo-stop-http.tsv:2`–`:4`에서 중단 직전 세 채널 200, 채널 2만 중지한 후 60.012초 시점 404, 나머지 두 채널 200을 확인했다. 승인 포트 근거는 AC 19와 같다.

### AC 21 — 승인 조건으로 실행하고 결과와 해당 조치를 측정 문서에 남긴다

✅ 충족 — 실행 및 기록 요건. 제품 기준 판정과는 별개다.
- 측정 유효 **실패**. `perf/issue-116/target/meta.txt:12`, `target/salvage-progress.tsv:3`–`:4`에 600초 구간과 종료 후 채널 23개가 기록됐다. `target/publish-start.tsv` 20행과 `target/source-video.json`에서 추가 송출과 1080p 정보를 확인했다. 수집기 오류로 `target/progress.tsv:3`의 종료 코드 2와 표본 111개 누락이 남았다.
- 제품 기준 **판정 불가**. 확보한 489개 표본 최대 4, 종료 회차 106개의 최대 44,588ms를 `Import-Csv`로 독립 확인했다. 확인한 회차의 시간 기준은 통과, 전체 동시성 기준은 판정 불가다.
- AC 충족 **✅**. 이 항목은 수집기 유효성이나 제품 합격을 조건으로 삼지 않고, 승인된 입력에서 실행하고 실제 결과에 맞는 조치를 남기도록 한다. GitHub 이슈에 사전 명시된 `판정 불가` 분기와 그 원인 및 얻지 못한 값이 `perf/issue-116/README.md:22`–`:35`, `:44`–`:48`에 있다. 누락 표본을 채우거나 유효 회차로 간주하지 않았으므로 기록된 불확실성이 보존됐다.

### 요약

AC 21개 중 ✅ 20 / ⚠️ 1 / ❌ 0. AC 6의 명시된 가짜 작업 테스트는 충족했다. 부분 판정은 대조표에서 추가한 두 API 실측 근거에만 해당한다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

AC 6의 자동화 시나리오는 이미 충족했다. 미확인인 것은 23개 실측 구간의 프로세스 표본이며, 추가 단위 테스트로 그 값을 복원할 수 없다. 승인된 판정 불가 결과 처리를 유지한다. 후속 측정을 별도로 승인하는 경우 요구할 근거는 아래와 같다.

- [ ] [경계] `sample_processes` — should record the two API process counts for all 600 intervals or flag the target measurement as inconclusive

### 가짜 테스트 목록

없음. AC 10의 프로세스 API는 모의 객체로 제어하지만 종료를 먼저 호출했는지와 10초 제한 대기의 실제 전달 인자를 검증한다. AC 7·8은 실제 Redis 상태를 읽는다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md -Raw` — 독립 검증 절차를 확인했다.
2. `gh issue view 116 --json body --jq .body` — AC 21개와 판정 불가 분기 원문을 확인했다.
3. `Get-Content .claude/harness.json`, `git status --short --branch`, `git diff --name-only main...HEAD`, `git log -3 --oneline` — 설정과 Green 커밋 `6b46133`, 변경 파일을 확인했다.
4. `rg -n`으로 시나리오 대조표, `ThumbnailRound`, `ThumbnailScheduler`, `ThumbnailFiles`, `BroadcastService`와 테스트·nginx 설정을 확인했다. 테스트와 구현 본문에서 실제 입력, 경계, 단언 및 경로를 읽었다.
5. `node C:/tdd-harness/scripts/check-scenarios.mjs 116 main` — 시나리오 27, 추가 테스트 27, 양쪽 불일치 0. `git diff --name-only f34caf7..6b46133 -- ':(glob)backend/src/test/**/*.java' ':(glob)frontend/src/**/*.test.*'` — Red 이후 테스트 파일 변경 없음.
6. `rg -n`으로 목표 메타·진행·복구 기록 및 수동 HTTP TSV를 확인했다. `Import-Csv`와 `Measure-Object`로 목표 프로세스 489개·최대 4, 106회·최대 44,588ms, 측정 송출 시작 이벤트 20개를 집계했다.
7. `Get-ChildItem backend/build/test-results/test -Filter '*Thumbnail*.xml'`로 기존 JUnit XML을 읽어 신규 24개 실패 0을 확인했다. Gradle이나 Docker는 다시 실행하지 않았다.
8. `npm.cmd test -- src/pages/HomePage.test.tsx src/components/LiveCard.test.tsx` — Vitest 2파일, 17개 통과.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-04). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 🔴 1 — 이전 방송의 프레임이 새 방송 썸네일로 공개됨

- 위치 `backend/src/main/java/com/livestream/broadcast/ThumbnailRound.java:58`, `ThumbnailRound.java:77`, `backend/src/main/java/com/livestream/broadcast/ThumbnailFiles.java:51`
- A의 RTMP 프레임을 읽은 뽑기 작업이 JPEG를 쓰기 전에 멈춘다. 채널의 A 종료 처리로 기존 파일을 지우고 같은 채널에서 B가 시작한 뒤 뽑기 작업이 재개되어 A의 프레임을 쓴다. 공개된 파일의 수정 시각은 B의 시작보다 늦다.
- 뽑기 작업은 대상의 방송 ID를 보존하지만 실제 파일 교체에는 채널 ID만 넘긴다. 대상 선정은 파일이 B 시작 이후에 수정됐다는 이유로 정상 파일로 간주한다. 대조도 채널이 방송 중이므로 보존한다. 잘못된 이미지가 5분 갱신 대상이 될 때까지 보일 수 있다. C4의 재시작 시 이전 썸네일 교체 결정에 어긋난다.
- 제안 시나리오

- [ ] [예외] `run` — should reject a previous broadcast frame when its capture pauses before writing and the same channel ends and starts a new broadcast

### 🔴 2 — 잠금 만료 뒤 두 서버가 동시에 ffmpeg 작업을 시작함

- 위치 `backend/src/main/java/com/livestream/broadcast/ThumbnailRound.java:53`, `ThumbnailRound.java:57`, `ThumbnailRound.java:69`, `ThumbnailRound.java:115`
- A가 잠금을 얻은 직후 방송 조회에서 60초 동안 멈춘다. 같은 잠금이 만료되어 B가 획득하고 네 장을 처리하는 도중 A의 조회가 끝나면 A의 풀도 네 장을 시작할 수 있다. 두 서버에서 합계 8개가 동시에 실행된다.
- 조회, 파일 수정 시각 확인과 프로세스 생성은 장당 10초 대기 안에 포함되지 않는다. 잠금 획득 뒤 회차의 남은 시간이나 소유권을 작업 시작 시 확인하는 경로가 없고, 해제 Lua는 B의 토큰을 지우는 것만 막는다. C4가 정한 두 서버 합계 동시 상한을 지키지 못한다.
- 제안 시나리오

- [ ] [예외] `run` — should skip captures when the first owner is released from a blocked live query after its lease expires and the replacement owner has entered four captures

### 🔴 3 — 종료 대조의 이전 목록이 새 방송의 썸네일을 지움

- 위치 `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:93`, `backend/src/main/java/com/livestream/broadcast/ThumbnailFiles.java:70`
- 대조가 채널 C를 포함하지 않는 진행 중 목록을 읽은 직후 멈춘다. 다른 요청으로 C가 방송을 시작하고 별도 썸네일 회차가 JPEG를 공개한 뒤 대조가 디렉터리 순회를 시작하면 C의 새 파일도 탐색된다.
- 파일 삭제는 앞서 만든 채널 집합만 확인한다. C가 이미 방송 중이어도 C의 새 파일이 삭제되어 정적 주소가 다음 생성까지 404가 된다. C4의 대조는 방송 중이 아닌 파일을 정리한다.
- 제안 시나리오

- [ ] [예외] `reconcile` — should preserve a live thumbnail when reconciliation pauses after reading live channel ids and a new broadcast publishes its thumbnail before the scan resumes

### 🔴 4 — 커밋된 측정 기록이 새 실행을 막음

- 위치 `perf/thumbnail-run.sh:14`, `perf/thumbnail-run.sh:314`, `perf/thumbnail-run.sh:324`
- 측정 결과가 들어 있는 `6b46133`을 깨끗하게 체크아웃하고 스크립트 주석의 `bash perf/thumbnail-run.sh smoke`를 사용하면 새 측정 계획을 시작할 수 없다.
- `ROOT`가 과거 결과인 `perf/issue-116`으로 고정돼 있다. 추적 중인 `plan-start.txt`를 그대로 읽기 때문에 기존 계획의 시간 초과 분기에서 중단된다. 만료 전에 실행하더라도 이미 추적 중인 `smoke/`가 있어 `mkdir`이 실패한다. 독립된 회차 결과와 시작 시각을 만들 수 없어 기존 증거를 직접 옮기거나 지워야만 재현할 수 있다.
- 제안 시나리오

- [ ] [정상] `main` — should create a fresh smoke run without touching committed evidence when the checkout already contains a completed measurement

### ⚪ 1 — 회차 로그는 잠금 해제 전에 소요 시간을 기록함

- 위치 `backend/src/main/java/com/livestream/broadcast/ThumbnailRound.java:63`
- 회차 로그의 `elapsedMs`에는 잠금 해제 지연이 포함되지 않는다. 파일 작업 상한을 해석할 때는 참고할 수 있으나, 스케줄러가 다음 10초 대기를 시작하기 전까지 걸린 전체 시간과는 차이가 생긴다.

**요약** `🔴 4 / 🟡 0 / ⚪ 1`

### 판단하지 않은 것

- AC 충족과 목표 측정의 합격 여부는 독립 AC 검증에서 다뤘다.
- 테스트 파일의 내용은 리뷰 범위에서 제외했다. 새 테스트 실행, 성능 재측정과 기존 개발 스택 변경은 하지 않았다.
- 비밀값·의존성 취약점은 보안 점검 단계에서 다룬다. 공유 작업 트리의 Sidebar 변경은 리뷰에 포함하지 않았다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/code-reviewer.md`와 `Get-Content .claude/harness.json -Raw`로 절차와 운영 코드 범위를 확인했다.
2. `git diff fbcb5c8...6b46133 --stat`와 `git diff fbcb5c8...6b46133 -- backend/src/main/java backend/Dockerfile compose.yml infra/nginx/nginx.conf frontend/src/components/LiveCard.tsx frontend/src/components/LiveCard.module.css frontend/src/pages/HomePage.tsx`로 리뷰 범위와 커밋된 변경을 확인했다.
3. `git show 6b46133:<경로>`로 스케줄러, 회차, 파일 저장소, 방송 서비스, 매퍼, PRD C4·C5, 시나리오, 이슈 본문, 실행기와 측정 문서를 읽었다. `git grep`으로 기존 스케줄러, 잠금, Compose 마운트와 nginx 라우팅을 대조했다.
4. `git ls-tree -r --name-only 6b46133 -- perf/issue-116`과 `git show 6b46133:perf/issue-116/plan-start.txt`로 과거 시작 시각과 기존 `smoke/` 파일 8개가 커밋에 포함된 것을 확인했다. `DateTimeOffset.UtcNow`를 사용해 현재 시각에서 `elapsed + 30 >= 1800`이 참임을 계산했다. Docker 또는 측정 실행기는 호출하지 않았다.
5. `git diff --check fbcb5c8...6b46133`, `git branch --show-current`, `git rev-parse --short HEAD`, `rg -n '^## (AC 검증|코드 리뷰)' docs/result/scenarios/issue-116.md`로 커밋과 리뷰 기록 위치를 확인했다.

### 결함 처리

- 🔴 1 — 고침. 첫 프레임을 읽은 뒤 쓰기를 배리어로 멈추고 종료·재시작 경로를 실행했다. 이전 방송의 파일이 공개되는 실패를 확인했다. 파일 교체와 종료를 같은 파일 잠금으로 직렬화하고 공개 직전에 기존 방송 ID 조회로 세대를 확인하자 이전 프레임이 공개되지 않았다.
- 🔴 2 — 고침. Redis의 첫 토큰 만료, 교체 토큰 획득, 교체 회차의 뽑기 4개 진입을 확인한 뒤 첫 조회를 풀었다. 이전 소유자가 작업을 시작해 실패했다. 같은 키의 토큰과 남은 임대 시간을 뽑기 직전에 검사하고, 결과를 확인하는 순간에도 장당 제한 시간만큼의 여유를 요구한다. 교체 회차가 네 장을 처리하는 동안 이전 소유자의 시작은 0개였다.
- 🔴 3 — 고침. 진행 중 채널 목록을 얻은 상태에서 대조를 멈추고 새 방송을 시작해 JPEG가 보이는 것을 확인했다. 기존 대조가 새 파일을 지워 실패했다. 초기 목록에서 빠진 후보만 공유 파일 잠금을 잡고 기존 진행 중 방송 ID 조회를 한 번 더 해, 이미 방송 중인 파일을 보존한다. 디렉터리 순회는 잠금 밖에 둔다.
- 🔴 4 — 고침. 완료된 계획의 시작 시각과 스모크 파일이 있는 셸 픽스처에서 실행기가 예산 검사로 종료됐다. 현재 실행은 `perf/issue-116/runs/<실행 이름>`에 새 시작 시각과 결과를 만들고, 이전 증거는 그대로 둔다. 같은 실행의 후속 회차에는 같은 `THUMBNAIL_RUN_ID`를 사용한다. 셸 픽스처는 사전 점검 모형에서 멈추며 Docker를 호출하지 않는다.

C5의 JPEG 저장 방식에 필요한 내부 잠금 파일 한 개를 추가했다. 물리 경로는 `/thumbnails/live/.thumbnail.lock`이다. 볼륨 루트는 기존 볼륨에서 UID `10001`이 쓸 수 없어 이미 쓰기 가능한 `live` 디렉터리를 사용한다. nginx의 숫자 채널 ID JPEG 규칙과 `.jpg` 정리 목록에서 제외된다. ffmpeg 실행은 잠금 밖에 있다. 기존 격리 Linux 볼륨에서 UID `10001`인 두 일회용 JVM으로 같은 파일에 동시에 잠글 수 없고 첫 JVM이 해제하면 두 번째 JVM이 획득하는 것을 확인했다. 별도 Compose 서비스와 볼륨 소유권 변경은 적용하지 않았다.

수정 전 신규 JVM 테스트 3건과 셸 픽스처 1건에서 의도한 실패를 확인했다. 수정 후 썸네일·방송 수명주기 JUnit 48건과 셸 픽스처 1건이 통과했다. 하네스는 JVM·Vitest 시나리오 30건을 대조했고, 셸 시나리오 한 건은 하네스 파일 범위 밖이라 픽스처를 따로 실행해 이름과 결과를 확인했다. 기존 테스트의 기대값과 단언은 유지했고, 변경된 의존성의 입력과 물리적 잠금 경로만 테스트 준비에 반영했다. 측정 결과의 판정 불가와 당시 원시 증거는 유지했다.

## 리팩터링

분기 기준 `fbcb5c8`과 리뷰 수정 `6bdd1f6`의 차이에 포함된 썸네일 회차·스케줄러·파일 처리, 방송 서비스, 메인 카드와 측정 실행기를 확인했다. 중복, 명명, 책임, 복잡도와 저장소 컨벤션을 기준으로 검토했고, 별도 구조 변경 대상은 0건이었다. 검토 기준선은 리뷰 수정 후 통과한 관련 JUnit 48건과 Docker를 호출하지 않은 셸 픽스처다.

## 보안 점검

- Java 21의 `compileJava compileTestJava`와 프런트 `tsc -b`가 통과했다. `npm audit --json`은 취약점 0건이었다. #116 변경 범위에서 백엔드 빌드 의존성, 프런트 패키지 선언과 잠금 파일의 변경은 없었다. 하네스 의존성 감사 범위는 npm이다.
- 추적 중인 소스·설정·증거 434개 파일을 알려진 자격증명 패턴, 공개 환경변수 접두사, 인증 헤더와 로컬 서버 비밀값 5개의 일치 여부로 검사했다. 추적 중인 측정 증거 32개가 포함된다. 로컬 측정 폴더의 원시 텍스트 43개 파일도 추가 확인했다. 값을 출력하지 않고 검사했으며 일치 0건이었다. `.env`와 측정용 송출 키 파일은 Git 무시 경로에 있다.
- 썸네일 요청은 nginx의 숫자 채널 ID 정규식으로 제한되며 읽기 전용 볼륨에서 JPEG를 제공한다. 카드의 이미지 주소는 기존 응답의 채널 ID를 사용한다. 백엔드는 고정된 RTMP 주소에 DB의 채널 ID를 넣고, ffmpeg는 셸을 거치지 않는 `ProcessBuilder`로 실행한다. 변경된 로그에는 회차 수치, 내부 채널 ID, 예외 타입이 기록된다.

| 분류 | 결과 | 처리 |
| --- | --- | --- |
| 🔴 즉시 수정 | 최초 백엔드 전체 실행의 `broadcastMapper` 빈 충돌. #116의 `ThumbnailLifecycleTest.Config`가 일반 `@Configuration`으로 애플리케이션 스캔에 포함됐다. | 명시적으로 선택한 썸네일 수명주기 테스트에만 적용되는 Spring Boot `@TestConfiguration`으로 격리했다. 테스트 시나리오, 기대값과 단언을 유지했다. |
| 🟡 권장 수정 | 점검 범위에서 발견된 항목 0건 | 해당 없음 |
| ⚪ 무시 가능 | 별도 예외 항목 0건 | 해당 없음 |

### 전체 테스트

- 최초 백엔드 전체 실행은 Gradle 집계 903건 중 433건이 실패했다. Spring 컨텍스트 초기화 오류와 실패 임계치로 실행이 막힌 통합 테스트가 포함된다. 최초 프런트 전체 실행은 42개 파일의 349건이 통과했다.
- 테스트 설정을 격리한 뒤 Java 21의 `compileJava compileTestJava test`를 실행했다. 복구 결과는 4분 23초에 성공했고, JUnit XML 기준 936건, 실패·오류·건너뜀 0건이었다. 썸네일 수명주기 테스트 4건도 이 전체 실행에서 통과했다. 프런트는 최초 전체 실행의 349건 결과가 유효하다. 복구 변경은 백엔드 테스트 설정에 한정됐다.
- JVM에서 테스트 계측 시 클래스 데이터 공유 경고가 출력됐다. Playwright 설정이 없어 E2E는 미설정이다. 부하 측정과 기존 개발 스택 변경은 실행하지 않았다.
