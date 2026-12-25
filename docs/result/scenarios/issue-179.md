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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

경로 약칭: 백엔드 구현은 `backend/src/main/java/com/livestream/broadcast/`, 백엔드 테스트는 `backend/src/test/java/com/livestream/broadcast/`, 화면은 `frontend/src/pages/` 아래다.

### AC 1 — Given 같은 `v`의 세션 2개와 다른 `v`의 세션 1개, When 집계 후 종료, Then `viewers` 2, `plays` 3, 두 키 삭제

✅ 충족
- 테스트: `should save two viewers and three plays and delete both keys …` (ViewerCountIntegrationTest.java:1158)
- 구현: `ViewerSnapshot.addWatchNumbers()`(ViewerSnapshot.java:202), `readViewerTotals()`(:189), `BroadcastService.end()`(BroadcastService.java:164, 삭제 :175)
- 근거: 실제 Redis와 Oracle에서 종료 전 키 2개, 종료 뒤 0개와 저장된 2·3을 단언한다

### AC 2 — Given 같은 세션들, When 여러 회차를 서버 2대가 번갈아, Then 한 회차와 같다

✅ 충족
- 테스트: `should save the same viewers and plays as a single round when two servers alternate …` (ViewerCountIntegrationTest.java:1171)
- 구현: 번호를 그대로 `PFADD` (ViewerSnapshot.java:202)
- 근거: `ViewerCounter`·`ViewerSnapshot`을 따로 만든 두 벌이 4회차를 번갈아 맡고, 한 회차만 돈 방송과 똑같이 2·3을 단언한다
- 변이: 서버(인스턴스)마다 다른 값을 브라우저 번호에 붙이면 이 테스트만 실패했다. 회차마다 다른 값을 재생 번호에 붙이면 이 테스트와 AC 4 테스트가 실패했다. 둘 다 예상과 같다

### AC 3 — Given 번호가 없거나 모양이 다르거나 0바이트인 세션, When 집계, Then 번호에서 빠지고 동시 시청자 수는 그대로

✅ 충족
- 테스트: `should count sessions without valid numbers …` (ViewerCountIntegrationTest.java:1238), `should add numbers from a session with one byte …` (ViewerCounterTest.java:261), `WatchNumbersTest.java:19,27,37`의 세 개
- 구현: 바이트 조건(ViewerCounter.java:102), `WatchNumbers.from()`(WatchNumbers.java)
- 근거: AC의 네 세션과 정상 세션 하나로 동시 시청자 5, `viewers`·`plays` 1을 단언한다. 경계는 0/1바이트, `v`와 `p` 각각 21·22·23자다. 중복, 다른 글자, 줄바꿈도 본다

### AC 4 — Given 같은 IP에서 번호 있는 7개와 없는 3개, When 여러 회차, Then `viewers` 5

✅ 충족
- 테스트: `should save five viewers when seven numbered and three unnumbered …` (ViewerCountIntegrationTest.java:1190), `should add the same five sessions in session id order …` (ViewerCounterTest.java:272)
- 구현: 거른 뒤 세션 id 순으로 자른다 (ViewerCounter.java:99-117)
- 근거: 번호 없는 세션의 id를 앞에 두고 회차마다 목록 순서를 바꾼다. 먼저 자르거나 순서를 고정하지 않으면 5가 나오지 않는다
- `뺀 경계:` 5개와 6개. 같은 `maxSessionsPerIp`를 쓰고 7개에서 정확히 앞 5개가 뽑히는 것을 단언하므로 한도가 4나 6인 구현은 이미 실패한다. 이유가 성립한다

### AC 5 — Given 번호 넣기 실패, When 집계, Then 새 값으로 공개되고 다음 회차에 세진다

✅ 충족
- 테스트: `should publish the new concurrent count when adding numbers fails …` (ViewerCountIntegrationTest.java:1257)
- 구현: 판 공개 뒤 호출(ViewerCounter.java:81), `DataAccessException` 처리(:89-95)
- 근거: 실패한 회차에 API의 동시 시청자 3과 번호 키 없음을, 다음 회차 뒤 2·3 저장을 단언한다

