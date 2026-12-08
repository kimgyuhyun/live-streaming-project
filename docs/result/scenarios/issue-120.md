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

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-08). 구현자 이견은 `### 구현자 이견`에 기록한다.

### AC 1 — 기간 안 종료 방송 2개와 후원 합계

✅ 충족
- 테스트 · `should return totals for two completed broadcasts and two donations` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:55`)
- 구현 · `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:61` · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsService.java:28`
- 근거 · Oracle에 넣은 방송 2개와 후원 2건을 MockMvc로 조회해 200, 방송 2개, 5,400초, 후원 2건·3,000포인트를 단언한다. SQL이 방송별로 읽고 서비스가 합계를 더한다.

### AC 2 — 방송별 최근순·시간·후원

✅ 충족
- 테스트 · `should return broadcast rows newest first with their own duration and donations` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:70`)
- 구현 · `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:62` · `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:70` · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsService.java:38`
- 근거 · 행 개수, 방송 id의 순서, 각 방송의 길이·후원 건수·합계와 ISO 시각을 단언한다. 후원이 없는 방송의 0과 0을 확인하고, 같은 시작 시각의 id 내림차순을 테스트 93행에서 따로 확인한다.

### AC 3 — 진행 중 방송의 종료 null·경과 시간·합계

✅ 충족
- 테스트 · `should count elapsed seconds and a null end for an ongoing broadcast` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:105`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsController.java:19` · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsService.java:30` · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsService.java:38`
- 근거 · 실제 매퍼와 고정 시계를 쓰고 69.9초가 69초로 내려간 값, 해당 행, 합계, Jackson 직렬화의 종료 null을 단언한다. 컨트롤러가 이 응답을 그대로 사용한다.

### AC 4 — 시작일 00:00:00 KST 포함

✅ 충족
- 테스트 · `should include a broadcast at the start boundary and the second after` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:123`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:25` · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:39` · `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:67`
- 근거 · 자정과 자정 다음 1초 두 행을 함께 조회한다. 직전 1초는 테스트 136행에서 제외를 확인한다.

### AC 5 — 시작일 전날 23:59:59 KST 제외

✅ 충족
- 테스트 · `should exclude a broadcast that starts one second before the start boundary` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:136`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:39` · `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:67`
- 근거 · 기간 내에 종료하더라도 시작 시각이 직전 1초이면 200의 빈 목록을 받는다.

### AC 6 — 종료일 다음 날 00:00:00 KST 제외

✅ 충족
- 테스트 · `should exclude broadcasts at the end boundary and the second after` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:154`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:25` · `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:68`
- 근거 · 종료 다음 날 자정과 그 1초 뒤는 제외한다. 테스트 145행은 자정 1초 직전을 포함한다.

### AC 7 — 방송이 없는 경우 200·합계 0·빈 배열

✅ 충족
- 테스트 · `should return an empty list and zero totals when no broadcasts start within the range` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:164`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsService.java:29` · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsService.java:45`
- 근거 · HTTP 200, 네 수치 0, 배열 타입과 비어 있음을 확인한다.

### AC 8 — 기간 90일 조회 허용

✅ 충족
- 테스트 · `should allow same-day ranges and ranges of 89 and 90 inclusive days` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:178`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:19`
- 근거 · 당일·89일·90일에 200을 확인한다. 테스트 188행에서 91일을 구별한다.

### AC 9 — 기간 91일에 400 INVALID_INPUT

✅ 충족
- 테스트 · `should reject a range of 91 inclusive days` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:188`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:22`
- 근거 · 1월 1일~4월 1일은 91일이며, 공통 단언 303행에서 400과 INVALID_INPUT을 확인한다.

### AC 10 — 시작일이 늦으면 400 INVALID_INPUT

✅ 충족
- 테스트 · `should reject a start date one day after the end date` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:196`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:22`
- 근거 · 하루 차이 역순을 400·오류 코드로 검사한다. 178행의 같은 날짜와 올바른 순서도 함께 확인했다.

### AC 11 — 날짜 누락·형식 오류에 400 INVALID_INPUT

✅ 충족
- 테스트 · `should reject missing or malformed dates on either side` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:204`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsController.java:19` · `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:28`
- 근거 · 시작·종료 각 누락, 잘못된 월과 날짜, 자릿수 및 빈 문자열을 실제 MVC 요청으로 검증한다.

