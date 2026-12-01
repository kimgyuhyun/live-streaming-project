# 이슈 #79 — 방송하기 화면에서 이번 방송의 후원수를 본다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/79
> PRD: `docs/result/prd/donation.md`
> 상태: 시나리오 승인

## 시그니처

PRD D3과 이번 방송 후원수 결정에 따라 `donation`에서 `broadcast_id`가 현재 방송에 해당하는 행의 건수와 포인트를 계산한다. 현재 방송의 선택과 집계를 Oracle에서 한 문장으로 읽는다. V12의 `idx_donation_broadcast`를 사용 가능한 조건으로 조회한다.

- `StudioRevenueController.donationSummary(LoginMember): Object` → `GET /api/studio/broadcast/donation-summary`. 방송 중이면 `DonationSummary(long count, long points)`, 오프라인이면 JSON `null`이다. 방송 중 후원이 0건이면 `{count: 0, points: 0}`이다.
- `StudioRevenueService.donationSummary(long memberId): DonationSummary`, `DonationMapper.findLiveSummary(long memberId): DonationSummary`. 오프라인이면 `null`이다. 조회 범위는 인증 주체의 채널에서 결정한다.
- `fetchDonationSummary(signal?: AbortSignal): Promise<DonationSummary | null>`은 기존 API 클라이언트를 쓴다. 웹의 `DonationSummary`는 `{count: number, points: number}`이다.
- `LiveStats({channelId, followerCount}: {channelId: number; followerCount: number})`는 후원 요약을 5초마다 읽는다. `정보 보기`가 켜지면 `0건 · 0P`와 같은 형식으로 보여 주고, 응답이 `null`이면 `-`를 보여 준다.

수익 관리 API와 같이 스트리머 역할을 검사한다. 비로그인은 401, 스트리머 역할이 없거나 스튜디오 약관에 미동의한 경우 403을 반환한다. 다른 실시간 지표는 #53 범위다.

## 테스트 시나리오

- [x] [정상] `donationSummary` — should return three donations and 600 points for the current broadcast
- [x] [정상] `donationSummary` — should exclude donations from a previous broadcast on the same channel
- [x] [정상] `donationSummary` — should exclude donations from another live channel
- [x] [경계] `donationSummary` — should return zero donations and zero points for a live broadcast before its first donation
- [x] [경계] `donationSummary` — should return JSON null when the channel goes offline after receiving a donation
- [x] [예외] `donationSummary` — should forbid an operator who has agreed to studio terms from reading the summary
- [x] [경계] `StudioBroadcastPage` — should replace the previous total with a dash when the summary becomes null
- [x] [경계] `StudioBroadcastPage` — should request the updated donation summary at 5 seconds and render the new total
- [x] [정상] `StudioBroadcastPage` — should mask the donation total when turning off information visibility

## 기존 구현으로 이미 동작하는 시나리오

없음.

## AC 대조

| AC | 확인 방법 | 시나리오 · 근거 |
| --- | --- | --- |
| 1. 현재 방송에서 100·200·300 후원 → `{count: 3, points: 600}` | 테스트 | 후원 서비스로 세 건을 넣고 API의 두 값을 함께 확인한다. 라이브 0건과 지난 방송 격리 시 현재 1건도 확인한다. 뺀 경계: 2·4건과 599·601P는 분기 기준이 아니며 집계는 같은 식을 쓴다. |
| 2. 같은 채널의 지난 방송 후원 제외 | 테스트 | 이전 방송에서 900P를 후원하고 종료한 뒤 같은 채널에서 다음 방송을 열고 100P를 후원한다. 현재 방송 1건·100P만 기대한다. |
| 3. 다른 채널의 후원 제외 | 테스트 | 두 라이브 채널에 각각 후원한다. 로그인한 채널의 1건·200P만 기대한다. |
| 4. 오프라인 API JSON `null`, 화면 `-` | 테스트 | 후원 이력이 있는 방송을 종료하고 응답 본문 `null`을 확인한다. 화면에 있던 집계가 다음 조회의 `null` 이후 `-`로 바뀌는지도 확인한다. |
| 5. 정보 보기 중 후원 발생 후 5초 안에 `1건 · 1,000P` | 테스트 | 첫 조회 직후 후원 응답을 준비한다. 4,999ms까지 추가 호출이 없고 5,000ms에 다시 호출하는지 확인한다. 응답 처리 이후 새 금액을 확인한다. 5초 이후는 응답 렌더링 단계에서 확인한다. |
| 구현 조건. 정보 가리기와 접근 제어 | 테스트 | 실제 후원수가 표시된 상태에서 정보 보기를 끄면 값이 가려진다. 약관에 동의한 운영자의 요약 API 요청은 403이다. |
| 구현 조건. `donation(broadcast_id)` 색인 | 측정 기록 | V12의 `idx_donation_broadcast`를 사용해 현재 방송에 해당하는 행만 찾는다. `## 색인 측정`에 10만 행에서 적용 전후 실제 실행 계획을 기록했다. |

