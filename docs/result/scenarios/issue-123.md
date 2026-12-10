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