### AC 12 — 비로그인 401

✅ 충족
- 테스트 · `should return 401 when no member is logged in` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:217`)
- 구현 · `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45` · `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`
- 근거 · 인증을 넣지 않은 MVC 요청이 기존 보안 필터에서 401을 받는다. 구현 전 통과 선언과 일치한다.

### AC 13 — 일반 회원 403

✅ 충족
- 테스트 · `should return 403 for a regular member` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:223`)
- 구현 · `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:47` · `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`
- 근거 · 인증됐지만 MEMBER 권한만 가진 요청이 403을 받는다. 구현 전 통과 선언과 일치한다. 약관 미동의 스트리머의 403 및 STUDIO_TERMS_NOT_AGREED도 테스트 229행에서 별도로 확인했다.

### AC 14 — 다른 채널의 방송과 후원 분리

✅ 충족
- 테스트 · `should only include the signed-in streamer's broadcasts and donations` (`backend/src/test/java/com/livestream/broadcast/StudioLiveAnalyticsControllerTest.java:238`)
- 구현 · `backend/src/main/java/com/livestream/broadcast/StudioLiveAnalyticsController.java:22` · `backend/src/main/resources/mapper/broadcast/BroadcastMapper.xml:65`
- 근거 · 같은 기간에 두 채널의 방송과 후원을 넣고 A의 행·합계만 단언한다. 로그인 회원으로 채널을 고르고 그 방송 id로만 후원을 결합한다.

### AC 15 — 데이터가 있는 Compose Oracle에 V18 적용

✅ 충족
- 구현 · `backend/src/main/resources/db/migration/V18__index_broadcast_channel_started.sql:2` · `docs/result/scenarios/issue-120.md:256`
- 근거 · 수동 확인. 격리된 Compose Oracle의 V17 스키마에 기존 방송과 후원을 넣은 뒤 앱이 V18을 자동 적용했다. 로컬 로그에서 Tomcat 시작, 방송 1건, 1,200포인트 보존, 신규 인덱스 0→1을 확인했다.

### AC 16 — 첫 화면의 기본 31일 1회 조회 및 집계 표시

✅ 충족
- 테스트 · `should load the default 31 Korean dates and render the returned totals` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:111`)
- 구현 · `frontend/src/pages/analyticsRange.ts:31` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:31` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:86` · `frontend/src/api/liveAnalytics.ts:21`
- 근거 · UTC 날짜와 KST 날짜가 다른 시각에서 StrictMode로 실행하고 31일의 요청 인자·1회 요청·DOM의 방송 수·100시간 이상 길이·후원 건수와 포인트를 단언한다.

### AC 17 — 방송 2행의 일시·길이·후원과 시청 지표 대시

✅ 충족
- 테스트 · `should render each broadcast time and donation while leaving viewer columns as dashes` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:121`)
- 구현 · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:49` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:53` · `frontend/src/pages/StudioAnalytics.tsx:161`
- 근거 · 응답 렌더링을 기다린 뒤 두 행의 모든 셀을 검사한다. 브라우저 현지 시각, 방송 길이, 후원 및 시청 지표 칸을 포함한다.

### AC 18 — 진행 중 방송의 종료 위치 표시

✅ 충족
- 테스트 · `should show the ongoing label for a broadcast without an end` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:134`)
- 구현 · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:58`
- 근거 · 종료 시각 null인 행에서 시작 시각 뒤 `진행 중`이 표시됨을 검사한다.

### AC 19 — 기간을 편집한 뒤 조회 전 새 요청 없음

⚠️ 부분 충족
- 테스트 · `should keep the loaded request and download range when the draft range changes` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:142`)
- 구현 · `frontend/src/pages/StudioAnalytics.tsx:68` · `frontend/src/pages/StudioAnalytics.tsx:85` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:86`
- 근거 · 편집한 날짜와 기존 CSV 파일명은 확인한다. 호출 횟수 단언이 날짜 변경 직후에 있어 비동기 요청을 놓칠 수 있다. `rg -n 'when the draft range changes|await act|queueMicrotask'` 결과, 해당 테스트 142–153행에는 비동기 단계가 없고 화면은 91행에서 실제 전송을 마이크로태스크로 예약한다.

