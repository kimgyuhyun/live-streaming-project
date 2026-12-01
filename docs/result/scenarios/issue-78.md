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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01).

### AC 1 — 100·200·300포인트를 받은 스트리머의 적립 포인트는 600이다

✅ 충족
- 테스트: `returnsAccumulatedEarnings`, `returnsZeroWhenOnlyHoldAccountExists` (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:57`, `:73`).
- 구현: `StudioRevenueController.earnings`는 인증 주체 ID를 전달하고, 서비스는 해당 회원의 EARN 잔액을 읽는다. 계정 부재는 0으로 처리한다 (`backend/src/main/java/com/livestream/donation/StudioRevenueController.java:20`, `backend/src/main/java/com/livestream/donation/StudioRevenueService.java:21`, `backend/src/main/resources/mapper/donation/PointMapper.xml:5`, `:13`).
- 근거: 실제 후원 서비스로 같은 채널에 서로 다른 세 달의 100·200·300을 지급하고, 다른 채널에도 700을 지급한다. MockMvc가 응답 전체를 엄격히 비교한다. 599·601은 분기 경계가 아니며 적립 계정이 생기기 전의 0과 보유 계정의 분리는 별도로 확인한다.
- 변이: Green 커밋의 격리 복제본에서 적립 응답을 0으로 고정했다. Oracle 통합 테스트 1개가 `earnedPoints Expected: 600, got: 0` 단언으로 실패했다. 원래 소스를 복원하고 원본과 해시가 같은지 확인했다.

### AC 2 — 선택한 달의 후원 3건을 최근순으로 돌려주고 닉네임·포인트·메시지를 포함한다

✅ 충족
- 테스트: `returnsNovemberRowsWithAllFields`, `usesKoreanMonthBoundary` (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:88`, `:138`).
- 구현: `findReceived`는 후원 당시 닉네임·포인트·메시지와 UTC 시각·ID를 읽고, `historyWindow`는 시각과 ID를 내림차순으로 맞춘다. `HistoryPeriod`는 한국 시간 월의 시작과 끝을 UTC로 변환한다 (`backend/src/main/resources/mapper/donation/DonationMapper.xml:13`, `:37`, `backend/src/main/java/com/livestream/donation/HistoryPeriod.java:18`).
- 근거: ID 생성 순서와 시간 순서를 다르게 준비하고, 배열 순서와 모든 필드 및 빈 메시지의 null을 엄격히 비교한다. 한국 시간 월 변경 1초 전·정각·1초 후를 두 달 응답에서 각각 확인한다. 예시에서 3건 전후로 별도 동작하는 규칙은 없으며 묶음의 19·20·21건 경계는 AC 6이 확인한다.

### AC 3 — 닉네임을 바꿔도 후원 당시의 닉네임을 표시한다

✅ 충족
- 테스트: `preservesNicknameSnapshot` (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:110`).
- 구현: 후원 생성 시 읽은 닉네임을 후원 행에 저장하고, 조회는 그 행의 `d.donor_nickname`을 사용한다 (`backend/src/main/java/com/livestream/donation/DonationService.java:67`, `backend/src/main/resources/mapper/donation/DonationMapper.xml:6`, `:38`).
- 근거: 후원 이후에 회원 행의 닉네임을 다른 값으로 갱신한 뒤, 실제 조회에서 변경 전 닉네임을 확인한다.

### AC 4 — 다른 채널이 받은 후원은 내 채널의 목록에 포함되지 않는다

✅ 충족
- 테스트: `excludesOtherChannelsAndSentDonations`, `rejectsAnotherChannelsCursor` (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:123`, `:177`).
- 구현: 컨트롤러는 인증 주체에게서 회원 ID를 얻고, 서비스는 해당 회원의 채널 ID를 조회한다. 매퍼는 그 채널의 행만 읽으며 커서에도 같은 채널을 요구한다 (`backend/src/main/java/com/livestream/donation/StudioRevenueController.java:25`, `backend/src/main/java/com/livestream/donation/StudioRevenueService.java:25`, `backend/src/main/resources/mapper/donation/DonationMapper.xml:41`).
- 근거: 같은 시각 내 채널이 받은 후원, 타 채널이 받은 후원, 내가 보낸 후원을 함께 넣고 결과의 ID 전체를 비교한다. 다른 채널의 ID를 커서로 보내면 빈 페이지와 `hasMore: false`를 확인한다.

