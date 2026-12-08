# 이슈 #120 — 라이브 분석에서 기간 안의 방송 수·방송 시간·방송 목록·후원을 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/120
> PRD: `docs/result/prd/channel.md`, `docs/result/prd/viewer.md`
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

channel C2에서 이미 기록하는 방송 시작·종료와 donation D3에서 기록하는 후원을 조회한다. channel C4·C5의 썸네일과 viewer V1·V2의 시청 지표 집계는 조회에 연결하지 않는다. 스튜디오의 기존 권한과 약관 동의를 따르고 본인 채널만 조회한다.

### 백엔드

```java
// com.livestream.broadcast
record LiveAnalyticsPeriod(LocalDateTime startAt, LocalDateTime endAt) {
    static LiveAnalyticsPeriod of(String from, String to);
}

record LiveAnalyticsBroadcast(long broadcastId, Instant startedAt, Instant endedAt,
        long durationSeconds, long donationCount, long donationPoints) {}

record LiveAnalyticsResponse(int broadcastCount, long totalSeconds, long donationCount,
        long donationPoints, List<LiveAnalyticsBroadcast> broadcasts) {}

class StudioLiveAnalyticsController {
    // GET /api/studio/analytics/live?from=YYYY-MM-DD&to=YYYY-MM-DD
    LiveAnalyticsResponse liveAnalytics(LoginMember member, String from, String to);
}

class StudioLiveAnalyticsService {
    StudioLiveAnalyticsService(BroadcastMapper mapper, Clock clock);
    LiveAnalyticsResponse liveAnalytics(long memberId, LiveAnalyticsPeriod period);
}

interface BroadcastMapper {
    record LiveAnalyticsRow(long broadcastId, LocalDateTime startedAt, LocalDateTime endedAt,
            long donationCount, long donationPoints) {}

    List<LiveAnalyticsRow> findLiveAnalytics(long memberId, LocalDateTime startAt, LocalDateTime endAt);
}
```

스튜디오 회원 id로 본인 채널 id를 찾는 하위 쿼리를 방송 조회에 포함해 한 번의 SELECT로 읽는다. `startAt`은 포함, `endAt`은 미포함이다. SQL의 TIMESTAMP는 UTC로 해석한다. `Clock`(현재 시각을 제공하는 표준 Java 객체)으로 진행 중 방송의 길이를 계산한다.

| 상황 | 코드 | HTTP |
| --- | --- | --- |
| 누락, 날짜 형식 오류, 날짜 역순, 포함 91일 이상 | `INVALID_INPUT` | 400 |
| 비로그인 | 기존 인증 오류 | 401 |
| 일반 회원 또는 약관 미동의 스트리머 | 기존 권한 오류 | 403 |

### 프론트엔드

```typescript
interface LiveAnalyticsBroadcast {
  broadcastId: number
  startedAt: string
  endedAt: string | null
  durationSeconds: number
  donationCount: number
  donationPoints: number
}

interface LiveAnalyticsResponse {
  broadcastCount: number
  totalSeconds: number
  donationCount: number
  donationPoints: number
  broadcasts: LiveAnalyticsBroadcast[]
}

function fetchLiveAnalytics(range: DateRange, signal?: AbortSignal): Promise<LiveAnalyticsResponse>
function analyticsStartMin(end: string): string
function liveAnalyticsDefaultRange(now: Date): DateRange
function formatDuration(seconds: number): string
function liveAnalyticsCsv(broadcasts: LiveAnalyticsBroadcast[]): string

type AnalyticsHeaderProps = {
  title: string
  initialRange?: DateRange
  onQuery?: (range: DateRange) => void
  onDownload?: () => void
}

type AnalyticsTableRow = { id: number; cells: ReactNode[] }
```

라이브 분석만 콜백과 한국 날짜 기준 초기 기간을 넘긴다. 표에서 브라우저 시간대로 보여 주고 CSV(쉼표로 구분한 텍스트)에는 ISO 시각과 UTF‑8 BOM(엑셀의 인코딩 표시)을 쓴다. 조회에 성공한 기간과 응답을 함께 보관한다.

