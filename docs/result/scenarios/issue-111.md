# 이슈 #111 — 스튜디오 방송 상태와 실시간 통계

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/111
> PRD: `docs/result/prd/viewer.md`, `docs/result/prd/channel.md`
> 상태: 시나리오 승인

## 시그니처

- Viewer V1·V2의 3초 집계와 소유권 검사, Channel C2의 방송 시작·종료 경로를 사용한다.
- `GET /api/studio/broadcast/stats`는 로그인한 회원 ID로 진행 중 방송을 찾아 `BroadcastStats` 또는 JSON `null`을 반환한다. 시작 시각은 Oracle의 UTC 시각을 ISO 8601로 보낸다. 집계 전 지표는 `null`이고 채팅 참여자는 집합이 비어 있으면 0이다. 기존 스튜디오 권한과 약관 검사를 적용한다.
- `MediaMtxClient.findPathStats(): List<PathItem>`은 기존 경로 목록과 같은 요청을 쓰며 MediaMTX 1.21.4의 `tracks2[].codecProps.width/height`, `inboundBytes`를 읽는다. 경로 목록만 실패하면 시청자 수 집계를 계속한다.
- `ViewerSnapshot.write(ownerToken, live, countsByBroadcastId, sessionBytes, pathSamples)`는 권한을 확인한 판의 통계만 Redis에 쓴다. `readStats(LiveBroadcast)`는 진행 중 방송에 해당하는 판과 통계를 읽는다. `broadcast:stats:{방송ID}`는 마지막 공개 회차부터 24시간 보관한다.
- 채팅 참여자는 보내기에 성공한 고유 회원이다. 방송 생명주기와 함께 초기화하고 중복 시작 신호에서는 유지한다.
- `fetchBroadcastStats(signal?: AbortSignal): Promise<BroadcastStats | null>`로 5초마다 갱신한다. 방송 시간은 1초마다 계산한다. FPS는 기존과 같이 `-`다.

## 테스트 시나리오

### 정상

- [x] [정상] `GET /api/studio/broadcast/stats` — should return the start time of my active broadcast
- [x] [정상] `aggregate` — should expose the resolution from the incoming video track
- [x] [정상] `aggregate` — should report 2000 kbps when inbound bytes rise by 750000 in three seconds
- [x] [정상] `aggregate` — should report current peak and average from three published rounds
- [x] [정상] `send` — should count two unique chat participants when one sends three messages and the other sends one
- [x] [정상] `StudioBroadcastPage` — should refresh visible metrics after five seconds and update elapsed time every second with FPS unavailable

### 경계

- [x] [경계] `GET /api/studio/broadcast/stats` — should return JSON null when my channel is offline
- [x] [경계] `aggregate` — should leave bitrate absent when there is no previous inbound byte sample
- [x] [경계] `aggregate` — should include a zero-viewer round and round the average to the nearest integer
- [x] [경계] `onAvailable` — should reset chat participants for a new broadcast and keep them on duplicate start
- [x] [경계] `onUnavailable` — should clear chat participants when the broadcast ends
- [x] [경계] `StudioBroadcastPage` — should replace the last broadcast metrics with dashes when the stats endpoint returns null

### 예외

- [x] [예외] `aggregate` — should publish new viewer counts and retain the last media values when the path request fails
- [x] [예외] `write` — should exclude the rejected round from peak and average when it loses the lock
- [x] [예외] `GET /api/studio/broadcast/stats` — should read only the signed-in streamer's broadcast even when another channel is specified

### 검증 후 추가 (자동 메우기)

- [x] [경계] `StudioBroadcastPage` — should clear the previous metrics when stats returns null while the channel still reports live
- [x] [정상] `GET /api/studio/broadcast/stats` — should return two distinct chat participants after four accepted messages and zero on the next broadcast

바로 통과
- `should clear the previous metrics when stats returns null while the channel still reports live`
- `should return two distinct chat participants after four accepted messages and zero on the next broadcast`

## 기존 구현으로 이미 동작하는 시나리오

없음

## Acceptance Criteria 대조

