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
- AC 23 — 로컬 스택의 OBS 브라우저 소스에 후원 오버레이를 넣는다. Chrome에서 TTS 재생 페이지를 열고 시작을 누른 뒤 탭을 뒤로 보낸다. 후원 시 OBS 알림 소리, Chrome의 Google 한국의 음성, OBS 오디오 믹서 신호를 확인한다. **미검증.**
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
