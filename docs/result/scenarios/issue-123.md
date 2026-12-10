# 이슈 #123 — 방송이 끝날 때 최고·평균 동시 시청자와 채팅 참여자를 남겨 라이브 분석에 보인다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/123
> PRD: `docs/result/prd/viewer.md`, `docs/result/prd/channel.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

- 채널 C2. MediaMTX 종료 훅과 1분 대조가 같은 `BroadcastService.end(long channelId)`를 사용한다. 진행 중 방송 ID로 지표를 읽고, `ended_at IS NULL`인 그 방송 행에만 종료 시각과 지표를 함께 기록한다.
- 시청자 활동 V1. 기존 Redis 해시 `broadcast:stats:{방송ID}`의 `peak`, `sum`, `samples`를 읽는다. 평균은 방송하기 화면과 같은 `round(sum / samples)`다. 해시가 없으면 최고·평균 모두 `null`이다.

### 방송 종료

```java
// BroadcastService
public void onUnavailable(String path);
public void reconcile();
private void end(long channelId);
private Long readChatParticipants(long channelId, long broadcastId);

// ViewerSnapshot
record ViewerTotals(Long peakViewers, Long averageViewers) {}
ViewerTotals readViewerTotals(long broadcastId);

// BroadcastMapper
record EndMetrics(Long peakViewers, Long averageViewers, Long chatParticipants) {}
int endLive(@Param("broadcastId") long broadcastId, @Param("metrics") EndMetrics metrics);

// ThumbnailFiles
void end(long channelId, BooleanSupplier endBroadcast);
```

`readViewerTotals`는 `HMGET`(한 Redis 해시의 여러 필드를 함께 읽는 명령)을 쓴다. 채팅 참여자 수는 종료 경로의 읽기 전용 Redis 스크립트에서 `chat:live:{채널ID}`가 그 방송 ID일 때 `SCARD`(집합의 멤버 수를 읽는 명령)로 구한다. 확인과 읽기를 한 번에 처리해 늦게 도착한 이전 종료 처리에 재방송의 참여자 수가 들어가지 않게 한다. 같은 방송에서 빈 집합은 `0`, 키가 없거나 다른 방송 ID이면 `null`이다. UPDATE 이후 종료된 방송의 ID를 기준으로 채팅을 정리한다. V21은 기본값 없는 nullable `NUMBER` 열 `peak_viewers`, `average_viewers`, `chat_participants`를 추가한다.

종료 UPDATE의 영향 행 수가 1이면 기존 썸네일 파일 잠금 안에서 채널 JPEG를 삭제한다. 이미 종료된 방송은 영향 행 수가 0이므로 재방송에서 공개한 JPEG를 유지한다.

### 분석 응답·화면

```java
// BroadcastMapper
record LiveAnalyticsRow(long broadcastId, LocalDateTime startedAt, LocalDateTime endedAt,
                        long donationCount, long donationPoints, Long peakViewers,
                        Long averageViewers, Long chatParticipants) {}
List<LiveAnalyticsRow> findLiveAnalytics(long memberId, LocalDateTime startAt, LocalDateTime endAt);

// StudioLiveAnalyticsService
LiveAnalyticsResponse liveAnalytics(long memberId, LiveAnalyticsPeriod period);

record LiveAnalyticsResponse(int broadcastCount, long totalSeconds, long donationCount, long donationPoints,
                             List<LiveAnalyticsBroadcast> broadcasts, Long peakViewers, Long averageViewers,
                             Long watchSeconds, Long chatParticipants) {}
record LiveAnalyticsBroadcast(long broadcastId, Instant startedAt, Instant endedAt, long durationSeconds,
                              long donationCount, long donationPoints, Long peakViewers, Long averageViewers,
                              Long watchSeconds, Long chatParticipants) {}
```

```typescript
// 아래 네 필드를 LiveAnalyticsResponse와 LiveAnalyticsBroadcast 각각에 추가한다.
peakViewers: number | null
averageViewers: number | null
watchSeconds: number | null
chatParticipants: number | null