### AC 20 — 편집 후 조회가 선택한 기간으로 요청

✅ 충족
- 테스트 · `should request the edited dates when the query button is clicked` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:155`)
- 구현 · `frontend/src/pages/StudioAnalytics.tsx:85` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:101` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:93`
- 근거 · 조회 버튼을 누른 뒤 적용된 기간을 받는 두 번째 호출과 취소 신호를 비동기로 단언한다.

### AC 21 — 종료일 기준 시작일 최소 날짜

⚠️ 부분 충족
- 테스트 · `should set the start minimum to 89 days before the end and prevent an earlier query` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:168`)
- 구현 · `frontend/src/pages/analyticsRange.ts:36` · `frontend/src/pages/StudioAnalytics.tsx:20` · `frontend/src/pages/StudioAnalytics.tsx:66`
- 근거 · 정확한 하한 및 직전 날짜의 비활성화를 검사한다. `rg -n '2026-04-0[234]'` 결과 하한과 그 직전은 테스트 160·164·172·173행에 있고, 직후 날짜는 없다. 하한 다음 날의 조회 허용을 한 번 더 검증해야 한다.

### AC 22 — CSV 머리줄과 방송별 데이터

✅ 충족
- 테스트 · `should download a BOM-prefixed CSV with the response rows and the loaded range in the filename` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:179`)
- 구현 · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:68` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:116` · `frontend/src/pages/liveAnalyticsCsv.ts:3` · `frontend/src/pages/liveAnalyticsCsv.ts:12`
- 근거 · 실제 Blob의 BOM·머리줄·방송 2행·진행 중 표시·파일명 및 앵커 클릭을 단언한다. 응답 전 버튼 비활성도 210행에서 확인한다.

### AC 23 — 빈 방송 목록 안내

✅ 충족
- 테스트 · `should show the empty message and download a header-only CSV when no broadcasts are returned` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:197`)
- 구현 · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:106` · `frontend/src/pages/StudioAnalytics.tsx:154`
- 근거 · 빈 응답이 로드돼 다운로드가 활성화된 뒤 표의 정확한 안내와 머리줄만 담긴 CSV를 확인한다.

### AC 24 — 시청 지표 칸과 기존 자리표시자 보존

✅ 충족
- 테스트 · `should retain the viewer metrics labels and placeholder values` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:221`)
- 구현 · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:9` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:19` · `frontend/src/pages/StudioLiveAnalyticsPage.tsx:35`
- 근거 · 숫자 칸 7개 이름·기본값과 표 전체 머리글을 확인한다. 응답이 있는 행의 시청 지표 `-`는 테스트 121행에서 따로 확인한다. 기존 동작의 Red 통과 선언이 타당하다.

### AC 25 — 동영상 분석에서 조회 요청 없음

✅ 충족
- 테스트 · `should not fetch live analytics when querying video analytics` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:264`)
- 구현 · `frontend/src/pages/StudioVideoAnalyticsPage.tsx:19` · `frontend/src/pages/StudioAnalytics.tsx:85`
- 근거 · 동영상 분석이 마운트된 상태에서 조회 클릭을 비동기 act로 처리한 뒤 요청이 없고 표가 남음을 단언한다. 이 화면은 조회 콜백을 넘기지 않는다. 기존 동작의 Red 통과 선언과 일치한다.

### 요약

AC 25개 중 ✅ 23 / ⚠️ 2 / ❌ 0.

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] `StudioLiveAnalyticsPage` — should send no new live analytics request after a period edit settles without submitting
- [ ] [경계] `StudioLiveAnalyticsPage` — should allow querying with the start date one day after the minimum

### 가짜 테스트 목록

지목된 Red 기존 동작 5개에서 가짜 테스트를 발견하지 않았다. AC 19의 비동기 부재 단언은 부분 충족으로 분류했다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/ac-verifier.md`, `Get-Content -Raw .claude/harness.json`, `git log -4 --oneline`으로 검증 절차·시나리오 경로·Green 커밋 `76e5b92`를 확인했다.
2. `gh issue view 120 --json body --jq .body`와 본문 체크박스 필터로 AC 25개를 확인했다.
3. `rg -n`으로 시나리오·Java 및 Vitest 테스트·컨트롤러·서비스·매퍼·프론트 컴포넌트의 구현과 단언을 대조했다. 화면의 날짜 하한 직후와 편집 후 비동기 부재를 맡은 단언이 없었다.
4. `node C:/tdd-harness/scripts/check-scenarios.mjs 120 main...feat/channel/issue-120`에서 시나리오 29개와 테스트 29개, 불일치 0개를 확인했다.
5. `rg -n '^<testsuite|testcase name=' backend/build/test-results/test/TEST-com.livestream.broadcast.StudioLiveAnalyticsControllerTest$LiveAnalytics.xml`로 Green 기록의 17개 실행, 실패·스킵 0개 및 개별 테스트를 확인했다.
6. `rg -n 'MIGRATION_PROOF|Started Issue120BootProof|Successfully applied 1 migration|Tomcat started' backend/build/issue120-manual/boot.log`로 V17→V18 마이그레이션과 앱 시작을 확인했다.

