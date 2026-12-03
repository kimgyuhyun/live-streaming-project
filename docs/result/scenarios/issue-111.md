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

### 리뷰 후 추가

- [x] [예외] `readStats` — should return current and peak viewers from the same published round when a latch publishes a higher count after the first Redis read
- [x] [예외] `onAvailable` — should retain any accepted chat participant when a latch pauses the first start before Redis initialization and a duplicate start arrives
- [x] [예외] `onUnavailable` — should preserve the next broadcast chat state and participants when a latch delays the previous broadcast cleanup until after a new message is accepted
- [x] [예외] `aggregate` — should publish fresh viewer counts before the lease expires when the path endpoint stalls beyond the lease and HLS sessions return immediately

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

---

## AC 검증 (재검증 2026-12-04)

> `harness:ac-verifier` 출력 원문. `7ab1cd8`의 보완 테스트를 확인했다.

| AC | 판정 | 확인한 근거 |
| --- | --- | --- |
| 1. 진행 중인 내 방송의 시작 시각 | ✅ | `ViewerCountIntegrationTest.java:344`가 DB에 기록한 시각을 응답에서 확인한다. |
| 2. 오프라인 JSON null과 지표 칸의 대시 | ✅ | `ViewerCountIntegrationTest.java:354`가 JSON `null`을 확인한다. `StudioBroadcastPage.test.tsx:252`의 채널은 계속 `live: true`이고 재생 표시도 유지된다. 첫 응답으로 채운 일곱 지표가 두 번째 stats 응답 `null`만으로 `-`가 된다. `StudioBroadcastPage.tsx:56`에서 stats가 비고 `:154`부터 각 칸이 대시를 표시한다. |
| 3. 트랙의 해상도 1280×720 | ✅ | `ViewerCountIntegrationTest.java:381`이 경로 응답을 집계한 두 해상도 필드를 확인한다. |
| 4. 3초에 750,000바이트 증가 시 2,000 kbps | ✅ | `ViewerCountIntegrationTest.java:393`이 두 표본을 지정하고 API의 계산값을 확인한다. |
| 5. 첫 바이트 표본의 비트레이트 null | ✅ | `ViewerCountIntegrationTest.java:406`이 첫 표본의 크기와 비트레이트 `null`을 확인한다. |
| 6. 경로 호출 실패 시 시청자 수 갱신과 미디어 값 유지 | ✅ | `ViewerCountIntegrationTest.java:442`가 경로 목록만 HTTP 500으로 실패하는 회차의 시청자 수와 직전 미디어 값을 확인한다. |
| 7. 3·7·5 회차의 동시·최고·평균과 0명 회차 | ✅ | `ViewerCountIntegrationTest.java:418`과 `:431`이 5·7·5와 0명 회차를 포함한 평균 반올림을 확인한다. |
| 8. 잠금 손실 회차 제외 | ✅ | `ViewerCountIntegrationTest.java:459`가 새 소유자 뒤 기존 회차의 공개를 거절하고 누적값과 API 응답을 확인한다. |
| 9. A 3건과 B 1건이면 채팅 참여자 2 | ✅ | `ViewerCountIntegrationTest.java:321`의 서로 다른 회원이 네 번 보낸 메시지마다 `SENT`를 확인하고 `:335`에서 본인 stats API 응답의 `chatParticipants=2`를 단언한다. 실제 집합은 `ChatService.java:42`에서 갱신되고 `StudioBroadcastStatsService.java:28`에서 집계값을 반환한다. |
| 10. 새 방송의 채팅 참여자는 0부터 시작 | ✅ | 같은 테스트의 `:337`부터 방송 종료와 다음 방송 시작을 실제 서비스로 처리한 뒤 `:340`에서 `chatParticipants=0`을 단언한다. `BroadcastIntegrationTest.java:132`와 `:147`은 새 시작·중복 시작·종료의 Redis 상태를 각각 확인한다. |
| 11. 로그인한 스트리머 자신의 방송만 조회 | ✅ | `ViewerCountIntegrationTest.java:364`가 다른 채널을 지정한 요청에서도 인증된 본인 방송의 시각만 확인한다. |
| 12. 정보 보기의 5초 갱신, 1초 방송 시간, FPS 대시 | ✅ | `StudioBroadcastPage.test.tsx:189`가 정보 보기, 1초 시각 갱신, 4,999ms와 5,000ms의 폴링 경계, 변경된 지표와 FPS 대시를 확인한다. |