function StudioLiveAnalyticsPage(): React.JSX.Element
function liveAnalyticsCsv(broadcasts: LiveAnalyticsBroadcast[]): string
```

- 응답의 완료 방송 행에서 시청 시간은 평균 동시 시청자 수에 방송 길이(초)를 곱해서 구한다. 진행 중 방송 행은 네 지표가 모두 `null`이다.
- 합계에서 최고는 최댓값, 시청 시간과 채팅 참여자 수는 각각 합이다. 평균은 시청 시간 합을 평균값이 있는 방송의 길이 합으로 나눈 뒤 반올림한다. 각 지표에 값이 하나도 없으면 `null`이다. 길이의 합이 `0`이면 합계 평균은 `null`이다. 평균값이 있는 0초 방송의 행별 시청 시간은 `0`이다.
- 기존 화면은 Props 없이 사용한다. 응답의 `null`은 `-`, 시청 시간은 `HH:MM:SS`, 채팅 참여 비율은 `-`로 표시한다. CSV의 네 지표 열에서 `null`은 빈 칸이다.

### 에러 케이스

| 상황 | 응답 |
| --- | --- |
| 로그인하지 않은 요청 | 기존 401 |
| 일반 회원의 요청 | 기존 403 |

### 범위 확인

| 구분 | 변경 범위 |
| --- | --- |
| DB | V21의 `broadcast` 세 열, `BroadcastMapper` 종료 UPDATE와 기존 라이브 분석 SELECT |
| Redis | 기존 방송 지표 해시, 채팅 라이브 키, 참여자 집합의 종료 시점 읽기. 집계와 채팅 전송 스크립트·만료 규칙 유지 |
| API | 기존 `GET /api/studio/analytics/live`의 응답 record 두 개와 분석 서비스 |
| 썸네일 | 리뷰 결함 🔴 1 보완. `ThumbnailFiles.end`가 종료 UPDATE의 반영 여부를 받아 기존 파일 잠금 안에서 파일을 정리한다. |
| 화면 | `StudioLiveAnalyticsPage`, `liveAnalyticsCsv`, `api/liveAnalytics` |
| 테스트 | 종료 매퍼 호출부는 새 방송 ID 인자에 맞추고 기존 동작을 계속 단언한다. 기존 CSV 테스트의 전체 문자열은 네 열을 포함하도록 갱신한다. BOM, 이름, 기존 열과 로딩 중 표시의 단언은 유지한다. |

### 이 이슈에서 만들지 않는 것

회차별 시청자 기록, 이전 방송의 지표 채우기, 진행 중 방송의 분석 지표, 재생수, 고유 시청자 수, 평균 시청 지속률과 지속 시간, 채팅 참여 비율, 배포 후 측정.

## 테스트 시나리오

### 정상

- [x] [정상] `onUnavailable` — should save peak twelve rounded average eight and three chat participants when the unavailable hook ends a broadcast
- [x] [정상] `reconcile` — should save peak twelve rounded average eight and three chat participants when reconcile ends a missing broadcast
- [x] [정상] `liveAnalytics` — should return peak fifteen weighted average eight watch time 43200 and six chat participants when two completed broadcasts have metrics
- [x] [정상] `liveAnalytics` — should return each broadcast's own four metrics when two completed broadcasts have metrics
- [x] [정상] `StudioLiveAnalyticsPage` — should show all four total metrics and an unavailable chat percentage when the response has metrics
- [x] [정상] `StudioLiveAnalyticsPage` — should show four values or four dashes for each broadcast when rows have metrics and nulls
- [x] [정상] `StudioLiveAnalyticsPage` — should download all four metric columns and empty null cells when CSV download is clicked
- [x] [정상] `StudioLiveAnalyticsPage` — should keep playback unique viewers and retention placeholders when the live analytics response is displayed

### 경계

- [x] [경계] `onUnavailable` — should end the broadcast with null peak and average when its viewer hash is absent
- [x] [경계] `onUnavailable` — should end the broadcast with null chat participants when the chat marker identifies another broadcast
- [x] [경계] `onUnavailable` — should clear chat participants when the broadcast ends
- [x] [경계] `onUnavailable` — should keep the first end time and metric values when the same unavailable hook runs again
- [x] [경계] `onUnavailable` — should commit one end time and one set of metrics without errors when two instances end the same broadcast together
- [x] [경계] `onUnavailable` — should retain the earlier broadcast metrics when a later broadcast of the same channel ends
- [x] [경계] `onUnavailable` — should leave the next broadcast live with its own chat participants when an overlapping old end finishes late
- [x] [경계] `onUnavailable` — should distinguish an empty participant set from an absent chat marker when ending broadcasts
- [x] [경계] `readViewerTotals` — should round the average down below half and up at and above half when four samples are present
- [x] [경계] `liveAnalytics` — should aggregate each metric only from broadcasts with that value when saved metrics are partially missing
- [x] [경계] `liveAnalytics` — should return explicit nulls for all four metrics when broadcasts are legacy or still live
- [x] [경계] `liveAnalytics` — should return zero watch time and a null weighted average when the only completed broadcast with metrics is zero seconds long
- [x] [경계] `liveAnalytics` — should exclude the other streamer's metrics when two streamers have completed broadcasts in the period
- [x] [경계] `StudioLiveAnalyticsPage` — should show dashes for all four total metrics when the response metrics are null

### 예외

- [x] [예외] `liveAnalytics` — should return 401 when no member is logged in
- [x] [예외] `liveAnalytics` — should return 403 for a regular member

### 검증 후 추가

- [x] [경계] `onUnavailable` — should clear a stale chat marker and participants when the current broadcast ends without a new live broadcast

### 리뷰 후 추가

- [x] [경계] `onUnavailable` — should preserve the next broadcast thumbnail when a latch pauses the old end after reading its broadcast id until a second server ends it and the next broadcast thumbnail has been published

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `onUnavailable` — should clear chat participants when the broadcast ends | `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:37`, `backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java:147` | #111 |
| [정상] `StudioLiveAnalyticsPage` — should keep playback unique viewers and retention placeholders when the live analytics response is displayed | `frontend/src/pages/StudioLiveAnalyticsPage.tsx:10`, `frontend/src/pages/StudioLiveAnalyticsPage.tsx:53` | #120 |
| [예외] `liveAnalytics` — should return 401 when no member is logged in | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`, `backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:217` | #120 |
| [예외] `liveAnalytics` — should return 403 for a regular member | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`, `backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:223` | #120 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 훅 종료 시 최고 12, 평균 8, 참여자 3 저장 | 테스트 | `should save peak twelve rounded average eight and three chat participants when the unavailable hook ends a broadcast`. `peak=12, sum=30, samples=4`를 넣고 Oracle의 해당 방송 행을 본다. 최고·참여자 수는 예시값이며 평균 반올림 경계는 별도 시나리오가 담당한다. |
| 2. 훅 없이 1분 대조 시 같은 값 저장 | 테스트 | `should save peak twelve rounded average eight and three chat participants when reconcile ends a missing broadcast`. MediaMTX 대조에서 해당 경로가 빠진 상태로 실행한 뒤 같은 세 열을 확인한다. |
| 3. 지표 해시가 없을 때 종료되고 최고·평균 NULL | 테스트 | `should end the broadcast with null peak and average when its viewer hash is absent`. 종료 시각과 두 열을 함께 확인한다. |
| 4. 채팅 키가 다른 방송이면 종료되고 참여자 NULL | 테스트 | `should end the broadcast with null chat participants when the chat marker identifies another broadcast`. 다른 방송 ID와 참여자가 있는 집합을 넣고 종료 시각과 NULL을 확인한다. |
| 5. 종료 후 채팅 참여자 키 삭제 | 테스트 | `should clear chat participants when the broadcast ends`와 `should clear a stale chat marker and participants when the current broadcast ends without a new live broadcast`. 현재 방송의 키와 다른 방송 ID가 남은 키에서 각각 삭제를 확인한다. |
| 6. 같은 방송의 두 번째 훅이 첫 저장값 유지 | 테스트 | `should keep the first end time and metric values when the same unavailable hook runs again`. 첫 저장의 네 열이 기대값임을 확인하고 Redis 지표를 바꾼 뒤, 두 번째 종료 후 네 열이 그대로인지 비교한다. |
| 7. 서버 2대 동시 종료에서 한 번만 저장되고 예외 없음 | 테스트 | `should commit one end time and one set of metrics without errors when two instances end the same broadcast together`. 두 서비스가 같은 방송 ID를 읽은 뒤 두 종료 시도가 모두 UPDATE 진입 지점에 도달하도록 래치(스레드 실행 순서를 맞추는 동기화 도구)를 사용한다. 서로 다른 지표를 읽히고 첫 커밋을 관찰한 뒤 두 번째를 통과시켜 종료 시각과 세 열이 그대로인지 확인한다. 두 결과를 모두 확인해 예외를 놓치지 않는다. 실제 Oracle과 Redis에서 실행한다. |
| 8. 같은 채널의 다음 방송 종료 후 첫 방송 지표 유지 | 테스트 | `should retain the earlier broadcast metrics when a later broadcast of the same channel ends`. 두 방송에 다른 지표를 넣은 뒤 첫 스냅샷이 그대로이고 두 번째도 자기 지표로 끝났는지 본다. |
| 9. 데이터가 있는 compose Oracle에서 V21 성공과 기존 행의 세 열 NULL | 수동 확인 | `## V21 마이그레이션 확인` 절. 격리된 Compose 프로젝트에서 고정 Oracle 이미지와 Flyway SQL을 사용해 V20 스키마에 방송 행을 넣은 뒤 V21을 적용한다. 빈 DB에 처음 적용하는 자동화 테스트와 달리 기존 행의 값을 직접 확인한다. |
| 10. 두 완료 방송의 네 합계 | 테스트 | `should return peak fifteen weighted average eight watch time 43200 and six chat participants when two completed broadcasts have metrics`. 3600초·평균 10·최고 15·채팅 4와 1800초·평균 4·최고 6·채팅 2를 넣는다. 입력의 길이와 인원은 가중 평균을 구분하는 예시값이며 0초는 별도 시나리오다. |
| 11. 같은 두 방송 행의 네 값 | 테스트 | `should return each broadcast's own four metrics when two completed broadcasts have metrics`. 방송 ID별로 두 수치 묶음과 시청 시간 36000초, 7200초를 확인한다. |
| 12. NULL 방송과 값 있는 방송이 함께 있을 때 행과 합계 | 테스트 | `should aggregate each metric only from broadcasts with that value when saved metrics are partially missing`. 완전히 비어 있는 과거 행의 네 `null`과 일부 지표만 있는 행을 확인한다. 최고·채팅의 후보 범위와 평균·시청 시간의 후보 범위가 달라야 한다. |
| 13. 모두 NULL 또는 진행 중이면 합계 네 값이 null | 테스트 | `should return explicit nulls for all four metrics when broadcasts are legacy or still live`. 합계와 완료 과거 행·진행 중 행 각각에 필드가 존재하며 `null`인지 확인한다. 진행 중 행에는 비정상적으로 저장된 값이 있어도 분석에 노출하지 않는다. |
| 14. 분석 합계에 다른 스트리머의 값이 섞이지 않음 | 테스트 | `should exclude the other streamer's metrics when two streamers have completed broadcasts in the period`. B의 값이 합계의 최댓값·평균·합산값 모두를 구분할 수 있게 넣고 A의 행과 네 합계를 확인한다. |
| 15. 비로그인 401 / 일반 회원 403 | 테스트 | `should return 401 when no member is logged in`과 `should return 403 for a regular member`. 기존 경로 권한 회귀를 강제한다. |
| 16. 네 합계 표시와 채팅 비율 `-` | 테스트 | `should show all four total metrics and an unavailable chat percentage when the response has metrics`. `HH:MM:SS`, 최고·평균·채팅 숫자와 채팅 비율 `-`를 각 레이블에 연결해 단언한다. |
| 17. 합계 지표 `null`일 때 네 칸 `-` | 테스트 | `should show dashes for all four total metrics when the response metrics are null`. 응답 로딩 후 네 값의 대시를 확인한다. |
| 18. 두 방송 행의 지표 값과 대시 | 테스트 | `should show four values or four dashes for each broadcast when rows have metrics and nulls`. 각 행에서 네 열을 위치에 맞게 확인하며 실제 `0` 값도 대시와 구분한다. |
| 19. CSV에 네 열과 NULL의 빈 칸 | 테스트 | `should download all four metric columns and empty null cells when CSV download is clicked`. 다운로드 파일의 헤더와 값 있는 행·없는 행을 확인한다. |
| 20. 지원하지 않는 화면 카드와 열 유지 | 테스트 | `should keep playback unique viewers and retention placeholders when the live analytics response is displayed`. 기존 재생수·시청자수·평균 시청 지속률 카드와 재생수·총 시청자·평균 시청 지속 시간 표 칸을 확인한다. |

