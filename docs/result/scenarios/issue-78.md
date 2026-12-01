# 이슈 #78 — 수익 관리에서 적립 포인트와 받은 후원 내역을 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/78
> PRD: `docs/result/prd/donation.md`
> 상태: 시나리오 승인

## 시그니처

PRD D3·D4에 따라 요청한 스트리머의 EARN 계정 잔액을 한 행에서 읽는다. 아직 EARN 계정이 없으면 적립은 0이다. 화면의 적립 포인트는 전 기간 잔액이며 연·월 선택은 내역에만 적용한다.

- `StudioRevenueController.earnings(LoginMember): EarningsResponse` → `GET /api/studio/earnings`, `{earnedPoints: long}`
- `StudioRevenueController.donations(LoginMember, int year, int month, Long beforeId): HistoryPage<ReceivedDonationItem>` → `GET /api/studio/donations`, `{items: [{id, donatedAt, donorNickname, amount, message}], hasMore}`. 일시는 UTC 오프셋을 포함하고 메시지가 없으면 null이다.
- `StudioRevenueService.earnings(long memberId): EarningsResponse`, `StudioRevenueService.donations(long memberId, HistoryPeriod): HistoryPage<ReceivedDonationItem>`
- `PointMapper.findEarnBalance(long memberId): Optional<Long>`, `DonationMapper.findReceived(long channelId, HistoryPeriod): List<ReceivedDonationItem>`
- `StudioDonationsPage()`는 `/studio/revenue/donations`에서 기존 StudioLayout 아래에 표시한다. `fetchStudioEarnings(signal?): Promise<EarningsResponse>`, `fetchReceivedDonations(period: HistoryMonth, beforeId?, signal?): Promise<HistoryPage<ReceivedDonationItem>>`는 기존 API 클라이언트와 #77의 연·월 및 커서 형식을 쓴다.

기존 스튜디오 약관 인터셉터를 탄다. 스튜디오에는 개발 편의상 운영자도 들어올 수 있다. 이슈의 두 조회 API는 스트리머 역할로 제한한다. 비로그인 401, 스트리머 역할이 없으면 403, 약관 미동의 403은 기존 에러 형식이다. 채널이 없는 스트리머의 내역은 기존 스튜디오 채널 조회와 같은 404 `CHANNEL_NOT_FOUND`를 반환한다. 연·월 및 커서 검증은 #77의 `HistoryPeriod`와 같은 400 `INVALID_INPUT`을 쓴다.

채널 ID는 로그인 회원의 채널에서 찾는다. V12의 `idx_donation_channel`과 #77의 `historyWindow`를 사용한다. 페이지는 한국 시간 월 범위에서 시각과 ID의 내림차순으로 정렬하며 마지막 ID의 시간과 ID를 기준으로 이어 간다. 커서도 같은 채널과 월에 속해야 한다.

## 테스트 시나리오

- [x] [정상] `earnings` — should return 600 earned points after receiving 100, 200 and 300 points
- [x] [경계] `earnings` — should return zero before the first donation even when the streamer has hold points
- [x] [정상] `donations` — should show three received donations in latest order with their dates, nicknames, amounts and messages
- [x] [정상] `donations` — should keep the donor nickname from the donation after a nickname change
- [x] [정상] `donations` — should list only donations received by the authenticated streamer's channel
- [x] [경계] `donations` — should keep the second before Korean midnight in November and the next two seconds in December
- [x] [경계] `donations` — should return all nineteen donations without another page
- [x] [경계] `donations` — should return all twenty donations without another page
- [x] [경계] `donations` — should page twenty-one same-time donations by their descending IDs
- [x] [예외] `donations` — should return an empty page when the cursor belongs to another channel
- [x] [예외] `donations` — should reject an invalid month with bad request
- [x] [예외] `StudioRevenueController` — should forbid a signed-in member from reading either studio revenue endpoint
- [x] [예외] `StudioRevenueController` — should forbid an operator from reading either studio revenue endpoint even after agreeing to studio terms
- [x] [예외] `StudioRevenueController` — should forbid a streamer who has not agreed to studio terms from reading either studio revenue endpoint
- [x] [정상] `StudioDonationsPage` — should open donation history from revenue management and show earned points and received donation fields
- [x] [경계] `StudioDonationsPage` — should open on the current Korean month across the UTC year boundary
- [x] [정상] `StudioDonationsPage` — should append the next page using the last row and start a new list when the month changes

## 기존 구현으로 이미 동작하는 시나리오

