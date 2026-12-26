# 이슈 #181 — 내 정보에서 소셜 계정을 연결하고 해제한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/181
> PRD: `docs/result/prd/member.md`
> 담당: 미지정
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

---

## 시그니처

### 관련 ADR

- M5(소셜 로그인은 컨트롤러가 받는다): 흐름의 API 표, "연결", "본인 확인(연결·해제)", "판정 순서", "해제", "돌아온 뒤 가는 곳", "세션 ID 교체"
- M2(회원별 세션 색인): 해제하면 지금 세션만 남기고 이 회원의 다른 세션을 지운다
- M3(시도 제한은 비교 전에 센다): 본인 확인의 비밀번호도 로그인과 같은 카운터로 센다
- 확정 사양 2절 "소셜 로그인 (#182)"의 "연결과 해제", "실패했을 때"가 화면 동작의 기준이다

### 저장 구조

테이블은 바꾸지 않는다. `social_account`의 두 UNIQUE(#180)를 그대로 쓴다. 세션의 진행 중인 요청에 `linkMemberId`를 더한다. 이 값이 없으면 로그인 목적이다. 배포 전에 세션에 저장된 값(이 칸이 없음)은 `null`로 읽혀 로그인 목적으로 이어진다.

### 타입 — 백엔드 (`com.livestream.member`)

```java
// 새 파일. /api/me/social. 세션·요청에서 값을 꺼내고 세션에 진행 중인 요청을 넣는 일만 한다
@RestController class SocialLinkController {
    @GetMapping                    LinkedSocialAccounts linked(LoginMember)
    @PostMapping("/{provider}/start")   SocialStartResponse start(String provider, SocialLinkRequest body, LoginMember, HttpServletRequest)
    @PostMapping("/{provider}/unlink")  ResponseEntity<Void> unlink(String provider, SocialLinkRequest body, LoginMember, HttpServletRequest)
}

// 본문은 없어도 된다(비밀번호가 없는 회원). 형식 제한은 ChangePasswordRequest의 현재 비밀번호와 같다(64자 이하, 공백 없는 ASCII)
record SocialLinkRequest(String currentPassword) {}
record LinkedSocialAccounts(List<SocialProvider> linked) {}

// 본인 확인에 쓰는 값. loggedInAt은 세션의 로그인 시각이고 없으면 null이다
record IdentityProof(String currentPassword, Instant loggedInAt, String clientIp) {}

// 새 파일. 연결 시작과 해제의 판정
@Service class SocialLinkService {
    static final Duration RECENT_LOGIN_LIMIT = Duration.ofMinutes(10);
    LinkedSocialAccounts linked(long memberId)
    // 본인 확인 → 이미 연결했는지
    PendingSocialLogin begin(long memberId, SocialProvider provider, OAuth2AuthorizationRequest request, IdentityProof proof)
    // 본인 확인 → 회원 행 잠금 → 연결이 있는지(없으면 끝) → 마지막 로그인 방법인지 → 지우기 → 다른 세션 지우기
    void unlink(long memberId, SocialProvider provider, String currentSessionId, IdentityProof proof)
}

// 고침
record PendingSocialLogin(SocialProvider provider, OAuth2AuthorizationRequest request, Instant startedAt, Long linkMemberId)
SocialCallbackResult.Linked()          // 새 결과
SocialLoginFailure.ALREADY_LINKED      // 새 이유
SocialLoginService.complete(...)       // 인자는 그대로. linkMemberId가 있으면 확인한 뒤 로그인 대신 연결한다
OAuth2AuthorizationRequestResolver SocialClients.requestResolver()   // 두 컨트롤러가 함께 쓰게 SocialLoginController에서 옮긴다

// MemberService에서 뺀다. changePassword와 SocialLinkService가 함께 쓴다
void confirmPassword(Member member, String currentPassword, String clientIp)   // 세기 → 비교 → 성공이면 횟수 되돌리기
void deleteOtherSessions(long memberId, String currentSessionId)

// 매퍼
Optional<Member> MemberMapper.findByIdForUpdate(long id)                        // FOR UPDATE WAIT 5(기존 채널 잠금과 같은 값)
List<SocialProvider> SocialAccountMapper.findProviders(long memberId)           // 회사 이름순
void SocialAccountMapper.delete(long memberId, SocialProvider provider)
```

### API

| API | 비로그인 | 요청 | 응답 |
| --- | --- | --- | --- |
| `GET /api/me/social` | 401 | 없음 | 200 `{"linked":["GOOGLE"]}`. 꺼진 회사의 연결도 나온다 |
| `POST /api/me/social/{provider}/start` | 401 | 비밀번호가 있는 회원은 `{"currentPassword":"…"}`, 없는 회원은 본문 없음 | 200 `{"url":"…"}` |
| `POST /api/me/social/{provider}/unlink` | 401 | 위와 같다 | 204. 연결하지 않은 회사여도 204 |

돌아오기(`GET /api/auth/social/{provider}/callback`)에서 진행 중인 요청의 목적이 연결일 때다. 로그인 목적과, 진행 중인 요청이 없을 때는 #180 그대로다.

| 돌아온 요청 | `Location` | 진행 중인 요청 |
| --- | --- | --- |
| 회사나 state가 다름, 같은 state가 한 번 더 옴 | `/me/profile?social=expired` | 남긴다 |
| 지금 로그인한 회원이 시작한 회원과 다름 | `/me/profile?social=failed`. 회사를 부르지 않는다 | 지운다 |
| 시작한 지 10분이 지남 / 취소 / 그 밖의 실패 | `/me/profile?social=expired` / `cancelled` / `failed` | 지운다 |
| 확인 성공, 저장함(같은 계정이 이미 내 것인 경우 포함) | `/me/profile?social=linked`. 세션 ID를 바꾼다 | 지운다 |
| 확인 성공, 그 계정이 다른 회원의 것이거나 그 회사에 내 다른 계정이 이미 있음 | `/me/profile?social=already_linked` | 지운다 |

연결을 시작한 뒤 로그아웃하면 세션이 지워지고, 다시 로그인하면 진행 중인 요청이 지워진다. 그래서 이 표가 아니라 "진행 중인 요청이 없음"에 해당해 `/login?social=expired`, `/me/profile?social=expired`로 간다. 회원이 다른 경우는 정상 흐름에서 생기지 않고, 앞의 처리가 빠졌을 때를 막는다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 비밀번호가 있는 회원이 비밀번호를 빼거나 비움(횟수에 세지 않는다) | `INVALID_INPUT`(기존) | 400 |
| 비밀번호가 틀림 | `MEMBER_PASSWORD_MISMATCH`(기존) | 400 |
| 5번 틀려 막힘. 로그인과 비밀번호 변경도 함께 막힌다 | `MEMBER_LOGIN_BLOCKED`(기존) | 429 |
| 비밀번호가 없는 회원이 로그인한 지 10분이 됐거나 로그인 시각이 세션에 없음 | `RECENT_LOGIN_REQUIRED` "다시 로그인한 뒤 바꿀 수 있습니다" | 403 |
| 이미 연결한 회사의 연결 시작 | `SOCIAL_PROVIDER_LINKED` "이미 연결한 소셜 로그인입니다" | 409 |
| 해제하면 로그인할 방법이 남지 않음 | `SOCIAL_LAST_LOGIN_METHOD` "로그인할 방법이 하나뿐이라 해제할 수 없습니다" | 409 |
| 모르는 회사. 연결 시작은 꺼진 회사도 | `SOCIAL_PROVIDER_NOT_FOUND`(기존). 본인 확인보다 먼저 본다 | 404 |

### 타입 — 프론트

```ts
// api/members.ts
fetchLinkedSocial(): Promise<{ linked: SocialProvider[] }>
startSocialLink(provider: SocialProvider, currentPassword?: string): Promise<{ url: string }>
unlinkSocial(provider: SocialProvider, currentPassword?: string): Promise<void>

// components/socialProviders.ts — 회사 이름·아이콘 목록. SocialLoginButtons에서 옮긴다
// components/useSocialStart.ts — 회사 화면으로 옮기는 동안 버튼을 막고, 뒤로 가기나 10초 뒤에 다시 여는 처리. SocialLoginButtons에서 옮긴다
```

### 컴포넌트 Props

```ts
SocialAccounts({ memberId: number; hasPassword: boolean })   // pages/SocialAccounts.tsx. 내 정보의 "소셜 계정" 구역
```

- 켜진 회사와 이미 연결한 회사만 한 줄씩 보인다. 이름, "연결됨"·"연결 안 됨", [연결] 또는 [해제] 버튼이다. 보일 회사가 없으면 구역을 그리지 않는다
- 비밀번호가 있는 회원은 버튼을 누르면 그 줄 아래에 현재 비밀번호 칸과 [확인]·[취소]가 나온다. 비밀번호가 없는 회원은 누르면 바로 요청한다
- 실패하면 서버 문구를 보인다. 해제하면 "연결을 해제했습니다. 다른 기기에서는 로그아웃됩니다"를 보이고 목록을 다시 조회한다
- `SocialLoginNotice`에 두 문구를 더한다. `linked` "소셜 계정을 연결했습니다", `already_linked` "이미 다른 계정에 연결된 소셜 계정입니다"

### 판단이 갈렸던 지점

- **해제의 다른 세션 지우기는 커밋 직전(같은 트랜잭션 안)에 한다.** 비밀번호 변경처럼 커밋 뒤에 하면, 그때 Redis가 실패했을 때 연결은 이미 지워졌고 다시 눌러도 "연결 없음 → 204"라 다른 기기의 로그인을 지울 기회가 없다. 안에서 하면 실패할 때 해제도 되돌아가 다시 누를 수 있다. 대신 회원 행을 Redis 호출(명령마다 최대 2초) 동안 더 잡는다. 그 회원의 해제끼리만 기다린다
- **연결에 성공하면 세션 ID를 바꾼다**(PRD M5 "세션 ID 교체"). 같은 브라우저의 다른 탭에 열린 채팅은 옛 세션으로 확인하므로 다시 로그인했을 때처럼 새로 고쳐야 이어진다
- **새 클래스 둘로 나눈다.** 연결 시작과 해제는 본인 확인·잠금·세션 지우기를 쓰고 로그인은 쓰지 않는다. `SocialLoginService`에 넣으면 생성자와 기존 테스트까지 바뀐다. 돌아오기는 확인 코드가 같아 `SocialLoginService`에 둔다
- **해제가 커밋된 뒤 다른 세션을 한 번 더 지운다**(코드 리뷰 🔴 2). 커밋 전에 지운 뒤 커밋하기 전까지는 해제할 계정으로 로그인할 수 있고, 그 세션은 처음 지운 목록에 없다. 두 번째 지우기만 실패하면 해제는 끝난 채 오류로 답한다. 다시 누르면 204이고 세션을 다시 지우지 않아 그 틈에 로그인한 기기만 남을 수 있다

### 이 이슈에서 만들지 않는 것

- 비밀번호 만들기, 계정 합치기, 회원 탈퇴(PRD "하지 않을 것")
- 실제 회사와의 연결 확인. 앱을 등록한 뒤 손으로 한다
- 회사 쪽의 앱 연결 끊기. 우리 쪽 연결만 지운다

---

## 범위 확인

| 이슈의 "건드리는 것" | 시그니처 | 판정 |
| --- | --- | --- |
| 저장 구조 없음, 세션의 진행 중인 요청에 목적과 회원 id | `PendingSocialLogin.linkMemberId` 하나 | 안 |
| API 3개, 돌아오기의 연결 목적, 오류 코드 3개 | 그대로 | 안 |
| 고칠 기존 파일(#180의 컨트롤러와 서비스, `MemberService`, `MemberMapper`, `ErrorCode`, `MyPage`, `api/members.ts`, 관련 테스트) | 같은 파일. #180의 `SocialClients`, `PendingSocialLogin`, `SocialCallbackResult`, `SocialLoginFailure`, `SocialAccountMapper`를 포함한다 | 안 |
| 목록에 없음 | `SocialLoginNotice.tsx` — 연결 결과 문구 둘 | 밖 — AC 4의 이유 표시에 필요하다. 시그니처 게이트에서 승인받음 |
| 목록에 없음 | `SocialLoginButtons.tsx` — 회사 목록과 버튼 막기 처리를 파일 둘로 옮겨 내 정보와 함께 쓴다. 로그인 화면의 동작은 그대로다 | 밖 — 옮기지 않으면 #180의 리뷰에서 고친 처리(두 번 누름, 뒤로 가기, 이동 멈춤)를 복사해야 한다. 시그니처 게이트에서 승인받음 |
| 목록에 없음 | `docs/design.md` 공통 부품 표의 소셜 로그인 줄(내 정보도 쓴다) | 밖 — 한 줄. 시그니처 게이트에서 승인받음 |

---

## 테스트 시나리오

회사와 주고받는 시나리오는 #180의 가짜 회사 서버로 확인한다. `begin`·`unlink`는 `SocialLinkService`의 메서드다.

### 정상

- [x] [정상] `GET /api/me/social` — should list only the providers this member has linked when another member has linked others
- [x] [정상] `POST /api/me/social/{provider}/start` — should return a url of the company with a new state when a member sends the correct password
- [x] [정상] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=linked and log in as the same member with that account after logout when a member with a password links Google
- [x] [정상] `GET /api/auth/social/{provider}/callback` — should link another provider when a social member who just logged in returns
- [x] [정상] `GET /api/auth/social/{provider}/callback` — should redirect both to /me/profile?social=linked when one member returns with the same account from two browsers
- [x] [정상] `POST /api/me/social/{provider}/unlink` — should keep this device logged in and log out the other device when a link is removed
- [x] [정상] `POST /api/me/social/{provider}/unlink` — should treat the account as unknown when it logs in after being unlinked
- [x] [정상] `POST /api/me/social/{provider}/unlink` — should remove the only link when the member has a password
- [x] [정상] `unlink` — should remove the link of a disabled provider when an enabled one is left
- [x] [정상] `SocialAccounts` — should list enabled or linked providers and hide a provider that is disabled and not linked when both lookups finish
- [x] [정상] `SocialAccounts` — should send the typed password and move to the returned url when a member with a password links a provider
- [x] [정상] `SocialAccounts` — should start without asking a password when a member without a password links a provider
- [x] [정상] `SocialAccounts` — should show the provider as not linked and tell that other devices are logged out when unlinking succeeds
- [x] [정상] `SocialLoginNotice` — should show 소셜 계정을 연결했습니다 as a status when the address has linked
- [x] [정상] `MyPage` — should show Google as 연결됨 when the member has linked Google

### 경계

- [x] [경계] `begin` — should accept a member without a password when 9 minutes 59 seconds have passed since login
- [x] [경계] `begin` — should throw RECENT_LOGIN_REQUIRED when exactly 10 minutes have passed since login
- [x] [경계] `begin` — should throw RECENT_LOGIN_REQUIRED when the login time is unknown
- [x] [경계] `begin` — should accept a member with a password when the password is correct and the login was days ago
- [x] [경계] `unlink` — should throw RECENT_LOGIN_REQUIRED and keep the link when exactly 10 minutes have passed since login
- [x] [경계] `POST /api/me/social/{provider}/start` — should accept the correct password when it was wrong four times before
- [x] [경계] `POST /api/me/social/{provider}/unlink` — should block unlink, link and email login with 429 when linking and unlinking got five wrong passwords in total
- [x] [경계] `POST /api/me/social/{provider}/start` — should return 400 without counting when the password is missing or blank five times
- [x] [경계] `POST /api/me/social/{provider}/unlink` — should return 400 without counting when the password is missing or blank five times
- [x] [경계] `GET /api/auth/social/{provider}/callback` — should link only the first one and redirect the second to /me/profile?social=already_linked when two browsers return with different accounts of one provider
- [x] [경계] `GET /api/auth/social/{provider}/callback` — should change the session id and keep the 7 day idle timeout when an account is linked
- [x] [경계] `unlink` — should remove only one link and throw SOCIAL_LAST_LOGIN_METHOD for the other when two service instances unlink two links of a member without a password at once
- [x] [경계] `POST /api/me/social/{provider}/unlink` — should return 204 and keep the other device logged in when the provider is not linked
- [x] [경계] `SocialAccounts` — should render nothing when no provider is enabled or linked
- [x] [경계] `SocialAccounts` — should block the buttons when the start answered and the browser is still moving to the company page
- [x] [경계] `MyPage` — should drop the linked notice when the member unlinks after linking

### 예외

- [x] [예외] `POST /api/me/social/{provider}/start` — should return 400 MEMBER_PASSWORD_MISMATCH when the password is wrong
- [x] [예외] `POST /api/me/social/{provider}/unlink` — should return 400 MEMBER_PASSWORD_MISMATCH and keep the link when the password is wrong
- [x] [예외] `POST /api/me/social/{provider}/start` — should return 400 INVALID_INPUT when the password is longer than 64 characters
- [x] [예외] `POST /api/me/social/{provider}/start` — should return 403 RECENT_LOGIN_REQUIRED when a member without a password logged in more than 10 minutes ago
- [x] [예외] `POST /api/me/social/{provider}/start` — should return 409 SOCIAL_PROVIDER_LINKED when the provider is already linked
- [x] [예외] `POST /api/me/social/{provider}/start` — should return 404 SOCIAL_PROVIDER_NOT_FOUND without counting an attempt when the provider is unknown
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=already_linked and keep both members' links when the account belongs to another member
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=expired and link nobody when the member logged out after starting to link
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=expired and link nobody when another member logged in after linking started
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=failed and link nobody when the pending link belongs to another member
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=expired and let the pending link finish when the state differs
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=cancelled when the member cancels linking at the provider
- [x] [예외] `unlink` — should throw SOCIAL_LAST_LOGIN_METHOD and keep the link when only a disabled provider would be left
- [x] [예외] `unlink` — should keep the link when deleting the other sessions fails
- [x] [예외] `/api/me/social` — should return 401 when a visitor without login lists, links or unlinks
- [x] [예외] `SocialAccounts` — should show the server message and keep the password field when the password is wrong
- [x] [예외] `SocialAccounts` — should show 다시 로그인한 뒤 바꿀 수 있습니다 when the login is too old
- [x] [예외] `SocialAccounts` — should still show a linked provider with its unlink button when the enabled provider lookup fails
- [x] [예외] `SocialAccounts` — should show the error when the linked provider lookup fails
- [x] [예외] `SocialLoginNotice` — should show 이미 다른 계정에 연결된 소셜 계정입니다 when the address has already_linked
- [x] [예외] `MyPage` — should show the reason when the member returns with already_linked

### 리뷰 후 추가

- [x] [예외] `SocialAccounts` — should not unlink the provider when the list is refetched as linked after the password field for linking was opened
- [x] [경계] `unlink` — should log out a device that logged in with the removed account when its login finished after the other sessions were deleted and before the unlink committed
- [x] [예외] `SocialAccounts` — should show the provider as linked when starting to link fails because it was already linked elsewhere

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `/api/me/social` — should return 401 when a visitor without login lists, links or unlinks | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:73` | #1 |

---

## 기대값이 바뀌는 기존 테스트

없음

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `backend/src/test/java/com/livestream/member/SocialLoginServiceTest.java:68` | `PendingSocialLogin` 생성자에 `linkMemberId` 자리의 `null`(로그인 목적)을 더한다 |
| `frontend/src/pages/MyPage.test.tsx:8` | `../api/members.ts` 가짜에 새 함수 셋을 더하고 `../api/auth.ts`를 가짜로 바꾼다 |
| `backend/src/test/java/com/livestream/member/MemberSignUpIntegrationTest.java:103`, `OperatorAccountIntegrationTest.java:141` | 직접 만든 `MemberMapper` 가짜에 새 메서드 `findByIdForUpdate`를 넘기는 코드를 더한다(Red에서 발견. 시나리오 승인에 들어 있는 준비 코드 수정이다) |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 비밀번호를 넣고 Google 연결 → 연결됨으로 보임, 로그아웃 뒤 Google로 로그인하면 같은 회원 | 테스트 | 콜백 linked and log in as the same member, `GET /api/me/social` list, `MyPage` 연결됨, `SocialAccounts` send the typed password |
| 2. 틀린 비밀번호 → `MEMBER_PASSWORD_MISMATCH`, 5번이면 로그인과 함께 15분 막힘, 빼면 400이고 세지 않음 | 테스트 | start·unlink MISMATCH, wrong four times before(4번), five wrong passwords in total(5번, 이메일 로그인까지 429), missing or blank five times(start·unlink).<br>뺀 경계: 15분 전후 — 같은 카운터라 이 이슈가 바꾸지 않고 `LoginAttemptLimiterTest`가 만료를 지킨다 |
| 3. 소셜 회원이 10분 안이면 연결됨, 지나면 403과 문구 | 테스트 | 콜백 who just logged in, `begin` 9분 59초·정확히 10분, start 403, `SocialAccounts` 문구 |
| 4. 다른 회원의 소셜 계정 → `already_linked`, 이유가 보임, 두 회원의 연결은 그대로 | 테스트 | 콜백 keep both members' links, `SocialLoginNotice`·`MyPage` already_linked |
| 5. 이미 연결 → 409. 두 브라우저에서 다른 계정 → 먼저 온 것만 | 테스트 | start 409 SOCIAL_PROVIDER_LINKED, 콜백 link only the first one |
| 6. 로그아웃 → `/login?social=expired`, 다른 회원 → `/me/profile?social=expired`, 연결 없음 | 테스트 | 콜백 logged out after starting·another member logged in |
| 7. 두 연결을 동시에 해제 → 하나만, 다른 요청은 409, 서버 2대에서도 같음 | 테스트 | `unlink` two service instances at once. 서비스 객체를 따로 둘 만들고 실제 Oracle을 함께 쓴다. 두 요청이 모두 연결 2개를 읽은 뒤에 지우게 맞춰, 행 잠금이 없으면 늘 실패하게 한다. 409는 `ErrorCode`가 정한다 |
| 8. 켜진 회사와 꺼진 회사 → 켜진 쪽 해제는 409, 꺼진 쪽은 해제됨 | 테스트 | `unlink` only a disabled provider would be left·link of a disabled provider |
| 9. 해제한 기기는 유지, 다른 기기는 풀림, 그 계정으로 로그인 안 됨. 연결하지 않은 회사는 204이고 다른 기기도 그대로 | 테스트 | unlink keep this device·treat the account as unknown·204 and keep the other device |
| 10. 비로그인 → 401 | 테스트 | `/api/me/social` 401(세 API) |

**커버리지:** AC 10개 / 시나리오 52개 / 미커버 0개 / 테스트 아닌 확인 0개

**AC에 없는데 더한 시나리오** (PRD M5, 승인받은 시그니처, 아래 위험 표에서 왔다)

- 같은 계정으로 두 브라우저에서 돌아옴, 세션 ID 교체, 회원이 다른 진행 중인 요청, state 불일치, 취소
- 로그인 시각을 모를 때, 비밀번호가 있는 회원은 로그인 시각을 보지 않는 것, 비밀번호가 있으면 하나뿐인 연결도 해제되는 것
- 65자 비밀번호, 모르는 회사, 다른 세션 지우기의 실패
- 화면의 조회 실패, 보일 회사가 없음, 이동 중 버튼 막기, 해제한 뒤 연결 안내 지우기

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 진행 중인 연결이 시작한 사람이 아닌 회원에게 붙어 남이 그 계정으로 들어온다 | 시나리오 | [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=failed and link nobody when the pending link belongs to another member |
| 해제 도중 Redis가 실패해 연결만 지워지고 다른 기기의 로그인이 남는다 | 시나리오 | [예외] `unlink` — should keep the link when deleting the other sessions fails |
| 로그인 시각이 없는 옛 세션이 10분 확인을 통과한다 | 시나리오 | [경계] `begin` — should throw RECENT_LOGIN_REQUIRED when the login time is unknown |
| 다른 사이트가 로그인한 회원에게 연결이나 해제를 시킨다 | 이미 막힘 | `backend/src/main/java/com/livestream/common/security/OriginValidationFilter.java:48`. 돌아오기는 세션의 state가 막는다 |
| 회사의 답을 기다리는 최대 10초 사이에 다른 기기에서 비밀번호를 바꾸거나 연결을 해제해도, 이미 본인 확인을 마친 연결은 저장된다 | 범위 밖 | 옛 비밀번호를 아는 사람이 그 순간에 맞춰야 한다. 저장된 연결은 내 정보에 보이고 해제할 수 있다. 막으려면 저장 직전에 세션이 살아 있는지 다시 봐야 한다 |

---

## Red 기록

- 백엔드(`./gradlew test --tests …`, 파일 3개): 종료 코드 1. 새 테스트 37개 중 36개 실패, 1개는 선언한 대로 통과. `SocialLoginServiceTest`의 기존 테스트 6개는 통과
- 프론트(`npx vitest run …`, 파일 3개): 종료 코드 1. 새 테스트 15개 모두 실패. 기존 테스트 4개는 통과
- `check-scenarios.mjs 181 main`: 불일치 0

### 기존 구현으로 통과

- `should return 401 when a visitor without login lists, links or unlinks` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:73`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

- `should return 400 INVALID_INPUT when the password is longer than 64 characters` — 원인: stub 컨트롤러에 `@Valid`가 있어 구현 없이도 거절됐다 / 고친 것: stub에서 `@Valid`를 뺐다. 테스트는 그대로다 / 고친 뒤 실패: `UnsupportedOperationException: not implemented`

### stub

`SocialLinkController`, `SocialLinkService`, `MemberService`의 `confirmPassword`·`deleteOtherSessions`, 매퍼 메서드 셋(SQL 없음), 값 타입 셋, `ErrorCode` 셋, `api/members.ts`의 함수 셋, `pages/SocialAccounts.tsx`. `PendingSocialLogin`에 칸이 늘어 `SocialLoginService.begin`이 `null`(로그인 목적)을 넘기게 한 줄 고쳤다. `SocialCallbackResult.Linked`는 컨트롤러의 `switch`가 컴파일되지 않아 Green에서 더한다

---

## Green 기록

- 백엔드 `com.livestream.member`·`com.livestream.common` 패키지 263개, 프론트 `src/pages`·`src/components`·`src/api` 755개 통과. 이번 이슈의 테스트 52개를 포함한다. 첫 실행에서 모두 통과했다
- 프론트 `lint`(기존 경고 2개)와 `build` 통과. `check-green-tests.mjs` 종료 코드 0(Red 뒤로 테스트를 고치지 않았다)
- 커버리지: 설정에 명령이 없어 재지 않았다
- 화면: 모의 응답으로 그린 내 정보를 창 없는 Chrome의 360px `iframe`에서 봤다. 문서 너비 360px로 가로로 넘치지 않고, 비밀번호 칸을 펼친 줄도 잘리지 않는다. 버튼 높이는 공통 부품과 같은 40px이다
- 실제 회사와의 연결은 확인하지 않았다

### 장치에 기대는 테스트

- `should remove only one link and throw SOCIAL_LAST_LOGIN_METHOD for the other when two service instances unlink two links of a member without a password at once` — `backend/src/main/resources/mapper/member/MemberMapper.xml:41`의 `FOR UPDATE WAIT 5`
- `should keep the link when deleting the other sessions fails` — `backend/src/main/java/com/livestream/member/SocialLinkService.java:62`의 `transactionTemplate`(연결 삭제를 되돌린다)
- `should link only the first one and redirect the second to /me/profile?social=already_linked when two browsers return with different accounts of one provider` — `V35__create_social_account.sql:17`의 `uk_social_account_member`
- `should redirect to /me/profile?social=already_linked and keep both members' links when the account belongs to another member` — `V35__create_social_account.sql:15`의 `uk_social_account_subject`

- `should log out a device that logged in with the removed account when its login finished after the other sessions were deleted and before the unlink committed` — `SocialLinkService.java`의 `unlink`에서 커밋 뒤에 다시 부르는 `deleteOtherSessions`(리뷰 후 추가). 고치기 전 코드에서 실패하는 것을 봤다

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

약칭: `통합` = `backend/src/test/java/com/livestream/member/SocialLinkIntegrationTest.java`, `단위` = 같은 폴더의 `SocialLinkServiceTest.java`, `화면` = `frontend/src/pages/SocialAccounts.test.tsx`. 구현 클래스는 `backend/src/main/java/com/livestream/member/`에 있다.

### AC 1 — Given 이메일로 가입한 회원, When 현재 비밀번호를 넣고 Google 연결을 마친다, Then 연결됨으로 보이고 로그아웃 뒤 Google로 로그인하면 같은 회원이다

✅ 충족
- 테스트: `should redirect to /me/profile?social=linked and log in as the same member …` (통합:276), `should list only the providers this member has linked …` (통합:158), `should send the typed password and move to the returned url …` (화면:71), `should show Google as 연결됨 …` (`frontend/src/pages/MyPage.test.tsx:66`)
- 구현: `SocialLinkService.begin()` (:48), `SocialLoginService.link()` (:95), `frontend/src/pages/SocialAccounts.tsx:90`
- 근거: 실제 Oracle·Redis에서 연결 → 로그아웃(401 확인) → Google 로그인 → 회원 id가 처음 회원과 같음을 단언한다. 회사만 가짜 서버다

### AC 2 — Given 이메일로 가입한 회원, When 틀린 비밀번호로 연결이나 해제를 시작한다, Then `MEMBER_PASSWORD_MISMATCH`, 5번 틀리면 로그인과 함께 15분 막힘, 빼면 400이고 세지 않음

✅ 충족
- 테스트: 연결·해제 MISMATCH(통합:226, 525), 4번 틀린 뒤 통과(통합:204), 합쳐 5번이면 해제·연결·이메일 로그인 모두 429(통합:481), 빠짐·빈 값 5번 뒤에도 통과(통합:215, 499)
- 구현: `SocialLinkService.confirmIdentity()` (:83, 빈 값은 :93에서 세기 전에 거절), `MemberService.confirmPassword()`
- 근거: 4번과 5번의 양쪽 경계가 있다. `뺀 경계`(15분 전후)는 성립한다. 로그인과 같은 `LoginAttemptLimiter`의 이메일 카운터를 쓰고, 15분 창과 만료 뒤 새로 세는 것은 `LoginAttemptLimiterTest.java:85, 207`이 확인한다

### AC 3 — Given 소셜로 가입한 회원, When 로그인한 지 10분 안에 다른 회사를 연결한다, Then 연결된다. 지났으면 403과 문구

✅ 충족
- 테스트: 방금 로그인한 회원의 연결(통합:292), 9분 59초 통과·정확히 10분 거절(단위:76, 86), 11분 전 로그인이면 403(통합:238), 화면 문구(화면:148)
- 구현: `SocialLinkService.java:87`, 문구는 `ErrorCode.java:32`, 표시는 `SocialAccounts.tsx:114`
- 근거: 이웃한 두 경계값이 모두 있다. 해제에도 정확히 10분 경계가 있다(단위:124)

### AC 4 — Given 다른 회원에게 연결된 소셜 계정, When 내 계정에 연결한다, Then `already_linked`, 이유가 보이고 두 회원의 연결은 그대로다

✅ 충족
- 테스트: `… keep both members' links when the account belongs to another member` (통합:358), `MyPage.test.tsx:90`, `frontend/src/components/SocialLoginNotice.test.tsx:41`
- 구현: `SocialLoginService.link()` (:95~104), `V35__create_social_account.sql:15`, `SocialLoginNotice.tsx:7`
- 근거: 두 회원의 연결 목록을 DB에서 각각 정확히 비교한다. 변이 검사에서 `uk_social_account_subject`를 빼면 `linked`로 바뀌어 실패하고, 내 계정인지 보는 판정을 없애도 실패한다

### AC 5 — Given 이미 Google을 연결한 회원, When Google 연결을 다시 시작한다, Then 409. 두 브라우저에서 다른 계정으로 돌아오면 먼저 온 것만 연결

✅ 충족
- 테스트: `should return 409 SOCIAL_PROVIDER_LINKED …` (통합:250), `should link only the first one …` (통합:324)
- 구현: `SocialLinkService.java:51`, `SocialLoginService.link()` (:95), `V35__create_social_account.sql:17`
- 근거: 두 브라우저가 모두 시작을 마친 뒤 차례로 돌아오고, DB에 먼저 온 계정 하나만 남는 것을 본다. 저장 전에 미리 조회하는 코드가 없고 DB 제약이 판정하므로 동시에 와도 같다. 변이 검사에서 `uk_social_account_member`를 빼면 실패하고, 시작할 때의 확인을 빼면 409 테스트가 실패한다

### AC 6 — Given 연결을 시작한 뒤 로그아웃했거나 다른 회원으로 로그인했다, When 회사에서 돌아온다, Then `/login?social=expired` / `/me/profile?social=expired`, 연결 없음

✅ 충족
- 테스트: 통합:375(로그아웃), 통합:388(다른 회원), 통합:401(앞의 처리가 빠졌을 때의 방어)
- 구현: `SocialLoginController.java:76`, `MemberSession.java:50`
- 근거: 이동 주소와 함께, 그 소셜 계정의 연결이 DB 전체에 0건임을 단언한다

### AC 7 — Given 비밀번호 없이 연결 2개인 회원, When 두 연결을 동시에 해제한다, Then 하나만 해제되고 다른 요청은 409. 서버 2대에서도 같다

✅ 충족
- 테스트: `should remove only one link and throw SOCIAL_LAST_LOGIN_METHOD for the other when two service instances …` (통합:562)
- 구현: `SocialLinkService.unlink()` (:60~72), `backend/src/main/resources/mapper/member/MemberMapper.xml:41`, 409는 `ErrorCode.java:30`
- 근거: 서비스 객체 둘이 실제 Oracle을 함께 쓰고 JVM 안의 락은 없다. 결과가 성공 하나와 `SOCIAL_LAST_LOGIN_METHOD` 하나이고 남은 연결이 1개임을 본다. 변이 검사에서 `FOR UPDATE WAIT 5`를 빼면 둘 다 성공해 실패한다

### AC 8 — Given 비밀번호 없이 켜진 회사와 꺼진 회사를 하나씩 연결한 회원, When 켜진 회사를 해제한다, Then 409, 꺼진 회사는 해제된다

✅ 충족
- 테스트: 통합:591(켜진 쪽 거절, 연결 둘 다 남음), 통합:552(꺼진 쪽 해제, 켜진 쪽만 남음)
- 구현: `SocialLinkService.canLogInWithout()` (:77~79). 해제 컨트롤러는 켜졌는지를 보지 않아 꺼진 회사도 받는다(`SocialLinkController.unlink()`)
- 근거: 양쪽 모두 DB에 남은 회사를 정확히 비교한다. 마지막 방법 확인을 빼는 변이를 통합:591이 잡았다

### AC 9 — Given 두 기기에서 로그인한 회원, When 한 기기에서 연결을 해제한다, Then 그 기기는 유지, 다른 기기는 풀림, 해제한 계정으로 로그인 불가. 연결하지 않은 회사는 204이고 다른 기기도 그대로

✅ 충족
- 테스트: 통합:444(이 기기 200, 다른 기기 401), 통합:458(해제한 계정은 처음 보는 계정으로 `/signup/social`), 통합:512(204, 다른 기기 200)
- 구현: `SocialLinkService.java:65`(연결이 없으면 끝), `:71~72`, `MemberService.deleteOtherSessions()`
- 근거: 실제 Redis 세션으로 두 브라우저의 로그인 상태를 각각 확인한다

### AC 10 — Given 비로그인, When 연결·해제·연결 조회 API를 부른다, Then 401이다

✅ 충족
- 테스트: `should return 401 when a visitor without login lists, links or unlinks` (통합:177)
- 구현: `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:73`
- 근거: 세 API를 각각 불러 401과 `UNAUTHENTICATED`를 단언한다

### 요약

```
AC 10개 중 — ✅ 10 / ⚠️ 0 / ❌ 0
```

### 변이 검사

변이마다 실패할 테스트를 먼저 적고 세 묶음으로 돌렸다. 세 묶음 모두 예상한 테스트만 실패했다. 한 묶음은 통합 테스트 32개다.

| 묶음 | 뺀 장치 | 실패한 테스트 | 결과 |
| --- | --- | --- | --- |
| A | `MemberMapper.xml:41`의 `FOR UPDATE WAIT 5` | 통합:562 (둘 다 성공) | 잡음 |
| A | `V35`의 `uk_social_account_member` | 통합:324 (`linked`가 나옴) | 잡음 |
| B | `SocialLinkService.java:62`의 `transactionTemplate` | 통합:604 (Google 연결이 지워진 채 남음), 통합:562 (트랜잭션이 없으면 잠금도 바로 풀려 함께 실패. 예상한 것) | 잡음 |
| B | `V35`의 `uk_social_account_subject` | 통합:358 (`linked`가 나옴) | 잡음 |
| C | `SocialLinkService.java:51`의 이미 연결했는지 확인 | 통합:250 | 잡음 |
| C | `SocialLinkService.java:68`의 마지막 로그인 방법 확인 | 통합:562, 통합:591 | 잡음 |
| C | `SocialLoginService.java:100`의 내 계정인지 판정(늘 내 것으로) | 통합:324, 통합:358 | 잡음 |

- 마이그레이션 변이는 실행마다 새로 만드는 Oracle 사용자(`T_…`)에만 적용됐다. 다른 실행과 checksum을 나누지 않으며, 그 사용자는 2시간이 지난 뒤의 실행이 지운다(`TestcontainersConfiguration`)
- 원본 복원 뒤 `git status --short`와 `git diff --stat`이 비었고, 원본으로 다시 돌려 통과했다. `backend/build`에 복사된 마이그레이션과 매퍼도 원본이다

### 추가 시나리오 제안

없음

### 가짜 테스트 목록

AC를 맡은 가짜 테스트는 없다.

- (선택) `SocialAccounts.test.tsx:148`은 문구를 가짜 응답으로 넣고 그대로 보이는지만 본다. 서버가 그 문구를 주는지는 `ErrorCode.java:32`를 읽어 확인했다. 통합:246에서 `message`까지 단언하면 문구가 바뀌는 것도 잡는다

### 실행한 명령

이슈 본문은 프롬프트에 있어 `gh issue view`를 부르지 않았다.

```
1. git status --short, git diff --stat main...HEAD          → 시작할 때 변경 없음, 파일 36개가 다름
2. cat·Read로 시나리오 문서, 구현, 테스트, dev-setup.md       → 본문의 근거를 확인
3. docker ps                                               → 재사용하는 테스트 Oracle과 compose 스택이 떠 있음(건드리지 않음)
4. grep uk_social_account backend/src                      → V35와 SocialLoginIntegrationTest:738에서만 씀
5. ./gradlew test --tests "SocialLinkIntegrationTest*" (A)  → 32개 중 2개 실패, 예상과 같음
6. 같은 명령 (B)                                            → 32개 중 3개 실패, 예상과 같음
7. 같은 명령 (C)                                            → 32개 중 5개 실패, 예상과 같음
8. 원본 복원 뒤 git status --short, git diff --stat          → 변경 없음
9. ./gradlew test (SocialLinkIntegrationTest, SocialLinkServiceTest, SocialLoginServiceTest, LoginAttemptLimiterTest) → 57개 모두 통과
10. npx vitest run (SocialAccounts, MyPage, SocialLoginNotice) → 19개 모두 통과
11. grep으로 backend/build의 V35·MemberMapper.xml 확인        → 원본 내용
```

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

약칭: 구현 클래스는 `backend/src/main/java/com/livestream/member/`에 있다.

### 범위 대조

- ✅ 저장 구조 없음(마이그레이션 변경 0개), 세션의 진행 중인 요청에 회원 id — `PendingSocialLogin.java`
- ✅ `GET /api/me/social`, `POST /api/me/social/{provider}/start`, `POST /api/me/social/{provider}/unlink` — `SocialLinkController.java`, `SocialLinkService.java`, `SocialLinkRequest.java`, `LinkedSocialAccounts.java`, `IdentityProof.java`
- ✅ 돌아오기의 연결 목적 — `SocialLoginController.java`, `SocialLoginService.java`, `SocialCallbackResult.java`, `SocialLoginFailure.java`, `SocialClients.java`, `SocialAccountMapper.java`, `SocialAccountMapper.xml`
- ✅ 새 오류 코드 3개 — `backend/src/main/java/com/livestream/common/error/ErrorCode.java`
- ✅ 현재 비밀번호 확인과 다른 세션 지우기를 함께 쓰게 뺌 — `MemberService.java`
- ✅ 회원 행 잠금(PRD M5 "해제"와 이슈가 정한 장치) — `MemberMapper.java`, `MemberMapper.xml`
- ✅ 내 정보 화면과 API 함수 — `frontend/src/pages/MyPage.tsx`, `frontend/src/pages/SocialAccounts.tsx`, `frontend/src/pages/SocialAccounts.module.css`, `frontend/src/api/members.ts`
- ✅ 연결 결과 문구(목록 밖이지만 시그니처 게이트에서 승인) — `frontend/src/components/SocialLoginNotice.tsx`
- ✅ 회사 목록과 버튼 막기 처리를 옮김(목록 밖이지만 시그니처 게이트에서 승인) — `frontend/src/components/SocialLoginButtons.tsx`, `socialProviders.ts`, `useSocialStart.ts`. 로그인 화면의 조건과 처리는 옮기기 전과 같다
- ✅ 공통 부품 표 한 줄(목록 밖이지만 시그니처 게이트에서 승인) — `docs/design.md`
- ✅ 준비 코드만 고침: 생성자 인자 `null` — `backend/src/test/java/com/livestream/member/SocialLoginServiceTest.java:71`
- ✅ 준비 코드만 고침: 매퍼 가짜에 메서드 추가 — `backend/src/test/java/com/livestream/member/MemberSignUpIntegrationTest.java`, `OperatorAccountIntegrationTest.java`
- ✅ 준비 코드만 고침: import와 API 가짜. 기존 단언은 그대로다 — `frontend/src/pages/MyPage.test.tsx`
- ✅ 준비 코드만 고침: 무작위 IP를 메서드로 뺌(단언이 없는 도우미이고 문서의 준비 코드 표에는 없다) — `backend/src/test/java/com/livestream/member/SocialLoginBrowser.java`
- ✅ 새 테스트만 더함 — `frontend/src/components/SocialLoginNotice.test.tsx`

목록에 있으나 바뀌지 않음:
- 없음

멈춤 조건: 이슈에 해당 절이 없어 `docs/conventions.md`의 `## 트래픽 경로와 장치`로 봤다. 사용자 수에 비례해 불리는 경로는 바뀌지 않았고, 새 잠금은 PRD M5가 정한 것이다.

### 🔴 1 — 연결하려고 연 비밀번호 칸이 해제 요청으로 바뀐다

- 위치: `frontend/src/pages/SocialAccounts.tsx:63` (`request`), `:101` (`asking === id`)
- 상황: 비밀번호가 있는 회원이 탭 A에서 [Google 연결]을 눌러 비밀번호 칸을 연다 → 탭 B나 다른 기기에서 Google 연결을 마친다 → 탭 A로 돌아와 열려 있던 칸에 비밀번호를 넣고 [확인]을 누른다 → 연결이 아니라 **해제**가 실행된다. 방금 만든 연결이 지워지고 다른 기기의 로그인이 풀린다
- 근거:
  - `asking`은 회사만 기억하고 무엇을 하려던 것인지는 기억하지 않는다. `request`는 제출하는 순간의 목록(`isLinked(provider)`)으로 연결과 해제를 고른다
  - `main.tsx`의 `new QueryClient()`는 기본값이라 탭이 다시 보일 때 목록을 다시 조회한다(`refetchOnWindowFocus` 켜짐, `staleTime` 0). 설치된 5.106.1의 `focusManager`가 `visibilitychange`를 듣는 것을 확인했다
  - 다시 조회해도 `li`의 key와 `asking`이 그대로라 비밀번호 칸과 입력한 값이 남는다. 같은 줄의 글자는 "연결됨"·"해제"로 바뀌지만 칸의 버튼은 계속 "확인"이다
  - 서버는 올바른 비밀번호가 온 정상 해제 요청으로 보므로 막지 못한다
- 고칠 방향: 버튼을 누를 때 고른 동작(연결·해제)을 `asking`에 함께 넣고, 제출할 때 그 동작을 보낸다. 연결을 보내면 서버가 409 `SOCIAL_PROVIDER_LINKED`로 답한다. 반대 방향(해제하려다 연결이 시작됨)도 함께 막힌다
- 제안 시나리오: - [ ] [예외] `SocialAccounts` — should not unlink the provider when the list is refetched as linked after the password field for linking was opened

### 🔴 2 — 해제하는 도중에 해제할 계정으로 로그인한 기기가 풀리지 않는다

- 위치: `SocialLinkService.java:71-72`
- 상황: 회원이 기기 A에서 Google을 해제한다 → 서버가 다른 세션을 지운 뒤 아직 커밋하지 않았다 → 그 순간 기기 B가 같은 Google 계정으로 돌아와 로그인한다 → A의 해제가 커밋된다. 연결은 없어졌는데 B는 이 회원으로 계속 로그인돼 있고, 쓰는 동안 7일 만료가 계속 미뤄진다. AC 9의 "다른 기기는 풀린다"가 깨진다. 소셜 계정을 빼앗겨 해제하는 경우라면 빼앗은 쪽이 남는다
- 근거:
  - `deleteOtherSessions`는 그 순간의 세션 목록을 한 번 읽어 지운다. 삭제가 커밋되기 전이라 `SocialLoginService.complete`의 `findMember`(잠금 없는 조회)는 지워질 연결을 아직 읽고, 새 세션은 지운 목록에 없다
  - 커밋한 뒤 다시 지우는 코드가 없다
  - 같은 저장소의 `StreamerApplicationReviewService.approve`는 "커밋 전에 지우면 그 사이 다시 로그인한 세션에 MEMBER 역할이 남는다"는 이유로 커밋 뒤에 지운다. 해제만 순서가 반대다
  - 시그니처의 "판단이 갈렸던 지점"은 커밋 전에 지우는 것의 대가로 잠금 시간만 적었다. 이 틈은 적혀 있지 않고 위험 표에도 없다
  - 드물다. 틈은 Redis 명령 몇 번과 커밋 사이이고, Redis가 느리거나 지울 세션이 많으면 길어진다
- 고칠 방향: 승인된 순서(커밋 전에 지우고, 실패하면 해제도 되돌린다)는 그대로 두고, 커밋한 뒤 한 번 더 지운다. 연결이 없어 204로 끝나는 경우에는 부르지 않는다
- 고쳐도 남는 것: 로그인이 커밋 전에 연결을 읽고 두 번째 지우기 뒤에 세션을 저장하는 틈이다. 비밀번호 변경(M2)에도 같은 틈이 있고 이번 변경이 만든 것이 아니다
- 테스트에서 주의할 것: B의 로그인은 `deleteOtherSessions`가 끝난 직후, 커밋 전에 **다른 스레드에서** 돌린다(진짜 `MemberService`를 감싸 첫 호출에서만 돌린다). 같은 스레드에서 부르면 해제의 트랜잭션에 함께 들어가 지워진 연결을 보게 되어, 결함이 있어도 로그인되지 않는다
- 제안 시나리오: - [ ] [경계] `unlink` — should log out a device that logged in with the removed account when its login finished after the other sessions were deleted and before the unlink committed

### ⚪ 1 — 이미 연결한 회사라는 409를 받아도 줄이 "연결 안 됨"으로 남는다

다른 기기에서 먼저 연결한 뒤 이 화면에서 [연결]을 누르면 "이미 연결한 소셜 로그인입니다"와 "연결 안 됨"이 함께 보인다. 시작이 실패했을 때는 목록을 다시 조회하지 않는다(`SocialAccounts.tsx:32`). 탭을 다시 보거나 새로 고치면 맞춰지고 저장된 값은 틀어지지 않는다. 🔴 1을 고치면 이 경로를 만나는 일이 늘어나므로 함께 고칠 만하다.

### ⚪ 2 — 연결 안내가 다음 연결의 오류와 함께 보인다

Google을 연결하고 돌아온 주소(`?social=linked`)에서 카카오 연결을 시작해 실패하면 "소셜 계정을 연결했습니다"와 오류 문구가 함께 보인다. 주소를 비우는 것은 해제가 성공했을 때뿐이다(`SocialAccounts.tsx:38`).

### ⚪ 3 — 같은 브라우저의 두 탭에서 해제와 연결이 겹치면 이 기기도 로그아웃될 수 있다

탭 1의 해제가 처리되는 동안 탭 2의 연결이 끝나 세션 ID가 바뀌면, `deleteOtherSessions`는 옛 ID만 남기므로 새 ID의 세션을 지운다. 다시 로그인하면 되고 저장된 값은 맞다. 한 사람이 두 탭에서 1초 안에 겹쳐야 해서 정상 흐름으로 보지 않았다.

### 요약

`🔴 2 / 🟡 0 / ⚪ 3 · 범위 ❌ 0`

### 판단하지 않은 것

- 회사의 답을 기다리는 동안 다른 기기에서 비밀번호를 바꾸거나 해제해도 연결이 저장되는 것 — 위험 표가 "범위 밖"으로 적었고 사람이 승인한 문서다
- 비밀번호 변경과 로그인이 겹칠 때 남는 세션 — M2의 기존 동작이고 이번 diff 밖이다
- 취소와 실패 문구가 연결에서도 "소셜 로그인을 취소했습니다"로 나오는 것 — 승인된 시그니처가 더할 문구를 둘로 정했다
- 회원 행 잠금을 5초 기다리다 실패하면 정해진 오류 코드 없이 500이 나는 것 — 채널 잠금과 같은 기존 방식이고, 화면은 "잠시 후 다시 시도해 주세요"를 보인다
- AC 충족 여부, 비밀값·의존성·로그의 개인정보 — 다른 단계의 몫이다
- 실제 회사와의 연결 — 앱을 등록하기 전이라 확인할 수 없다

### 실행한 명령 목록

테스트는 돌리지 않았다. 🔴 둘은 코드를 읽어 판단했고 실행해서 재현하지 않았다.

```
1. git status --short, git diff main...HEAD --stat           → 변경 없음, 파일 36개가 다름
2. grep '^## '로 시나리오 문서·conventions·PRD의 절 확인         → 필요한 절만 읽음
3. git diff main...HEAD -- backend/src/main                  → 백엔드 운영 코드 변경 전체
4. git diff main...HEAD -- frontend/src (테스트 제외)          → 프론트 운영 코드 변경 전체. SocialLoginButtons의 처리는 옮긴 것만 확인
5. sed로 PRD member의 M2·M3·M5, conventions의 해당 절 읽기      → 판정 순서·해제·트래픽 경로 대조
6. cat MemberService, SocialLoginController, SocialLoginService, SocialClients, MemberSession, SocialReturnClaim, SessionConfig, V35 → 로그인과 해제의 순서 확인
7. git diff --diff-filter=M main...HEAD (기존 테스트, -U0 포함)   → 지운 줄은 import·가짜·생성자 인자·IP 도우미뿐. 단언 변경 0개
8. cat client.ts, MyPage.tsx, SocialAccounts.test.tsx         → 목록이 다시 조회되는 경우의 테스트가 없음
9. grep "new QueryClient", refetchOnWindowFocus, staleTime (frontend/src) → 기본값으로 만들고 linkedSocial 조회에 덮은 설정이 없음
10. react-query의 package.json과 focusManager.js 읽기           → 5.106.1, visibilitychange를 들음
11. grep deleteOtherSessions, findByPrincipalName (backend/src/main) → 커밋 뒤에 다시 지우는 곳이 없음
12. sed StreamerApplicationReviewService                      → 커밋 뒤에 지우는 이유가 주석에 있음
13. grep "FOR UPDATE", ExceptionHandler                       → 채널 잠금도 WAIT 5, 잠금 실패를 따로 처리하는 곳이 없음
14. git diff main...HEAD --name-only -- backend/src/main/resources/db → 출력 없음(마이그레이션 변경 0개)
```

### 결함 처리

- 🔴 1 고침 — 누른 버튼의 동작을 기억해 그 동작만 보낸다. 재현: 고치기 전에는 연결 요청이 가지 않아 테스트가 실패했다
- 🔴 2 고침 — 커밋한 뒤 다른 세션을 한 번 더 지운다. 재현: 고치기 전에는 해제 도중 로그인한 기기가 401이 되지 않아 테스트가 실패했다. 로그인이 커밋 전에 연결을 읽고 두 번째 지우기 뒤에 세션을 저장하는 틈은 남는다(M2와 같음)
- ⚪ 1 고침 — 사람이 함께 고치기로 정했다. 연결 시작이 실패하면 목록을 다시 조회한다

---

## 코드 리뷰 (재리뷰 2026-12-26)

> `harness:code-reviewer` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

범위는 결함을 고친 diff(`git diff 5327e69..HEAD`, 커밋 3개)다. 번호는 이 절에서 새로 센다.

### 범위 대조

- ✅ 해제의 다른 세션 지우기 — `backend/src/main/java/com/livestream/member/SocialLinkService.java`
- ✅ 내 정보 화면의 연결·해제 — `frontend/src/pages/SocialAccounts.tsx`
- ✅ 새 테스트만 더함(지운 줄 0개, 기존 단언 변경 0개) — `backend/src/test/java/com/livestream/member/SocialLinkIntegrationTest.java`, `frontend/src/pages/SocialAccounts.test.tsx`

목록에 있으나 바뀌지 않음:
- 저장 구조, API, 오류 코드, 돌아오기 처리는 이번 diff에 없다. 첫 리뷰의 범위 대조가 그대로 유효하다

멈춤 조건: `docs/conventions.md`의 `## 트래픽 경로와 장치`에 걸리는 변경이 없다. 늘어난 요청은 해제 한 번에 세션 조회·삭제 한 번, 연결 시작이 실패했을 때 목록 조회 한 번이다.

### 첫 리뷰 결함의 확인

| 첫 리뷰 | 막혔는가 | 근거 |
| --- | --- | --- |
| 🔴 1 연결하려던 칸이 해제로 바뀐다 | 막힘 | `asking`이 회사와 동작을 함께 갖고, 제출은 `asking.action`만 본다. `request`가 더는 목록을 보지 않는다. 반대 방향(해제하려다 연결 시작)도 같은 이유로 막힌다. 비밀번호가 없는 회원은 누른 버튼에 보이던 동작을 바로 보낸다 |
| 🔴 2 해제 도중 로그인한 기기가 남는다 | 막힘(승인된 틈은 남음) | `execute`가 커밋하고 돌아온 뒤 `removed`일 때만 `deleteOtherSessions`를 다시 부른다. 처음 지운 뒤 커밋 전에 저장된 세션은 두 번째 조회에 잡힌다. 연결이 없으면 `false`라 부르지 않아 AC 9의 204 경로는 그대로다. 마지막 로그인 방법이거나 첫 번째 지우기가 실패하면 예외로 나가 두 번째에 닿지 않는다 |
| ⚪ 1 409를 받아도 "연결 안 됨"이 남는다 | 막힘 | `start.mutate`의 `onError`가 목록을 무효화한다. 설치된 query-core에서 `reset()` 뒤의 `mutate(변수, 옵션)`은 옵션을 새로 저장하고 실패할 때 부른다. 다시 조회해도 오류 문구는 `start.error`라 남는다 |

### 새 테스트 3개가 결함이 있는 코드에서 실패하는가

직접 돌리지 않고 `5327e69`의 코드에 대어 읽었다. 셋 다 실패한다.

- 비밀번호 칸을 연 뒤 목록이 바뀌는 테스트: 옛 코드는 `isLinked`가 참이라 `unlinkSocial`을 부른다. `startSocialLink` 호출이 `[['GOOGLE', 'abcd1234']]`이라는 단언에서 멈춘다. "Google 해제" 버튼이 보일 때까지 기다린 뒤 제출하므로 순서가 만들어진다
- 해제 도중 로그인하는 테스트: 첫 지우기가 끝난 직후, 커밋 전에 다른 스레드로 로그인한다. 옛 코드는 다시 지우지 않으므로 그 세션이 살아 있어 `me()`가 200이고 401 단언에서 실패한다. 로그인이 `/`로 끝났는지도 단언하므로 로그인이 안 돼서 401인 경우는 통과하지 못한다
- 시작이 실패한 뒤 "연결됨"을 보는 테스트: 옛 코드는 다시 조회하지 않아 "연결됨"이 나타나지 않는다

### 🔴

없음

### 🟡

없음

### ⚪ 1 — 두 번째 지우기만 실패하면 화면에 "연결됨"이 남는다

- 위치: `frontend/src/pages/SocialAccounts.tsx`의 `unlink` 변경, `SocialLinkService.java`의 커밋 뒤 `deleteOtherSessions`
- 상황: 해제가 커밋된 직후 Redis가 실패한다 → 서버는 500으로 답한다 → 화면은 "잠시 후 다시 시도해 주세요"와 함께 이미 해제된 회사를 "연결됨"으로 보인다. 연결 시작의 실패와 달리 해제의 실패는 목록을 다시 조회하지 않는다
- 해제가 끝난 채 오류로 답하는 것은 사람이 승인한 한계다. 여기서 더하는 것은 화면의 목록이 옛것으로 남는다는 점뿐이다
- 🔴로 두지 않은 이유: 연달아 부르는 두 Redis 호출 사이에서 장애가 시작돼야 한다. 문구대로 다시 누르면 204를 받고 목록이 맞춰지며, 저장된 연결은 처음부터 맞다. 요청의 순서가 바뀌어 생기는 일도 아니다
- 고친다면 `unlink`에도 실패할 때 목록을 다시 조회하는 한 줄을 넣는다

### ⚪ 2 — 줄이 "연결됨"으로 바뀐 뒤에도 연결하려던 비밀번호 칸이 열려 있다

연결이 409로 실패하면 목록은 "연결됨 / 해제"로 바뀌지만 비밀번호 칸은 남고, 그 칸의 "확인"은 계속 연결을 보낸다. 칸에는 어느 동작인지 적혀 있지 않다. 해제하려는 사람이 [해제]를 누르지 않고 그 칸의 [확인]을 누르면 같은 409를 다시 받는다. [해제]를 누르면 동작이 바뀌어 정상으로 해제된다. 잘못된 요청이 실행되거나 저장된 값이 틀어지지는 않는다.

### 요약

`🔴 0 / 🟡 0 / ⚪ 2 · 범위 ❌ 0`

### 판단하지 않은 것

- 로그인이 커밋 전에 연결을 읽고 두 번째 지우기 뒤에 세션을 저장하는 틈 — 사람이 승인한 한계다(M2와 같음)
- 두 번째 지우기만 실패했을 때 그 틈에 로그인한 기기가 남는 것 — 사람이 승인한 한계이고 "판단이 갈렸던 지점"에 적혀 있다
- 첫 리뷰의 ⚪ 2(안내와 오류가 함께 보임), ⚪ 3(두 탭에서 겹치면 이 기기도 로그아웃) — 이번에 고치지 않기로 한 항목이다. ⚪ 3은 두 번째 지우기만큼 겹칠 수 있는 시간이 조금 늘었지만 결과는 같다
- AC 충족 여부, 비밀값·의존성·로그의 개인정보 — 다른 단계의 몫이다

### 실행한 명령 목록

테스트는 돌리지 않았다. 새 테스트가 옛 코드에서 실패한다는 판정은 코드를 읽은 것이다.

```
1. git log --oneline, git diff --stat, git diff 5327e69..HEAD -- backend frontend, git status --short → 커밋 3개, 파일 5개, 작업 트리 변경 없음
2. cat SocialLinkService.java, SocialAccounts.tsx              → 고친 뒤의 전체 흐름 확인
3. sed로 이 문서의 첫 리뷰·결함 처리·판단이 갈렸던 지점·위험 표 읽기  → 결함과 승인된 한계 확인
4. cat useSocialStart.ts, client.ts, grep useSocialStart        → 훅이 mutate를 그대로 내보내고 로그인 버튼은 바뀌지 않음
5. grep "unlink(", deleteOtherSessions (backend/src)           → 부르는 곳은 비밀번호 변경 1곳, 해제 2곳
6. cat SocialLoginService.java, sed SocialLinkController.java   → 로그인은 연결을 잠금 없이 읽음, 해제는 컨트롤러에 트랜잭션이 없음
7. sed SocialLinkIntegrationTest, SocialLoginBrowser, SocialAccounts.test.tsx → 새 테스트가 순서를 만드는 방식 확인
8. git diff --numstat, git diff --diff-filter=M -U0 (테스트 파일)의 지운 줄 → 테스트 파일에서 지운 줄 0개
9. sed query-core의 mutationObserver.js, focusManager.js        → 호출별 onError가 불리는 조건, visibilitychange를 window에서 들음
10. sed PRD member의 M2·M5                                    → "지우기 → 다른 세션 지우기" 순서와 어긋나지 않음
```

---

## 리팩터

생략 — 리뷰 🟡 0

---

## 보안 점검

🔴 0 / 🟡 0 / ⚪ 1 (2026-12-26)

- 타입: 백엔드 컴파일과 프론트 `tsc -b` 오류 0
- 의존성: `npm audit` 0건, Trivy(DB를 이날 받음) 0건. 이 브랜치는 의존성을 바꾸지 않았다
  - ⚪ 1 — `backend/.trivyignore.yaml`에 이미 판정된 예외로 가려진 항목이 있다. 재검토 날짜(2027-03-10)가 지나지 않아 다시 조사하지 않았다
- 비밀값: `srcGlobs`에서 하드코딩 의심 0건, 알려진 접두사 0건. 커밋되거나 추가된 `.env` 없음
- 로그: 이 브랜치가 운영 코드에 더한 로그 줄 0개. 비밀번호·토큰·회사의 회원 번호를 찍지 않는다
- 인증 경계: 세 API는 로그인 필요(401). 회원 id는 세션에서만 꺼내고 요청으로 받지 않는다. 다른 사이트의 POST는 `OriginValidationFilter`가 막고, 돌아오기는 세션의 state와 시작한 회원이 맞아야 한다. 연결되면 세션 ID를 바꾼다
- 입력 검증: 비밀번호는 `SocialLinkRequest`의 `@Valid`(64자, 문자 종류), 회사 이름은 정해진 값만 받는다. 틀린 비밀번호는 로그인과 같은 횟수 제한에 센다
- 클라이언트 노출 접두사(`VITE_`)와 쿠키 옵션은 바꾸지 않았다

`node auto-loop.mjs security-scope`: scan true(소셜 로그인 파일). 스캔을 수행했다.

테스트: 백엔드 1679개(실패 0, 건너뜀 0), 프론트 762개 통과. lint는 기존 경고뿐이다.

전체 검증: {verify} 통과, 코드 지문 3ea8a47902e0c158532bb5543c54608d371c7895