**커버리지:** AC 20개 / 자동 테스트 시나리오 26개(기존 동작 4개 포함) / 미커버 0개 / 수동 확인 1개

### AC에 없는데 추가한 시나리오

- 중첩된 이전 종료와 재방송. 이전 방송 두 종료를 겹친 뒤 한쪽이 완료되고 재방송이 시작되어 메시지가 들어온 상태에서 늦은 종료를 통과시킨다. 이전 방송 ID로 재방송을 끝내거나 새 채팅을 지우는 오류를 잡는다.
- 채팅 키가 맞고 참여자가 0명인 경우와 채팅 키가 없는 경우. 같은 방송의 `0`을 알려진 값으로 보존하고 키가 사라진 경우의 `null`과 구분한다.
- 평균 반올림 기준 바로 아래·정확히 절반·바로 위. 샘플 4개 기준 합계 29·30·31에서 평균 7·8·8을 검증한다. 정상 경로의 7.5 우연 통과로 반올림 전체를 대체하지 않는다.
- 길이 합 0초. 행별 시청 시간은 `0`, 합계 평균은 `null`로 두며 0으로 나누어 API가 실패하는 것을 방지한다. 초는 정수 단위이고 일반 유효 방송은 양수다. 0보다 작은 길이는 종료 시각이 시작 시각에 앞선 손상 데이터라 이 이슈에서 만들지 않는다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 늦은 종료 처리의 UPDATE 또는 채팅 정리가 재방송에 적용됨 | 시나리오 | `should leave the next broadcast live with its own chat participants when an overlapping old end finishes late` |
| 채팅 키 또는 과거 데이터가 없어 확인할 수 없는 수치가 실제 `0`으로 표시됨 | 시나리오 | `should distinguish an empty participant set from an absent chat marker when ending broadcasts`, `should return explicit nulls for all four metrics when broadcasts are legacy or still live` |
| 1초 미만 방송만 있을 때 시청 시간 평균을 0으로 나눔 | 시나리오 | `should return zero watch time and a null weighted average when the only completed broadcast with metrics is zero seconds long` |
| Redis에 연결할 수 없을 때 지표 저장 재시도 또는 종료 순서의 정책이 달라짐 | 범위 밖 | 현재 C2 종료 경로도 채팅 라이브 키를 먼저 Redis에서 조회한다. Redis 키가 비어 있는 경우를 처리하며 접속 실패의 가용성 정책은 별도다. |

## V21 마이그레이션 확인

1. 사용자 스택과 다른 Compose 프로젝트·포트로 고정 Oracle 이미지(`gvenzl/oracle-free:23.26.4-slim-faststart`)를 띄운다.
2. Flyway를 V20까지 적용한 뒤 채널 및 종료된 방송 행을 넣고 방송 ID와 종료 시각을 읽는다.
3. 같은 스키마에서 V21만 추가 적용한다. Flyway 성공 버전과 기존 행의 ID·종료 시각을 확인하고, 세 열 모두 `IS NULL`인 해당 행의 개수가 1인지 확인한다.

