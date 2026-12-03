# 이슈 #108 — 후원 알림 설정과 TTS 재생 페이지

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/108
> PRD: `docs/result/prd/donation.md`
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

후원 PRD의 작은 결정 「후원 알림 설정」에 따라 채널마다 다섯 값을 한 행에 저장한다. 오버레이와 TTS 재생 페이지는 후원을 처리할 때마다 공개 GET으로 설정을 읽는다. 저장 대상은 로그인 회원의 채널로 결정한다.

### 백엔드

- `DonationAlertSettings(Boolean soundEnabled, Integer soundVolume, Boolean ttsEnabled, Integer ttsVolume, TtsRate ttsRate)`. 속도는 `NORMAL`, `FAST`, `FASTER`다.
- `DonationAlertSettingsController#get(long channelId): DonationAlertSettings`는 `GET /api/channels/{channelId}/alert-settings`로 공개한다.
- `DonationAlertSettingsController#put(LoginMember member, JsonNode body): DonationAlertSettings`는 `PUT /api/studio/alert-settings`에 대응한다. 숫자나 불리언으로 문자열을 강제 변환하지 않는다.
- `DonationAlertSettingsService#get(long channelId): DonationAlertSettings`, `save(long memberId, DonationAlertSettings settings): DonationAlertSettings`.
- `DonationAlertSettingsMapper#findByChannelId(long channelId): Optional<DonationAlertSettings>`, `findOwnedChannelForUpdate(long memberId): Optional<Long>`, `merge(long channelId, DonationAlertSettings settings): void`. 채널 행 잠금으로 같은 채널의 첫 저장이 겹칠 때도 MERGE가 순서대로 실행된다.

### 프론트엔드

- `DonationAlertSettings` API 타입은 위 응답의 다섯 필드를 나타낸다. `fetchAlertSettings(channelId: number): Promise<DonationAlertSettings>`, `saveAlertSettings(settings: DonationAlertSettings): Promise<DonationAlertSettings>`.
- `DonationAlertSettings({ channelId }: { channelId: number })`가 서버 값을 불러오고 저장한다.
- `OverlayDonationsPage()`, `OverlayTtsPage()`는 라우터의 `channelId`를 사용한다. 재생 페이지 경로는 `/overlay/:channelId/tts`다.
- `pickKoreanVoice(voices: SpeechSynthesisVoice[]): SpeechSynthesisVoice | undefined`, `donationSpeech(donation: ChatDonationMessage): string`. 미리듣기와 TTS는 음성 선택, 볼륨 변환 및 속도 매핑을 공유한다.

### 오류

| 상황 | 코드 | HTTP |
| --- | --- | --- |
| 없는 채널 조회 또는 저장할 자기 채널 없음 | CHANNEL_NOT_FOUND | 404 |
| 필수 값 누락, 타입·범위·속도 규칙 위반 | INVALID_INPUT | 400 |
| 비로그인 저장 | UNAUTHENTICATED | 401 |
| 스튜디오 접근 권한 없는 회원 저장 | FORBIDDEN | 403 |

## 테스트 시나리오

### 정상

- [x] [정상] `get` — should return default settings for an existing channel without a settings row
- [x] [정상] `get` — should use the default values when the settings mapper has no saved row
- [x] [정상] `put` — should return the submitted settings and expose them through a public lookup
- [x] [정상] `save` — should replace existing settings while keeping one row for the channel
- [x] [정상] `save` — should leave the other channel settings intact when the owner saves
- [x] [정상] `StudioAlertsPage` — should show all five saved settings when the alerts page opens
- [x] [정상] `StudioAlertsPage` — should save the edited settings and show the success message
- [x] [정상] `StudioAlertsPage` — should preview the sample with the Google Korean voice and selected volume and rate
- [x] [정상] `pickKoreanVoice` — should choose the first Korean voice when no Korean Google voice is available
- [x] [정상] `OverlayDonationsPage` — should play one alert tone at gain 0.4 when sound is enabled at 40 percent
- [x] [정상] `OverlayDonationsPage` — should look up settings for each alert and stay silent after sound is turned off
- [x] [정상] `OverlayTtsPage` — should speak a donation with its message in Korean at the configured volume and speed
- [x] [정상] `OverlayTtsPage` — should wait for the first utterance to end before reading the next donation
- [x] [정상] `StudioAlertsPage` — should show the TTS page link and Chrome and OBS instructions
- [x] [정상] `OverlayTtsPage` — should apply the settings fetched for each donation without reopening the page

### 경계

- [x] [경계] `put` — should accept both volume limits and their valid neighbors
- [x] [경계] `pickKoreanVoice` — should leave the voice unspecified when no Korean voice is available
- [x] [경계] `OverlayDonationsPage` — should stay silent when sound is disabled for an alert
- [x] [경계] `OverlayDonationsPage` — should display each alert for exactly five seconds in arrival order
- [x] [경계] `OverlayTtsPage` — should ignore donations that arrived before the start button was pressed
- [x] [경계] `donationSpeech` — should format only the nickname and amount when the message is empty
- [x] [경계] `OverlayTtsPage` — should cancel timed out speech at thirty seconds and read the next donation once
- [x] [경계] `OverlayTtsPage` — should skip speech when TTS is disabled in the current settings
- [x] [경계] `OverlayTtsPage` — should ignore ordinary chat messages after starting speech

### 예외

- [x] [예외] `get` — should return CHANNEL_NOT_FOUND when the channel does not exist
- [x] [예외] `put` — should return 401 when an anonymous viewer saves settings
- [x] [예외] `put` — should return 403 when a member without studio access saves settings
- [x] [예외] `put` — should reject out of bounds volumes without changing saved settings
- [x] [예외] `put` — should reject fractional and nonnumeric volumes without changing saved settings
- [x] [예외] `put` — should reject an unknown rate without changing saved settings
- [x] [예외] `put` — should reject a body missing any required setting without changing saved settings
- [x] [예외] `save` — should reject invalid settings before touching persistence
- [x] [예외] `database` — should reject an SQL update that sets either volume above 100
- [x] [예외] `StudioAlertsPage` — should show the server error when saving settings fails
- [x] [예외] `OverlayDonationsPage` — should play the default alert tone at gain 0.7 when settings lookup fails
- [x] [예외] `OverlayTtsPage` — should read the next donation when speech ends with an error
- [x] [예외] `OverlayTtsPage` — should use the default volume and rate when settings lookup fails
- [x] [예외] `OverlayTtsPage` — should show the unsupported notice and hide start when speech is unavailable
- [x] [예외] `StudioAlertsPage` — should disable preview when browser speech is unavailable