| AC | 확인 방법 | 근거 |
| --- | --- | --- |
| 1. 내 방송의 시작 시각 | 테스트 | API의 startedAt 응답 |
| 2. 오프라인 API와 화면 | 테스트 | JSON null 및 직전 방송에서 오프라인으로 바뀐 모든 방송 지표 |
| 3. 해상도 1280×720 | 테스트 | 실제 응답 형태의 영상 크기 두 필드. 해상도는 예시값이다. |
| 4. 비트레이트 2000 | 테스트 | 샘플 시각 차이 3초와 바이트 차이 750,000. 두 수는 계산 예시값이다. |
| 5. 첫 비트레이트 미집계 | 테스트 | 단일 샘플과 null |
| 6. 경로 조회 실패 | 테스트 | 현재 시청자 수 갱신, 해상도·비트레이트 유지 |
| 7. 3·7·5 집계 | 테스트 | 현재 5·최고 7·평균 5, 0회차를 포함한 반올림도 확인 |
| 8. 잠금 손실 | 테스트 | 유효한 판, 거부된 판, 다시 공개한 판을 비교 |
| 9. 고유 채팅 참여자 | 테스트 | 발송 건수 3+1과 고유 인원 2 |
| 10. 방송 전환과 채팅 초기화 | 테스트 | 시작 시 0, 중복 시작 시 유지, 종료 시 삭제 |
| 11. 자기 채널만 조회 | 테스트 | 다른 채널 파라미터를 보내도 로그인한 채널의 시작 시각만 응답 |
| 12. 5초 폴링·1초 방송 시간·FPS | 테스트 | 경계 직전과 경계에서 갱신, 통계 노출 전환, FPS 자리 확인 |

## 놓치기 쉬운 위험

- 판 공개와 통계를 같은 Redis 소유권 검사 안에서 갱신한다. 0명 회차도 샘플 수를 더한다.
- 채팅 참여자 초기화는 실제 방송 시작과 종료에만 대응한다. 중복 시작으로 이미 수락한 참여자가 지워지지 않아야 한다.

## Red 기록

- 백엔드 13개는 구현 전 스텁 또는 누락된 채팅 참여자 집합 동작에서 실패했다.
- 프론트 2개는 방송 시간·해상도가 표시되지 않아 실패했다.

## 구현 검증

- 데모 MediaMTX 1.21.4의 경로 목록을 읽어 live/62, live/63, live/64에 트랙 해상도 1280×720과 경로의 inboundBytes가 들어오는 것을 확인했다.
- 스튜디오 방송하기 Vitest 16개와 #111에 관련된 백엔드 테스트가 통과했다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-04). 이견은 아래 `### 구현자 이견`에 쓴다.