- Compose 프로젝트 `lsp-issue123-v21-41876`의 Oracle `23.26.4-slim-faststart`에 앱과 같은 Flyway·드라이버를 사용했다. 루프백 임의 포트와 격리 볼륨을 사용했다.
- V20에서 지표 열 3개가 아직 없는 것을 확인하고 기존 종료 방송 ID `1`을 등록했다. 종료 시각은 `2026-06-01T01:00`이었다.
- Flyway가 V21 마이그레이션 1개를 성공적으로 적용했고 `validate`에서 전체 21개를 확인했다. 같은 방송 ID와 종료 시각의 행 1개가 남았고 `peak_viewers`, `average_viewers`, `chat_participants`는 모두 `NULL`이었다.
- Flyway가 Oracle 23.26에 대해 지원 검증 경고를 출력했다. 이 검증 실행은 종료 코드 0이었다. 확인 뒤 격리 프로젝트의 컨테이너와 네트워크를 내렸다.

## Red 기록

- 백엔드 종료 코드 1. 129개 실행, 19개 실패. 이번 이슈의 백엔드 시나리오 19개 중 16개가 실패했다. 10개는 저장 지표·재방송 상태의 단언과 `readViewerTotals`의 `not implemented`로 실패했고, 분석 6개는 응답에 지표 필드가 없어 실패했다. 기존 종료 매퍼 호출을 새 시그니처로 옮긴 테스트 3개는 기존 종료 경로가 아직 이전 시그니처를 호출해 실패했다.
- 프론트 종료 코드 1. 21개 실행, 6개 실패. 새 시나리오 5개 중 4개가 초기 표시·대시·CSV 열 차이로 실패했다. 함께 갱신한 기존 CSV 테스트 2개도 새 열이 없어 실패했다.
- 두 종료 요청이 모두 UPDATE에 도달했고 완료 2건, 예외 0건이었다. 첫 커밋과 최종 행의 `ended_at`은 같았지만 지표 세 열은 모두 `null`이었다. 늦은 종료가 다음 방송을 닫아 `next live=false`였고 새 채팅 참여자는 1명이 남았다.
- V21은 Red 통합 테스트가 Oracle에서 값을 심고 읽을 수 있게 세 열의 형태만 제공한다. 새 종료 매퍼와 시청자 합계 조회는 동작을 제공하지 않는 stub이다.
- `check-scenarios.mjs 123 main`이 시나리오 24개와 테스트 24개를 대조했고 불일치는 0개였다.

### 기존 구현으로 통과

- `should clear chat participants when the broadcast ends` — `BroadcastService.java:37`
- `should keep playback unique viewers and retention placeholders when the live analytics response is displayed` — `StudioLiveAnalyticsPage.tsx:10`, `:53`
- `should return 401 when no member is logged in`, `should return 403 for a regular member` — `SecurityConfig.java:63`

### 선언했지만 실패

없음

### Red에서 고친 테스트

없음

## Green 기록

- 백엔드 Oracle·Redis 통합 및 단위 테스트 129개, 프론트 Vitest 21개가 통과했다. 건너뛴 백엔드 테스트는 0개다. 이 중 #123 시나리오 테스트 24개가 모두 통과했다.
- 동시 종료에서 UPDATE 진입 2건, 완료 2건, 예외 0건이었다. 첫 커밋과 마지막 행의 종료 시각은 같았고 세 지표는 `12 / 8 / 3`이었다. 늦은 종료 이후 재방송은 진행 중이고 새 채팅 참여자는 1명 유지됐다.
- Green에서 테스트 파일을 변경하지 않았다. 설정의 `coverage` 명령이 비어 있어 커버리지를 측정하지 않았다.

### AC 5 보완

- Red에서 현재 방송을 끝낸 뒤 다른 방송 ID가 들어 있는 `chat:live` 키가 그대로여서 시나리오 1개가 실패했다.
- 종료 대상의 참여자 수를 알 수 없으면 채팅 키의 세대를 읽고 채널에 진행 중 방송이 없는지 재조회한다. 진행 중 방송이 없을 때 읽은 세대와 현재 세대가 일치하면 채팅 키와 참여자 집합을 지운다.
- Green에서 관련 백엔드 테스트 107개가 통과했다. 늦은 종료에 재방송과 새 채팅 참여자가 그대로 남는 테스트를 포함한다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-10). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

경로 약칭은 다음과 같다.

| 약칭 | 저장소 경로 |
| --- | --- |
| B | `backend/src/main/java/com/livestream/broadcast/` |
| T | `backend/src/test/java/com/livestream/broadcast/` |
| M | `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml` |
| F | `frontend/src/pages/` |

### AC 1 — 종료 훅이 최고 12, 평균 8, 참여자 3을 기록

✅ 충족

- 테스트 · `should save peak twelve rounded average eight and three chat participants when the unavailable hook ends a broadcast` (`T/BroadcastIntegrationTest.java:267`). 실제 Redis 해시와 참여자 집합을 채우고 HTTP 종료 훅을 호출한 뒤, 해당 Oracle 행의 종료 시각과 세 열을 직접 검사한다.
- 구현 · `B/BroadcastService.java:85,131`, `B/ViewerSnapshot.java:178,194`, `M:10`. 최고와 평균의 읽기, 채팅 집합 크기, 조건부 단건 UPDATE가 이어진다. 반올림 경계는 `T/BroadcastIntegrationTest.java:250`이 7.25, 7.5, 7.75를 7, 8, 8로 검사한다.

### AC 2 — 종료 훅 없이 1분 대조가 같은 값을 기록

✅ 충족

- 테스트 · `should save peak twelve rounded average eight and three chat participants when reconcile ends a missing broadcast` (`T/BroadcastIntegrationTest.java:232`). MediaMTX 응답에서 원본 라이브 경로를 제외하고 대조를 호출한 뒤 Oracle의 종료 시각과 세 지표를 확인한다.
- 구현 · `B/BroadcastService.java:91,101,131`. 대조는 누락된 방송에 훅과 같은 종료 메서드를 호출한다.

### AC 3 — 시청자 지표 해시가 없어도 종료되고 최고·평균은 NULL

✅ 충족

- 테스트 · `should end the broadcast with null peak and average when its viewer hash is absent` (`T/BroadcastIntegrationTest.java:280`). Redis 해시가 없음을 확인한 뒤 종료 시각, 두 NULL, 독립적인 채팅 참여자 1명을 단언한다.
- 구현 · `B/ViewerSnapshot.java:178,194`, `M:13`. 해시의 빈 필드를 NULL로 바인딩한다.

### AC 4 — 채팅 키의 방송 ID가 다르면 종료되고 참여자는 NULL

✅ 충족

- 테스트 · `should end the broadcast with null chat participants when the chat marker identifies another broadcast` (`T/BroadcastIntegrationTest.java:293`). 다른 방송 ID와 실제 참여자 집합을 준비한 뒤 종료 시각, 시청자 5·3, 채팅 NULL을 검사한다.
- 구현 · `B/BroadcastService.java:43,139,154`. Lua가 키의 방송 ID와 대상 방송 ID가 같을 때만 집합 크기를 읽는다. 키 없음과 알려진 0명을 구분하는 경계는 `T/BroadcastIntegrationTest.java:426`에서 확인한다.