### AC 6 — Given 평균 0.4명인 1시간 방송, When 종료, Then `watch_seconds` 1440, 분석 24분

✅ 충족 (예시값)
- 테스트: `should save 1440 watch seconds and show 24 minutes …` (StudioLiveAnalyticsControllerTest.java:372)
- 구현: `endLive`의 `watch_seconds`(BroadcastMapper.xml:22), `StudioLiveAnalyticsService.watchSeconds()`
- 근거: 합 2, 회차 5, 저장된 평균 0으로 실제 Oracle에서 끝내 1440을, 분석 API의 방송 항목과 합계에서 1440초(24분)를 단언한다

### AC 7 — Given 번호 넣기가 끝까지 실패한 방송과 아무도 보지 않은 방송, When 종료, Then `null`과 0

✅ 충족
- 테스트: `should save null viewers and plays …` (ViewerCountIntegrationTest.java:1276), `should save zero viewers and zero plays …` (:1226)
- 구현: `counted` 유무로 가른다 (ViewerSnapshot.java:189-197, 217)
- 근거: 앞은 최대 동시 시청자 3과 `null`·`null`, 뒤는 0·0·0을 단언한다

### AC 8 — 종료 때 읽기 실패면 진행 중으로 남고 대조가 끝낸다 / 삭제만 실패하면 값과 함께 끝나고 채팅도 닫힌다

✅ 충족
- 테스트: `should keep the broadcast live when reading the counts fails …` (BroadcastIntegrationTest.java:352), `should save the counts and close the chat when deleting the number keys fails` (:373)
- 구현: `BroadcastService.end()`(BroadcastService.java:164-180), `deleteWatchNumbers()`(:184-193)
- 근거: 읽기 실패 뒤 진행 중 방송 1건을, `reconcile()` 뒤 종료 시각과 2·3을 단언한다. 삭제 실패에서는 2·3 저장과 `chat:live` 키 없음을 단언한다. 1분 주기는 기존 `BroadcastReconciler`가 같은 메서드를 부른다(BroadcastReconciler.java:30)
- 변이: 읽기 예외를 삼켜 `null`로 끝내면 첫째 테스트가, 삭제 예외를 다시 던지면 둘째 테스트가 실패했다. 38개 중 이 2개만 실패해 예상과 같다

### AC 9 — 방송별 지속 시간·지속률·참여 비율, 합계, 10초 방송

✅ 충족
- 테스트: `should return average watch time retention and chat percentage …` (StudioLiveAnalyticsControllerTest.java:392), `should return 7 plays 5 viewers 66.7 …` (:407), `should return a three-second average and 33.3 …` (:420)
- 구현: `StudioLiveAnalyticsService.liveAnalytics()` (자르기 StudioLiveAnalyticsService.java:62,69, 비율 :114)
- 근거: AC의 입력과 기대값이 상수로 그대로 있다. 자르는 쪽(10000초, 참여자 3)과 자르지 않는 쪽(50.0, 25.0)이 모두 있다

### AC 10 — 진행 중 방송은 다섯 값이 `null`, 화면 "-"

✅ 충족
- 테스트: `should return null for the five values of an ongoing broadcast …` (StudioLiveAnalyticsControllerTest.java:486), `should show plays viewers and average watch time in the row …` (StudioLiveAnalyticsPage.test.tsx:250)
- 구현: `ended == null` 처리 (StudioLiveAnalyticsService.java:52-55), `formatMetric` (StudioLiveAnalyticsPage.tsx:72,73,77)
- 근거: DB에 값이 있어도 진행 중이면 `null`인 것을 본다. 표에 칸이 있는 세 값은 "-"다. 지속률과 참여 비율은 방송별 칸이 없다(PRD V9 "새 칸과 열은 만들지 않는다")

