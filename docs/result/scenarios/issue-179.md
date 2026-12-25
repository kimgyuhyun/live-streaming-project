# 이슈 #179 — 라이브 분석에서 방송을 몇 명이 얼마나 봤는지 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/179
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

---

## 시그니처

### 관련 ADR

- V9(시청 주소에 붙인 번호를 3초 집계가 센다): 번호 모양, 세는 세션, HyperLogLog(서로 다른 값의 개수를 작은 크기로 어림하는 Redis 자료 구조) 키 두 개, `counted`, 종료 때 저장, 응답 계산, 화면, 접속 기록
- V1(동시 시청자 수): "지금 보고 있다"의 판정, 잠금, 판 공개, IP당 5세션. 이 규칙은 바꾸지 않는다
- 확정 사양 4절 "라이브 분석의 시청 지표"가 화면 동작의 기준이다

새 라이브러리, 새 엔드포인트, 새 오류 코드는 없다.

### 저장 구조

- `V34__add_broadcast_watch_metrics.sql`: `ALTER TABLE broadcast ADD (viewers NUMBER, plays NUMBER, watch_seconds NUMBER)`. 셋 다 NULL을 허용하고 기존 행은 NULL(세지 못함)이다
- Redis `broadcast:viewers:{방송ID}`·`broadcast:plays:{방송ID}`: HyperLogLog, 만료 24시간. 방송이 끝나면 지운다
- Redis `broadcast:stats:{방송ID}`(기존 해시)에 필드 `counted`

### 타입 — 백엔드

```java
// MediaMtxClient. query는 시청자가 넣은 값이라 로그에 적지 않는다
record HlsSession(String id, String path, String remoteAddr, long outboundBytes, String query) {}

// 새 파일 WatchNumbers. v와 p가 각각 하나씩 있고 [A-Za-z0-9_-] 22자일 때만 값이 있다. 그 밖(null 포함)은 empty
record WatchNumbers(String viewer, String play) {
    static Optional<WatchNumbers> from(String query);
}

// ViewerSnapshot
void addWatchNumbers(List<LiveBroadcast> live, Map<Long, List<WatchNumbers>> numbersByBroadcastId);
        // 묶음 요청 한 번: 번호 넣기 → 두 키 만료 24시간 → counted. 실패하면 DataAccessException을 던진다
void deleteWatchNumbers(long broadcastId);   // 두 키를 지운다. 실패하면 DataAccessException을 던진다
record ViewerTotals(Long peakViewers, Long averageViewers, Long viewerSum, Long viewerSamples,
                    Long viewers, Long plays) {}   // readViewerTotals의 반환. counted가 없으면 viewers·plays는 null

// ViewerCounter.aggregate()는 모양이 그대로다. 판을 공개한 뒤 addWatchNumbers를 부르고, 실패하면 원인 종류만 로그에 남긴다

// BroadcastMapper
record EndMetrics(Long peakViewers, Long averageViewers, Long chatParticipants,
                  Long viewerSum, Long viewerSamples, Long viewers, Long plays) {}
record LiveAnalyticsRow(..., Long chatParticipants, Long viewers, Long plays, Long watchSeconds) {}   // 끝에 셋을 더한다

// 응답. 두 레코드 모두 끝에 더한다
LiveAnalyticsBroadcast(..., Long viewers, Long plays, Long averageWatchSeconds, Double retentionPercent, Double chatPercent)
LiveAnalyticsResponse(..., Long viewers, Long plays, Double retentionPercent, Double chatPercent)
```

- `endLive`의 UPDATE가 `watch_seconds = ROUND(viewerSum / viewerSamples × (CAST(SYSTIMESTAMP AS TIMESTAMP) − started_at)의 초)`를 함께 쓴다. 두 값이 null이면 `watch_seconds`도 null이다
- `average_viewers`는 지금처럼 반올림한 값을 저장한다. PRD V9의 "평균 대신 합과 회차 수를 넘기고"는 시청 시간을 계산하는 값으로 읽었다

### 타입 — 프론트