변이 검사는 지정된 항목이 없었다.

---

## AC 검증 (재검증 2026-12-08)

> `harness:ac-verifier` 출력 원문. 기존 판정과 근거는 위 절에 보존했다.

### AC 19 — 기간을 편집한 뒤 조회 전 새 요청 없음

✅ 충족

- 테스트 · `should send no new live analytics request after a period edit settles without submitting` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:240`).
- 구현 · `AnalyticsHeader`에서 날짜 변경은 자체 상태만 바꾸고, 조회 버튼이 상위에 전달한다 (`frontend/src/pages/StudioAnalytics.tsx:68`, `:79`, `:85`). 실제 API 호출은 상위 조회 기간이 바뀌면 마이크로태스크에서 실행한다 (`frontend/src/pages/StudioLiveAnalyticsPage.tsx:86`, `:91`, `:101`).
- 근거 · 최초 응답이 화면에 표시된 뒤 시작일을 바꾼다. 비동기 `act` 안에서 마이크로태스크를 진행시키고 날짜가 반영됐는지와 최초 요청 1회만 남았는지를 확인한다. 편집 후 추가 요청을 마이크로태스크에 예약하는 회귀도 호출 횟수 단언이 잡는다.

### AC 21 — 종료일 기준 시작일 최소 날짜

✅ 충족

- 테스트 · `should allow querying with the start date one day after the minimum` (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:254`). 기존 테스트의 하한 직전 거절과 정확한 하한 승인도 확인했다 (`frontend/src/pages/StudioLiveAnalyticsPage.test.tsx:155`, `:168`).
- 구현 · 종료일에서 89일을 빼 시작일 하한을 정한다 (`frontend/src/pages/analyticsRange.ts:36`). 시작일 입력의 최소값과 조회 버튼에 같은 하한을 적용한다 (`frontend/src/pages/StudioAnalytics.tsx:20`, `:66`, `:85`).
- 근거 · 종료일이 2026-07-01이면 2026-04-02의 조회 버튼은 비활성화된다. 2026-04-03과 2026-04-04는 각각 조회를 눌러 선택한 날짜로 두 번째 API 요청이 도착하는지 확인한다.

### 요약

AC 25개 중 — ✅ 25 / ⚠️ 0 / ❌ 0. 이번 재검증의 두 항목 외 23개는 위 원문에 개별 근거가 있다. Green 커밋 이후 재검증 커밋까지 판정에 영향을 주는 운영 코드나 기존 단언의 변경이 없었다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