### 검증 후 추가 (자동 메우기)

- [x] [정상] `get` — should return default settings when an Oracle channel has no alert settings row

바로 통과 — `should return default settings when an Oracle channel has no alert settings row`. Oracle 매퍼 테스트 파일 4개가 통과했다. 추가 후 자동 시나리오는 40개다.

### 리뷰 후 추가

- [x] [예외] `DonationAlertSettings` — should keep the saved values when a background settings fetch starts before save and resolves with the old values after save succeeds
- [x] [예외] `OverlayDonationsPage` — should play the default alert tone once when a deferred settings fetch stays pending through the five second alert and then rejects

수정 전 — 대상 테스트 26개 중 24개가 통과했고 검토에서 추가한 두 테스트가 실패했다. 늦은 GET은 32로 저장한 볼륨을 70으로 덮었다. 지연 조회의 알림음은 `[0.7, 0.4]`가 기대됐으나 두 번째 후원의 `[0.4]`만 재생됐다.

수정 후 — 두 파일 26개 통과. 늦은 GET 뒤에도 32를 유지했고 알림음은 기본값 0.7과 다음 후원 설정값 0.4 순으로 한 번씩 예약됐다. 추가 후 자동 시나리오는 42개다.

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `OverlayDonationsPage` — should display each alert for exactly five seconds in arrival order | `frontend/src/pages/OverlayDonationsPage.tsx:7`, `:34` | 후원 알림 오버레이 |
| [예외] `put` — should return 401 when an anonymous viewer saves settings | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:40`, `:65` | 스튜디오 인가 |
| [예외] `put` — should return 403 when a member without studio access saves settings | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:42`, `:65` | 스튜디오 인가 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 설정 행 없는 채널 비로그인 GET 기본값 200 | 테스트 | should return default settings for an existing channel without a settings row<br>should use the default values when the settings mapper has no saved row |
| 2. 없는 채널 GET 404 CHANNEL_NOT_FOUND | 테스트 | should return CHANNEL_NOT_FOUND when the channel does not exist |
| 3. 스트리머 저장 200 및 비로그인 GET에서 같은 값 조회 | 테스트 | should return the submitted settings and expose them through a public lookup<br>should leave the other channel settings intact when the owner saves |
| 4. 재저장 뒤 한 행 및 최신 값 | 테스트 | should replace existing settings while keeping one row for the channel |
| 5. 비로그인 401 및 일반 회원 403 | 테스트 | should return 401 when an anonymous viewer saves settings<br>should return 403 when a member without studio access saves settings |
| 6. 유효하지 않은 입력 400과 저장 전 값 유지, 0 및 100 허용 | 테스트 | should reject out of bounds volumes without changing saved settings<br>should reject fractional and nonnumeric volumes without changing saved settings<br>should reject an unknown rate without changing saved settings<br>should reject a body missing any required setting without changing saved settings<br>should accept both volume limits and their valid neighbors<br>should reject invalid settings before touching persistence<br>범위 경계는 -1, 0, 1 및 99, 100, 101이다. |
| 7. SQL 볼륨 101 CHECK 제약 위반 | 테스트 | should reject an SQL update that sets either volume above 100 |
| 8. 알림 화면에 서버 값 표시 | 테스트 | should show all five saved settings when the alerts page opens |
| 9. 저장 요청 및 성공과 실패 피드백 | 테스트 | should save the edited settings and show the success message<br>should show the server error when saving settings fails |
| 10. 미리듣기에서 Google 한국의와 선택한 볼륨·속도 | 테스트 | should preview the sample with the Google Korean voice and selected volume and rate |
| 11. 첫 한국어 음성 또는 브라우저 기본 음성 | 테스트 | should choose the first Korean voice when no Korean Google voice is available<br>should leave the voice unspecified when no Korean voice is available |
| 12. 오버레이 소리 켬 40% 한 번, 끄면 무음 | 테스트 | should play one alert tone at gain 0.4 when sound is enabled at 40 percent<br>should stay silent when sound is disabled for an alert<br>40%와 1,000P는 전달을 확인하기 위한 예시값이다. |
| 13. 후원마다 조회, 두 번째 설정 변경 반영 | 테스트 | should look up settings for each alert and stay silent after sound is turned off |
| 14. 오버레이 조회 실패 시 켬 70% | 테스트 | should play the default alert tone at gain 0.7 when settings lookup fails |
| 15. 오버레이 표시가 후원당 5초 | 테스트 | should display each alert for exactly five seconds in arrival order |
| 16. 시작 전 TTS 무음 | 테스트 | should ignore donations that arrived before the start button was pressed |
| 17. 닉네임·금액·메시지와 볼륨·속도, 메시지 없을 때 문장 | 테스트 | should speak a donation with its message in Korean at the configured volume and speed<br>should format only the nickname and amount when the message is empty<br>should use the default volume and rate when settings lookup fails<br>should apply the settings fetched for each donation without reopening the page<br>40%와 1,000P는 전달을 확인하기 위한 예시값이다. |
| 18. 앞선 읽기가 끝날 때까지 다음 후원 대기 | 테스트 | should wait for the first utterance to end before reading the next donation |
| 19. 읽기 오류 또는 30초 무응답 뒤 다음 후원 재생 | 테스트 | should read the next donation when speech ends with an error<br>should cancel timed out speech at thirty seconds and read the next donation once |
| 20. TTS 꺼짐과 일반 채팅은 무음 | 테스트 | should skip speech when TTS is disabled in the current settings<br>should ignore ordinary chat messages after starting speech |
| 21. 미지원 안내, 시작 버튼 없음, 미리듣기 비활성 | 테스트 | should show the unsupported notice and hide start when speech is unavailable<br>should disable preview when browser speech is unavailable |
| 22. 알림 화면에 TTS 열기 버튼과 안내 | 테스트 | should show the TTS page link and Chrome and OBS instructions |
| 23. OBS 알림 소리·Chrome Google 한국의·OBS 믹서 | 수동 확인 | 수동 확인 절에 절차와 보류 상태를 기록한다. |
| 24. 재저장 후 다음 후원에 설정 반영, 기존 OBS 주소 사용 | 수동 확인 | 수동 확인 절에 절차와 보류 상태를 기록한다. |

