# 이슈 #77 — 내 포인트에서 사용 내역과 충전 내역을 달별로 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/77
> PRD: `docs/result/prd/donation.md`
> 상태: 시나리오 승인

## 시그니처

PRD D3과 작은 결정의 원장·후원 기록을 읽는다. V10의 계정, V12의 후원자·채널 복합 색인을 사용한다. Oracle 컨테이너가 `SYSTIMESTAMP`로 생성한 UTC `TIMESTAMP`를 전제로 한국 시간 월의 시작과 다음 달 시작을 UTC로 변환한다.

```java
HistoryPage<ChargeHistoryItem> PointHistoryController.charges(LoginMember member, int year, int month, Long beforeId);
HistoryPage<DonationHistoryItem> PointHistoryController.donations(LoginMember member, int year, int month, Long beforeId);
record ChargeHistoryItem(long id, OffsetDateTime chargedAt, long amount, long balanceAfter) {}
record DonationHistoryItem(long id, OffsetDateTime donatedAt, long amount, long channelId, String channelName, String message) {}
record HistoryPage<T>(List<T> items, boolean hasMore) {}
record HistoryPeriod(LocalDateTime startAt, LocalDateTime endAt, Long beforeId) {}
Optional<Long> PointMapper.findHoldAccountId(long memberId);
List<ChargeHistoryItem> PointMapper.findCharges(long accountId, HistoryPeriod period);
List<DonationHistoryItem> DonationMapper.findSent(long memberId, HistoryPeriod period);
```

`GET /api/me/points/charges`와 `GET /api/me/points/donations`의 회원 ID는 인증 세션에서 가져온다. 잘못된 월 범위 또는 0 이하의 커서는 기존 `400 INVALID_INPUT`으로 돌려준다. 비로그인은 `401`이다. 커서는 같은 회원·내역·월의 마지막 행 ID를 사용한다. 그 범위에서 커서를 찾을 수 없으면 빈 페이지를 반환한다. 같은 시각에 여러 행이 있으면 ID 내림차순으로 순서를 고정한다. 커서에 해당하는 행의 시각과 ID를 기준으로 다음 페이지를 자른다. 이 순서를 쓰면 ID와 시각이 일치하지 않아도 같은 행이 반복되거나 빠지지 않는다.

```typescript
fetchChargeHistory(period: HistoryMonth, beforeId?: number, signal?: AbortSignal): Promise<HistoryPage<ChargeHistoryItem>>;
fetchDonationHistory(period: HistoryMonth, beforeId?: number, signal?: AbortSignal): Promise<HistoryPage<DonationHistoryItem>>;
```

`MyPointsPage`에는 새 Props가 없다. 연도 선택은 한국 시간 올해·작년으로 고정한다. 공통 월 범위와 페이지 응답, 후원 읽기 SQL의 공통 월·커서·정렬을 #78에서 쓸 수 있게 둔다.

충전 조회는 인증 회원의 보유 계정 ID를 유니크 색인으로 먼저 찾는다. 원장에는 계정 ID를 직접 바인딩해야 Oracle이 복합 색인으로 날짜 범위를 읽었다.

## 테스트 시나리오

### 정상

- [x] [정상] `charges` — should return only November charges with amounts and resulting balances in latest order
- [x] [정상] `charges` — should return only the authenticated member's charges from mixed accounts
- [x] [정상] `donations` — should return only sent donations with destination channels and messages for a streamer
- [x] [정상] `donations` — should return only the selected month and preserve an absent message
- [x] [정상] `MyPointsPage` — should show charge rows for the newly chosen month
- [x] [정상] `MyPointsPage` — should show sent donation details for the newly chosen year
- [x] [정상] `MyPointsPage` — should append the next twenty rows and hide load more after the last page
- [x] [정상] `MyPointsPage` — should refresh charge history after a successful charge

### 경계

- [x] [경계] `charges` — should place the second before December at the end of November in Korea
- [x] [경계] `charges` — should place Korean midnight and the next second only in December
- [x] [경계] `charges` — should return no more pages when there are nineteen charges
- [x] [경계] `charges` — should return no more pages when there are exactly twenty charges
- [x] [경계] `charges` — should return twenty of twenty-one charges and the last charge on the next page
- [x] [경계] `charges` — should continue from the saved cursor after a new charge arrives above it
- [x] [경계] `charges` — should page by timestamp and ID when insertion order differs from history order
- [x] [경계] `donations` — should resume after the last ID when twenty-one donations share the same timestamp
- [x] [경계] `MyPointsPage` — should show the charge empty message for an empty selected month
- [x] [경계] `MyPointsPage` — should show the usage empty message for an empty selected year and month
- [x] [경계] `MyPointsPage` — should start with the first page again when returning to a previously loaded month

### 예외

- [x] [예외] `charges` — should ignore a cursor that belongs to another member
- [x] [예외] `charges` — should return bad request for a month outside the calendar
- [x] [예외] `donations` — should require a signed-in member to read donation history
- [x] [예외] `MyPointsPage` — should show a fetch error instead of the empty message when history fails to load

## 기존 구현으로 이미 동작하는 시나리오