### AC 5 — 스트리머 역할이 없는 회원이 두 API를 호출하면 403이다

✅ 충족
- 테스트: `forbidsMembers`, `forbidsOperators`, `requiresAgreedTerms` (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:200`, `:206`, `:216`).
- 구현: 두 경로의 STREAMER 인가 규칙이 일반 스튜디오 규칙에 앞선다. 기존 약관 인터셉터도 두 경로에 적용된다 (`backend/src/main/java/com/livestream/common/security/SecurityConfig.java:62`, `backend/src/main/java/com/livestream/channel/StudioTermsWebConfig.java:22`, `backend/src/main/java/com/livestream/channel/StudioTermsInterceptor.java:29`).
- 근거: 세 테스트는 공통 헬퍼로 양쪽 경로에서 각각 403과 에러 코드를 검사한다 (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:246`). 회원과 약관에 동의한 운영자는 `FORBIDDEN`, 약관 미동의 스트리머는 `STUDIO_TERMS_NOT_AGREED`를 받는다. Red에서 먼저 통과한 회원과 미동의 시나리오도 두 API와 코드까지 실제로 단언한다.

### AC 6 — 한 달 21건에서 첫 묶음은 20건과 hasMore true, 다음 묶음은 1건이다

✅ 충족
- 테스트: `returnsNineteen`, `returnsTwenty`, `breaksTiesAcrossPages` (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:152`, `:159`, `:166`).
- 구현: `historyWindow`는 커서의 시각 및 ID보다 이전인 행을 순서대로 최대 21건 읽는다. `HistoryPage.from`은 20건까지 반환하며 21번째 행 여부로 `hasMore`를 정한다 (`backend/src/main/resources/mapper/donation/DonationMapper.xml:15`, `backend/src/main/java/com/livestream/donation/HistoryPage.java:7`).
- 근거: 19건과 정확히 20건은 다음 묶음이 없다. 동일 시각 21건에서는 순서가 정해진 20건을 읽고 그 묶음의 마지막 ID를 커서로 보내 나머지 1건을 확인한다. 각 요청에서 ID 배열과 `hasMore`를 함께 단언한다.

### AC 7 — 수익 관리를 펼쳐 후원 내역으로 이동하면 적립 포인트와 받은 후원 표가 보인다

✅ 충족
- 테스트: `should open donation history from revenue management and show earned points and received donation fields`, 한국 시간 월 선택 및 이어 보기 시나리오 (`frontend/src/pages/StudioDonationsPage.test.tsx:64`, `:85`, `:96`).
- 구현: 메뉴가 `/studio/revenue/donations`에 연결되고, 실제 라우터가 약관 확인 후 잔액 카드와 후원 표를 렌더링한다 (`frontend/src/components/StudioSidebar.tsx:52`, `frontend/src/router.tsx:69`, `frontend/src/layouts/StudioLayout.tsx:53`, `frontend/src/pages/StudioDonationsPage.tsx:49`, `:61`).
- 근거: 네트워크 응답을 대역으로 제공하고 실제 메뉴 버튼과 링크를 클릭한다. 렌더링된 잔액 형식과 표의 한국 시각·닉네임·포인트·메시지 셀을 비교한다. 다른 달로 바꿀 때 기존 행을 지우고 잔액 표시를 유지하는 것도 확인한다.

### 구현 조건 — 기존 채널 복합 색인의 전후 실행 계획

✅ 충족
- 근거: `## 색인 측정`의 Oracle 격리 실행에서 후원 100,000행과 채널 40개를 확인했다. 기존 V12 색인 적용 전 두 요청 모두 `TABLE ACCESS FULL`과 `SORT ORDER BY STOPKEY`가 있었고, 적용 후 `IDX_DONATION_CHANNEL INDEX RANGE SCAN DESCENDING`을 사용했다. 첫 조회 2.861 → 0.151ms와 논리 읽기 821 → 5, 다음 조회 2.736 → 0.186ms와 논리 읽기 824 → 8을 원본 로그에서 확인했다. 실행 간 누적 시간 차이의 중앙값이 기록과 일치한다.
- 구현: 측정 SQL의 필드·채널 조건·월 경계·커서 조건·정렬과 조회 SQL이 일치한다. V12가 채널 색인을 제공하며 `main...HEAD`에 마이그레이션 변경이 없다 (`backend/src/main/resources/db/migration/V12__create_donation.sql:23`, `backend/src/main/resources/mapper/donation/DonationMapper.xml:37`).

### 요약

AC 7개 중 — ✅ 7 / ⚠️ 0 / ❌ 0. 색인 측정 조건도 충족한다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md`, `Get-Content .claude/harness.json`, `git status --short --branch`로 검증 절차와 브랜치를 확인했다.
2. `gh issue view 78 --json number,title,url,body`, `git rev-parse --short HEAD`, `git ls-files backend`, `rg`로 인수 조건 7개와 Green 커밋 `b87312f`, 시나리오 목록을 확인했다.
3. `git archive --format=zip --output=<복제본>/green.zip b87312f backend`, `Expand-Archive`로 `backend/build/issue78-ac-verify`에 소스를 복제하고 복제본의 적립 응답만 0으로 바꿨다.
4. 복제본에서 JDK 21의 `gradlew.bat test --tests 'com.livestream.donation.StudioRevenueIntegrationTest*returnsAccumulatedEarnings'`를 실행했다. Gradle이 기존 nginx 설정 파일을 입력으로 요구해 첫 실행은 테스트 전에 멈췄다.
5. `rg -n 'inputs|file\(' backend/build.gradle.kts`, `git archive`의 `infra` 경로와 `Expand-Archive`로 그 입력을 동일 커밋의 복제본에 추가했다. `rg`로 컨트롤러·서비스·매퍼·권한 구현을 대조했다.
6. 같은 테스트 명령을 다시 실행했다. Docker Oracle에서 1개가 실행됐고 적립 금액 단언으로 실패했다.
7. `rg`, `Get-Content`로 새 API·화면 테스트의 본문과 보존된 Green XML·빌드 로그를 확인했다. 신규 백엔드 테스트 14개는 실패·스킵 0개다.
8. `rg`로 라우트·화면·측정 SQL·Oracle 계획을 대조하고, `git diff --name-only main...HEAD -- backend/src/main/resources/db/migration`로 마이그레이션 변경이 없음을 확인했다. `node C:/tdd-harness/scripts/check-scenarios.mjs 78 main...HEAD` 결과 시나리오와 신규 테스트는 각각 17개로 불일치 0이다.
9. `npm test -- StudioDonationsPage.test.tsx`로 화면 테스트 3개가 모두 통과하는 것을 확인했다.
10. 변이 테스트 XML을 `rg`로 읽어 기대 600·실제 0을 확인했다. 복제본의 원본 파일을 압축에서 복원하고 `Get-FileHash`로 공유 작업 트리와 일치하는 것을 확인했다.
11. `Get-Content`와 PowerShell 정규식으로 측정 로그의 각 페이지당 6개 누적 실행값에서 처음 이후 다섯 차이의 중앙값을 다시 계산했다. 시나리오의 두 페이지 적용 전후 수치와 일치했다.

## 리팩토링 점검

변경된 조회·권한·라우트·화면의 책임과 중복을 확인했다. 월 범위, 정렬, 커서, 페이지 계산은 #77의 구현을 사용한다. 두 화면은 연·월 선택과 한국 시간 표시를 공유한다. Green 커밋의 전체 테스트 결과를 기준으로 추가 리팩토링 항목은 없었다.

## 보안 점검

- 즉시 수정 0건, 권장 수정 0건. `gradlew.bat compileJava compileTestJava`와 `npm exec -- tsc -b`가 통과했고 `npm audit --json`은 취약점 0건을 보고했다.
- 두 API는 인증 주체 ID를 사용한다. 받은 후원의 채널과 커서는 해당 회원의 채널에 묶이고, 월·커서 입력은 `HistoryPeriod`를 거친다. MyBatis가 SQL 파라미터를 바인딩한다.
- Spring Security 경로 제한과 기존 스튜디오 약관 검사가 응답 전에 적용된다. 화면은 React의 텍스트 렌더링을 쓰고 조회 키를 로그인한 회원 ID로 구분한다.
- 변경 범위에서 비밀값 접두사, 공개 환경변수 접두사, 추가 로깅, `.env` 및 의존성 파일 변경을 확인했다. 해당 항목은 0건이다.
- Green 전체 확인은 백엔드 758개 및 프론트 254개, 실패·스킵 0개다. 프론트 린트와 빌드도 통과했다. Playwright 설정이 없어 브라우저 E2E는 미실행이다.