### AC 11 — 숫자 칸, 표, CSV

✅ 충족
- 테스트: `should show 7 plays 5 viewers …` (StudioLiveAnalyticsPage.test.tsx:238), `should show plays viewers and average watch time …` (:250), `should add plays viewers average watch time …` (:268)
- 구현: StudioLiveAnalyticsPage.tsx:23-33,72-77, liveAnalyticsCsv.ts:24-28
- 근거: "7회", "5명"과 "방송별 합계", "66.7%", "6명 (40%)"를 단언한다. 표 첫 방송은 6·4·00:30:00, 예전 방송은 모두 "-"다. CSV는 줄 전체를 비교해 첫 방송 끝이 `6,4,00:30:00,50,25`, 예전 방송 끝이 빈칸 다섯 개다

### AC 12 — `v` 유지, `p`는 새로고침과 채널 이동 때만 변경, 다시 조회해도 새로 열지 않음, `localStorage` 없이 재생

✅ 충족
- 테스트: LivePlayer.test.tsx:108(22자), :118(새로고침), :129(채널 이동과 복귀), :141(일시정지·재생·다시 그리기), :155(`localStorage` 막힘), ChannelPage.test.tsx:186(5초 조회)
- 구현: `HlsPlayer`의 `[src]` effect 안에서만 `watchUrl` 호출 (LivePlayer.tsx:61,90), `watchUrl.ts`
- 근거: 11초 동안 3회 이상 조회해도 `loadSource`는 1회다. 방송하기 화면은 같은 `HlsPlayer`에 문자열이 고정된 `hlsUrl(id)`를 넘기고(StudioBroadcastPage.tsx:73), 5초 조회 뒤에도 주소가 같은 것을 기존 테스트가 본다. 그 테스트는 `HlsPlayer`를 목으로 바꾸므로(StudioBroadcastPage.test.tsx:42) 실제 부품의 동작은 LivePlayer 테스트가 맡는다

### AC 13 — 전체 스택의 기록에 번호가 없고 영상이 재생된다

✅ 충족 (증거별 판정)
- 테스트(nginx 접속 기록) ✅: `should log the path without the query …` (NginxHlsAccessLogTest.java:80). 저장소의 `nginx.conf`를 실제 nginx에 올려 번호가 기록에 없고 MediaMTX에는 전달되는 것을 단언한다. 구현은 `infra/nginx/nginx.conf:234`
- 테스트(앱 로그) ✅: `should leave no viewer number in the log …` (ViewerCountIntegrationTest.java:1292). 성공한 회차와 예외 메시지에 번호가 섞인 실패 회차를 모두 본다
- 수동 확인(전체 스택의 세 기록과 재생) ✅: `## 수동 확인` 절에 절차와 결과가 있다. nginx 5,646줄, api-1 79줄, api-2 50줄, MediaMTX 33줄에서 0건이고 두 브라우저의 재생 시각이 계속 늘었다. 기록으로 판정했고 화면은 직접 열지 않았다
- nginx 오류 기록에는 실패한 요청의 주소가 남을 수 있다. AC는 접속 기록을 말하고 PRD V9가 오류 기록은 그대로 두기로 정했으므로 갭이 아니다

### 요약

AC 13개 중 — ✅ 13 / ⚠️ 0 / ❌ 0

### 추가 시나리오 제안

없음

### 가짜 테스트 목록

가짜 테스트 없음. 판정을 바꾸지 않는 약한 단언만 적는다.

- (선택) ViewerCountIntegrationTest.java:1257,1276 — `addWatchNumbers` 메서드 전체가 실패하게 바꿔, Redis 명령 자체의 실패가 `DataAccessException`으로 바뀌는 것은 보지 않는다. 조이려면 번호 키를 다른 자료형으로 미리 만들어 `PFADD`가 실제로 실패하게 한다

### 실행한 명령

변이는 모두 되돌렸고 `git status --short`와 `git diff --stat`이 빈 것을 확인했다.