없음

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 11월 충전 3건과 충전 후 잔액 | 테스트 | `only November charges`에서 10월 1건을 배제하고 11월 3건의 정확한 순서·시각·두 금액을 확인. 뺀 경계는 2건·4건 고정 표본. 3건은 월과 항목을 설명하는 예시며 개수 제한 경계는 AC 3이 검증한다. |
| 2. 한국 자정의 월 분리 | 테스트 | `the second before December`, `Korean midnight and the next second`. 월 끝 직전, 자정과 자정 이후를 두 요청 사이에서 확인한다. |
| 3. 20개와 다음 페이지 | 테스트 | `nineteen charges`, `exactly twenty charges`, `twenty of twenty-one charges`에서 19·20·21건, 커서 이후 1건 및 `hasMore`를 확인한다. 동일한 시각과 역순 ID도 확인한다. |
| 4. 새 충전 뒤 이어 읽기 | 테스트 | `continue from the saved cursor`. 첫 요청 후 새 행을 넣고 두 페이지 ID가 기존 월 내역과 일치하는지 확인한다. |
| 5. 회원별 조회 | 테스트 | `authenticated member's charges`에서 다른 회원·적립·사용 행 제외, `cursor that belongs to another member`에서 다른 회원 커서 배제, 비로그인 조회 차단을 확인한다. |
| 6. 보낸 후원만 조회 | 테스트 | `only sent donations`에서 받은 후원을 제외하고 채널 ID·이름·메시지·금액·시각을 확인한다. 후원 월 필터와 빈 메시지도 검증한다. |
| 7. 원장 10만 줄 전후 실측 | PR 본문 | `## 색인 측정`의 격리 Oracle 실행 계획과 실측 시간을 PR 본문에 옮긴다. 계획/시간은 실행 환경에 따라 달라지므로 단언으로 고정하지 않는다. |
| 8. 연·월 변경 및 빈 상태 | 테스트 | `newly chosen month`, `newly chosen year`에서 선택 변경 후 표를 확인하고 `empty selected month`와 `empty selected year and month`에서 각 빈 상태를 확인한다. 실패와 빈 응답을 구분한다. |
| 9. 다음 내역 20개 이어 붙이기 | 테스트 | `append the next twenty rows`에서 20→40건과 커서 및 끝 버튼을 확인한다. 뺀 경계는 19·21건 전체 표 렌더링. 서버의 19·20·21건 경계는 AC 3, 화면의 추가 없음/있음은 AC 8과 9의 버튼 상태가 검증한다. |

**커버리지** AC 9개 / 시나리오 23개 / 미커버 0개 / PR 본문 확인 1개

## Red 기록

- 새 화면 테스트 8개가 내역 요청·행·더 보기·오류 표시가 없어 실패했다.
- 새 백엔드 테스트 15개를 실행했다. 충전 GET은 405, 후원 GET은 404여서 실패했다. 첫 실행에서 빈 메시지 fixture 2건은 Oracle JDBC가 NULL 매개변수 타입을 추론하다 실패해 테스트 준비의 `VARCHAR` 바인딩을 명시했다.
- 백엔드 전체 Red 744개 중 16개가 실패했다. 새 테스트 15개와 함께 기존 `ChatWebSocketIntegrationTest`의 봇 잠금 만료 테스트도 한 번 실패했다. 당시 새 조회 코드는 빌드에 없었다.

## 변이 확인

- 충전 SQL의 월 종료 조건과 커서 계정 조건을 빼자 한국 시간 월 경계 2개와 다른 회원 커서 차단 1개가 실패했다. 두 조건을 복구했다.
- 화면의 다음 페이지 커서를 제거하자 더 보기와 재선택 테스트 2개가 실패했다. 커서를 복구한 뒤 화면 집중 테스트 16개가 통과했다.

## Green 기록

- 백엔드 전체 744개, 프런트엔드 전체 251개가 통과했다. 새 테스트는 API·Oracle 통합 15개와 화면 8개다.
- 프런트엔드 린트와 프로덕션 빌드가 통과했다. 빌드에서 Vite의 번들 크기 경고가 나왔다.

## 색인 측정

별도 Oracle Free 23.26.4 컨테이너에 기존 마이그레이션을 적용했다. V10·V12의 대상 색인 두 개만 초기 DDL에서 제외하고, 색인 없이 측정한 뒤 각각 추가했다. 원장과 후원 각 10만 행, 보유 계정 200개, 채널 40개를 넣고 통계를 갱신했다. 보유 계정 ID와 후원자 회원 ID는 1이며 2026년 11월 한국 시간의 첫 페이지 21행을 매번 가져왔다. 같은 쿼리의 첫 실행을 제외하고 다섯 번 실행한 `V$SQL.ELAPSED_TIME` 차이의 중앙값이다. HTTP와 보유 계정 ID 확인 시간은 포함하지 않았다. 실제 실행 계획은 `DBMS_XPLAN.DISPLAY_CURSOR`의 `ALLSTATS LAST`로 확인했다.

| 쿼리 | 색인 추가 전 → 후 | 중앙값 | 논리 읽기 | 스캔 작업 |
| --- | --- | --- | --- | --- |
| 월별 충전 | `POINT_LEDGER TABLE ACCESS FULL` 및 `SORT ORDER BY STOPKEY` → `IDX_POINT_LEDGER_ACCOUNT INDEX RANGE SCAN DESCENDING` | 2.572 → 0.199 ms | 625 → 32 buffers | 전체 100,000행(필터 통과 130행) → 색인 엔트리 28개 |
| 월별 보낸 후원 | `DONATION TABLE ACCESS FULL` 및 `SORT ORDER BY STOPKEY` → `IDX_DONATION_DONOR INDEX RANGE SCAN DESCENDING` | 2.961 → 0.254 ms | 823 → 51 buffers | 전체 100,000행(필터 통과 173행) → 색인 엔트리 21개 |

실행 계획 해시는 충전 1559077480 → 3848329469, 후원 1896898510 → 3277538381이다. Oracle에서 저장 시각과 세션·DB 시간대가 UTC임을 확인했다. #78의 받은 후원 조회는 V12의 채널 복합 색인과 `HistoryPeriod`, `HistoryPage`, `DonationMapper.xml`의 `historyWindow`를 쓸 수 있다.