추가한 두 테스트는 화면 이벤트를 실행한 뒤 실제 API 경계의 호출 횟수 또는 날짜 인자를 단언한다. 가짜 테스트를 발견하지 않았다. 변이 검사는 지정된 항목이 없었다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/ac-verifier.md`, `Get-Content -Raw .claude/harness.json`으로 절차와 시나리오 경로를 확인했다.
2. `git show --format= fc0b9fe -- frontend/src/pages/StudioLiveAnalyticsPage.test.tsx`, `git diff --name-only 76e5b92..fc0b9fe`로 추가 테스트 2개와 운영 코드 변경 0건을 확인했다.
3. `gh issue view 120 --json body --jq .body`로 AC 원문을 다시 확인했다. `rg -n`으로 최초 판정과 새 단언, 날짜 계산 및 요청 경로를 대조했다.
4. `npm test -- StudioLiveAnalyticsPage.test.tsx`에서 14개 모두 통과했다.
5. `node C:/tdd-harness/scripts/check-scenarios.mjs 120 main...fc0b9fe`에서 시나리오와 테스트가 각각 31개였고 불일치는 0개였다.


---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-08). 검토 기준 커밋 `fc0b9fe`.

### 범위 대조

- ✅ 방송 채널·시작 시각 인덱스 V18 — `backend/src/main/resources/db/migration/V18__index_broadcast_channel_started.sql`
- ✅ 라이브 분석 GET 및 응답 — `StudioLiveAnalyticsController.java`, `StudioLiveAnalyticsService.java`, `LiveAnalyticsPeriod.java`, `LiveAnalyticsResponse.java`, `LiveAnalyticsBroadcast.java`
- ✅ 본인 채널의 기간별 방송·후원 SELECT — `BroadcastMapper.java`, `BroadcastMapper.xml`
- ✅ 라이브 분석 화면, 공용 헤더·표, 기간 상한, 조회 API 호출과 CSV — `StudioLiveAnalyticsPage.tsx`, `StudioAnalytics.tsx`, `analyticsRange.ts`, `api/liveAnalytics.ts`, `liveAnalyticsCsv.ts`
- ✅ 새 분석 테스트 두 파일 — `StudioLiveAnalyticsControllerTest.java`, `StudioLiveAnalyticsPage.test.tsx`

목록에 있으나 바뀌지 않음

- 해당 없음. 변경 제외로 지정된 동영상 분석 페이지, `SecurityConfig`, nginx와 시청 지표 경로의 운영 코드는 diff에 없다. 기존 테스트를 수정한 파일은 없다.

### 🔴 1 — 5자리 종료 연도에서 날짜 편집 중 예외

- 위치 — `frontend/src/pages/StudioAnalytics.tsx:23`, `:78`, `frontend/src/pages/analyticsRange.ts:40`
- 상황 — 종료일 키보드 입력으로 `10000-01-01`을 입력하면 날짜 필드는 5자리 연도 문자열을 제공할 수 있다. 최대값 초과 상태에서도 날짜 필드에 값이 남는다. 종료일을 처리하는 핸들러가 범위 검사 전에 `analyticsStartMin`을 호출하고, `Invalid Date`의 `toISOString()`에서 `RangeError`가 나온다.
- 근거 — 저장소의 jsdom에서 해당 날짜 입력값, `rangeOverflow: true`, `RangeError: Invalid time value`를 확인했다. 종료일 형식을 날짜 계산 전에 검사하고 직전의 유효한 기간을 유지하면 입력을 고칠 수 있다.

- [ ] [예외] `StudioLiveAnalyticsPage` — should preserve the last valid period when a five-digit end year is entered

### 🔴 2 — 연도를 넘는 기간에서 5자리 시작 연도가 문자열 범위 검사를 통과

- 위치 — `frontend/src/pages/StudioAnalytics.tsx:20`, `:21`, `:68`, `:85`, `backend/src/main/java/com/livestream/broadcast/LiveAnalyticsPeriod.java:28`
- 상황 — 종료일을 `2026-01-31`로 고르면 하한은 `2025-11-03`이다. 시작일에 `20250-12-01`을 입력한 경우 문자열 비교 결과는 두 날짜 사이로 나온다. 조회를 누르면 5자리 연도를 그대로 전송해 API가 `400 INVALID_INPUT`을 반환한다.
- 근거 — 기존 조회 버튼은 `input`의 `rangeOverflow`를 확인하지 않으며, `invalidRange`의 사전식 비교는 두 날짜 모두 고정 너비일 때만 시간 순서와 같다. 시작일과 종료일 모두 API의 고정 너비 형식을 확인한 뒤 범위를 비교하면 된다.

- [ ] [예외] `StudioLiveAnalyticsPage` — should not request a five-digit start year even when its text sorts inside a cross-year range

### 요약

🔴 2 / 🟡 0 / ⚪ 0 · 범위 ❌ 0. 일반 날짜에서는 브라우저와 서버가 같은 기간 상한을 적용한다. SELECT가 인증된 회원의 채널을 한 번에 읽고 ISO 시각·수치만 CSV에 기록하는 흐름을 확인했다. 이전 조회 응답은 다음 조회 효과의 정리에서 취소되고, 콜백도 취소 상태를 검사한다.

### 판단하지 않은 것

- 기존 인증·약관 구현, 의존성 보안, 실제 브라우저 렌더링은 독립 코드 리뷰의 대상 밖이다. 시나리오 테스트 스위트는 다시 실행하지 않았다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/code-reviewer.md`, `Get-Content -Raw .claude/harness.json`으로 절차와 경로를 확인했다.
2. `git diff --stat main...feat/channel/issue-120`, `git diff --diff-filter=M --name-only main...feat/channel/issue-120`, `git diff main...feat/channel/issue-120 --name-status`로 저장 구조와 기존 코드·테스트의 변경을 대조했다.
3. `git diff main...feat/channel/issue-120 -- backend/src/main`과 변경된 프론트 운영 파일의 diff를 읽고 `Get-Content`로 이슈 본문, PRD·컨벤션, 시나리오 위험을 확인했다.
4. `rg -n`으로 입력 이벤트, 날짜 계산, 요청 취소, 다운로드, SQL과 컨트롤러 경로의 위치를 확인했다.
5. `node -e`로 저장소 jsdom의 5자리 날짜 필드 값과 JavaScript 날짜 변환 오류를 확인했다. 별도 `node -e`로 연도를 넘는 기간의 문자열 비교가 잘못된 시작일을 통과시키는 것을 확인했다.