**커버리지** — AC 24개 / 자동 시나리오 39개 / 미커버 0개 / 수동 확인 2개.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 새 설정이 다른 채널에도 적용된다 | 시나리오 | should leave the other channel settings intact when the owner saves |
| Chrome의 온라인 음성이 종료 이벤트를 보내지 않거나 늦게 보낸다 | 시나리오 | should cancel timed out speech at thirty seconds and read the next donation once |
| 오버레이의 조회가 실패하면 알림 소리가 사라진다 | 시나리오 | should play the default alert tone at gain 0.7 when settings lookup fails |

## 수동 확인

- OBS Web Audio 사전 확인 — 클릭 없는 브라우저 소스의 재생 결과는 보류했다. [이슈 기록](https://github.com/kimgyuhyun/live-streaming-project/issues/108#issuecomment-7372629575)
- AC 23 — 로컬 스택의 OBS 브라우저 소스에 후원 오버레이를 넣는다. Chrome에서 TTS 재생 페이지를 열고 시작을 누른 뒤 탭을 뒤로 보낸다. 후원 시 OBS 알림 소리, Chrome의 Google 한국의 음성, OBS 오디오 믹서 신호를 확인한다. **TTS 확인(2026-12-03).** OBS 송출 중 다른 계정으로 후원하자 Chrome TTS 페이지가 읽었고, OBS 믹서의 데스크톱 오디오가 올라갔으며, OBS 녹화 파일에 TTS가 한 번 들어갔다(녹화는 송출과 같은 믹서를 거친다). 알림음은 채널 설정에서 꺼 둔 상태라 확인하지 않았다.
- AC 24 — 알림 볼륨·켜기 및 TTS 볼륨·속도·켜기를 바꿔 저장하고, 같은 OBS 주소에서 다음 후원의 설정이 바뀌는지 확인한다. **미검증.**

## Red 기록

| 러너 | 종료 코드 | 실행 | 실패 | 통과 |
| --- | --- | --- | --- | --- |
| Gradle `DonationAlertSettingsControllerTest`, `DonationAlertSettingsMapperTest`, `DonationAlertSettingsServiceTest` | 1 | 15 | 13 | 2 |
| Vitest `StudioAlertsPage.test.tsx`, `OverlayDonationsPage.test.tsx`, `OverlayTtsPage.test.tsx`, `overlay.test.ts` | 1 | 37 | 24 | 13 |

백엔드는 미구현 스텁과 공개 GET의 401 응답에서 실패했다. 프론트의 새 시나리오 24개 중 23개는 미구현 스텁, 누락된 설정 및 재생 동작, 누락된 UI에서 실패했다. 기존 스튜디오 제목 순서 테스트는 TTS 재생 페이지가 추가되는 명세에 맞춰 기대값을 갱신했으며 Red에서는 새 섹션이 아직 없어 실패했다.

### 기존 구현으로 통과

- should return 401 when an anonymous viewer saves settings
- should return 403 when a member without studio access saves settings
- should display each alert for exactly five seconds in arrival order

### 선언했지만 실패 (일반 Red로 처리)

없음.

### Red에서 고친 테스트

없음.

### Oracle 예외 단언 보정

첫 Green에서 Oracle은 소리 볼륨 101을 `ORA-02290`과 `CK_DONATION_ALERT_SOUND_VOLUME`으로 거부했다. JDBC 표준 제약 예외는 Spring 예외의 직접 원인이며 최하위에는 Oracle 예외가 있다. 단언을 직접 원인 타입, 오류 번호, 제약 이름으로 보정했다.

격리된 Oracle에서 소리 볼륨 CHECK만 임시 제거했을 때 제약 테스트가 `Expecting code to raise a throwable`로 실패했다. 테스트 재실행 전에 V15 원본을 복원했다.

---

## AC 검증

> `ac-verifier` 출력 원문 (2026-12-03). 이견은 아래 `### 구현자 이견`에만 기록한다.

### AC 1 — 설정 행이 없는 기존 채널의 공개 GET 기본값

⚠️ 부분 충족
- 테스트: `DonationAlertSettingsControllerTest.java:107`, `DonationAlertSettingsServiceTest.java:29`. 공개 GET에서 상태 200과 기본값 다섯 개를 엄격하게 비교하고 서비스에서도 값 다섯 개를 비교한다. 두 테스트의 설정 매퍼는 목이다.
- 구현: `SecurityConfig.java:59`, `DonationAlertSettingsController.java:21`, `DonationAlertSettingsService.java:12`, `:23`, `DonationAlertSettingsMapper.xml:5`. 채널 조회가 성공하고 매퍼가 빈 결과를 반환하면 기본값을 반환한다.
- 근거: GitHub 이슈 본문은 설정 행 없음 기본값도 Oracle `@MybatisTest`로 확인하라고 명시한다. `rg -n '^' backend/src/test/java/com/livestream/donation/DonationAlertSettingsMapperTest.java`를 확인한 결과, 실제 Oracle 테스트 3건은 재저장, 채널 격리, 볼륨 CHECK를 확인하며 생성 직후 설정이 없는 채널의 조회는 수행하지 않는다.

### AC 2 — 없는 채널의 공개 GET 404

✅ 충족
- 테스트: `DonationAlertSettingsControllerTest.java:115`. 비로그인으로 없는 ID를 조회하여 404와 `CHANNEL_NOT_FOUND`를 비교한다.
- 구현: `DonationAlertSettingsService.java:23`. 채널 조회 결과가 비어 있으면 기본값을 반환하기 전에 오류를 발생시킨다.

### AC 3 — 소유 스트리머의 저장 응답과 비로그인 조회

✅ 충족
- 테스트: `DonationAlertSettingsControllerTest.java:126`, `DonationAlertSettingsMapperTest.java:60`. 스트리머 PUT과 비로그인 GET을 모두 수행하여 입력과 동일한 JSON 및 200을 비교한다. 실제 Oracle에서는 두 소유자의 채널 값을 서로 다르게 저장한 뒤 양쪽 값을 비교한다.
- 구현: `DonationAlertSettingsController.java:26`, `DonationAlertSettingsService.java:36`, `DonationAlertSettingsMapper.xml:12`. 로그인 ID로 소유 채널을 찾고 매퍼의 MERGE에 그 ID를 사용한다.

### AC 4 — 재저장 후 한 행과 최신 값

✅ 충족
- 테스트: `DonationAlertSettingsMapperTest.java:48`. Oracle에서 다른 값 두 건을 같은 채널에 저장하고 새 객체를 비교한 뒤 `COUNT(*)`가 1인지 확인한다.
- 구현: `DonationAlertSettingsMapper.xml:19`, `V15__create_donation_alert_setting.sql:9`. 채널 PK가 일치하면 MERGE가 갱신한다.

### AC 5 — 비로그인 401 및 일반 회원 403

✅ 충족
- 테스트: `DonationAlertSettingsControllerTest.java:41`, `:137`, `:143`. 실제 보안 설정을 가져온 MVC 테스트에서 허용된 출처와 정상 본문을 보내 각각 비로그인과 `MEMBER`의 HTTP 상태를 직접 검증한다. Red에서 기존 구현으로 통과한 두 테스트의 단언을 확인했다.
- 구현: `SecurityConfig.java:43`, `:65`. 이슈에서 유지하라고 지정한 스튜디오 인가 규칙과 인증 및 인가 실패 핸들러가 동작한다.

### AC 6 — 잘못된 입력은 400과 기존 값 유지, 볼륨 경계 허용

✅ 충족
- 테스트: `DonationAlertSettingsControllerTest.java:87`, `:149`, `:160`, `:170`, `:177`, `:188`, `DonationAlertSettingsServiceTest.java:41`. 두 볼륨 각각 -1과 101, 소수와 문자열, 속도 `SLOW`, 각 필수 값 누락을 전송한다. 각 400 뒤 공개 GET의 저장 값 유지와 `INVALID_INPUT`을 확인한다. 두 볼륨의 0, 1, 99, 100 성공과 서비스의 영속화 미호출도 확인한다.
- 구현: `DonationAlertSettingsController.java:26`, `:35`, `DonationAlertSettingsService.java:30`, `:42`. 엄격하게 JSON 타입을 읽고 저장 전에 다섯 값과 범위를 확인한다.

### AC 7 — Oracle의 볼륨 101 거부

✅ 충족
- 테스트: `DonationAlertSettingsMapperTest.java:75`. SQL로 두 볼륨을 각각 101로 바꾼다. Spring 제약 예외, 직접 원인인 JDBC 제약 예외, `ORA-02290`, 각 열의 CHECK 제약 이름을 함께 확인한다. `backend/build/test-results/test/TEST-com.livestream.donation.DonationAlertSettingsMapperTest$Database.xml:2`에서도 테스트 1건, 실패 0건을 확인했다.
- 구현: `V15__create_donation_alert_setting.sql:12`, `:14`. 두 열의 CHECK가 볼륨을 0부터 100으로 제한한다.

### AC 8 — 알림 화면의 서버 값 표시

✅ 충족
- 테스트: `StudioAlertsPage.test.tsx:155`. 실제 화면을 렌더하고 대상 채널 조회 호출과 서버 응답의 두 스위치, 두 슬라이더, 속도 선택을 확인한다.
- 구현: `StudioAlertsPage.tsx:45`, `DonationAlertSettings.tsx:22`, `:33`, `:52`. 현재 채널의 설정 조회 결과를 각 입력에 반영한다.

### AC 9 — 편집한 값 저장 및 성공·실패 표시

✅ 충족
- 테스트: `StudioAlertsPage.test.tsx:170`, `:187`. 화면 입력 다섯 개를 변경하고 저장을 눌러 호출 인자와 성공 문구를 확인한다. API 호출이 실패하면 오류 문구가 나타나고 성공 문구는 사라진다.
- 구현: `DonationAlertSettings.tsx:24`, `:82`, `donationAlertSettings.ts:15`. 화면이 다섯 값을 넘기고 API 래퍼는 해당 값을 JSON 본문에 담아 지정된 경로로 PUT한다.

### AC 10 — 미리듣기의 Google 한국의 음성, 볼륨, 속도

✅ 충족
- 테스트: `StudioAlertsPage.test.tsx:199`. 한국어 Microsoft 음성을 목록의 앞에 두고 볼륨과 속도를 변경한 뒤 `speak`에 넘긴 음성 객체와 0.6, 1.6을 확인한다.
- 구현: `DonationAlertSettings.tsx:41`, `overlay.ts:27`, `:41`. 미리듣기는 TTS 재생과 같은 발화 설정을 사용한다.

### AC 11 — 첫 한국어 음성 또는 브라우저 기본 음성

✅ 충족
- 테스트: `overlay.test.ts:7`, `:14`. 영어 Google 음성은 제외하고 첫 한국어 음성을 선택한다. 한국어가 없는 목록과 빈 목록에서는 `undefined`를 검증한다.
- 구현: `overlay.ts:27`, `:46`. 언어와 이름을 기준으로 고르며 선택 결과가 없으면 발화의 `voice`를 설정하지 않는다.

### AC 12 — 알림 소리 한 번, gain 0.4, 꺼짐 무음

✅ 충족
- 테스트: `OverlayDonationsPage.test.tsx:110`, `:119`. 켬에서는 오실레이터 시작 1회와 gain 0.4를 확인한다. 끔에서도 화면과 설정 요청이 발생한 뒤 오실레이터가 시작하지 않았음을 확인한다.
- 구현: `OverlayDonationsPage.tsx:43`, `:73`. 설정이 켜져 있으면 볼륨을 100으로 나눠 gain에 설정하고 음을 한 번 시작한다.

### AC 13 — 후원마다 설정을 조회하고 두 번째 후원은 무음

✅ 충족
- 테스트: `OverlayDonationsPage.test.tsx:130`. 첫 후원의 소리와 조회 1회를 확인하고 5초를 전진한다. 두 번째 후원이 표시되며 조회는 2회, 재생은 여전히 1회인지 확인한다.
- 구현: `OverlayDonationsPage.tsx:38`, `:54`, `donationAlertSettings.ts:11`. 큐의 현재 후원이 바뀌면 새 조회를 하며 브라우저 캐시를 사용하지 않는다.

### AC 14 — 오버레이의 설정 조회 실패 시 기본 볼륨

✅ 충족
- 테스트: `OverlayDonationsPage.test.tsx:146`. 조회가 거부돼도 오실레이터 시작 1회와 gain 0.7을 확인한다.
- 구현: `overlay.ts:19`, `OverlayDonationsPage.tsx:43`. 조회 실패 시 기본 설정을 반환해 알림 음을 재생한다.

### AC 15 — 후원 알림을 순서대로 각 5초 표시

✅ 충족
- 테스트: `OverlayDonationsPage.test.tsx:156`. 첫 알림이 4,999ms에 남아 있고 5,000ms에 두 번째 알림이 표시되며 그 알림도 5초 후 제거됨을 검사한다. Red에서 기존 구현으로 통과한 시나리오이며 테스트가 구현의 상수를 가져다 경계값을 계산하지 않는다.
- 구현: `OverlayDonationsPage.tsx:8`, `:31`, `:42`. 후원만 표시 큐에 넣고 5초 타이머가 한 건씩 꺼낸다.

### AC 16 — 시작 전에 받은 후원은 읽지 않음

✅ 충족
- 테스트: `OverlayTtsPage.test.tsx:68`. 시작 전 후원으로는 발화하지 않고, 클릭한 뒤 새 후원만 정확히 한 번 읽는지 확인한다.
- 구현: `OverlayTtsPage.tsx:16`, `:64`. 수신 객체를 기록하되 시작한 상태에서만 신규 후원을 큐에 넣는다.

### AC 17 — 후원자·금액·메시지와 설정한 발화, 빈 메시지 형식

✅ 충족
- 테스트: `OverlayTtsPage.test.tsx:81`, `:175`, `overlay.test.ts:21`. 실제 `speak` 호출에서 문장과 볼륨·속도를 비교하고, 두 후원이 다른 설정으로 읽히는지 확인한다. 빈 메시지의 문장은 순수 함수 테스트와 `OverlayTtsPage.test.tsx:78`의 호출 단언에서 확인한다.
- 구현: `OverlayTtsPage.tsx:39`, `:46`, `overlay.ts:32`, `:41`. 설정을 읽어 금액과 메시지를 형식화하고 공통 발화 볼륨과 속도를 지정한다.

### AC 18 — 첫 후원이 끝난 뒤에 두 번째를 읽음

✅ 충족
- 테스트: `OverlayTtsPage.test.tsx:92`. 두 후원을 넣고 첫 번째의 호출만 확인한 뒤, 종료 이벤트를 발생시켜 두 번째 호출이 뒤따르는지 확인한다.
- 구현: `OverlayTtsPage.tsx:26`, `:32`, `:47`. 현재 큐 항목이 종료된 뒤에만 다음 항목으로 진행한다.

### AC 19 — 오류 또는 30초 무응답 후 다음 후원

✅ 충족
- 테스트: `OverlayTtsPage.test.tsx:105`, `:116`. 읽기 오류에서 다음 문장을 확인한다. 29,999ms에는 재생이나 취소가 추가되지 않고, 30,000ms에 첫 발화가 취소되고 다음 발화가 1회 시작한다. 뒤늦은 종료 신호와 1ms가 추가 발화나 취소를 일으키지 않는지도 확인한다.
- 구현: `OverlayTtsPage.tsx:7`, `:32`, `:47`. 끝·오류·시간 초과에서 큐를 진행하고, 늦은 콜백은 이미 처리된 발화 상태로 판단한다.

### AC 20 — TTS 꺼짐 또는 일반 채팅은 읽지 않음

✅ 충족
- 테스트: `OverlayTtsPage.test.tsx:137`, `:147`. 끈 상태의 후원과 일반 채팅을 섞어도 읽어야 하는 후원 한 건만 발화하는 것을 확인한다.
- 구현: `OverlayTtsPage.tsx:21`, `:41`. `DONATION`만 큐에 넣고 현재 설정에서 TTS가 꺼져 있으면 해당 항목을 건너뛴다.

### AC 21 — 발화 미지원 안내와 버튼 상태

✅ 충족
- 테스트: `OverlayTtsPage.test.tsx:166`, `StudioAlertsPage.test.tsx:217`. `speechSynthesis`가 없을 때 안내 문구, 시작 버튼 부재, 미리듣기 버튼의 실제 `disabled` 상태를 확인한다. 미리듣기 테스트의 TTS 설정 자체는 켜져 있다.
- 구현: `overlay.ts:37`, `OverlayTtsPage.tsx:73`, `DonationAlertSettings.tsx:75`. 공통 지원 판정을 양쪽 화면에 적용한다.

### AC 22 — 설정 화면의 TTS 재생 링크와 안내

✅ 충족
- 테스트: `StudioAlertsPage.test.tsx:226`. 링크의 실제 주소와 새 탭 대상, Chrome 시작·탭 유지·OBS 데스크톱 오디오 안내를 확인한다.
- 구현: `StudioAlertsPage.tsx:46`, `:114`, `router.tsx:81`. 채널을 포함한 링크와 동일 경로의 재생 화면을 제공한다.

### AC 23 — OBS 알림 소리와 Chrome 한국어 Google 음성, OBS 믹서

⏸ 사용자 확인 보류
- 근거: `## 수동 확인`에 확인 절차와 미검증 상태가 있다. OBS 믹서와 뒤로 보낸 Chrome 탭의 출력은 확인하지 않았다.

### AC 24 — 같은 OBS 주소를 유지한 채 재저장 반영

⏸ 사용자 확인 보류
- 근거: `## 수동 확인`에 확인 절차와 미검증 상태가 있다. 브라우저 모의 검증과 별개로 실제 스택에서의 재저장 반영은 확인하지 않았다.

### 요약

자동 검증 AC 22개 중 ✅ 21 / ⚠️ 1 / ❌ 0. 사용자 지시에 따라 수동 AC 2개와 OBS Web Audio 사전 확인은 보류했다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [정상] `get` — should return default settings when an Oracle channel has no alert settings row

### 가짜 테스트 목록

가짜 테스트 없음. Red에서 기존 구현으로 통과한 401, 403, 5초 화면 표시 테스트와 보정된 Oracle CHECK 예외 단언을 확인했다.

### 실행한 명령 목록

1. `git status --short --branch`, `git diff --name-status main...HEAD`, `Get-Content docs/result/scenarios/issue-108.md` → 기능 브랜치, 변경 범위, 39개 시나리오와 기존 Green 기록 확인.
2. `Get-Content .claude/harness.json`, `gh issue view 108 --json body --jq '.body'`, `rg -n '테스트 방식|행 없음 기본값' docs/result/issues.md` → 공식 AC 24개와 Oracle 기본값 테스트 방식 확인.
3. `rg -n`으로 `DonationAlertSettings*.java`, `SecurityConfig.java`, `DonationAlertSettingsMapper.xml`, `V15__create_donation_alert_setting.sql` 및 백엔드 테스트 본문 확인 → 인가, 조회, 검증, 영속화 비교 및 기본값 테스트 갭 확인.
4. `rg -n`으로 `OverlayDonationsPage`, `OverlayTtsPage`, `overlay`, `DonationAlertSettings`, `StudioAlertsPage`, 설정 API와 라우터의 구현 및 테스트 본문 확인 → 화면, 소리, 음성, 시간 경계, 네트워크 경로 대조.
5. `rg -n '<testsuite ' backend/build/test-results/test -g '*DonationAlertSettings*.xml'` → 기존 Oracle 매퍼 결과에서 세 테스트의 실패 0건 확인. 이번 검증에서 테스트 재실행과 추가 변이 검사는 하지 않았다.

---

## AC 검증 (재검증 2026-12-03)

> harness:ac-verifier 재검증 원문. 최초 검증 판정을 위에 보존한다.

| AC | 판정 | 근거 |
| --- | --- | --- |
| 1. 기존 채널의 설정 행이 없을 때 비로그인 GET 기본값 | ✅ 충족 | DonationAlertSettingsMapperTest.java:23–25는 Testcontainers 설정과 실제 서비스를 가져온다. 39–43에서 채널을 만들고, 49–55에서 JDBC로 해당 채널의 설정 행이 0개임을 먼저 확인한다. 그 뒤 실제 서비스 조회 결과를 고정 값 true, 70, true, 70, NORMAL과 비교한다. 서비스의 DonationAlertSettingsService.java:23–27은 채널 존재를 확인하고 DonationAlertSettingsMapper.xml:5–9의 SELECT가 빈 결과일 때 기본값을 반환한다. DonationAlertSettingsControllerTest.java:107–111은 비로그인 200과 같은 JSON 전체를 확인한다. |
| 2. 없는 채널 404 | ✅ 충족 | DonationAlertSettingsControllerTest.java:115–119는 404와 CHANNEL_NOT_FOUND를 확인한다. DonationAlertSettingsService.java:23–25는 실제 채널 조회 결과가 비었을 때 해당 코드로 실패한다. |
| 3. 소유 채널에 저장하고 비로그인으로 같은 값 조회 | ✅ 충족 | DonationAlertSettingsControllerTest.java:126–133은 저장 응답과 공개 GET을 모두 검증한다. DonationAlertSettingsMapperTest.java:74–82는 두 채널이 서로의 설정을 바꾸지 않는 것을 확인한다. DonationAlertSettingsService.java:31–39는 로그인 회원 ID로 소유 채널을 조회하고 저장한다. |
| 4. 재저장 뒤 한 행과 최신 값 | ✅ 충족 | DonationAlertSettingsMapperTest.java:62–70은 두 번 저장한 뒤 실제 Oracle 행 수 1과 두 번째 값을 확인한다. DonationAlertSettingsMapper.xml:19–38은 채널 기준으로 MERGE한다. |
| 5. 비로그인 401 및 일반 회원 403 | ✅ 충족 | DonationAlertSettingsControllerTest.java:137–145는 인증과 권한 실패의 HTTP 상태를 구별한다. SecurityConfig.java:65–66의 기존 스튜디오 인가 규칙을 사용한다. |
| 6. 유효하지 않은 입력은 400이고 저장값 유지, 0·100 허용 | ✅ 충족 | DonationAlertSettingsControllerTest.java:89–93, 149–194는 두 볼륨의 범위와 정수 입력, 알 수 없는 속도, 각 필수값 누락, 이전 값 보존, 0·100과 각각의 안쪽 경계를 확인한다. DonationAlertSettingsService.java:31–43은 유효성 검사를 저장 호출보다 먼저 수행한다. |
| 7. Oracle CHECK가 볼륨 101을 거부 | ✅ 충족 | DonationAlertSettingsMapperTest.java:89–105는 두 실제 UPDATE가 ORA-02290 및 해당 제약 이름으로 실패한다고 단언한다. V15__create_donation_alert_setting.sql에 각 볼륨 제약이 있다. |
| 8. 알림 화면에 서버 설정 표시 | ✅ 충족 | StudioAlertsPage.test.tsx:155–166은 채널 조회와 다섯 필드 표시를 검증한다. DonationAlertSettings.tsx:22의 설정 조회가 화면 초기값을 공급한다. |
| 9. 수정값 저장과 성공·실패 표시 | ✅ 충족 | StudioAlertsPage.test.tsx:170–196은 API 인자 전체와 각각의 상태 메시지를 확인한다. DonationAlertSettings.tsx:25 및 donationAlertSettings.ts:15–16은 폼의 편집값을 PUT으로 보낸다. |
| 10. 미리듣기의 Google 한국어 음성·볼륨·속도 | ✅ 충족 | StudioAlertsPage.test.tsx:199–214에서 Google 음성 객체 및 0.6, 1.6으로 한 번 발화하는 것을 확인한다. overlay.ts:27–29, 41–47에서 음성과 파라미터를 구성한다. |
| 11. 첫 한국어 음성이나 브라우저 기본값 | ✅ 충족 | overlay.test.ts:7–16은 Google 한국어가 없을 때 첫 한국어 음성, 한국어가 없을 때 undefined를 단언한다. overlay.ts:46–47은 고른 음성이 있는 경우에만 지정한다. |
| 12. 오버레이 소리 1회와 gain 0.4, 꺼지면 무음 | ✅ 충족 | OverlayDonationsPage.test.tsx:110–127은 오실레이터 호출과 gain 및 무음을 확인한다. OverlayDonationsPage.tsx:43–46, 73–81은 켜기와 볼륨을 적용한다. |
| 13. 후원마다 조회하고 두 번째 후원 무음 | ✅ 충족 | OverlayDonationsPage.test.tsx:130–143은 두 번 조회 후 소리 호출이 1회에 머무는지 검사한다. OverlayDonationsPage.tsx:38–54에서 현재 후원이 바뀔 때 조회한다. |
| 14. 오버레이 조회 실패 시 기본 볼륨 | ✅ 충족 | OverlayDonationsPage.test.tsx:146–153은 조회가 거부되어도 1회·0.7을 검사한다. overlay.ts:19–24에서 기본값을 반환한다. |
| 15. 알림이 하나씩 정확히 5초 표시 | ✅ 충족 | OverlayDonationsPage.test.tsx:156–166은 4,999ms와 5,000ms 및 다음 알림 종료를 확인한다. OverlayDonationsPage.tsx:8, 38–42는 5초 후 큐를 진행한다. |
| 16. 시작 전 후원은 읽지 않음 | ✅ 충족 | OverlayTtsPage.test.tsx:68–78은 시작 전 무음과 클릭 뒤 새 후원 한 건만 읽는 것을 확인한다. OverlayTtsPage.tsx:16–24에서 started인 경우에만 신규 후원을 추가한다. |
| 17. 후원 문장, 빈 메시지, 설정한 발화 볼륨과 속도 | ✅ 충족 | OverlayTtsPage.test.tsx:78, 81–90, 175–186 및 overlay.test.ts:21–23에서 문장·누락된 메시지·후원별 설정을 검사한다. overlay.ts:32–47은 문장과 발화 값을 구성한다. |
| 18. 첫 발화 종료 후 두 번째 재생 | ✅ 충족 | OverlayTtsPage.test.tsx:92–102는 첫 발화와 종료 콜백 전후의 호출 순서를 확인한다. OverlayTtsPage.tsx:26–36, 46–48은 종료 시 다음 큐를 진행한다. |
| 19. 오류 또는 30초 무응답에서 다음 발화 | ✅ 충족 | OverlayTtsPage.test.tsx:105–134는 오류, 29,999ms, 30,000ms, 늦은 콜백의 동작을 확인한다. OverlayTtsPage.tsx:32–53은 오류 및 타이머에서 진행하고 늦은 콜백을 무시한다. |
| 20. TTS 꺼짐과 일반 채팅은 읽지 않음 | ✅ 충족 | OverlayTtsPage.test.tsx:137–153은 각각을 다른 유효 후원과 섞어 올바른 발화만 확인한다. OverlayTtsPage.tsx:21, 39–43은 메시지 종류와 켜기를 확인한다. |
| 21. 음성 미지원 안내와 버튼 제한 | ✅ 충족 | OverlayTtsPage.test.tsx:166–172 및 StudioAlertsPage.test.tsx:217–223은 안내, 시작 버튼 부재, 켜진 설정에서 미리듣기 버튼의 비활성화를 확인한다. OverlayTtsPage.tsx:73–78 및 DonationAlertSettings.tsx:75는 공통 지원 판정을 적용한다. |
| 22. TTS 재생 링크와 안내 | ✅ 충족 | StudioAlertsPage.test.tsx:226–235는 실제 주소, 새 탭, Chrome 시작·탭 유지·OBS 안내를 확인한다. StudioAlertsPage.tsx:46–53 및 router.tsx:81에서 화면과 경로를 연결한다. |
| 23. OBS 알림 소리·Chrome 음성·OBS 믹서 | ⏸ 사용자 확인 보류 | 수동 확인 절에 절차가 있다. 실제 OBS 소리, 뒤로 보낸 Chrome 탭의 한국어 Google 음성과 믹서 출력은 미검증이다. |
| 24. OBS URL을 유지한 채 재저장 반영 | ⏸ 사용자 확인 보류 | 수동 확인 절에 절차가 있다. 실제 OBS·Chrome 환경의 다음 후원에서 설정 반영은 미검증이다. |

### 요약

자동 AC 22개 중 ✅ 22 / ⚠️ 0 / ❌ 0. OBS Web Audio 사전 확인과 수동 AC 2개는 사용자 확인으로 보류했다.

추가된 Oracle 시나리오의 실행 결과를 확인했다. JDBC가 실제 Oracle 23.26에 연결됐고 Flyway가 V15를 적용했다. 매퍼 테스트 4개 중 실패·건너뜀은 0개이며, 추가된 테스트가 실행됐다. 테스트는 재실행하지 않았다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. AC 1에서 새 테스트가 채널 존재, 설정 행 부재, 실제 서비스 호출과 고정된 기대값을 연결하는지 확인했다.

### 실행한 명령 목록

1. git status, git log, git show, Get-Content로 브랜치·갭 보완 커밋·최초 판정을 확인했다.
2. Get-Content .claude/harness.json, gh issue view 108로 시나리오 경로, 공식 AC 24개 및 Oracle 테스트 방식을 확인했다.
3. rg -n 및 Get-Content로 매퍼·서비스·컨트롤러와 테스트 단언을 확인했다. 매퍼 실행 XML의 테스트 4개, 실패·건너뜀 0개 및 실제 Oracle JDBC·Flyway V15 기록을 확인했다.
4. git diff ebb2674..HEAD 및 git diff --check로 Oracle 테스트와 문서만 바뀌었음을 확인했다. check-scenarios.mjs에서 시나리오 40개와 추가 테스트 40개가 일치했다.
5. rg -n으로 StudioAlertsPage, OverlayDonationsPage, OverlayTtsPage, overlay와 백엔드 설정 API의 구현 및 테스트 단언을 대조했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-03). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 🔴 1 — 저장 응답 뒤에 도착한 이전 설정이 화면을 덮어쓴다

