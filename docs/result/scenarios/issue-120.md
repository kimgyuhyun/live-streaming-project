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

- [x] [정상] `liveAnalytics` — should return totals for two completed broadcasts and two donations
- [x] [정상] `liveAnalytics` — should return broadcast rows newest first with their own duration and donations
- [x] [정상] `liveAnalytics` — should order broadcasts with the same start by descending id
- [x] [정상] `liveAnalytics` — should count elapsed seconds and a null end for an ongoing broadcast
- [x] [경계] `liveAnalytics` — should include a broadcast at the start boundary and the second after
- [x] [경계] `liveAnalytics` — should exclude a broadcast that starts one second before the start boundary
- [x] [경계] `liveAnalytics` — should include a broadcast one second before the end boundary
- [x] [경계] `liveAnalytics` — should exclude broadcasts at the end boundary and the second after
- [x] [경계] `liveAnalytics` — should return an empty list and zero totals when no broadcasts start within the range
- [x] [경계] `liveAnalytics` — should allow same-day ranges and ranges of 89 and 90 inclusive days
- [x] [예외] `liveAnalytics` — should reject a range of 91 inclusive days
- [x] [예외] `liveAnalytics` — should reject a start date one day after the end date
- [x] [예외] `liveAnalytics` — should reject missing or malformed dates on either side
- [x] [예외] `liveAnalytics` — should return 401 when no member is logged in
- [x] [예외] `liveAnalytics` — should return 403 for a regular member
- [x] [예외] `liveAnalytics` — should return 403 for a streamer who has not agreed to the studio terms
- [x] [정상] `liveAnalytics` — should only include the signed-in streamer's broadcasts and donations
- [x] [정상] `StudioLiveAnalyticsPage` — should load the default 31 Korean dates and render the returned totals
- [x] [정상] `StudioLiveAnalyticsPage` — should render each broadcast time and donation while leaving viewer columns as dashes
- [x] [정상] `StudioLiveAnalyticsPage` — should show the ongoing label for a broadcast without an end
- [x] [정상] `StudioLiveAnalyticsPage` — should keep the loaded request and download range when the draft range changes
- [x] [정상] `StudioLiveAnalyticsPage` — should request the edited dates when the query button is clicked
- [x] [경계] `StudioLiveAnalyticsPage` — should set the start minimum to 89 days before the end and prevent an earlier query
- [x] [정상] `StudioLiveAnalyticsPage` — should download a BOM-prefixed CSV with the response rows and the loaded range in the filename
- [x] [경계] `StudioLiveAnalyticsPage` — should show the empty message and download a header-only CSV when no broadcasts are returned
- [x] [경계] `StudioLiveAnalyticsPage` — should disable download until a response has arrived
- [x] [정상] `StudioLiveAnalyticsPage` — should retain the viewer metrics labels and placeholder values
- [x] [정상] `StudioVideoAnalyticsPage` — should not fetch live analytics when querying video analytics
- [x] [예외] `StudioLiveAnalyticsPage` — should retain the latest requested result when an earlier response arrives later

### 검증 후 추가 (자동 메우기)

- [x] [경계] `StudioLiveAnalyticsPage` — should send no new live analytics request after a period edit settles without submitting
- [x] [경계] `StudioLiveAnalyticsPage` — should allow querying with the start date one day after the minimum

두 시나리오 모두 바로 통과했다. Vitest에서 화면 테스트 14개를 실행했고 구현 변경 없이 모두 통과했다.

### 리뷰 후 추가

- [x] [예외] `StudioLiveAnalyticsPage` — should preserve the last valid period when a five-digit end year is entered
- [x] [예외] `StudioLiveAnalyticsPage` — should not request a five-digit start year even when its text sorts inside a cross-year range

Red에서 종료일은 `RangeError: Invalid time value`, 시작일은 5자리 연도를 포함한 조회로 각각 실패했다. 두 입력의 날짜 형식을 검사한 뒤 화면 테스트 16개가 통과했다.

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

## V18 마이그레이션과 실행 계획

운영 설정과 같은 `gvenzl/oracle-free:23.26.4-slim-faststart` 이미지를 별도 Compose 프로젝트에 띄웠다. Flyway 11.7.2로 V17을 적용한 측정 스키마에 채널 500개, 방송 100,000개, 후원 33,333개를 넣고 `DBMS_STATS`를 수집했다. 같은 채널 한 개와 UTC `[2026-05-31 15:00, 2026-07-01 15:00)`를 바인딩하고 애플리케이션과 같은 쿼리를 실행했다. 양쪽 모두 JDBC로 전체 결과를 읽는 워밍업 1회와 실측 5회의 중위값이다. SQL의 계획 수집 힌트 외에는 조건을 바꾸지 않았다.