**커버리지:** AC 5개 / 시나리오 9개 / 미커버 0개

## Red 기록

- Oracle 통합 테스트는 컨테이너 시작 비용을 줄이기 위해 클래스 단위로 실행했다. 신규 6개가 각각 컨트롤러의 `UnsupportedOperationException: not implemented`로 실패했고 기존 14개는 통과했다. 백엔드 전체 764개를 실행했을 때도 같은 6개만 실패했다.
- 화면 테스트는 각각 실행했다. 후원수가 `-`로 남아 `0건 · 0P`, `2건 · 600P`, `1건 · 1,000P`를 찾는 단언이 실패했다. 프론트 전체 실행에서는 같은 3개가 실패했고 기존 254개는 통과했다.
- 기존 구현으로 통과한 테스트, 기존 구현으로 선언했으나 실패한 테스트, Red에서 고친 테스트는 모두 0개다. 하네스 대조에서 시나리오와 신규 테스트 각 9개, 불일치 0개를 확인했다.

## 색인 측정

Oracle Free 23.26.4의 격리 컨테이너에서 V1~V13의 스키마와 #78의 합성 데이터인 후원 100,000행 및 채널 40개를 사용했다. 기준선에는 방송별 색인 정의만 제외했다. 통계를 갱신한 뒤 `findLiveSummary`의 SQL을 동일한 숫자 바인드(`member_id = 201`)로 실행했다. 첫 호출을 제외한 다섯 호출의 `V$SQL.ELAPSED_TIME` 및 `BUFFER_GETS` 차이에서 중앙값을 구했고, `DBMS_XPLAN.DISPLAY_CURSOR`로 마지막 실행을 확인했다. 두 경우 모두 2,600건과 2,600,000P를 반환했다.

| 조건 | 후원 테이블 접근 | 조회당 중앙값 | 조회당 논리 읽기 | 실행 계획 해시 |
| --- | --- | ---: | ---: | ---: |
| 방송별 색인 적용 전 | `TABLE ACCESS FULL`이 100,000행 처리 | 4.480ms | 829 | 2686629872 |
| V12의 기존 방송별 색인 적용 후 | `IDX_DONATION_BROADCAST INDEX RANGE SCAN`과 테이블 접근으로 2,600행 처리 | 0.756ms | 31 | 2558127696 |

측정 스크립트와 원본 계획은 로컬 `backend/build/issue79-bench`에 저장했다. `livestream-issue79-bench`는 호스트 포트와 공유 볼륨 없이 실행했다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01).

### AC 1 — 이번 방송의 100·200·300P 후원을 읽으면 3건·600P를 반환한다

✅ 충족
- 테스트 `totalsCurrentDonations`는 후원 서비스로 실제 Oracle에 100·200·300P를 저장한 후 MockMvc가 `{count: 3, points: 600}` 전체를 엄격하게 비교한다. `returnsZeroForEmptyLiveBroadcast`는 0건·0P를 확인한다 (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:201`, `:241`, `:273`).
- 구현은 인증 회원 ID를 서비스와 매퍼로 전달한다. 매퍼가 활성 방송을 선택하고 `COUNT(d.broadcast_id)`와 `SUM(d.amount)`를 계산한다 (`backend/src/main/java/com/livestream/donation/StudioRevenueController.java:27`, `backend/src/main/java/com/livestream/donation/StudioRevenueService.java:25`, `backend/src/main/resources/mapper/donation/DonationMapper.xml:48`).
- 2·4건과 599·601P는 예시 결과 주변의 값이다. 실제 분기는 활성 방송의 유무와 후원 행의 유무이며, 라이브 0건과 1건 및 오프라인을 별도 테스트가 확인한다.
- 변이는 Green 커밋의 격리 복사본에서 `NVL(SUM(d.amount), 0)`을 `0`으로 교체했다. 지정 테스트 1개가 실행됐고 `points Expected: 600, got: 0` 단언에서 실패했다. 복사본 매퍼를 복원하고 공유 Green 매퍼와 파일 해시가 일치하는 것을 확인했다.

### AC 2 — 같은 채널의 지난 방송 후원은 집계에서 제외한다

✅ 충족
- 테스트 `excludesEarlierBroadcast`는 같은 채널에 900P를 후원한 뒤 방송을 닫고 새 방송을 열어 100P를 후원한다. 새 방송 1건·100P만 단언한다 (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:214`, `:273`).
- 매퍼가 `ended_at IS NULL`인 방송을 선택하고 후원 행을 그 방송의 `id`로 연결한다 (`backend/src/main/resources/mapper/donation/DonationMapper.xml:51`).