## 범위 확인

| 구분 | 적용 범위 |
| --- | --- |
| 저장 구조 | V18의 `idx_broadcast_channel_started` 하나 |
| API·기존 백엔드 파일 | 라이브 분석 GET, `BroadcastMapper.java`와 `BroadcastMapper.xml`에 새 조회만 추가 |
| 기존 프론트 파일 | `StudioLiveAnalyticsPage.tsx`, `StudioAnalytics.tsx`, `analyticsRange.ts` |
| 새 파일 | 웹·서비스·기간·응답 객체, 프론트 API·CSV, 이 시나리오를 검사하는 테스트 |

가벼운 이슈의 자율 루프다. 시청 지표, 영상 썸네일, Redis, nginx, 동영상 분석, 기존 테스트 기대값에는 변경이 없다.

## 테스트 시나리오

- [ ] [정상] `liveAnalytics` — should return totals for two completed broadcasts and two donations
- [ ] [정상] `liveAnalytics` — should return broadcast rows newest first with their own duration and donations
- [ ] [정상] `liveAnalytics` — should order broadcasts with the same start by descending id
- [ ] [정상] `liveAnalytics` — should count elapsed seconds and a null end for an ongoing broadcast
- [ ] [경계] `liveAnalytics` — should include a broadcast at the start boundary and the second after
- [ ] [경계] `liveAnalytics` — should exclude a broadcast that starts one second before the start boundary
- [ ] [경계] `liveAnalytics` — should include a broadcast one second before the end boundary
- [ ] [경계] `liveAnalytics` — should exclude broadcasts at the end boundary and the second after
- [ ] [경계] `liveAnalytics` — should return an empty list and zero totals when no broadcasts start within the range
- [ ] [경계] `liveAnalytics` — should allow same-day ranges and ranges of 89 and 90 inclusive days
- [ ] [예외] `liveAnalytics` — should reject a range of 91 inclusive days
- [ ] [예외] `liveAnalytics` — should reject a start date one day after the end date
- [ ] [예외] `liveAnalytics` — should reject missing or malformed dates on either side
- [ ] [예외] `liveAnalytics` — should return 401 when no member is logged in
- [ ] [예외] `liveAnalytics` — should return 403 for a regular member
- [ ] [예외] `liveAnalytics` — should return 403 for a streamer who has not agreed to the studio terms
- [ ] [정상] `liveAnalytics` — should only include the signed-in streamer's broadcasts and donations
- [ ] [정상] `StudioLiveAnalyticsPage` — should load the default 31 Korean dates and render the returned totals
- [ ] [정상] `StudioLiveAnalyticsPage` — should render each broadcast time and donation while leaving viewer columns as dashes
- [ ] [정상] `StudioLiveAnalyticsPage` — should show the ongoing label for a broadcast without an end
- [ ] [정상] `StudioLiveAnalyticsPage` — should keep the loaded request and download range when the draft range changes
- [ ] [정상] `StudioLiveAnalyticsPage` — should request the edited dates when the query button is clicked
- [ ] [경계] `StudioLiveAnalyticsPage` — should set the start minimum to 89 days before the end and prevent an earlier query
- [ ] [정상] `StudioLiveAnalyticsPage` — should download a BOM-prefixed CSV with the response rows and the loaded range in the filename
- [ ] [경계] `StudioLiveAnalyticsPage` — should show the empty message and download a header-only CSV when no broadcasts are returned
- [ ] [경계] `StudioLiveAnalyticsPage` — should disable download until a response has arrived
- [ ] [정상] `StudioLiveAnalyticsPage` — should retain the viewer metrics labels and placeholder values
- [ ] [정상] `StudioVideoAnalyticsPage` — should not fetch live analytics when querying video analytics
- [ ] [예외] `StudioLiveAnalyticsPage` — should retain the latest requested result when an earlier response arrives later

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 |
| --- | --- |
| should return 401 when no member is logged in | `SecurityConfig.java:63` |
| should return 403 for a regular member | `SecurityConfig.java:63` |
| should return 403 for a streamer who has not agreed to the studio terms | `StudioTermsWebConfig.java`의 스튜디오 요청 인터셉터 등록 |
| should retain the viewer metrics labels and placeholder values | `StudioLiveAnalyticsPage.tsx:8` 및 `:17` |
| should not fetch live analytics when querying video analytics | `StudioVideoAnalyticsPage.tsx:19`, `StudioAnalytics.tsx:64` |