### AC 5 — 종료 처리 뒤 채팅 참여자 키 삭제

⚠️ 부분 충족

- 테스트 · `should clear chat participants when the broadcast ends` (`T/BroadcastIntegrationTest.java:706`)는 현재 방송 ID가 채팅 키에 있는 정상 경로에서 집합이 지워짐을 확인한다. 불일치 경로의 테스트(`T/BroadcastIntegrationTest.java:293`)는 Oracle 행만 검사한다.
- 구현 · `B/BroadcastService.java:35,131,139–150,165`. 다른 숫자 방송 ID가 채팅 라이브 키에 남아 있고 그 채널의 실제 진행 중 방송이 종료되면, 스크립트는 종료 대상 ID로만 삭제를 시도한다. 비교가 어긋나면서 라이브 키와 참여자 집합이 모두 남는다. 이전 구현은 종료 전에 읽은 세대 값으로 비교·삭제했다. `backend/src/main/java/com/livestream/chat/ChatService.java:27`의 전송 조건도 채널의 라이브 키가 있는지만 확인한다. 대조가 닫힌 채널을 다시 스캔하는 경로(`B/BroadcastService.java:170,183`)까지 이전 채팅 상태가 남을 수 있다.
- 근거 확인 · `rg -n 'END_CHAT|return redis.call|CHAT_LIVE_KEY_PREFIX|closeChat' …/BroadcastService.java`에서 삭제 시 비교와 현재 호출 값을 확인했다. `git show main:backend/src/main/java/com/livestream/broadcast/BroadcastService.java`의 `end`는 읽은 세대를 비교에 전달했다. 다른 방송의 실제 재방송이 진행 중일 때 그 키를 지우지 않아야 하는 별도 테스트는 `T/BroadcastIntegrationTest.java:388`이다.

### AC 6 — 같은 종료 훅을 두 번 받아도 첫 저장값 유지

✅ 충족