- 위치 `frontend/src/pages/DonationAlertSettings.tsx:22`, `frontend/src/pages/DonationAlertSettings.tsx:26`
- 상황 설정 화면에 초기 값을 받은 뒤 탭에 돌아온다. 재조회가 저장 전 값을 읽고 응답이 지연되는 동안 볼륨을 바꿔 저장한다. PUT 성공 뒤 예전 GET이 도착하면 화면에 “저장했습니다”와 이전 볼륨이 함께 표시된다. 다시 저장하면 되돌아온 값이 서버에도 반영될 수 있다.
- 근거 성공 콜백이 `setQueryData`로 저장 결과를 기록하고 제출한 draft를 지운다. TanStack Query의 `setQueryData`는 진행 중인 재조회를 취소하지 않는다. 늦은 GET이 `Query.fetch`의 성공 경로에서 같은 캐시를 다시 쓰면, 폼은 `draft ?? query.data`에서 예전 응답을 사용한다.
- 제안 시나리오

  - [ ] [예외] `DonationAlertSettings` — should keep the saved values when a background settings fetch starts before save and resolves with the old values after save succeeds

### 🔴 2 — 늦게 실패한 설정 조회는 기본 알림음을 재생하지 않는다

- 위치 `frontend/src/pages/OverlayDonationsPage.tsx:42`, `frontend/src/pages/OverlayDonationsPage.tsx:44`, `frontend/src/pages/overlay.ts:23`
- 상황 후원이 들어올 때 API가 5초 넘게 응답하지 않다가 실패한다. 5초 뒤 시각 알림은 정상으로 내려가지만 실패 시 재생해야 하는 기본 알림음은 한 번도 나오지 않는다.
- 근거 설정 로더는 API가 거부되면 기본값을 돌려준다. 시각 알림의 5초 타이머가 먼저 끝나면 cleanup이 `active=false`로 만든다. 늦게 도착한 기본값은 재생 전에 무시된다. `/api/` 프록시나 프론트 요청에는 5초 이내에 완료 또는 실패를 확정하는 설정이 없다.
- 제안 시나리오

  - [ ] [예외] `OverlayDonationsPage` — should play the default alert tone once when a deferred settings fetch stays pending through the five second alert and then rejects