### 결함 처리

- 1번 고침. 종료일을 계산하기 전에 날짜 필드의 네 자리 연도 형태를 확인한다. 기존 기간과 조회에 쓰는 날짜가 보존되고 화면 예외가 생기지 않는지 검증했다.
- 2번 고침. 시작일에도 같은 검사를 적용한다. 연도를 넘는 구간에서 5자리 시작 연도가 API 요청으로 보내지지 않는지 검증했다.

## 구조 점검

코드 리뷰에서 별도 구조 수정 제안은 없었다. 현재 범위의 공용 헤더·표, 단일 조회와 응답 집계를 유지했다. 날짜 하한을 의도적으로 하루 바꾸었을 때 테스트가 `2026-04-03` 대신 `2026-04-04`를 받았다는 단언으로 실패했고 파일은 원상복구했다.

## 보안 점검

- 즉시 수정 필요 0건, 권장 수정 0건. Java 컴파일과 TypeScript 타입 검사 통과. `npm audit`에서 보고한 취약점 0건.
- 새 경로는 기존 스튜디오 권한·약관 인터셉터를 거친다. 날짜 입력은 백엔드에서 검증하고, 인증된 회원 id와 기간을 SQL 파라미터로 바인딩한다.
- 변경 부분에 비밀값, 클라이언트 공개 환경변수, 개인정보 로그, `.env` 변경이 없음을 확인했다. CSV에 기록하는 값은 서버 시각·수와 고정 문구다.

### 전체 검증 결과

- 백엔드 `gradlew build`에서 953개 테스트를 실행했다. 실패 2개, 건너뜀 0개였다. #120 테스트 17개에는 실패가 없었다.
- `NginxBroadcastListCacheTest.java:132`는 만료 후 `EXPIRED`를 기대했으나 `HIT`를 받았다. `NginxChannelCacheTest.java:220`은 새 응답 본문을 기대했으나 같은 본문을 받았다.
- 두 클래스만 별도로 한 번 재실행해 20개 중 19개가 통과했다. 채널 캐시 테스트는 통과했고 방송 목록 캐시 만료 테스트는 다시 `expected: "EXPIRED" but was: "HIT"`로 실패했다.
- 두 실패 클래스는 가짜 Spring 응답을 주는 nginx 컨테이너를 사용한다. 두 클래스와 nginx 설정·Dockerfile은 `main`과 동일하다. 전체 검증이 실패해 PR 단계로 넘길 수 없다.
- 프런트 린트·빌드와 Vitest 전체 368개, 저장소 perf lint는 통과했다. Playwright 설정이 없어 E2E는 실행하지 않았다.