1. `git status --short`, `git diff main...HEAD`(파일별), `cat docs/result/scenarios/issue-179.md` → 시작할 때 변경 없음, 구현·테스트 본문과 대조표 확인
2. `grep`·`sed`로 test-scenarios SKILL.md 6절, viewer.md V9, nginx.conf, ViewerCounter.java, StudioBroadcastPage.tsx와 그 테스트 → 경계 기준, 결정, 구현 경로 확인
3. `docker ps` → 실행 중인 컨테이너 확인(읽기만)
4. 변이 묶음 1(AC 2 하나, AC 8 둘) 뒤 `./gradlew test --tests BroadcastIntegrationTest` → 38개 중 2개 실패(예상한 AC 8 테스트 둘)
5. 같은 변이로 `./gradlew test --tests ViewerCountIntegrationTest` → 50개 중 1개 실패(예상한 AC 2 테스트)
6. `git checkout`으로 되돌린 뒤 변이 묶음 2(AC 2, 재생 번호) `ViewerCountIntegrationTest` → 50개 중 2개 실패(예상한 AC 2, AC 4 테스트)
7. `git checkout`으로 되돌림, `git status --short`, `git diff --stat` → 변경 없음
8. `./gradlew test --tests`를 클래스마다 한 번씩 → 모두 통과: ViewerCountIntegrationTest 50, BroadcastIntegrationTest 38, ViewerCounterTest 22, WatchNumbersTest 3, BroadcastServiceTest 29, StudioLiveAnalyticsControllerTest 32, NginxHlsAccessLogTest 1
9. `npx vitest run`을 파일마다 한 번씩 → 모두 통과: LivePlayer 15, ChannelPage 55(이름이 겹치는 파일 하나 포함), StudioLiveAnalyticsPage 30
10. `grep -n`으로 테스트 이름과 구현 줄 번호 → 위 근거의 줄 번호
11. `docker logs live-streaming-nginx-1 | grep -c "hls.*?v="` → 0건. 이 스택이 이번 변경으로 빌드됐는지 확인하지 않아 근거로 쓰지 않았다

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ `broadcast`에 `viewers`·`plays`·`watch_seconds` 열(셋 다 NULL 허용, main의 마지막이 V33) — `backend/src/main/resources/db/migration/V34__add_broadcast_watch_metrics.sql`
- ✅ Redis `broadcast:viewers:{방송ID}`·`broadcast:plays:{방송ID}`(만료 24시간), `broadcast:stats:{방송ID}`의 `counted` — `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java`
- ✅ `GET /api/studio/analytics/live` 방송 항목에 다섯 값, 합계에 네 값 — `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsBroadcast.java`, `LiveAnalyticsResponse.java`
- ✅ 시청 주소에 `v`·`p` — `frontend/src/pages/watchUrl.ts`(승인된 새 파일), `frontend/src/pages/LivePlayer.tsx`
- ✅ 승인된 새 파일 — `backend/src/main/java/com/livestream/broadcast/WatchNumbers.java`
- ✅ 수정한 기존 파일(백엔드) — `ViewerCounter.java`, `ViewerSnapshot.java`, `MediaMtxClient.java`, `BroadcastService.java`, `BroadcastMapper.java`, `BroadcastMapper.xml`, `StudioLiveAnalyticsService.java`, `LiveAnalyticsBroadcast.java`, `LiveAnalyticsResponse.java`
- ✅ 수정한 기존 파일(프론트·nginx) — `LivePlayer.tsx`, `StudioLiveAnalyticsPage.tsx`, `liveAnalyticsCsv.ts`, `api/liveAnalytics.ts`, `infra/nginx/nginx.conf`
- ✅ 승인된 기대값 변경(빈칸 0 → "-", CSV 14열, "시청자수방송별 합계") — `frontend/src/pages/StudioLiveAnalyticsPage.test.tsx`
- ✅ 승인된 기대값 변경(`loadSource` 주소 앞부분과 `v`·`p` 22자) — `frontend/src/pages/ChannelPage.test.tsx`
- ✅ 승인된 기대값 변경(`loadSource`·`video.src` 주소 세 곳) — `frontend/src/pages/LivePlayer.test.tsx`
- ✅ 준비 코드만(`sqlSession` 필드와 `clearCache()`는 이번에 더한 테스트에서만 쓴다. 지우거나 바꾼 기존 줄 0개) — `backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java`
- ✅ 준비 코드만(`HlsSession`에 `""`. 기존 단언의 수는 그대로) — `backend/src/test/java/com/livestream/broadcast/ViewerCounterTest.java`
- ✅ 레코드에 늘어난 값만(`query` 자리에 `""`. 나머지 비교 값은 그대로) — `backend/src/test/java/com/livestream/broadcast/MediaMtxClientTest.java`
- ✅ 준비 코드만(`SessionFixture`·`HlsSession`에 `query`) — `backend/src/test/java/com/livestream/broadcast/ViewerCountIntegrationTest.java`
- ✅ 레코드에 늘어난 값만(`EndMetrics`·`ViewerTotals`에 `null`, 가짜 객체를 필드로 옮김) — `backend/src/test/java/com/livestream/broadcast/BroadcastServiceTest.java`
- ✅ 레코드에 늘어난 값만(`EndMetrics`·`ViewerTotals`에 `null`) — `BroadcastSearchIntegrationTest.java`, `ThumbnailLifecycleTest.java`, `ThumbnailRoundTest.java`
- ✅ 준비 코드만(정리할 Redis 키 두 개) — `backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java`