- 테스트 · `should keep the first end time and metric values when the same unavailable hook runs again` (`T/BroadcastIntegrationTest.java:308)). 첫 저장이 12/8/3임을 확인하고 Redis 값을 바꿔 호출을 반복한 뒤, 시각과 값으로 구성된 레코드 전체가 처음과 같은지 검사한다.
- 구현 · `B/BroadcastService.java:131`, `M:16,51`. 진행 중 행을 찾지 못한 중복 훅은 반환한다. 이미 ID를 확보한 중첩 호출도 UPDATE 조건이 막는다.

### AC 7 — 동시 종료에서 시각과 지표 한 번 저장, 예외 없음

✅ 충족

- 테스트 · `should commit one end time and one set of metrics without errors when two instances end the same broadcast together` (`T/BroadcastIntegrationTest.java:325`). 두 서비스가 서로 다른 Redis 값을 읽고 둘 다 UPDATE 진입 래치에 도달했음을 확인한다. 첫 실제 커밋과 두 번째 처리 뒤 Oracle 행을 비교하고, 두 작업 완료 결과를 각각 기다려 예외를 확인한다.
- 구현 · `M:10–16`. 동일 방송의 아직 종료되지 않은 단일 행에 종료 시각과 지표를 쓴다.
- 변이 검사 · 임시 Gradle 초기화 스크립트로 빌드된 매퍼에서만 종료 여부 조건을 제거했다. 테스트 1개가 예상대로 실패했다. 도달 2건, 완료 2건, 예외 0건에서 첫값 12/8/3이 25/20/4로 덮였고 종료 시각도 변했다. 빌드 리소스를 복구해 저장소 원본과 해시가 같은 것을 확인했고, 같은 테스트를 다시 실행하자 종료 시각과 12/8/3이 유지되어 1개가 통과했다.

### AC 8 — 같은 채널의 재방송을 종료해도 첫 방송 값 유지

✅ 충족

- 테스트 · `should retain the earlier broadcast metrics when a later broadcast of the same channel ends` (`T/BroadcastIntegrationTest.java:368`). 서로 다른 두 방송과 지표를 기록하고 첫 방송의 전체 레코드, 두 번째 방송의 시각과 자체 지표를 검사한다.
- 구현 · `B/BroadcastService.java:131`, `M:10–16`. 채널로 진행 중 방송 ID를 찾되, 쓰기는 그 ID로 한정한다.

### AC 9 — 방송 행이 있는 Compose DB에 V21을 적용해도 기존 세 열은 NULL

✅ 충족

- 수동 확인 · 이 문서 `## V21 마이그레이션 확인`(178행). 격리된 Compose Oracle에서 V20 적용 후 종료 방송을 넣고 V21로 올렸다. Flyway 성공과 검증 기록, 같은 ID·종료 시각의 기존 행 1개의 NULL 세 값을 확인했다.
- 구현 · `backend/src/main/resources/db/migration/V21__add_broadcast_metrics.sql:1`. 기존 행에 값을 채울 기본값이나 갱신문 없이 nullable NUMBER 열 세 개를 추가한다.

### AC 10 — 두 방송의 합계가 최고 15, 시청시간 43,200초, 평균 8, 채팅 6

✅ 충족

- 테스트 · `should return peak fifteen weighted average eight watch time 43200 and six chat participants when two completed broadcasts have metrics` (`T/StudioLiveAnalyticsControllerTest.java:71,383`). 3600초·1800초 방송을 Oracle에 넣고 네 기대값을 리터럴로 검증한다.
- 구현 · `B/StudioLiveAnalyticsService.java:42–67`. 방송별 시청시간을 합산한 뒤 해당 방송 길이 합으로 나누고 반올림한다. 최고는 최댓값이며 채팅은 방송별 합이다.

### AC 11 — 각 방송 행의 네 지표

✅ 충족

- 테스트 · `should return each broadcast's own four metrics when two completed broadcasts have metrics` (`T/StudioLiveAnalyticsControllerTest.java:80`). 방송 ID에 따라 지표 6/4/7200/2와 15/10/36000/4를 각각 확인한다.
- 구현 · `M:65–74`, `B/StudioLiveAnalyticsService.java:42–49`. 조회 행의 값을 각 응답 행에 매핑하고 그 방송의 길이로 시청시간을 산출한다.

### AC 12 — NULL 방송과 지표가 있는 방송을 함께 조회

✅ 충족

- 테스트 · `should aggregate each metric only from broadcasts with that value when saved metrics are partially missing` (`T/StudioLiveAnalyticsControllerTest.java:94`). 모두 NULL인 행과 일부씩 NULL인 두 행, 네 합계를 확인한다. 헬퍼는 누락된 JSON 필드와 명시적 null을 구분한다(`T/StudioLiveAnalyticsControllerTest.java:407`).
- 구현 · `B/StudioLiveAnalyticsService.java:42–67). 각 지표별로 NULL을 제외하며 평균의 분모에는 평균을 알 수 있는 방송의 길이만 더한다.

### AC 13 — 전부 NULL이거나 진행 중이면 합계 네 지표는 null

✅ 충족

- 테스트 · `should return explicit nulls for all four metrics when broadcasts are legacy or still live` (`T/StudioLiveAnalyticsControllerTest.java:115`). 기존 종료 방송과 지표가 심어진 진행 중 방송에서 두 행과 합계의 네 JSON null을 검증한다.
- 구현 · `B/StudioLiveAnalyticsService.java:34–67`. 진행 중 방송의 지표를 null로 두고, 유효한 지표를 하나도 합치지 않은 상태를 null로 반환한다. 길이 합 0초 경계는 `T/StudioLiveAnalyticsControllerTest.java:132`에서 검사한다.

### AC 14 — 스트리머 A의 합계에 B 방송 지표가 안 섞임

✅ 충족

- 테스트 · `should exclude the other streamer's metrics when two streamers have completed broadcasts in the period` (`T/StudioLiveAnalyticsControllerTest.java:144`). B에 더 큰 값과 다른 길이를 심고 A의 네 합계, 행 수, 방송 ID를 검사한다.
- 구현 · `B/StudioLiveAnalyticsController.java:19–22`, `M:65–74`. 인증 주체의 회원 ID에 연결된 채널만 조회한다.

### AC 15 — 비로그인 401, 일반 회원 403

✅ 충족

- 테스트 · `should return 401 when no member is logged in`, `should return 403 for a regular member` (`T/StudioLiveAnalyticsControllerTest.java:59,65`). 실제 보안 필터가 적용된 MockMvc에서 상태를 확인한다.
- 구현 · `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:44–47,63`. 인증 진입점과 거부 처리, 스튜디오 역할 제한을 그대로 사용한다.

### AC 16 — 네 합계의 표시와 채팅 참여 비율 대시

✅ 충족

- 테스트 · `should show all four total metrics and an unavailable chat percentage when the response has metrics` (`F/StudioLiveAnalyticsPage.test.tsx:125`). 조회가 완료된 뒤 00:24:00, 12명, 8명, 0명 (-)을 각 칸에서 확인한다.
- 구현 · `F/StudioLiveAnalyticsPage.tsx:21–31,45–50`, `F/liveAnalyticsCsv.ts:6`. 시청시간 형식 지정 및 사람 수, 채팅 비율의 대시를 적용한다.

### AC 17 — 네 합계가 null이면 대시

✅ 충족

- 테스트 · `should show dashes for all four total metrics when the response metrics are null` (`F/StudioLiveAnalyticsPage.test.tsx:136`). 응답을 기다린 뒤 각 요약 칸이 대시인지 확인한다.
- 구현 · `F/StudioLiveAnalyticsPage.tsx:27–31,45–50`. 받은 null에 대시를 쓰고 실제 0은 포맷을 거친다.

### AC 18 — 표에서 지표 행은 값, null 행은 대시

✅ 충족

- 테스트 · `should show four values or four dashes for each broadcast when rows have metrics and nulls` (`F/StudioLiveAnalyticsPage.test.tsx:146`). 완료·진행 중 두 행의 대응 칸 네 개를 검사하며 0명과 대시를 구분한다.
- 구현 · `F/StudioLiveAnalyticsPage.tsx:10–18,57–73`. 표 머리글과 같은 순서로 지표 값을 포맷한다.

### AC 19 — CSV 네 열 추가 및 null 빈 칸

✅ 충족

- 테스트 · `should download all four metric columns and empty null cells when CSV download is clicked` (`F/StudioLiveAnalyticsPage.test.tsx:157`). 버튼을 누른 뒤 URL에 사용되는 Blob의 헤더와 값 행·빈 칸 행 전체를 비교한다.
- 구현 · `F/StudioLiveAnalyticsPage.tsx:78,126`, `F/liveAnalyticsCsv.ts:3,12–24`. 새 열 네 개를 붙이며 null은 빈 칸, 0은 0으로 내보낸다.

### AC 20 — #120의 재생수·시청자수·시청 지속 자리표시자 유지

✅ 충족

- 테스트 · `should keep playback unique viewers and retention placeholders when the live analytics response is displayed` (`F/StudioLiveAnalyticsPage.test.tsx:174`). 지표가 있는 응답에서 요약 자리표시자, 표 헤더, 각 행의 해당 세 칸을 함께 검증한다.
- 구현 · `F/StudioLiveAnalyticsPage.tsx:10–18,25–31,66–73`. 대상 카드 세 개는 기존 고정 숫자를, 해당 표 세 칸은 대시를 사용한다.

### 요약

AC 20개 중 ✅ 19 / ⚠️ 1 / ❌ 0. AC 5는 채팅 키의 방송 ID가 종료 대상과 다르고 종료 이후 그 채널에 진행 중 방송이 없을 때 정리 동작이 빠진다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `onUnavailable` — should clear a stale chat marker and participants when the current broadcast ends without a new live broadcast

### 가짜 테스트 목록

- 없음. (선택) 분석 API 합계 예시의 가중 평균은 정확히 8이므로 내림 구현도 이 예시에서는 통과한다. 합산 평균이 7.5인 입력에서 8을 반환하는 시나리오는 API의 반올림을 추가로 구분할 수 있다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md`, `Get-Content .claude/harness.json`, `git status --short --branch`, `git log -4 --oneline`으로 검증 절차·설정과 Green 커밋을 확인했다.
2. `gh issue view 123 --json body,title,number`로 GitHub의 AC 20개와 변경 범위를 확인했다.
3. JDK 21에서 `gradlew.bat --init-script <임시 스크립트> test --console=plain --tests '*BroadcastIntegrationTest*onlyFirstConcurrentEndCommits'`를 실행했다. 빌드 리소스의 종료 조건을 제거했을 때 1개 실패, 종료 코드 1이었다. 리소스를 원본 파일과 같은 해시로 복구했으며 `git diff --exit-code -- backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml`은 종료 코드 0이었다.
4. 방송 종료·분석 컨트롤러·화면의 테스트 이름과 대응 구현을 `rg -n`으로 찾고 `git diff --name-only main...HEAD`에서 변경 파일을 대조했다.
5. 복구 뒤 `gradlew.bat test --console=plain --tests '*BroadcastIntegrationTest*onlyFirstConcurrentEndCommits'`를 다시 실행했다. 1개 통과, 종료 코드 0이었다.
6. `Get-Content`로 방송 종료 테스트, MockMvc 응답 검사, V21, 분석 서비스, 화면, CSV, 수동 마이그레이션 절을 읽었다. `git diff -U3 main...HEAD`로 기존 매퍼·CSV 테스트에서 수정한 단언을 대조했다.
7. `git show main:backend/src/main/java/com/livestream/broadcast/BroadcastService.java`와 `rg -n 'END_CHAT|return redis.call|CHAT_LIVE_KEY_PREFIX|closeChat' …/BroadcastService.java`로 이전과 현재의 종료 정리 조건을 확인했다. `rg -n 'CHAT_NOT_LIVE|chat:live|participantsKey|redis.call\\(' …/ChatService.java`에서 라이브 키 존재 검사와 참여자 추가를 확인했다.

### AC 5 재검증

> `harness:ac-verifier` 재검증 원문 (2026-12-10). 기존 판정은 위에 보존한다.

✅ 충족

- Red `febaa97`에서 추가한 `clearsStaleChatAfterEnd`는 같은 채널의 이전 방송 ID가 라이브 키에 남아 있고 집합에 참여자 1명이 있는 전제를 확인한다. 현재 방송 종료 후 Oracle에 진행 중 방송이 없으며, Redis의 라이브 키와 참여자 집합이 모두 삭제됐는지 단언한다. 정상 세대의 키 삭제 테스트도 유지됐다. `T/BroadcastIntegrationTest.java:308,728`.
- Green `de5627d`은 정상 세대에서는 기존의 세대 비교 삭제를 수행한다. 채팅 세대가 일치하지 않거나 진행 중 행을 처음부터 찾지 못한 경우에는 라이브 키를 읽은 뒤 Oracle에 현재 진행 중 방송이 없을 때만 읽었던 세대로 삭제한다. DB 확인 뒤 새 방송 채팅이 열리더라도 Lua의 현재 세대 비교에서 삭제가 건너뛰어진다. `B/BroadcastService.java:35,131,170`.
- 늦은 이전 종료 후 재방송의 현재 ID와 참여자 집합을 검사하는 두 기존 경합 테스트가 통과했다. 새 보완 분기의 채팅 세대 읽기와 DB 확인 사이 순서만 고정한 테스트는 없으며, 그 경계의 보호는 구현을 읽어 확인했다. `T/BroadcastIntegrationTest.java:410`, `T/ViewerCountIntegrationTest.java:617`.
- 기존과 같은 경계로, 라이브 키만 외부에서 제거되고 집합만 남은 경우에는 집합이 다음 방송 시작 시까지 남을 수 있다. 라이브 키가 없어 전송은 차단되며 다음 세대 시작이 집합을 초기화한다. 이에 해당하는 기존 지표 테스트는 NULL 저장만 확인한다. `B/BroadcastService.java:22,170`, `T/BroadcastIntegrationTest.java:448`, `backend/src/main/java/com/livestream/chat/ChatService.java:27`.
- 실행 근거 · `git show de5627d -- …/BroadcastService.java`, `rg -n`, `Get-Content`로 제어 흐름과 단언을 확인했다. `backend/build/test-results/test/TEST-*.xml`을 읽어 총 107개, 건너뜀·실패·오류 0, 새 삭제 테스트와 정상 삭제 및 두 재방송 테스트 실행을 확인했다. 이 재검증에서 테스트를 다시 실행하지 않았다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-10). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ V21의 nullable NUMBER 열 3개 — `backend/src/main/resources/db/migration/V21__add_broadcast_metrics.sql`
- ✅ 방송 ID별 조건부 종료와 기존 분석 SELECT의 지표 열 추가 — `backend/src/main/java/com/livestream/broadcast/BroadcastMapper.java`, `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml`
- ✅ 종료 시 기존 Redis 지표·채팅 키 읽기와 기존 채팅 세대 정리 — `backend/src/main/java/com/livestream/broadcast/BroadcastService.java`, `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java`. `PUBLISH`·`READ_STATS` 본문, 키 이름과 TTL은 기존과 같다.
- ✅ 기존 분석 응답과 계산 — `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsService.java`, `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsBroadcast.java`, `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsResponse.java`
- ✅ 기존 화면·CSV·API 응답 타입 — `frontend/src/pages/StudioLiveAnalyticsPage.tsx`, `frontend/src/pages/liveAnalyticsCsv.ts`, `frontend/src/api/liveAnalytics.ts`
- ✅ 종료 매퍼 시그니처 및 기존 단언 유지 — `backend/src/test/java/com/livestream/broadcast/BroadcastServiceTest.java`, `backend/src/test/java/com/livestream/broadcast/ThumbnailRoundTest.java`, `backend/src/test/java/com/livestream/broadcast/ViewerCountIntegrationTest.java`. 종료 대상의 기대값을 채널 ID에서 해당 방송 ID와 지표로 바꿨고 호출 여부, 프레임 거부, 채팅 보존의 기존 단언을 유지했다.
- ✅ 기존 종료 시 키 삭제·401·403 단언 보존 — `backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java`, `backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java`. 이동한 테스트의 Redis 키 삭제와 HTTP 상태 기대값이 유지됐다.
- ✅ 시그니처 게이트에서 사용자가 승인한 기존 CSV 기대값 갱신 — `frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:51`, `frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:272`. 승인한 네 열을 추가했고 UTF-8 BOM, 파일명, 기존 다섯 열, 로딩 중 표시를 계속 단언한다.

목록에 있으나 바뀌지 않음:

- API 경로·권한, 채팅 보내기 스크립트, 채널 조회·방송 목록 쿼리, 시청자 집계 회차·TTL, `ViewerCounter`, 방송하기 화면, nginx. Viewer PRD와 채널 PRD의 지난 방송 지표 범위는 기준 브랜치에 이미 기록돼 있다.

### 🔴 1 — 늦은 종료가 현재 방송의 썸네일을 지운다

- 위치 · `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:131`, `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:145`, `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:16`, `backend/src/main/java/com/livestream/broadcast/ThumbnailFiles.java:89`
- 상황 · 서버 1의 A 방송 종료 처리가 A의 ID를 읽은 뒤 파일 잠금 전에 멈춘다. 서버 2가 A를 종료하고 같은 채널에서 B가 시작돼 새 JPEG를 공개한다. 서버 1을 재개하면 B는 진행 중 상태를 유지하지만 B의 JPEG가 지워져 시청 화면에서 썸네일을 잃는다.
- 근거 · DB는 A의 `ended_at` 때문에 0행을 수정한다. `endLive`의 반환형이 `void`인 상태에서 `ThumbnailFiles.end`는 갱신 결과와 무관하게 잠금 아래 채널 JPEG를 지운다. `ThumbnailRound.java:69`의 파일 공개 역시 같은 잠금을 쓰지만 A의 늦은 파일 작업이 먼저 완료되어야 할 이유는 없다. C4의 파일 경계를 보존하려면 종료 UPDATE가 실제로 반영된 경우에만 그 잠금 아래 파일을 지워야 한다. 이 순서의 재현은 아직 실행하지 않았다.
- 제안 시나리오: - [ ] [경계] `onUnavailable` — should preserve the next broadcast thumbnail when a latch pauses the old end after reading its broadcast id until a second server ends it and the next broadcast thumbnail has been published

### 🟡 1 — 오프라인 채팅 정리의 경합 방어가 두 구현에 중복된다

- 위치 · `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:170`, `backend/src/main/java/com/livestream/broadcast/BroadcastService.java:191`
- 근거 · 종료 훅에서 쓰는 `closeChatIfOffline`와 1분 대조의 남은 키 정리가 각각 Redis에서 세대를 읽고 DB에서 오프라인을 확인한 뒤 동일한 Lua 비교·삭제를 호출한다. 이 읽기 순서가 재방송의 새 세대를 보호한다. 기존 종료·대조 테스트가 가리키는 동일 동작을 한 경로에서 유지할 수 있다. 대조가 스캔한 키를 그대로 확인하는 동작을 보존한다.

### 요약

🔴 1 / 🟡 1 / ⚪ 0 · 범위 ❌ 0

### 판단하지 않은 것

- Redis 접속 실패 때 DB 종료를 계속할지는 이번 시나리오에서 별도 가용성 정책으로 분류했다.
- 다른 버전의 API와 웹 정적 파일을 섞는 배포는 이번 이슈 범위에서 정하지 않았다. 운영 Compose의 두 API와 nginx는 같은 `IMAGE_TAG`를 사용한다.
- 검증자가 확정한 AC 충족 여부 및 보안 점검의 의존성·비밀값 분류는 각각 해당 검증 단계에서 다룬다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/code-reviewer.md`, `Get-Content .claude/harness.json`으로 운영 소스·테스트 범위와 리뷰 절차를 확인했다.
2. `git status --short --branch`, `git rev-parse main HEAD`, `git diff main...HEAD --stat`, 운영 파일 경로로 제한한 `git diff main...HEAD`로 `de5627d`와 전체 diff를 확인했다. 시작 시 시나리오 문서에 AC 검증 결과만 미커밋 상태였다.
3. `gh issue view 123 --json body,url,title`로 변경 허용 목록과 멈춤 조건 원문을 대조했다. `rg -n '^#{1,4} '`, `Get-Content`로 시나리오의 시그니처·위험, 채널 C2·C4, Viewer V1, 컨벤션의 관련 절을 읽었다.
4. `rg -n 'class ThumbnailFiles|end\(|deleteOffline|replaceIfLive|stillLive|getLive|ThumbnailFiles|reconcile\(' …/broadcast`, `Get-Content …/ThumbnailFiles.java`, `Get-Content …/ThumbnailRound.java`로 DB 종료와 JPEG 삭제가 같은 잠금 안에서 실행되지만 갱신 행 수로 연결되지 않는 점을 확인했다.
5. `git diff --diff-filter=M main...HEAD -U0 -- backend/src/test frontend/src/pages/StudioLiveAnalyticsPage.test.tsx`로 기존 단언 변경을 확인했다. `rg -n 'endLive|READ_CHAT_PARTICIPANTS|closeChatIfOffline|END_CHAT|readViewerTotals|b\.peak_viewers|formatMetric|countStat|CSV_HEADER|watchSeconds' …`로 새 경로의 위치를 확인했다.
6. `rg -n`, `Get-Content compose.yml`, `Get-Content compose.prod.yml`로 두 API·nginx의 변경 범위와 이미지 태그를 확인했다. `git diff --name-only main...HEAD -- backend/src/main frontend/src perf infra`로 금지된 운영 파일 경로가 diff에 없음을 확인했다.

### 결함 처리

- 🔴 1 고침. 처음 실행은 `FrameWriter` 구현의 `IOException` 컴파일 오류로 테스트가 실행되지 않았다. 임시 JPEG 쓰기 성공을 단언하도록 정리한 뒤 3개를 실행했다. 래치 도달, 두 번째 서버의 기존 방송 종료, 재방송 파일 공개를 관찰한 뒤 늦은 종료를 재개했고 새 방송은 진행 중인데 JPEG가 없어 1개가 실패했다. 현 종료가 반영된 경우에만 기존 파일 잠금 안에서 JPEG를 지우도록 바꾼 뒤, 같은 순서에서 새 방송과 JPEG가 모두 유지됐다. 방송 종료·채팅·썸네일 관련 108개가 통과했다.

## Refactor 기록

- 리팩토링 대상 0건. 🟡 1의 Redis 세대 확인은 두 곳에 반복된다. 종료 훅은 채널 ID로 키를 만들고, 대조는 스캔한 키를 사용한다. 두 호출의 짧은 흐름을 유지했다.

## 보안 점검

- 즉시 수정 🔴 0건, 권장 수정 🟡 0건, 무시 가능 ⚪ 0건. `gradlew.bat compileJava compileTestJava`와 `tsc -b`가 통과했다.
- 프론트 `npm audit --json`은 종료 코드 0이고 보고된 취약점이 0건이다. npm의 오프라인 설정은 `false`였다.
- 변경된 운영 코드에서 자격증명 패턴, 클라이언트 공개 환경변수, 개인정보를 출력하는 로그 및 직접 HTML 삽입을 찾지 못했다. 환경 파일과 의존성 매니페스트·잠금 파일은 diff에 없다.
- 라이브 분석은 기존 스트리머·운영자 권한 조건과 인증 주체로 회원을 좁히는 매퍼를 사용한다. 조회와 종료 SQL은 MyBatis 바인드 변수를 사용한다. CSV 새 열은 수치·빈 값·정해진 시간 형식이다.

### 전체 검증 결과

- 첫 전체 검증의 백엔드 테스트 1,015개 중 `ThumbnailLifecycleTest` 4개가 Spring 테스트 설정의 `ViewerSnapshot` 미등록으로 실패했다. 프론트 린트·빌드와 Vitest 393개, perf lint는 통과했다.
- 기존 썸네일 단언을 유지하고 테스트 설정에 `ViewerSnapshot` 목을 등록했다. 종료 훅 테스트가 진행 중 방송 ID와 종료 UPDATE 영향 행 수 `1`을 받도록 설정했다. 관련 백엔드 테스트 135개가 통과했고 건너뜀은 0개였다.
- 수정 후 전체 검증이 종료 코드 0으로 끝났다. 백엔드 빌드와 테스트 1,015개, 프론트 린트·빌드와 Vitest 393개, perf lint가 통과했다. 백엔드 건너뜀 0개, perf lint 위반 0건이다.
- 프론트의 `OverlayTtsPage.tsx` 린트 경고와 번들 크기 경고는 기존과 같았다. Playwright 설정 파일이 없어 브라우저 E2E는 미실행이다.

전체 검증: `{verify}` 통과, 코드 지문 76e3fe2bb1be99bb63b68e0fb8ae945316ccddc3