### 요약

AC 12개 중 ✅ 12 / ⚠️ 0 / ❌ 0. 보완하지 않은 AC의 구현 근거는 앞 검증과 동일하다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. 보완 테스트는 화면의 셀과 MockMvc API 응답을 단언한다.

### 실행한 명령 목록

1. `git show 7ab1cd8`과 `Get-Content`로 보완 테스트 2개, 시나리오 기록과 이전 판정을 확인했다.
2. `gh issue view 111 --json body`와 `Get-Content .claude/harness.json`으로 공식 AC 12개와 검증 대상 문서를 확인했다.
3. `rg -n`과 `Get-Content`로 두 보완 테스트의 설정·호출·단언과 화면 렌더링, 실제 채팅 저장·초기화·API 조립 경로를 읽었다. 이번 재검증에서는 테스트를 다시 실행하지 않았다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-04). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 🔴 1 — 통계 조회가 서로 다른 집계 회차의 값을 반환한다

- 위치: `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:160`
- 상황: 최고 3명의 통계 해시를 읽은 뒤, 동시 시청자가 7명인 판이 공개되고 나서 현재 시청자 수를 읽으면 한 응답에 현재 7명과 최고 3명이 함께 표시된다.
- 근거: 공개 Lua는 통계와 판을 함께 갱신하지만 `readStats`는 해시를 읽은 뒤 별도 Redis 호출로 현재 판과 시청자 수를 읽는다.
- 제안 시나리오

- [ ] [예외] `readStats` — should return current and peak viewers from the same published round when a latch publishes a higher count after the first Redis read

### 🔴 2 — 중복 시작 알림이 먼저 채팅을 열면 참여자가 유실된다

- 위치: `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:76`, `backend/src/main/java/com/livestream/chat/ChatService.java:42`
- 상황: 요청 A가 방송 행을 삽입하고 Redis 초기화 전에 멈춘다. 중복 시작 B가 방송 행을 발견하고 채팅을 연다. 회원의 메시지가 성공해 참여자 집합에 들어간 뒤 A가 재개되면 해당 집합을 지워 이번 방송에서 이미 발송한 회원이 빠진다.
- 근거: 중복 경로와 삽입 성공 경로 모두 Redis 스크립트로 채팅을 연다. 삽입 성공 경로만 집합을 지우므로 위 순서에서 삭제는 정상 메시지 처리 뒤에 일어난다.
- 제안 시나리오

- [ ] [예외] `onAvailable` — should retain any accepted chat participant when a latch pauses the first start before Redis initialization and a duplicate start arrives

### 🔴 3 — 늦은 종료 정리가 후속 방송의 참여자를 삭제한다

- 위치: `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:90`
- 상황: 앞 방송 종료가 Oracle 갱신을 끝내고 Redis 삭제 전에 멈춘다. 이어 시작한 다음 방송에서 채팅을 한 뒤 종료 요청이 재개되면 새 방송의 참여자 수가 0으로 뒤집히고 채팅도 닫힌다.
- 근거: 종료 경로는 Oracle 갱신 후 방송 세대를 확인하지 않고 채널 ID로 두 Redis 키를 삭제한다. 채팅 플래그 삭제의 기존 경로에 참여자 집합 삭제가 추가돼 새 지표도 영향을 받는다.
- 제안 시나리오

- [ ] [예외] `onUnavailable` — should preserve the next broadcast chat state and participants when a latch delays the previous broadcast cleanup until after a new message is accepted

### 🔴 4 — 경로 목록만 타임아웃되면 동시 시청자 판도 계속 정체된다

- 위치: `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:67`, `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:33`, `backend/src/main/resources/application.yml:30`
- 상황: HLS 세션 목록과 DB 조회는 제때 끝나고 경로 목록만 응답하지 않는 회차에는 시청자 수 판도 갱신되지 않는다. 경로 목록만 계속 지연되면 매 회차가 같은 방식으로 실패한다.
- 근거: 경로 목록은 임대 시간을 이미 진행 중인 상태에서 같은 2초 read timeout을 쓰는 동기 요청이다. 예외를 받아 빈 미디어 샘플로 바뀐 후에는 소유권 토큰이 만료돼 `write`가 공개를 거부한다. 만료된 소유자의 공개를 허용하면 V1과 충돌하므로 선택적 경로 요청이 공개 전에 소비하는 시간을 제한해야 한다.
- 제안 시나리오