목록에 있으나 바뀌지 않음:

- 없음

멈춤 조건: 집계 회차, Redis 키, nginx 설정을 바꾸지만 모두 이슈의 `## 건드리는 것`과 PRD viewer V9에 있다. 잠금, Lua 스크립트, nginx 캐시는 바뀌지 않았다.

### ⚪ 1 — 같은 IP에서 6명 이상이 차례로 들어오면 `viewers`가 5를 넘는다. PRD V9의 설명과 다르다

- 위치: `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:102-117`
- 상황: 같은 IP에서 5명이 보는 중에 여섯 번째가 들어왔고, 그 세션 id가 앞의 다섯 중 하나보다 앞선다 → 다음 회차에 여섯 번째가 뽑혀 `viewers`가 6이 된다. 세션 id의 순서가 무작위라면 10명이 회차마다 한 명씩 들어올 때 평균 약 8명으로 남는다(n번째가 앞쪽 다섯에 들 확률 5/n의 합. 계산만 했고 실행하지 않았다)
- 등급 이유: 코드는 PRD V9가 정한 "세션 id 순으로 5개"를 그대로 따른다. 실제 인원보다 많이 세지도 않는다. 어긋난 것은 같은 절의 "5명까지만 세고, 앞사람이 나가야 다음 사람이 세진다"는 문장이다. 한 회차에 5개까지라는 뜻으로 PRD 문장을 고치면 된다. AC 4는 7명이 처음부터 함께 있는 경우라 이 차이를 보지 않는다

### ⚪ 2 — `addWatchNumbers`의 닫는 중괄호 들여쓰기가 어긋났다

- 위치: `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:221`. 메서드를 닫는 `}`가 8칸이다. 4칸이어야 한다. 동작에는 영향이 없다

### ⚪ 3 — `EndMetrics`가 평균과 함께 합·회차 수도 넘긴다

- 위치: `backend/src/main/java/com/livestream/broadcast/BroadcastMapper.java:16`, `BroadcastService.java:168`
- PRD V9는 "평균 대신 합과 회차 수를 넘기고"라고 적었다. 코드는 셋을 모두 넘기고 `average_viewers`는 자바에서 반올림한 값으로 저장한다. 승인된 시그니처가 이 모양이고 세 값이 같은 읽기에서 나와 서로 어긋나지 않는다