### 🟡 1 — TTS 속도 매핑의 키와 API 열거 값이 따로 유지된다

- 위치 `frontend/src/pages/overlay.ts:16`, `frontend/src/pages/overlay.ts:45`
- 프론트에서 이미 선언한 설정 타입과 속도 매핑 사이에 소문자 변환과 타입 단언이 들어가 있다. API 열거 값을 속도 매핑 키로 사용하면 컴파일러가 누락을 확인할 수 있고 단언을 제거할 수 있다.

### 요약

- 🔴 2 / 🟡 1 / ⚪ 0
- 첫 저장은 `@Transactional`에서 소유 채널 행을 `FOR UPDATE`로 잠근 뒤 `MERGE`한다. 같은 채널의 저장에 서로 다른 잠금이 쓰이거나 부분 쓰기가 남는 경로는 검토한 diff에서 찾지 못했다.
- OBS 브라우저의 무클릭 재생과 Chrome 온라인 음성·OBS 믹서의 실기기 동작은 사용자 후속 확인으로 남았다. AC 판정과 보안·의존성 감사는 별도 단계의 범위다.

### 실행한 명령 목록

1. `Get-Date`, `Get-Content`로 시작 시각과 리뷰 지침을 확인했다.
2. `Get-Content .claude/harness.json`, `git diff main...HEAD --stat`, `git diff main...HEAD --name-only`, `rg -n`으로 리뷰 범위와 문서 위치를 확인했다.
3. `git diff main...HEAD -- backend/src/main`, 프론트 운영 코드의 `git diff`, `Get-Content`로 시그니처·위험·PRD·계층 규칙과 실제 변경을 대조했다.
4. `Get-Content`, `rg -n`으로 채팅 수신·공통 API·두 오버레이와 TanStack Query의 데이터 갱신·재조회 동작을 확인했다.
5. `rg --files`, `rg -n`, `Get-Content`로 nginx API 경로, 서버 저장 잠금·제약, 이슈의 구체 동작을 확인했다. `git diff --check main...HEAD`는 오류 없이 끝났다. `Get-Content -Tail`로 문서 끝을 확인했다.
6. 시나리오 문서에 이 절을 붙였다. 테스트는 재실행하지 않았다.

