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