## AC 대조

| AC | 확인 방법 | 시나리오 · 근거 |
| --- | --- | --- |
| API 1. 종료 방송 2개와 후원 합계 | 테스트 | `should return totals for two completed broadcasts and two donations`. 1시간·30분·1,000·2,000포인트는 계산을 검증하는 예시값. |
| API 2. 방송별 길이·후원·정렬 | 테스트 | `should return broadcast rows newest first with their own duration and donations`. 동일 시작 시각의 id 역순은 시나리오 3에서 확인. |
| API 3. 진행 중 길이·합계·종료 null | 테스트 | `should count elapsed seconds and a null end for an ongoing broadcast`. 서버 현재 시각을 고정하고 초 미만을 내림. |
| API 4. 시작일 자정 포함 | 테스트 | `should include a broadcast at the start boundary and the second after`. 정확한 경계와 1초 이후 포함, 직전은 시나리오 6. |
| API 5. 시작일 전날 23:59:59 제외 | 테스트 | `should exclude a broadcast that starts one second before the start boundary`. 종료 시각이 범위 안인 방송으로 검증. |
| API 6. 종료일 다음 날 자정 제외 | 테스트 | `should exclude broadcasts at the end boundary and the second after`. 정확한 경계와 1초 이후 제외, 직전 1초는 시나리오 7. |
| API 7. 방송이 없는 경우 200·빈 목록·합계 0 | 테스트 | `should return an empty list and zero totals when no broadcasts start within the range`. 빈 조회의 모든 반환 필드와 HTTP 상태 확인. |
| API 8. 포함 90일 200 | 테스트 | `should allow same-day ranges and ranges of 89 and 90 inclusive days`. 같은 날과 89일·90일을 허용하고 시나리오 11에서 91일을 거절. |
| API 9. 포함 91일 400 INVALID_INPUT | 테스트 | `should reject a range of 91 inclusive days`. 90일과 89일은 시나리오 10. |
| API 10. 시작일 > 종료일 400 INVALID_INPUT | 테스트 | `should reject a start date one day after the end date`. 같은 날은 시나리오 10, 정순 날짜는 시나리오 5. |
| API 11. 누락·날짜 형식 오류 400 INVALID_INPUT | 테스트 | `should reject missing or malformed dates on either side`. 양쪽 누락과 잘못된 달·일 및 자릿수 검증. |
| API 12. 비로그인 401 | 테스트 | `should return 401 when no member is logged in`. 기존 스튜디오 역할 매핑 확인. |
| API 13. 일반 회원 403 | 테스트 | `should return 403 for a regular member`. 약관 미동의 스트리머도 기존 정책대로 거절하는지 시나리오 16에서 확인. |
| API 14. 로그인한 채널의 방송·후원만 표시 | 테스트 | `should only include the signed-in streamer's broadcasts and donations`. 두 채널 모두 방송과 후원이 있는 경우를 검증. |
| API 15. 데이터가 있는 Compose Oracle에서 V18 적용 | 수동 확인 | 같은 Oracle 이미지의 격리 Compose DB에 V17 및 데이터를 준비하고 Flyway로 V18을 적용한 뒤 데이터 건수와 인덱스 확인. `## V18 마이그레이션과 실행 계획`에 결과 기록. |
| 화면 1. 기본 31일 1회 조회와 방송·시간·후원 표시 | 테스트 | `should load the default 31 Korean dates and render the returned totals`. 한국 날짜가 UTC 날짜보다 앞선 시각과 React Strict Mode에서 확인. |
| 화면 2. 2행의 시간·길이·후원 및 나머지 칸 `-` | 테스트 | `should render each broadcast time and donation while leaving viewer columns as dashes`. 각 행의 모든 셀을 검증. |
| 화면 3. 진행 중 종료 표시 | 테스트 | `should show the ongoing label for a broadcast without an end`. null 종료 시각으로 검증. |
| 화면 4. 날짜만 바꾸면 조회하지 않음 | 테스트 | `should keep the loaded request and download range when the draft range changes`. 마지막 응답으로 내려받는 파일명도 이전 기간 유지. |
| 화면 5. 조회 버튼으로 변경 기간을 요청 | 테스트 | `should request the edited dates when the query button is clicked`. 연속 조회의 응답 역전은 시나리오 29. |
| 화면 6. 시작일 하한은 종료일 89일 전 | 테스트 | `should set the start minimum to 89 days before the end and prevent an earlier query`. 하한 이전을 거절하고 시나리오 22에서 하한의 선택을 확인. |
| 화면 7. 다운로드에 머리줄과 방송별 행 | 테스트 | `should download a BOM-prefixed CSV with the response rows and the loaded range in the filename`. 실제 파일 바이트의 BOM·내용·파일명 확인. 응답 전은 시나리오 26. |
| 화면 8. 0건 빈 안내 | 테스트 | `should show the empty message and download a header-only CSV when no broadcasts are returned`. 0건 CSV는 머리줄만 출력. |
| 화면 9. 뷰어 지표 칸 유지 | 테스트 | `should retain the viewer metrics labels and placeholder values`. 기존 뷰어 라벨 및 기본값과 열 제목 확인. |
| 화면 10. 동영상 분석에서 조회 요청 없음 | 테스트 | `should not fetch live analytics when querying video analytics`. 기존 버튼의 클릭 전·후 부작용이 없는지 확인. |