### AC 3 — 다른 채널의 후원은 집계에서 제외한다

✅ 충족
- 테스트 `excludesOtherChannel`은 동시에 방송 중인 두 채널에 200P와 700P를 실제로 후원한 뒤 요청한 스트리머의 1건·200P를 단언한다 (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:228`, `:273`).
- 인증 주체의 ID로 채널을 제한하고 그 채널의 활성 방송 ID로 집계한다 (`backend/src/main/java/com/livestream/donation/StudioRevenueController.java:28`, `backend/src/main/resources/mapper/donation/DonationMapper.xml:50`).

### AC 4 — 오프라인이면 API는 JSON `null`이고 후원수 칸에는 `-`가 표시된다

✅ 충족
- 테스트 `returnsNullOffline`은 후원이 있었던 방송을 종료하고 HTTP 200, `application/json`, 본문 `null`을 확인한다. 화면 테스트는 먼저 `2건 · 600P`를 표시한 뒤 다음 조회의 `null`을 받아 후원수 칸이 `-`가 되는지 확인한다 (`backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:250`, `frontend/src/pages/StudioBroadcastPage.test.tsx:184`).
- 활성 방송이 없으면 매퍼가 집계 행을 반환하지 않는다. 컨트롤러가 `NullNode`로 JSON `null`을 직렬화하고 화면이 그 값을 `-`로 렌더링한다 (`backend/src/main/resources/mapper/donation/DonationMapper.xml:51`, `backend/src/main/java/com/livestream/donation/StudioRevenueController.java:27`, `frontend/src/pages/StudioBroadcastPage.tsx:145`).

### AC 5 — 정보 보기를 켜면 후원수를 5초마다 새로 반영한다

✅ 충족
- 화면 테스트가 실제 스위치를 켜고, 첫 응답의 `0건 · 0P`를 확인한다. 4,999ms까지 호출이 1회이며 정확히 5,000ms에 같은 API 경로의 두 번째 요청이 나간다. 응답 처리 직후 후원수 칸의 DOM이 `1건 · 1,000P`로 바뀐다 (`frontend/src/pages/StudioBroadcastPage.test.tsx:200`).
- 구현은 기존 내 채널 조회와 같은 5,000ms 간격을 사용하고, 실제 응답의 건수와 포인트를 한국어 숫자 형식으로 표시한다 (`frontend/src/pages/StudioBroadcastPage.tsx:31`, `:38`, `:140`, `frontend/src/api/donations.ts:17`). 네트워크 소요 시간은 이 테스트의 측정 대상에서 제외된다.

### 구현 조건 확인

- 정보 보기를 끄면 표시된 후원수를 기존 마스크 `•`로 바꾼다. 테스트가 전환 전 실제 합계를 확인하고 전환 후 같은 칸의 마스크를 단언한다 (`frontend/src/pages/StudioBroadcastPage.test.tsx:226`, `frontend/src/pages/StudioBroadcastPage.tsx:148`). 최고·평균 동시 시청자와 채팅 참여자 칸은 기존 표시식을 사용한다 (`frontend/src/pages/StudioBroadcastPage.tsx:163`).
- 기존 V12의 색인은 `donation (broadcast_id)`이고 마이그레이션 변경은 0개다. 격리 Oracle 로그에서 후원 100,000행, 채널 40개, 기준선의 채널별·후원자별 색인을 확인했다. 양쪽 계획 모두 2,600건·2,600,000P를 반환했다. `TABLE ACCESS FULL`의 100,000행이 `IDX_DONATION_BROADCAST INDEX RANGE SCAN`의 2,600행으로 줄었다. 원본 실행값의 차이로 재계산한 중앙값은 4.480→0.756ms, 논리 읽기는 829→31이다 (`backend/src/main/resources/db/migration/V12__create_donation.sql:25`, `backend/build/issue79-bench/baseline.log:130`, `backend/build/issue79-bench/indexed.log:132`).
- 새 경로는 스트리머 역할을 요구한다. 약관에 동의한 운영자의 요청은 403 `FORBIDDEN`을 반환한다 (`backend/src/main/java/com/livestream/common/security/SecurityConfig.java:62`, `backend/src/test/java/com/livestream/donation/StudioRevenueIntegrationTest.java:263`).

### 요약

AC 5개 중 ✅ 5 / ⚠️ 0 / ❌ 0.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md`, `Get-Content .claude/harness.json`, `git status --short --branch`, `git rev-parse --short HEAD`로 절차와 Green 커밋 `c9c3f6f`를 확인했다.
2. `gh issue view 79 --json number,title,url,body`로 인수 조건 5개와 정보 가리기·색인 조건을 확인했다.
3. `git archive --format=zip ... c9c3f6f backend infra`, `Expand-Archive`, PowerShell 문자열 치환으로 `backend/build/issue79-ac-verify-fe844472`에 복사하고 매퍼의 집계식만 변이시켰다.
4. 복사본에서 JDK 21로 `.\gradlew.bat test --tests 'com.livestream.donation.StudioRevenueIntegrationTest$DonationSummary.totalsCurrentDonations' --console=plain`을 실행했다. Oracle 테스트 1개가 포인트 합계 단언에서 예상대로 실패했다.
5. `git diff main...HEAD`, `rg`로 구현·테스트 본문을 대조했다. 원본 Oracle 테스트 XML은 신규 6개 실행·실패 0·스킵 0을 기록했다.
6. `node C:/tdd-harness/scripts/check-scenarios.mjs 79 main...HEAD`의 시나리오·신규 테스트는 각 9개이며 불일치 0이다. `git diff --name-only main...HEAD -- backend/src/main/resources/db/migration`은 변경 파일 0개다.
7. `rg`와 `Get-Content`로 준비 SQL·실행 계획·누적 측정값을 읽고 PowerShell로 호출당 중앙값을 다시 계산했다. `## 색인 측정`과 일치했다.
8. 프론트에서 `.\node_modules\.bin\vitest.cmd run StudioBroadcastPage.test.tsx --reporter=dot`를 실행해 대상 파일 12개 통과를 확인했다.
9. 격리 테스트 XML을 `rg`로 읽어 실패 원인을 확인했다. ZIP에서 복사본 매퍼만 복원하고 `Get-FileHash`로 공유 Green 매퍼와 일치함을 확인했다.

## 리팩터링 점검

API 요청 처리, 방송 선택과 집계, 후원수 표시의 책임과 중복을 검토했다. 쿼리는 방송 선택과 집계를 한 문장에서 수행한다. 화면은 기존 API 클라이언트, 정보 보기 스위치, 채널 조회와 같은 폴링 주기를 재사용한다. 추가로 리팩터링할 항목은 없었다.

## 보안 점검

- 즉시 수정 0건, 권장 수정 0건. JDK 21의 `compileJava compileTestJava`와 프론트 `tsc -b`가 통과했다. `npm audit --json`은 취약점 0건을 보고했다.
- 스트리머 역할과 기존 스튜디오 약관 검사가 조회에 적용된다. 채널 범위는 인증 주체로 결정하고 MyBatis의 바인드 파라미터로 전달한다. nginx의 공개 채널·방송 목록 캐시와 다른 경로로 처리된다. 화면의 조회 키는 채널 ID로 구분된다.
- 변경 범위의 비밀값 패턴, 공개 환경변수 접두사, 로깅 추가, `.env` 및 의존성 파일 변경은 0건이다.
- 최종 백엔드 빌드는 764개, 프론트 린트와 빌드 및 전체 테스트는 257개를 통과했다. 백엔드 첫 Green 실행에서는 집계 DTO의 접근 오류와 기존 nginx 캐시 테스트의 호출 횟수 불일치(`expected: 2L`, `but was: 1L`)가 있었다. DTO 공개 범위를 바로잡은 뒤 전체를 다시 실행해 통과했다.
- 화면 폴링을 임시로 6초로 바꿨을 때 5초 경계 테스트가 요청 횟수 2회 대신 1회를 확인하고 실패했다. 소스를 원본으로 복원한 뒤 화면 테스트 12개가 통과했다.