- [ ] [예외] `aggregate` — should publish fresh viewer counts before the lease expires when the path endpoint stalls beyond the lease and HLS sessions return immediately

### 🟡 1 — 빈 미디어 샘플 처리가 두 서명에 걸쳐 있다

- 위치: `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:67`, `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:108`
- 근거: 빈 샘플 분기에서 호출하는 오버로드가 동일한 빈 맵을 다시 기본 서명에 넘긴다. 새 집계 호출부는 맵을 한 번 전달하고 기존 서명이 필요한 호출자는 그대로 둘 수 있다.

**요약** — 🔴 4 / 🟡 1 / ⚪ 0

**판단하지 않은 것** — 기존 MediaMTX 경로 페이지 제한과 인프라 정책은 변경 범위 밖이다. 비밀값과 의존성 점검은 보안 단계의 범위다.

**실행한 명령 목록**

1. `Get-Content`와 `git diff --stat 62ca659...7ab1cd8`로 리뷰 지시와 변경 파일을 확인했다.
2. `git diff 62ca659...7ab1cd8 -- backend/src/main ...` 및 프론트 diff를 읽고 `.claude/harness.json`의 운영 파일 범위를 확인했다.
3. `Get-Content`와 `rg`로 시나리오 시그니처와 위험, 이슈 결정, Viewer V1·V2와 Channel C2, 저장소 계층 규칙을 대조했다.
4. `rg`와 `Get-Content`로 Redis 호출 순서, 미디어 HTTP 타임아웃, 방송 SQL 갱신 경계를 확인했다. 테스트는 재실행하지 않았다.

### 결함 처리

| 결함 | 수정 전 | 수정 후 |
| --- | --- | --- |
| 🔴 1. 통계 읽기가 회차를 섞음 | 현재 7명, 최고 3명 | 현재 3명, 최고 3명. 응답이 처음 읽은 판의 값으로 일치한다. |
| 🔴 2. 중복 시작 시 참여자 유실 | 1명이 메시지 전송에 성공한 뒤 0명으로 줄었다. | 같은 방송 ID인 시작 처리는 참여자 1명을 보존한다. |
| 🔴 3. 늦은 종료가 새 채팅을 삭제 | 후속 방송 참여자가 1명에서 0명으로 줄고 채팅이 닫혔다. | 후속 방송 참여자 1명과 채팅 상태가 유지된다. |
| 🔴 4. 선택 경로 API가 시청자 판을 막음 | 새 시청자 3명이 있어도 기존 판 2명이 그대로였다. | 응답이 없는 동안에도 새 판 3명을 공개하고 해상도를 유지한다. |

방송 ID를 기존 라이브 키 값으로 사용한다. 메시지 발송 Lua 스크립트는 기존과 같이 키가 존재할 때만 채팅을 허용한다. 별도 키를 만들지 않는다.

선택 경로 API는 JDK HTTP 클라이언트의 연결·응답 상한을 500ms로 적용한다. 시청자 판 공개에 250ms를 남길 수 없으면 선택 조회 없이 공개를 시도한다. 3초 집계 주기와 2초 소유권 검사는 유지한다.

## 리팩터링

- 방송별 Lua 인자를 조립할 때 미디어 샘플 유무를 한 번 구분한다. Redis 만료는 24시간을 초로 표현한다.
- ViewerSnapshot의 방송 통계와 방송 목록에 대한 영향 테스트 28개가 통과했다.

## 보안 점검

- 즉시 수정 필요 0건. Java와 TypeScript 컴파일을 통과했다. `npm audit` 발견 취약점은 0건이다.
- 스튜디오 통계는 기존 역할·약관 검사 후 로그인 회원의 채널만 조회한다. MediaMTX 오류 로그에 예외 클래스만 기록하고 환경 파일이나 클라이언트 공개 환경값을 추가하지 않았다.
- 백엔드 전체 테스트 871개, 프론트엔드 전체 테스트 326개가 통과했다. 프론트엔드 lint와 build, perf lint도 통과했다.
- lint에 `OverlayTtsPage.tsx:23` 경고 1건이 있고 Vite에서 번들 크기 경고가 나왔다.
- Playwright 설정 파일이 없어 별도의 E2E 스위트는 실행하지 않았다.