### ⚪ 4 — 브라우저 번호가 없는 상태에서 탭 두 개가 같은 순간에 처음 열리면 한 브라우저가 2명이 될 수 있다

- 위치: `frontend/src/pages/watchUrl.ts:13-16`. 두 탭이 모두 `getItem`에서 `null`을 읽으면 각자 번호를 만들고 나중에 쓴 것만 저장된다
- 등급 이유: 읽기와 쓰기가 한 함수 안에서 이어서 돌아 두 탭이 실제로 끼어드는지 확인하지 못했다. 생기더라도 그 브라우저의 첫 방문 한 번뿐이고, 다음부터는 저장된 번호를 쓴다

### 요약

🔴 0 / 🟡 0 / ⚪ 4 · 범위 ❌ 0

위험 표에서 `시나리오`·`이미 막힘`으로 처리한 다섯 개는 코드에서 막혀 있다.

| 위험 | 막는 코드 |
| --- | --- |
| 늦은 종료가 지워진 키를 0으로 읽어 덮어쓴다 | `BroadcastMapper.xml`의 `ended_at IS NULL`. 키 삭제는 UPDATE가 1행일 때만 부른다(`BroadcastService.java:172-175`) |
| 이상한 `query`가 로그나 Redis에 들어간다 | `WatchNumbers.from`이 22자 허용 글자만 통과시킨다. 실패 로그는 예외 클래스 이름만 적는다 |
| 번호 넣기가 동시 시청자 수를 멈춘다 | 판을 공개한 뒤에 부르고 `DataAccessException`을 잡는다. 묶음 요청의 예외(`RedisPipelineException`)도 여기에 든다. Redis 명령은 2초에서 끊긴다(`application.yml`) |
| 종료와 겹친 집계가 키를 다시 만든다 | 넣는 묶음마다 만료 24시간을 다시 건다 |
| 시간대 차이로 시청 시간이 틀어진다 | `CAST(SYSTIMESTAMP AS TIMESTAMP) - started_at`. `started_at`의 기본값도 같은 `SYSTIMESTAMP`다(`V5`) |

### 판단하지 않은 것

