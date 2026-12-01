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