**커버리지** · AC 25개, 테스트 시나리오 29개, 수동 확인 1개, 미커버 0개.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 다른 스트리머의 방송이나 후원이 섞임 | 시나리오 17 | 로그인 회원의 채널을 쿼리 안에서 제한 |
| 같은 시작 시각의 행 정렬이 흔들림 | 시나리오 3 | 방송 id 내림차순으로 동률 해소 |
| 약관을 받기 전 새 경로가 열림 | 시나리오 16 | 스튜디오 권한과 약관 동의를 함께 검사 |
| 최근 요청보다 늦게 도착한 이전 응답이 표나 다운로드를 덮음 | 시나리오 29 | 요청이 바뀌면 이전 응답을 무시 |
| 편집 중인 날짜가 다운로드 파일명에 붙음 | 시나리오 21, 24 | 응답을 받은 기간을 사용 |

## Red 기록

- 백엔드 Gradle 종료 코드 1. 17개 실행, 14개 `UnsupportedOperationException: not implemented`, 기존 권한 동작 3개 통과.
- 프론트 Vitest 종료 코드 1. 12개 실행, 10개가 조회·집계 표시·날짜 상한·CSV 동작 부재로 실패, 기존 자리표시자와 동영상 분석 동작 2개 통과.

### 기존 구현으로 통과

- `should return 401 when no member is logged in`, `should return 403 for a regular member` · `SecurityConfig.java:63`
- `should return 403 for a streamer who has not agreed to the studio terms` · `StudioTermsInterceptor.java:29`
- `should retain the viewer metrics labels and placeholder values` · `StudioLiveAnalyticsPage.tsx:8`
- `should not fetch live analytics when querying video analytics` · `StudioVideoAnalyticsPage.tsx:19`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

