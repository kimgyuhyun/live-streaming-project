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