```ts
// api/liveAnalytics.ts
LiveAnalyticsBroadcast += viewers, plays, averageWatchSeconds, retentionPercent, chatPercent: number | null
LiveAnalyticsResponse  += viewers, plays, retentionPercent, chatPercent: number | null

// pages/watchUrl.ts (새 파일). HlsPlayer가 영상을 새로 여는 effect 안에서만 부른다
watchUrl(src: string): string   // `${src}?v={브라우저 번호}&p={새 재생 번호}`
```

- 번호는 `crypto.getRandomValues`로 만든 16바이트를 base64url로 바꾼 22자다. `crypto.randomUUID`와 달리 HTTPS가 아닌 주소에서도 쓸 수 있다
- 브라우저 번호의 `localStorage` 키는 `viewer-number`다. 값이 없거나 모양이 다르면 새로 만들어 저장한다. 읽기나 저장이 막혀 있으면 영상을 열 때마다 새로 만든다

### nginx

`location /hls/`의 접속 기록에만 `?` 뒤를 뺀 `log_format`을 쓴다. 다른 경로의 기록은 그대로다.

### 에러 케이스

| 상황 | 동작 | HTTP |
| --- | --- | --- |
| 번호를 넣는 Redis 요청 실패 | 로그만 남긴다. 판은 이미 공개됐고 다음 회차가 다시 넣는다 | 없음 |
| 종료 때 개수 읽기 실패 | 예외를 그대로 던진다. 방송은 진행 중으로 남고 1분 대조가 다시 끝낸다 | 지금과 같음 |
| 종료 뒤 키 삭제 실패 | 로그만 남기고 채팅을 닫는다. 키는 24시간 뒤 사라진다 | 없음 |

### 컴포넌트 Props

바뀌는 것 없음. `HlsPlayer`의 `src`는 지금처럼 번호 없는 주소다.

### 이 이슈에서 만들지 않는 것