### 결함 처리

- 🔴 1 고침. PUT 성공 뒤 해당 캐시 키에 진행 중인 GET을 취소하고 저장 응답으로 화면을 갱신한다.
- 🔴 2 고침. 설정 요청이 시각 알림의 5초 안에 끝나지 않으면 종료 시점에 기본 알림음을 한 번 예약한다. 뒤늦은 응답은 무시하고 각 후원은 5초씩 표시한다. 첫 소리가 끝난 뒤에 다음 소리가 시작하도록 예약한다.

## 보안 점검

| 점검 | 결과 |
| --- | --- |
| 타입 | Gradle `compileJava compileTestJava`가 통과했다. 프론트 타입 검사는 PR 검증 중 빌드 모드로 다시 실행했다. |
| 프론트 의존성 | `npm audit`에서 취약점 0건을 보고했다. MyBatis 슬라이스 스타터는 Gradle 테스트 의존성이다. |
| 비밀값과 로그 | 변경한 운영 소스에 비밀값 리터럴, 브라우저 노출 환경 변수, 개인정보 로깅이 없었다. 브랜치에 `.env` 파일 변경이 없었다. |
| 인가와 입력 | 공개 GET은 후원 알림 다섯 값만 반환한다. PUT은 스튜디오 역할·약관과 동일 출처 검사를 거치고, 인증 회원 ID로 자기 채널을 찾는다. 잘못된 입력을 저장 전에 거부하고 SQL에 파라미터를 바인딩한다. |