- AC 충족 여부 — `## AC 검증` 절의 몫이다
- 번호를 바꿔 가며 부풀리기, 접속 기록의 개인정보, nginx 오류 기록에 남는 주소 — 앞의 둘은 보안 점검의 몫이고, 셋 다 PRD V9가 받아들인 한계나 배포 때 할 일로 적었다
- 시청자가 많을 때의 집계 시간과 `perf/viewer-mediamtx.mjs`의 `query` — 이슈가 만들지 않기로 했다(#42 배포 후)
- 시청자가 많은 방송에서 어림 오차 때문에 재생수가 시청자수보다 조금 작게 나오는 것 — PRD V9와 확정 사양 4절이 1% 안팎의 오차를 받아들였다
- `## 집계 시간`의 369ms·1,201ms — 원인을 코드로 가릴 수 없다. 번호 넣기는 판을 공개한 뒤라 동시 시청자 수에는 영향이 없다
- 새로 더한 테스트의 품질 — 운영 코드가 아니다

### 실행한 명령 목록

1. `git status --short`, `git diff main...HEAD --stat`, `git diff --name-status main...HEAD` → 범위 확인. 32개 파일, 새 파일 6개
2. `git diff main...HEAD -- backend/src/main infra perf`, `git diff main...HEAD -- frontend/src ':!*.test.*'` → 운영 코드 변경 전체
3. `git diff --diff-filter=M main...HEAD -- backend/src/test`(`-U0`로 지운 줄만 한 번 더)와 프론트 `*.test.*` → 기존 테스트에서 바뀐 줄이 승인 목록 안에 있다
4. `cat`·`sed`로 `ViewerCounter`·`ViewerSnapshot`·`BroadcastService`·`MediaMtxClient`·`StudioLiveAnalyticsService`·`ThumbnailFiles.end`, `LivePlayer.tsx`·`ChannelPage.tsx`·`StudioBroadcastPage.tsx`, `nginx.conf`·`mediamtx.yml`·`perf/viewer-mediamtx.mjs` → 실패 처리, 종료 순서, 플레이어가 다시 열리는 조건
5. `sed`로 이 문서, PRD viewer V1·V9, 확정 사양 4절, conventions → 기준 확인
6. `git ls-tree -r main --name-only backend/src/main/resources/db/migration` → main의 마지막은 V33
7. `grep`으로 `HlsPlayer`·`hlsUrl` 사용처 → 채널 페이지와 방송하기 화면 두 곳뿐이다
8. `grep`으로 `/hls`·`access_log`·`8888` → `/hls/`를 기록하는 nginx 설정은 한 곳이다
9. `grep -rnE 'maxmemory' compose*.yml infra` → 0건. 메모리가 차서 번호 키만 지워지는 설정은 없다
10. `grep`으로 `application.yml`의 Redis 설정 → 연결 1초, 명령 2초
11. `javap`으로 `RedisPipelineException`의 상위 클래스 → `DataAccessException` 아래에 있다
12. `grep -rniE 'started_at|ended_at' backend/src/main/resources/db/migration` → `started_at`은 `TIMESTAMP DEFAULT SYSTIMESTAMP`
13. `git diff --check main...HEAD` → 출력 없음

테스트는 돌리지 않았다.

---

## 리팩터

생략 — 리뷰 🟡 0

---

## 보안 점검

2026-12-26. `security-scope`: 스캔 대상(로그 — `BroadcastService.java`·`ViewerCounter.java`, 설정 — `nginx.conf`).

🔴 0 / 🟡 0 / ⚪ 4

| 점검 | 결과 |
| --- | --- |
| 타입 | 백엔드 `compileJava compileTestJava`, 프론트 `tsc -b` 오류 0 |
| 의존성 | `npm audit` 0건, Trivy 0건(예외 대장의 기존 항목은 재검토일 2027-03-10 전이다). 이 브랜치는 의존성을 바꾸지 않았다 |
| 비밀값 | 코드에 박힌 값과 알려진 접두사 0건. 커밋된 `.env` 없음. 클라이언트 노출 접두사를 쓰는 변경 없음 |
| 입력 검증 | 시청자가 넣은 `query`는 `WatchNumbers.from`이 22자 허용 글자만 통과시킨다. Redis 키에는 방송 ID만 들어가고 SQL은 모두 바인딩이다 |
| 권한 | 새 경로 없음. 분석 조회는 지금처럼 로그인한 회원의 채널만 읽는다 |

- ⚪ 1 — 새 경고 로그 두 줄(번호 집계 실패, 번호 삭제 실패)은 방송 ID와 예외 클래스 이름만 남긴다. 번호, 주소, 예외 메시지는 남지 않는다. 세션 목록 조회 실패 로그도 클래스 이름만 남긴다
- ⚪ 2 — nginx 오류 기록에는 실패한 `/hls/` 요청의 주소(번호 포함)가 남을 수 있다. PRD V9가 그대로 두기로 정했다
- ⚪ 3 — 시청자가 번호를 바꿔 가며 시청자수·재생수를 부풀릴 수 있다. 채널 주인만 보는 값이고 순위·정산에 쓰지 않아 PRD V9가 막지 않기로 정했다. 같은 IP의 세션은 회차마다 5개까지만 센다
- ⚪ 4 — `perf/`의 `console.log`는 측정 도구의 출력이고 이 이슈가 바꾸지 않았다

백엔드 1,576개, 프론트 722개 통과(실패·건너뜀 0). 린트 오류 0(경고 2건은 이 이슈가 바꾸지 않은 `MyPointsPage.tsx`), 측정 검사 위반 0.

전체 검증: {verify} 통과, 코드 지문 5b850e8f79fa0bac63a4f79c6187c6670ca08071