- 방송 중에 시청자수·재생수 보이기, 겹치는 사람 빼기, 다시보기 재생수(확정 사양 4절)
- `perf/viewer-mediamtx.mjs`에 `query` 더하기와 부하 측정(#42 배포 후)
- 앞단 edge-caddy의 접속 기록(배포 때)

---

## 범위 확인

| 이슈의 "건드리는 것" | 시그니처 | 판정 |
| --- | --- | --- |
| `broadcast` 열 셋, HyperLogLog 키 둘, `counted` | 그대로 | 안 |
| 새 엔드포인트 없음, 분석 응답 필드, 시청 주소 `v`·`p` | 그대로 | 안 |
| 고칠 기존 파일 14개와 관련 테스트 | 같은 파일. 새 파일은 `V34__*.sql`, `WatchNumbers.java`, `watchUrl.ts`와 테스트 | 안 |

목록 밖의 기존 파일은 고치지 않는다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `WatchNumbers.from` — should return both numbers when v and p each appear once in any order among other parameters
- [x] [정상] `MediaMtxClient.findHlsSessions` — should return the query of each session when MediaMTX lists it
- [x] [정상] `ViewerCounter.aggregate` — should save two viewers and three plays and delete both keys when one viewer has two plays and another has one
- [x] [정상] `ViewerCounter.aggregate` — should save the same viewers and plays as a single round when two servers alternate over several rounds
- [x] [정상] `BroadcastMapper.endLive` — should save 1440 watch seconds and show 24 minutes in the analytics when a one-hour broadcast averaged 0.4 viewers
- [x] [정상] `StudioLiveAnalyticsService.liveAnalytics` — should return average watch time retention and chat percentage for each counted broadcast and nulls for one that ended before counting
- [x] [정상] `StudioLiveAnalyticsService.liveAnalytics` — should return 7 plays 5 viewers 66.7 retention and 40.0 chat percentage without capping the shown watch time and participants when the three broadcasts are totalled
- [x] [정상] `nginx /hls/` — should log the path without the query and still pass the query to MediaMTX when a playlist is requested with v and p
- [x] [정상] `HlsPlayer` — should add one 22-character v and one 22-character p to the address when the video opens
- [x] [정상] `HlsPlayer` — should keep v and change p when the page is opened again
- [x] [정상] `HlsPlayer` — should keep v and use a new p for each visit when moving to another channel and back
- [x] [정상] `HlsPlayer` — should keep the opened address when the video is paused and resumed and the page renders again
- [x] [정상] `ChannelPage` — should open the numbered address only once when the channel is polled every five seconds
- [x] [정상] `StudioLiveAnalyticsPage` — should show 7 plays 5 viewers with a per-broadcast label 66.7% retention and 6 participants with 40% when the totals have values
- [x] [정상] `StudioLiveAnalyticsPage` — should show plays viewers and average watch time in the row of a counted broadcast and dashes in the legacy and ongoing rows
- [x] [정상] `StudioLiveAnalyticsPage` — should add plays viewers average watch time retention and chat percentage to the CSV and leave them empty for a legacy broadcast

### 경계

- [x] [경계] `WatchNumbers.from` — should return numbers only at 22 characters when v or p has 21 22 or 23
- [x] [경계] `ViewerCounter.aggregate` — should add numbers from a session with one byte and not from one with zero bytes when both are seen for the first time
- [x] [경계] `ViewerCounter.aggregate` — should add the same five sessions in session id order when seven numbered sessions share one IP and the list order changes
- [x] [경계] `ViewerCounter.aggregate` — should save five viewers when seven numbered and three unnumbered sessions from one IP watch for several rounds
- [x] [경계] `ViewerCounter.aggregate` — should set both number keys to expire in 24 hours again when the next round adds numbers
- [x] [경계] `ViewerCounter.aggregate` — should save zero viewers and zero plays when every round succeeded and nobody watched
- [x] [경계] `BroadcastService.end` — should delete the number keys only from the call that ended the broadcast when two calls end it
- [x] [경계] `StudioLiveAnalyticsService.liveAnalytics` — should return a three-second average and 33.3 retention when three viewers watched ten seconds of a ten-second broadcast
- [x] [경계] `StudioLiveAnalyticsService.liveAnalytics` — should return zero viewers and plays with null ratios when nobody watched a counted broadcast
- [x] [경계] `StudioLiveAnalyticsService.liveAnalytics` — should return null retention when the broadcast lasted zero seconds
- [x] [경계] `StudioLiveAnalyticsService.liveAnalytics` — should turn the plays and viewers totals from null to zero when a broadcast counted with no viewers joins one without counts
- [x] [경계] `StudioLiveAnalyticsService.liveAnalytics` — should leave a broadcast out of the total ratio when its watch time or chat participants are missing
- [x] [경계] `StudioLiveAnalyticsService.liveAnalytics` — should return null for the five values of an ongoing broadcast and total only the ended one when both have saved counts
- [x] [경계] `StudioLiveAnalyticsPage` — should show 0 plays and 0 viewers with a dash for the ratios when nobody watched

### 예외

- [x] [예외] `WatchNumbers.from` — should return empty when the query is missing or v or p is absent repeated or has a character outside the URL-safe set
- [x] [예외] `ViewerCounter.aggregate` — should count sessions without valid numbers as concurrent viewers but leave them out of viewers and plays
- [x] [예외] `ViewerCounter.aggregate` — should add numbers only in the published round when an earlier round lost its lock
- [x] [예외] `ViewerCounter.aggregate` — should publish the new concurrent count when adding numbers fails and count that viewer in the next successful round
- [x] [예외] `ViewerCounter.aggregate` — should save null viewers and plays when counts were published but adding numbers failed in every round
- [x] [예외] `ViewerCounter.aggregate` — should leave no viewer number in the log when adding numbers succeeds and when it fails
- [x] [예외] `BroadcastService.end` — should keep the broadcast live when reading the counts fails and end it with the counts at the next reconcile
- [x] [예외] `BroadcastService.end` — should save the counts and close the chat when deleting the number keys fails
- [x] [예외] `HlsPlayer` — should still open the video with valid numbers when localStorage cannot be used
- [x] [예외] `HlsPlayer` — should replace the stored viewer number when its shape is wrong
- [x] [예외] `StudioLiveAnalyticsPage` — should show dashes for plays viewers and retention when the live analytics response has no values

---

## 기존 구현으로 이미 동작하는 시나리오

없음

---

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:178` | 값이 없을 때 재생수 "0회", 시청자수 "0명", 지속률 "0%" | 셋 다 "-". 이름을 `should show dashes for plays viewers and retention when the live analytics response has no values`로 바꾼다 | 0과 값 없음을 구분한다(이슈가 허용) |
| `frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:51,171,275,294` | CSV 머리글 9열, 행 9열 | 뒤에 다섯 열을 더한 14열. 값이 없는 행은 빈칸 다섯 개 | CSV에 다섯 값을 더한다(이슈가 허용) |
| `frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:313` | 칸 이름의 글자 전체가 "시청자수" | "시청자수방송별 합계"(작은 글자 포함). 값 "0명"은 그대로 | 작은 글자가 붙는다. 이 테스트는 불러오기 전의 빈칸 0을 확인한다(이슈가 허용한 범위로 읽음) |
| `frontend/src/pages/ChannelPage.test.tsx:180` | `loadSource` 주소가 `/hls/live/7/index.m3u8`과 같다 | 앞부분이 같고 `v`·`p`가 각각 22자 | 주소에 번호가 붙는다(이슈가 허용) |
| `frontend/src/pages/LivePlayer.test.tsx:51,60,95` | `loadSource`·`video.src` 주소가 `/hls/live/7/index.m3u8`과 같다 | 위와 같다 | 같은 이유. 이슈의 허용 목록에 없어 시나리오 게이트에서 따로 승인받았다 |

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `backend/src/test/java/com/livestream/broadcast/ViewerCounterTest.java:52,97,102,188,189,198,199,207,215`, `MediaMtxClientTest.java:111,112`, `ViewerCountIntegrationTest.java:1000` | `HlsSession`에 `query` 인자. `ViewerCountIntegrationTest`의 가짜 세션(`SessionFixture`)에도 `query`를 더한다 |
| `BroadcastServiceTest.java:96,125,138,218`, `BroadcastSearchIntegrationTest.java:164`, `ThumbnailLifecycleTest.java:67`, `ThumbnailRoundTest.java:149` | `EndMetrics`의 늘어난 자리에 `null` |
| `BroadcastServiceTest.java:164`, `ThumbnailLifecycleTest.java:66` | `ViewerTotals`의 늘어난 자리에 `null` |
| `BroadcastIntegrationTest.java:192` | 정리할 Redis 키 두 개 |
| `frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:12,13` | 응답 예시에 새 필드(`null`) |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 새로고침한 시청자와 다른 시청자 → `viewers` 2, `plays` 3, 두 키 삭제 | 테스트 | `[정상] ViewerCounter.aggregate — should save two viewers and three plays …` (예시값) |
| 2. 여러 회차, 서버 2대가 번갈아 → 한 회차와 같다 | 테스트 | `[정상] ViewerCounter.aggregate — should save the same viewers and plays as a single round …` |
| 3. 번호가 없거나 모양이 다르거나 0바이트인 세션은 빠지고 동시 시청자 수는 그대로 | 테스트 | `[예외] ViewerCounter.aggregate — should count sessions without valid numbers …`<br>`[경계] ViewerCounter.aggregate — should add numbers from a session with one byte …`<br>`WatchNumbers.from` 세 개(21·22·23자, 빠짐·중복·다른 글자) |
| 4. 같은 IP, 번호 7개 + 번호 없는 3개 → 5 | 테스트 | `[경계] ViewerCounter.aggregate — should save five viewers …`<br>`[경계] ViewerCounter.aggregate — should add the same five sessions …`. 뺀 경계: 5개와 6개 — 같은 한도 값을 쓰는 V1의 기존 테스트(`ViewerCounterTest`)가 5·6을 보고, 7개에서 5개만 뽑히는 것이 자르는 쪽을 확인한다 |
| 5. 번호 넣기 실패 → 새 값 공개, 다음 회차에서 세진다 | 테스트 | `[예외] ViewerCounter.aggregate — should publish the new concurrent count …` |
| 6. 평균 0.4명 1시간 → 1440초, 분석 24분 | 테스트 | `[정상] BroadcastMapper.endLive — should save 1440 watch seconds …` (예시값) |
| 7. 넣기가 끝까지 실패 → `null`, 성공했지만 시청자 없음 → 0 | 테스트 | `[예외] ViewerCounter.aggregate — should save null viewers and plays …`<br>`[경계] ViewerCounter.aggregate — should save zero viewers and zero plays …` |
| 8. 읽기 실패 → 진행 중, 1분 대조가 끝냄 / 삭제만 실패 → 값과 함께 끝나고 채팅 닫힘 | 테스트 | `[예외] BroadcastService.end` 두 개. 1분 주기 자체는 기존 스케줄러(`BroadcastReconcilerTest`)이고, 여기서는 대조를 직접 부른다 |
| 9. 방송별 값, 합계, 10초 방송 | 테스트 | `[정상] StudioLiveAnalyticsService.liveAnalytics` 두 개<br>`[경계] … should return a three-second average and 33.3 retention …`. 100% 자르기의 양쪽: 50.0(안 자름)과 10000초·참여자 3명(자름) |
| 10. 진행 중 방송은 다섯 값이 `null`, 화면 "-" | 테스트 | `[경계] … should return null for the five values of an ongoing broadcast …`<br>`[정상] StudioLiveAnalyticsPage — should show plays viewers and average watch time in the row …` |
| 11. 숫자 칸, 표, CSV | 테스트 | `[정상] StudioLiveAnalyticsPage` 세 개 |
| 12. `v` 유지, `p`는 새로고침과 채널 이동 때만, 다시 조회해도 새로 열지 않음, `localStorage` 없이도 재생 | 테스트 | `HlsPlayer` 여섯 개, `[정상] ChannelPage — should open the numbered address only once …`. 방송하기 화면은 같은 `HlsPlayer`에 고정된 주소를 넘긴다(기존 `StudioBroadcastPage.test.tsx:730,899`) |
| 13. 전체 스택에서 기록에 번호가 없고 영상이 재생된다 | 테스트 + 수동 확인 | nginx 접속 기록: `[정상] nginx /hls/ …`. 앱 로그: `[예외] ViewerCounter.aggregate — should leave no viewer number in the log …`. MediaMTX 로그와 실제 재생: 분리한 임시 스택에서 확인하고 `## 수동 확인` 절에 남긴다 |

**커버리지:** AC 13개 / 시나리오 41개 / 미커버 0개 / 테스트 아닌 확인 1개(AC 13의 일부)

AC에 없지만 V9에 있어 더한 시나리오: 24시간 만료 다시 걸기, 판을 공개하지 못한 회차는 넣지 않기, 끝낸 쪽만 키 지우기, 시청자 0명·0초 방송·합계의 `null`과 0·값이 빠진 방송 제외, 저장된 번호의 모양이 틀릴 때.

V9가 PR에 적으라고 한 집계 시간(고치기 전후)은 임시 스택에서 확인할 때 로그 값을 `## 집계 시간` 절에 남긴다.

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 두 서버가 같은 방송을 함께 끝내면, 늦은 쪽이 지워진 키를 0으로 읽어 덮어쓴다 | 이미 막힘 | `BroadcastMapper.xml:12` `ended_at IS NULL` 조건으로 한 번만 저장된다. 키는 저장한 쪽만 지운다(시나리오 `[경계] BroadcastService.end — should delete the number keys only from the call …`) |
| 시청자가 넣은 이상한 `query`가 로그나 Redis에 들어간다 | 시나리오 | `[예외] WatchNumbers.from — should return empty when …`, `[예외] ViewerCounter.aggregate — should leave no viewer number in the log …` |
| 번호 넣기가 느려지거나 실패해 동시 시청자 수까지 멈춘다 | 시나리오 | `[예외] ViewerCounter.aggregate — should publish the new concurrent count …`. 넣기는 판을 공개한 뒤에 한다 |
| 종료와 겹친 집계가 지운 키를 다시 만들어 남는다 | 시나리오 | 넣을 때마다 만료 24시간을 건다(`[경계] ViewerCounter.aggregate — should set both number keys to expire …`). 저장된 값은 바뀌지 않는다 |
| DB 세션의 시간대가 서버와 달라 시청 시간이 시차만큼 틀어진다 | 시나리오 | `[정상] BroadcastMapper.endLive — should save 1440 watch seconds …` |

---

## Red 기록

- 백엔드(`./gradlew test`, 이번 이슈 파일 8개): 종료 코드 1, 200개 중 30개 실패. 새 시나리오 29개와 기존 테스트 1개(`MediaMtxClientTest` "should return the path and remote address of each session")다. 기존 테스트는 `HlsSession.query`가 아직 채워지지 않아 실패하고 Green에서 풀린다
- 프론트(`npx vitest run`): 종료 코드 1, 100개 중 20개 실패. 새 시나리오 12개와 `## 기대값이 바뀌는 기존 테스트`에 적힌 테스트 8개다
- 실패 이유는 모두 단언, `not implemented`, 호출되지 않은 메서드(`WantedButNotInvoked`)다
- `check-scenarios.mjs`: 시나리오 41, 더한 테스트 41, 불일치 0

### 기존 구현으로 통과

없음

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

### stub

- `HlsSession.query`는 필드를 더하는 것만으로 Jackson이 값을 채운다. Red에서는 `@JsonIgnore`로 받지 않게 두었고 Green에서 뺀다
- 레코드에 늘어난 값은 `null`로 채웠다. `V34` 마이그레이션은 테스트 준비 SQL이 새 열을 쓰므로 Red에 넣었다

---

## Green 기록

- 백엔드 `com.livestream.broadcast` 패키지 438개, 프론트 `src/pages`·`src/api` 498개 통과. 이번 이슈의 테스트 41개를 포함한다
- 커버리지: 설정에 명령이 없어 재지 않았다
- 1회차에서 한 개가 실패했다(`should turn the plays and viewers totals from null to zero …`). 테스트를 감싸는 트랜잭션 안에서 같은 조회를 두 번 해 MyBatis 세션 캐시가 앞의 결과를 돌려줬다. 운영의 분석 조회에는 트랜잭션이 없어 해당하지 않는다. 아래처럼 준비 코드만 고쳤다

### 준비 코드 수정

- `backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:56,467`(필드와 호출) — 두 번째 조회 전에 `sqlSession.clearCache()`. 이유는 위와 같다. 같은 방식이 `ChannelSearchControllerTest.java:96`에 있다. 단언은 그대로다

---

## 수동 확인

2026-12-26, AC 13. 사용자의 스택과 프로젝트 이름(`harness-check`)·포트(18000)·대역(10.179.0.0/24)·볼륨을 나눈 임시 스택에서 확인하고 내렸다. 데모 영상을 송출하고, 창 없는 Chrome 159에서 저장소가 분리된 브라우저 두 개로 약 70초 보면서 하나를 한 번 새로고침했다.

| 확인한 것 | 결과 |
| --- | --- |
| 재생 | 두 브라우저 모두 재생 시각이 계속 늘었다(22.7 → 52.7 → 82.7초, 새로고침한 쪽 43.1 → 73.1초). 영상 1280px |
| 번호 | 새로고침한 브라우저는 `v`가 같고 `p`만 바뀌었다. 다른 브라우저의 `v`는 다르다 |
| 기록에 번호가 있는가 | 화면이 쓴 번호를 모두 찾았다. nginx 5,646줄, api-1 79줄, api-2 50줄, MediaMTX 33줄에서 0건 |
| nginx 기록 모양 | `"GET /hls/live/2/index.m3u8 HTTP/1.1" 200` |
| 방송 종료 뒤 | `viewers` 2, `plays` 3, `watch_seconds` 311. Redis의 두 번호 키가 없다 |
| 라이브 분석 화면(1280px, 360px) | 재생수 3회, 시청자수 2명, 지속률 57%, 채팅 참여자 0명 (0%). 넘치거나 잘린 칸은 없다. 360px에서는 "시청자수"와 "방송별 합계"가 두 줄로 접힌다 |

---

## 집계 시간

PR 본문으로 옮긴다. 위 임시 스택에서 api 이미지만 바꿔 같은 화면으로 쟀다. 집계 로그의 `elapsedMs`이고, 고친 뒤 값에는 번호 넣기가 들어 있다. 부하 측정이 아니라 세션 2~3개의 참고값이다.

| 진행 중 방송 1개 | 고치기 전 | 고친 뒤 |
| --- | --- | --- |
| 세션 2개 | 22~32ms (10회차) | 25~62ms (14회차). 이 밖에 369ms와 1,201ms가 한 번씩 있었다 |
| 세션 3개 | 20~34ms (14회차) | 28~36ms (9회차) |

고치기 전은 앱이 뜨고 몇 분 뒤에, 고친 뒤는 뜬 지 몇 초 뒤에 쟀다. 369ms와 1,201ms는 앱 기동의 영향으로 보이지만 몇 번째 회차인지는 확인하지 않았다.