| AC | 판정 | 확인한 근거 |
| --- | --- | --- |
| 1. 진행 중인 내 방송의 시작 시각 | ✅ | `ViewerCountIntegrationTest.java:301`이 DB에 저장한 시각을 API 응답에서 확인한다. `BroadcastMapper.xml:40`에서 `started_at`을 읽고 `StudioBroadcastStatsService.java:24`에서 UTC 시각으로 반환한다. |
| 2. 오프라인 JSON null과 지표 칸의 대시 | ⚠️ | `ViewerCountIntegrationTest.java:311`은 `'null'` 응답 본문을 확인한다. `StudioBroadcastPage.test.tsx:233`은 `stats=null`과 `channel.live=false`를 동시에 주므로 `StudioBroadcastPage.tsx:56`에서 채널 상태에 의한 초기화만으로도 통과한다. 채널 상태가 아직 갱신되지 않은 동안 통계 응답으로 지표가 지워지는지 단언이 필요하다. |
| 3. 트랙의 해상도 1280×720 | ✅ | `ViewerCountIntegrationTest.java:338`이 경로 응답의 해상도를 집계하고 두 API 필드를 단언한다. `MediaMtxClient.java:44`가 경로 응답을 읽고 `ViewerCounter.java:77`이 트랙 크기를 통계에 전달한다. |
| 4. 3초에 750,000바이트 증가 시 2,000 kbps | ✅ | `ViewerCountIntegrationTest.java:350`이 두 표본의 시각과 누적 바이트를 지정해 실제 Redis 쓰기와 API 읽기를 검증한다. `ViewerSnapshot.java:69`에서 두 누적값과 실제 밀리초 간격으로 계산한다. |
| 5. 이전 바이트 표본이 없으면 비트레이트 null | ✅ | `ViewerCountIntegrationTest.java:363`이 첫 집계의 해상도와 비트레이트 null을 함께 확인한다. `ViewerSnapshot.java:65`에서 이전 표본이 있어야 값을 구한다. |
| 6. 경로 목록 호출만 실패하면 시청자 수 갱신 및 미디어 지표 유지 | ✅ | `ViewerCountIntegrationTest.java:399`가 성공한 이전 회차 뒤 경로 목록의 HTTP 500을 재현하고 동시 시청자 3과 이전 해상도·비트레이트 전부를 확인한다. `ViewerCounter.java:77`에서 경로 호출 오류를 처리하고 `ViewerSnapshot.java:61`은 미디어 표본 없이 시청자만 기록한다. |
| 7. 3·7·5 회차의 동시·최고·평균과 0명 회차 | ✅ | `ViewerCountIntegrationTest.java:375`가 5·7·5를, `:388`이 0·3 회차의 반올림 결과 2를 확인한다. `ViewerSnapshot.java:55`에서 0도 누적하고 `:160`에서 현재 판의 값 및 평균을 읽는다. |
| 8. 잠금 손실 회차 제외 | ✅ | `ViewerCountIntegrationTest.java:416`이 기존 소유자의 잠금 소멸, 다음 소유자의 잠금 획득, 기존 회차 거절을 단언한다. 실제 해시의 샘플 수와 합 및 API의 최고·평균도 검증한다. `ViewerSnapshot.java:41`에서 소유권을 확인한 뒤에만 누적한다. |
| 9. A 3건과 B 1건이면 채팅 참여자 2 | ⚠️ | `ChatWebSocketIntegrationTest.java:547`이 스트리머를 포함한 네 건이 수락되고 Redis 집합 크기가 2인지 확인한다. `ChatService.java:42`의 저장과 `StudioBroadcastStatsService.java:28`의 응답 연결은 확인했다. API의 `chatParticipants` 값을 현재 테스트가 단언하지 않는다. |
| 10. 새 방송의 채팅 참여자는 0부터 시작 | ⚠️ | `BroadcastIntegrationTest.java:132`와 `:147`이 이전 구성원 초기화, 중복 시작의 보존, 종료 시 삭제를 확인한다. `BroadcastService.java:76`에서 새 방송의 키를 초기화한다. 새 방송의 API 응답에 0이 내려오는지 검증이 필요하다. |
| 11. 요청으로 다른 채널을 지정해도 로그인한 스트리머 방송만 조회 | ✅ | `ViewerCountIntegrationTest.java:321`이 서로 다른 시작 시각인 두 채널을 만들고, 다른 채널을 요청하면서 자신의 시각만 반환되는지 확인한다. `StudioBroadcastStatsController.java:20`이 로그인 주체를 사용하고 `BroadcastMapper.xml:44`에서 소유자로 제한한다. |
| 12. 정보 보기의 5초 갱신, 1초 방송 시간, FPS 대시 | ✅ | `StudioBroadcastPage.test.tsx:189`가 정보 보기 전환, 갱신 직전인 4,999ms와 5,000ms의 호출 경계, 1초 시간 갱신, 모든 변경 수치와 FPS 대시를 확인한다. `StudioBroadcastPage.tsx:39`, `:121`, `:157`에서 각 동작을 확인했다. |

### 요약

AC 12개 중 ✅ 9 / ⚠️ 3 / ❌ 0.

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `StudioBroadcastPage` — should clear the previous metrics when stats returns null while the channel still reports live
- [ ] [정상] `GET /api/studio/broadcast/stats` — should return two distinct chat participants after four accepted messages and zero on the next broadcast

### 가짜 테스트 목록

해당 없음. AC 2·9·10의 테스트는 각각 화면 초기화와 Redis 집합을 검증하고 있어 빠진 응답 경로는 위에 기록했다.

### 실행한 명령 목록

1. `git diff --stat 62ca659...20b51f4` 및 `Get-Content`로 `docs/result/issues.md`와 `docs/result/scenarios/issue-111.md`를 읽었다. 변경 범위와 15개 시나리오를 확인했다.
2. `Get-Content .claude/harness.json`과 `gh issue view 111 --json body`로 설정과 공식 AC 12개를 확인했다.
3. `rg -n`으로 새 테스트 이름을 찾고 `git diff 62ca659...20b51f4`로 백엔드 및 프론트 운영 코드 변경을 읽었다.
4. `Get-Content`로 `ViewerCountIntegrationTest.java`, `BroadcastIntegrationTest.java`, `ChatWebSocketIntegrationTest.java`, `StudioBroadcastPage.test.tsx`의 시나리오 본문을 읽었다. `rg`로 실행 경로와 단언을 대조했다.
5. `Get-Content`와 `rg`로 경로 API 실패 응답, Redis 초기화, DTO 조립과 화면의 폴링·표시 코드 위치를 다시 확인했다. 이 검증에서 테스트를 재실행하지 않았으며 변이 검사를 수행하지 않았다.