| 항목 | V17 | V18 |
| --- | ---: | ---: |
| 방송 접근 | `TABLE ACCESS FULL` | `IDX_BROADCAST_CHANNEL_STARTED` 범위 스캔 + ROWID 접근 |
| 방송 테이블 블록 접근 | 475 | 35 |
| 전체 SELECT 블록 접근 | 517 | 77 |
| 반환 행 / 포인트 합계 | 31 / 10,000 | 31 / 10,000 |
| 로컬 JDBC 실측 중위값 | 5.451 ms | 3.757 ms |

<details>
<summary>DBMS_XPLAN DISPLAY_CURSOR · ALLSTATS LAST</summary>

```text
V17 SQL_ID 8cdu9k26x6a2g, child 0 · Plan hash 1817036591
Id   Operation                              Name                   Starts E-Rows A-Rows Buffers
0    SELECT STATEMENT                                                   1            31     517
1     SORT GROUP BY                                                     1     32     31     517
2*     FILTER                                                           1            31     517
3       NESTED LOOPS OUTER                                              1     32     31     517
4*       TABLE ACCESS FULL                  BROADCAST                   1     32     31     475
5         TABLE ACCESS BY INDEX ROWID       CHANNEL                     1      1      1       2
6*         INDEX UNIQUE SCAN                UK_CHANNEL_MEMBER           1      1      1       1
7        TABLE ACCESS BY INDEX ROWID BATCHED DONATION                   31      1     10      42
8*        INDEX RANGE SCAN                  IDX_DONATION_BROADCAST     31      1     10      33
4 filter STARTED_AT >= :2 AND STARTED_AT < :3 AND CHANNEL_ID = (채널 조회)
6 access C.MEMBER_ID = :1
8 access D.BROADCAST_ID = B.ID
실측 표본 ms: 4.418, 5.269, 5.451, 5.860, 6.415

V18 SQL_ID 8cdu9k26x6a2g, child 0 · Plan hash 3309217226
Id   Operation                              Name                          Starts E-Rows A-Rows Buffers
0    SELECT STATEMENT                                                          1            31      77
1     SORT GROUP BY                                                            1     32     31      77
2*     FILTER                                                                  1            31      77
3       NESTED LOOPS OUTER                                                     1     32     31      77
4        TABLE ACCESS BY INDEX ROWID BATCHED BROADCAST                          1     32     31      35
5*        INDEX RANGE SCAN                  IDX_BROADCAST_CHANNEL_STARTED      1     32     31       4
6          TABLE ACCESS BY INDEX ROWID      CHANNEL                            1      1      1       2
7*          INDEX UNIQUE SCAN               UK_CHANNEL_MEMBER                  1      1      1       1
8        TABLE ACCESS BY INDEX ROWID BATCHED DONATION                          31      1     10      42
9*        INDEX RANGE SCAN                  IDX_DONATION_BROADCAST            31      1     10      33
5 access CHANNEL_ID = (채널 조회) AND STARTED_AT >= :2 AND STARTED_AT < :3
7 access C.MEMBER_ID = :1
9 access D.BROADCAST_ID = B.ID
실측 표본 ms: 3.256, 3.388, 3.757, 3.956, 5.126
```

</details>

수동 확인은 같은 별도 Compose 프로젝트의 새 스키마를 V17로 올려 방송 1개와 1,200포인트 후원 1개를 먼저 넣었다. 해당 스키마와 별도 Redis를 향하도록 실제 `LiveStreamingApplication`을 시작했다. Spring Boot가 Flyway로 V18을 적용하고 정상 기동했다. 조회한 방송 건수와 후원 포인트는 전후에 같았고 신규 인덱스가 생성됐다.

```text
MIGRATION_PROOF version=17 broadcasts=1 points=1200 index=0
Successfully applied 1 migration to schema "ISSUE120_BOOT", now at version v18
Started Issue120BootProof in 5.701 seconds
MIGRATION_PROOF version=18 broadcasts=1 points=1200 index=1
```

Flyway는 Oracle 23.26이 자체 지원 검증 범위(21.3)보다 최신이라는 경고를 출력했다. 이 조합의 마이그레이션 결과는 위 실행으로 확인했다.

## Green 기록

- 백엔드 Oracle 통합 테스트 17개 통과. 실패·건너뜀 0개.
- 프론트 Vitest 12개 통과.
- 커버리지 명령은 하네스 설정에 비어 있다.

---