`should forbid a signed-in member from reading either studio revenue endpoint` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`에서 기존 스튜디오 역할 제한을 적용한다.

`should forbid a streamer who has not agreed to studio terms from reading either studio revenue endpoint` — `backend/src/main/java/com/livestream/channel/StudioTermsWebConfig.java:22`의 기존 경로 패턴과 `backend/src/main/java/com/livestream/channel/StudioTermsInterceptor.java:29`의 약관 검사가 적용된다.

## 인수 조건 대조

| 인수 조건 | 확인 방법 | 근거 |
| --- | --- | --- |
| 1. 100·200·300을 받아 적립 600 | 테스트 | 후원 서비스를 세 번 호출한 뒤 적립 API에서 600을 읽는다. HOLD만 있는 첫 후원 전 상태는 0을 확인한다. 뺀 경계: 599·601은 지급 상한이나 분기 기준이 아닌 예시 결과다. |
| 2. 그 달의 최근순 3건과 각 필드 | 테스트 | 세 행과 값 전체를 확인하고 한국 시간 월 경계 직전·정각·직후를 확인한다. 뺀 경계: 2·4건은 예시 개수이고 페이지 분기 경계는 19·20·21건에서 확인한다. |
| 3. 변경 전 닉네임 | 테스트 | 후원 서비스를 호출한 뒤 회원 닉네임을 변경하고 저장된 후원 당시 닉네임을 읽는다. |
| 4. 다른 채널 제외 | 테스트 | 같은 시각 다른 채널의 행을 섞고, 다른 채널의 커서도 확인한다. |
| 5. 비스트리머에게 두 API 403 | 테스트 | 회원과 약관에 동의한 운영자의 403, 스트리머의 약관 미동의 403을 확인한다. 스트리머의 성공 경로는 각 조회 테스트가 확인한다. |
| 6. 21건은 20+1로 읽는다 | 테스트 | 19·20·21건에서 페이지 길이와 hasMore를 확인한다. 시각이 같은 21건에서 ID 순서와 다음 묶음이 겹치지 않는지 확인한다. |
| 7. 사이드바에서 적립과 받은 후원 표를 연다 | 테스트 | 실제 스튜디오 라우트와 사이드바를 타고 잔액과 표 필드를 확인한다. 한국 시간 새해 기본 월과 더 보기·월 전환을 확인한다. |
| 구현 조건. 채널별 복합 색인 실행 계획 | 측정 기록 | 격리 Oracle의 `## 색인 측정`에 대조 계획·시간·버퍼를 기록한다. 10만 행에서 동일 SQL의 기존 색인 적용 전후를 비교한다. 환경별 계획 변화는 테스트 단언에 고정하지 않는다. |

## Red 기록

### 기존 구현으로 통과

- `should forbid a signed-in member from reading either studio revenue endpoint` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:63`
- `should forbid a streamer who has not agreed to studio terms from reading either studio revenue endpoint` — `backend/src/main/java/com/livestream/channel/StudioTermsWebConfig.java:22`과 `backend/src/main/java/com/livestream/channel/StudioTermsInterceptor.java:29`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

- 처음 백엔드 테스트 컴파일에서 후원 결과 접근자를 `id()`에서 기존 `donationId()`로 바로잡았다.
- 닉네임 변경 검증용 값이 Oracle의 `VARCHAR2(12 CHAR)`를 넘겨 `ORA-12899`가 났다. 스키마 범위 안에서 다른 닉네임으로 변경하도록 고쳤다.
- 백엔드 통합 테스트는 격리 Oracle을 사용하므로 파일 단위로 실행했다. 구현이 비어 있는 진입점에서 `UnsupportedOperationException: not implemented`를 확인했다.
- 화면 테스트 3개는 후원 내역 링크, 연도 선택, 후원자 셀이 없는 상태에서 각각 실패했다.

백엔드 전체 실행은 758개 중 #78의 12개만 스텁에서 실패했다. 선언한 두 인가 시나리오는 기존 검사로 통과했다. 프론트 전체 실행은 254개 중 #78의 3개만 실패했다.

## 색인 측정

격리된 Oracle Free 23.26.4에 V1~V13을 적용할 때 V12의 `idx_donation_channel` 정의만 제외했다. #77과 동일한 합성 후원 10만 행과 채널 40개를 준비하고 통계를 갱신했다. 채널 1의 2026년 11월 내역(한국 시간 기준, UTC 10월 31일 15:00 이상·11월 30일 15:00 미만)을 21행씩 읽었다. 다음 페이지에는 `beforeId=1781`을 사용했다.

첫 실행을 제외하고 동일 SQL을 5회 실행해 `V$SQL.ELAPSED_TIME` 차이의 중앙값을 비교했다. `DBMS_XPLAN.DISPLAY_CURSOR`의 `ALLSTATS LAST +PREDICATE`로 실제 실행 계획을 확인했다.

| 조회 | 색인 적용 전 → 후 | 중앙값 | 논리 읽기 | 스캔 작업 | 실행 계획 해시 |
| --- | --- | --- | --- | --- | --- |
| 첫 페이지 | `TABLE ACCESS FULL` + `SORT ORDER BY STOPKEY` → `IDX_DONATION_CHANNEL INDEX RANGE SCAN DESCENDING` | 2.861 → 0.151 ms | 821 → 5 buffers | 테이블 100,000행(필터 통과 800행) → 색인 엔트리 21개 | 668238359 → 3467026147 |
| 다음 페이지 | `TABLE ACCESS FULL` + `SORT ORDER BY STOPKEY` → `IDX_DONATION_CHANNEL INDEX RANGE SCAN DESCENDING` | 2.736 → 0.186 ms | 824 → 8 buffers | 테이블 100,000행(필터 통과 780행) → 색인 엔트리 21개 | 1553022892 → 1240506864 |

호스트 포트나 공유 볼륨 연결 없이 임시 컨테이너 `livestream-issue78-bench`를 띄웠다. `docker cp backend/build/issue78-bench livestream-issue78-bench:/tmp/issue78-bench`로 SQL 파일을 보낸 뒤 아래 호출로 `prepare.sql`, `measure.sql`, `add-existing-index.sql`, `measure.sql` 순서로 실행했다. 적용 후 측정에는 V12의 기존 색인 정의를 사용했다.

```powershell
docker exec livestream-issue78-bench sqlplus -s '/ as sysdba' '@/tmp/issue78-bench/measure.sql'
```

원본 계획은 로컬 `backend/build/issue78-bench/baseline.log`와 `indexed.log`에 저장했다. 측정 컨테이너는 사용 후 정리했다.