즉시 수정 및 권장 수정 항목은 발견하지 않았다. 측정용 `perf/`의 로그 패턴 검색 결과는 이번 변경 범위에 해당하지 않는다.

### 전체 테스트

보안 점검 8단계에서 백엔드와 프론트 전체 테스트를 각각 한 번 실행했다. 시각은 KST다.

| 스위트 | 시작–종료 | 결과 |
| --- | --- | --- |
| Gradle `test` | 18:12:02–18:16:20 | 853개 통과, 실패·건너뜀 0개. 종료 과정에서 Redis 재연결 경고가 있었다. |
| Vitest `npm test` | 18:16:20–18:16:50 | 41개 파일, 323개 통과, 실패·건너뜀 0개. |

OBS 사전 확인과 수동 AC 두 건은 미검증으로 남았다.

### PR 검증 중 타입 검사 보정

- 최초 PowerShell의 `npm exec -- tsc -b`는 종료 코드 0을 반환했으나 npm 실행 기록에 인수 구분자 `--`가 빠져 TypeScript의 빌드 모드를 검증하지 못했다. `npx.cmd tsc -b --verbose`는 앱 참조 프로젝트를 검사해 `ByRoleOptions.exact`의 TS2769 오류 6개를 재현했다.
- 테스트에서 시작과 저장 버튼의 접근성 이름 전체를 앵커 정규식으로 비교하도록 수정했다. `npx.cmd tsc -b --verbose`와 `npm.cmd run build`가 통과했고, 수정한 두 Vitest 파일은 25개가 모두 통과했다.
- `npm.cmd run lint`는 종료 코드 0이었다. TTS가 외부 채팅 수신을 대기열로 옮길 때 발생하는 효과 내 상태 갱신 경고 1건은 현재 수신 순서를 보존하기 위해 남겼다. 빌드에서 500 kB를 넘는 번들 경고가 있었다.
