# 이슈 #180 — Google·Kakao·Naver 계정으로 가입하고 로그인한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/180
> PRD: `docs/result/prd/member.md`
> 담당: 미지정
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

---

## 시그니처

### 관련 ADR

- M5(소셜 로그인은 컨트롤러가 받고, 확인은 Spring Security 부품에 맡긴다): 흐름, 확인, 세션에 두는 것, 저장, 가입 막기, 설정, 접속 기록
- M1(로그인은 컨트롤러에서 한다): 세션 ID 교체와 `SecurityContextRepository` 저장. 이메일 로그인과 소셜 로그인이 같은 코드를 쓴다
- M2(회원별 세션 색인): 세션에는 이메일 로그인과 같은 `LoginMember`가 들어간다
- 확정 사양 2절 "소셜 로그인 (#182)"이 화면 동작의 기준이다

### 의존성

- `org.springframework.security:spring-security-oauth2-client`(PRD M5)
- `org.springframework.security:spring-security-oauth2-jose`: PRD M5가 쓰라고 한 `JwtDecoderFactory`의 해석기(`NimbusJwtDecoder`)와 `JwtTimestampValidator`가 여기에 있다. 6.5.11의 `spring-security-oauth2-client` pom은 이것을 끌고 오지 않는다(확인함)
- 둘 다 Spring Boot 3.5.16이 정한 6.5.11이다. `gradle.lockfile`을 함께 바꾼다

### 저장 구조

`V35__create_social_account.sql`

```sql
ALTER TABLE member MODIFY (email NULL, password_hash NULL);
-- 이메일이 없으면 비밀번호도 없다
ALTER TABLE member ADD CONSTRAINT ck_member_credentials CHECK (
    (email IS NULL AND password_hash IS NULL) OR (email IS NOT NULL AND password_hash IS NOT NULL));

CREATE TABLE social_account (
    provider   VARCHAR2(20)  NOT NULL,
    subject    VARCHAR2(255) NOT NULL,
    member_id  NUMBER        NOT NULL,
    created_at TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT uk_social_account_subject UNIQUE (provider, subject),
    CONSTRAINT uk_social_account_member UNIQUE (member_id, provider),
    CONSTRAINT fk_social_account_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT ck_social_account_provider CHECK (provider IN ('GOOGLE', 'KAKAO', 'NAVER'))
);
```

기존 행은 이메일과 비밀번호 해시가 모두 있어 CHECK를 통과한다. 외래 키 색인은 `uk_social_account_member`의 앞 열이 맡는다.

세션 속성(Redis)

| 이름 | 값 | 지우는 때 |
| --- | --- | --- |
| `pendingSocialLogin` | `PendingSocialLogin` | 회사와 state가 맞는 요청이 돌아왔을 때, 로그인할 때 |
| `pendingSocialSignUp` | `PendingSocialSignUp` | 로그인할 때 |
| `loggedInAt` | `Instant`. 이메일 로그인도 남긴다. 읽는 곳은 #181이다 | 다시 로그인하면 덮는다 |

### 타입 — 백엔드 (`com.livestream.member`)

```java
enum SocialProvider { GOOGLE, KAKAO, NAVER;
    static SocialProvider fromPath(String path);   // "google"·"kakao"·"naver"만. 그 밖은 SOCIAL_PROVIDER_NOT_FOUND
    String path();
}

// 가입을 받는지. 값이 true일 때만 연다. 없음·빈 값·다른 글자는 막는다
@Component class SignUpPolicy {
    SignUpPolicy(@Value("${app.signup.enabled:}") String enabled);
    boolean isOpen();
    void requireOpen();                            // 막았으면 SIGNUP_CLOSED
}

// 켜진 회사의 목록. 회사 주소와 발급자(PRD M5의 표)를 이 클래스에만 적는다. 자동 테스트는 이 빈을 바꾼다
// 켜진 회사가 있는데 돌아오는 주소가 비었으면 생성자가 IllegalStateException을 던져 서버가 뜨지 않는다
@Component class SocialClients {
    List<SocialProvider> enabledProviders();
    ClientRegistration get(SocialProvider provider);   // 켜지 않았으면 SOCIAL_PROVIDER_NOT_FOUND
}

// 회사와 통신한다. OidcAuthorizationCodeAuthenticationProvider를 부르고 연결 2초·응답 3초를 건다. 다시 시도하지 않는다
@Component class SocialIdentityVerifier {
    String verify(ClientRegistration client, OAuth2AuthorizationRequest request, String code, String state);
        // ID 토큰의 sub. 어떤 실패든 SocialLoginFailedException(회사, 원인 종류만 담는다)
}

record PendingSocialLogin(SocialProvider provider, OAuth2AuthorizationRequest request, Instant startedAt) implements Serializable {}
record PendingSocialSignUp(SocialProvider provider, String subject, Instant startedAt) implements Serializable {}

// 돌아온 요청의 판정. 컨트롤러가 세션과 이동할 주소로 옮긴다
sealed interface SocialCallbackResult {
    record LoggedIn(MemberResponse member) implements SocialCallbackResult {}
    record NeedsNickname(PendingSocialSignUp pending) implements SocialCallbackResult {}
    record Failed(SocialLoginFailure reason) implements SocialCallbackResult {}
}
enum SocialLoginFailure { CANCELLED, EXPIRED, SIGNUP_CLOSED, FAILED }   // 화면에는 소문자로 나간다

@Service class SocialLoginService {
    SocialLoginOptions options();
    PendingSocialLogin begin(SocialProvider provider, OAuth2AuthorizationRequest request);
    SocialCallbackResult complete(PendingSocialLogin pending, String code, String state, String error);
        // 회사와 state가 맞는 요청만 받는다. 10분 → 회사가 준 오류 → 확인 → 연결된 회원 → 가입을 막았는지 순서로 본다
    MemberResponse signUp(PendingSocialSignUp pending, Long loggedInMemberId, String nickname);
        // pending이 null이고 이미 로그인했으면 지금 회원. null이거나 10분이 지났으면 SOCIAL_SIGNUP_EXPIRED
}

@Mapper interface SocialAccountMapper {
    void insert(long memberId, SocialProvider provider, String subject);
    Optional<Member> findMember(SocialProvider provider, String subject);
}

// 같은 state로 돌아온 요청 중 하나만 회사로 보낸다(리뷰 🔴 1). Redis `social:return:{state}`를 없을 때만 만들고 10분 뒤 사라진다
@Component class SocialReturnClaim {
    boolean claim(String state);                   // 이미 쓴 state면 false
}

// AuthController에서 뺀 코드. 세션 ID 교체 → LoginMember 저장 → 유휴 만료 7일(spring.session.timeout) → loggedInAt → 진행 중인 요청과 기다리는 가입 지우기
@Component class MemberSession {
    void login(MemberResponse member, HttpServletRequest request, HttpServletResponse response);
}
```

바뀌는 기존 코드

- `MemberService`: `@Autowired` 생성자에 `SignUpPolicy`를 더한다. 인자 4개짜리 테스트용 생성자는 모양을 그대로 두고 가입을 연다. `signUp`은 맨 먼저 `requireOpen()`, `changePassword`는 시도 제한보다 먼저 `MEMBER_PASSWORD_NOT_SET`을 본다
- `AuthController`: `SecurityContextRepository` 대신 `MemberSession`을 받는다
- `MemberMapper.xml`의 `insert`: `email`과 `password_hash`에 `jdbcType=VARCHAR`를 적는다. 없으면 Oracle이 `null`을 거절한다
- `MemberResponse`·`MyInfoResponse`·`PendingApplicationResponse`는 모양이 그대로이고 `email`이 `null`일 수 있다

### API

| API | 비로그인 | 요청 | 응답 |
| --- | --- | --- | --- |
| `GET /api/auth/social` | 됨 | 없음 | 200 `{"providers":["GOOGLE"],"signupEnabled":true}` |
| `POST /api/auth/social/{provider}/start` | 됨 | 없음 | 200 `{"url":"…"}` |
| `GET /api/auth/social/{provider}/callback` | 됨 | `code`·`state`·`error` 모두 선택 | 302. `Location`은 아래 표의 상대 주소다 |
| `POST /api/auth/social/signup` | 됨 | `{"nickname":"…"}`(규칙은 가입과 같다) | 200 `MemberResponse` |

| 돌아온 요청 | `Location` | 진행 중인 요청 |
| --- | --- | --- |
| 진행 중인 요청이 없음, 비로그인 | `/login?social=expired` | - |
| 진행 중인 요청이 없음, 로그인함 | `/me/profile?social=expired` | - |
| 회사나 state가 다름(state가 없는 것 포함) | `/login?social=expired` | 남긴다 |
| 시작한 지 10분이 지남 | `/login?social=expired` | 지운다 |
| `error=access_denied` | `/login?social=cancelled` | 지운다 |
| 그 밖의 `error`, `code` 없음, 확인 실패, 회사 응답 없음 | `/login?social=failed` | 지운다 |
| 확인 성공, 연결된 회원 | `/` | 지운다 |
| 확인 성공, 처음 보는 계정, 가입을 막음 | `/login?social=signup_closed` | 지운다 |
| 확인 성공, 처음 보는 계정 | `/signup/social`. 세션 ID를 바꾼다 | 지운다 |

`start`는 로그인하지 않은 세션의 유휴 만료를 10분으로 둔다. 로그인한 회원의 세션은 건드리지 않는다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 가입을 막은 설정에서 이메일 가입이나 소셜 첫 가입 | `SIGNUP_CLOSED` "지금은 회원가입을 받지 않습니다" | 403 |
| 기다리는 가입이 없거나 10분이 지남 | `SOCIAL_SIGNUP_EXPIRED` "이미 끝났거나 시간이 지난 요청입니다" | 409 |
| 비밀번호가 없는 회원의 비밀번호 변경 | `MEMBER_PASSWORD_NOT_SET` "비밀번호가 없는 계정입니다" | 409 |
| 모르는 회사, 켜지 않은 회사의 시작과 돌아오기 | `SOCIAL_PROVIDER_NOT_FOUND` "지원하지 않는 소셜 로그인입니다" | 404 |
| 닉네임이 겹침(기다리는 가입은 남는다) | `MEMBER_NICKNAME_DUPLICATED`(기존) | 409 |
| 닉네임 형식이 틀림 | `INVALID_INPUT`(기존) | 400 |

### 설정

| 키 | 환경변수 | 없거나 비었을 때 |
| --- | --- | --- |
| `app.signup.enabled` | `APP_SIGNUP_ENABLED` | 가입을 막는다. 서버는 뜬다 |
| `app.social.redirect-base-url` | `SOCIAL_REDIRECT_BASE_URL` | 켜진 회사가 있으면 서버가 뜨지 않는다 |
| `app.social.{google·kakao·naver}.client-id`·`client-secret` | `{회사}_CLIENT_ID`·`{회사}_CLIENT_SECRET` | 둘 중 하나라도 없으면 그 회사를 끈다 |

`.env.example`에는 `APP_SIGNUP_ENABLED=true`, `SOCIAL_REDIRECT_BASE_URL=http://localhost:8000`과 나머지 키만 적는다. `compose.yml`은 값을 넘기기만 하고 기본값을 두지 않는다. 테스트용 `config/application.yml`은 가입을 연다.

### nginx

- `location ~ ^/api/auth/social/[^/]+/callback$`: `/api/`와 같은 한도와 헤더, 접속 기록은 #179의 `upstream_path_only`
- `location @rate_limited`의 접속 기록도 `upstream_path_only`로 바꾼다. 한도에 걸린 요청은 이 location의 형식으로 적혀, 바꾸지 않으면 429가 된 돌아오기의 인가 코드가 남는다. 다른 API의 429 기록에서도 `?` 뒤가 빠진다
- 돌아오는 주소의 오류 기록은 `crit`부터 남긴다. `error` 단계는 한도 초과와 앱 연결 실패를 적을 때 요청 주소를 통째로 적는다. 실패 사실은 접속 기록의 상태 코드로 본다

### 타입 — 프론트

```ts
// api/auth.ts
type SocialProvider = 'GOOGLE' | 'KAKAO' | 'NAVER'
interface SocialLoginOptions { providers: SocialProvider[]; signupEnabled: boolean }
fetchSocialLoginOptions(): Promise<SocialLoginOptions>
startSocialLogin(provider: SocialProvider): Promise<{ url: string }>
signUpWithSocial(nickname: string): Promise<MemberResponse>

// api/members.ts
MemberResponse.email: string | null

// components/useSocialLoginOptions.ts — 로그인·가입 화면과 버튼이 함께 쓰는 조회. 다시 시도하지 않는다
useSocialLoginOptions(): UseQueryResult<SocialLoginOptions>

// api/enterAsMember.ts — LoginPage에서 뺀 캐시 비우기. 소셜 가입도 쓴다
enterAsMember(queryClient: QueryClient): Promise<void>
```

### 컴포넌트 Props

```ts
SocialLoginButtons()    // 켜진 회사의 버튼만. 하나도 없거나 조회가 실패하면 구역 전체를 그리지 않는다
SocialLoginNotice()     // 주소의 ?social= 이유를 문구로 보인다. 모르는 값이면 아무것도 그리지 않는다. 로그인 화면과 내 정보가 쓴다
SocialSignUpPage()      // /signup/social. 닉네임 칸 하나. SOCIAL_SIGNUP_EXPIRED면 /login?social=expired로 옮긴다
```

| 이유 | 문구 |
| --- | --- |
| `cancelled` | 소셜 로그인을 취소했습니다 |
| `expired` | 이미 끝났거나 시간이 지난 요청입니다 |
| `signup_closed` | 지금은 회원가입을 받지 않습니다 |
| `failed` | 소셜 로그인에 실패했습니다. 다시 시도해 주세요 |

- 가입을 막았으면 로그인 화면의 회원가입 링크를 숨기고, 가입 화면은 양식 대신 "지금은 회원가입을 받지 않습니다"를 보인다. 조회가 끝나기 전에는 링크와 양식을 그리지 않는다. 조회가 실패하면 둘 다 보인다

### 이 이슈에서 만들지 않는 것

- 연결 목적의 시작과 돌아오기, `already_linked`, 해제, `loggedInAt`을 읽는 본인 확인(#181)
- 실제 회사와의 로그인 확인. 앱을 등록한 뒤 손으로 한다
- 앞단 edge-caddy의 접속 기록(배포 때)

---

## 범위 확인

| 이슈의 "건드리는 것" | 시그니처 | 판정 |
| --- | --- | --- |
| `social_account`, `member` 두 열의 `null` 허용과 CHECK, 세션의 세 값 | 그대로 | 안 |
| API 4개, 오류 코드 4개 | 그대로 | 안 |
| `build.gradle.kts`의 `spring-security-oauth2-client` | `spring-security-oauth2-jose`가 더 필요하다 | 밖 — 시그니처 게이트에서 승인받음 |
| 고칠 기존 파일 목록 | 같은 파일 | 안 |
| `infra/nginx/nginx.conf`의 돌아오는 주소 접속 기록 | 429 응답의 접속 기록 형식, 돌아오는 주소의 오류 기록 단계도 바꾼다 | 같은 파일. 다른 API의 429 기록이 달라지는 것까지 시그니처 게이트에서 승인받음 |
| `CLAUDE.md`의 개인정보 항목 | 저장 항목에 "소셜 계정의 회원 번호"를 더한다 | 안 — e5d5a67에서 고쳤다 |
| 목록에 없음 | `docs/design.md` 공통 부품 표의 소셜 로그인 버튼 줄(쓰는 곳에 회원가입) | 밖 — 시그니처 게이트에서 승인받음 |

---

## 테스트 시나리오

회사와 주고받는 시나리오는 가짜 회사 서버(토큰 주소와 서명 키 주소를 여는 테스트용 HTTP 서버)로 확인한다.

### 정상

- [x] [정상] `enabledProviders` — should list only GOOGLE when only the Google client id and secret are set
- [x] [정상] `get` — should use the issuer and addresses fixed in the PRD when each provider is enabled
- [x] [정상] `isOpen` — should be true when the setting is true
- [x] [정상] `verify` — should send the client secret and the code verifier in one token request body when a code is exchanged
- [x] [정상] `GET /api/auth/social` — should return the enabled providers and signupEnabled true when requested without login
- [x] [정상] `POST /api/auth/social/{provider}/start` — should return a url with scope openid, state, nonce, S256 challenge and the configured redirect uri when each of the three providers starts
- [x] [정상] `GET /api/auth/social/{provider}/callback` — should redirect to /signup/social and stay logged out when an unknown social account returns
- [x] [정상] `GET /api/auth/social/{provider}/callback` — should redirect to / and log in as the linked member when a linked social account returns
- [x] [정상] `POST /api/auth/social/signup` — should create a member with null email and log in when a waiting visitor sets a nickname
- [x] [정상] `POST /api/auth/social/signup` — should log in as the existing member and keep the new nickname unused when the same social account signed up elsewhere meanwhile
- [x] [정상] `POST /api/auth/login` — should record the login time and drop the pending social login and sign up when a member logs in by email
- [x] [정상] `GET /api/operator/streamer-applications` — should return null email when a member who signed up with a social account applies
- [x] [정상] `GET /api/auth/social/{provider}/callback` — should log in the linked member when sign up is closed
- [x] [정상] `SocialLoginButtons` — should show only the Google button when only Google is enabled
- [x] [정상] `SocialLoginButtons` — should move to the returned url when a button is clicked
- [x] [정상] `SignUpPage` — should show the enabled social login buttons when sign up is open
- [x] [정상] `LoginPage` — should show the enabled social login buttons when the page opens
- [x] [정상] `SocialSignUpPage` — should open the main page when the nickname is accepted
- [x] [정상] `MyPage` — should show 없음 for email and hide the password form when the member has no email
- [x] [정상] `MyPage` — should show the email and the password form when the member has an email

### 경계

- [x] [경계] `enabledProviders` — should be empty and start without a redirect base url when no provider is configured
- [x] [경계] `enabledProviders` — should leave a provider out when only its client id is set
- [x] [경계] `isOpen` — should be false when the setting is missing, blank or any other text
- [x] [경계] `complete` — should accept the return when 9 minutes 59 seconds have passed since the start
- [x] [경계] `complete` — should fail with EXPIRED when exactly 10 minutes have passed since the start
- [x] [경계] `signUp` — should accept the nickname when 9 minutes 59 seconds have passed since the return
- [x] [경계] `signUp` — should throw SOCIAL_SIGNUP_EXPIRED when exactly 10 minutes have passed since the return
- [x] [경계] `signUp` — should return the current member when nothing is waiting and the visitor is already logged in
- [x] [경계] `POST /api/auth/social/{provider}/start` — should return the same redirect uri when the request host is changed
- [x] [경계] `POST /api/auth/social/{provider}/start` — should issue a different state, nonce and challenge when started twice
- [x] [경계] `POST /api/auth/social/{provider}/start` — should limit the session to 10 minutes idle and its redis key to 15 minutes when a visitor starts without login
- [x] [경계] `POST /api/auth/social/{provider}/start` — should keep the 7 day idle timeout when a logged in member starts
- [x] [경계] `GET /api/auth/social/{provider}/callback` — should change the session id and set the idle timeout to 7 days when a linked social account logs in
- [x] [경계] `GET /api/auth/social/{provider}/callback` — should change the session id when an unknown social account returns
- [x] [경계] `POST /api/auth/social/signup` — should set the idle timeout to 7 days when a waiting visitor signs up
- [x] [경계] `POST /api/auth/social/signup` — should create one member and log both in as it when two browsers sign up the same social account at once
- [x] [경계] `SocialLoginButtons` — should render nothing when no provider is enabled
- [x] [경계] `member` — should reject a row when only one of email and password hash is present
- [x] [경계] `social_account` — should reject a second account of the same provider when the member already has one

### 예외

- [x] [예외] `SocialClients` — should refuse to start when a provider is enabled and the redirect base url is blank
- [x] [예외] `complete` — should fail with FAILED without asking the provider when the return has no code
- [x] [예외] `changePassword` — should throw MEMBER_PASSWORD_NOT_SET without counting an attempt when the member has no password
- [x] [예외] `POST /api/auth/social/{provider}/start` — should return 404 SOCIAL_PROVIDER_NOT_FOUND when the provider is unknown
- [x] [예외] `POST /api/auth/social/{provider}/start` — should return 404 SOCIAL_PROVIDER_NOT_FOUND when the provider is not enabled
- [x] [예외] `POST /api/auth/social/{provider}/start` — should return 403 FORBIDDEN_ORIGIN when the request comes from another origin
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should return 404 SOCIAL_PROVIDER_NOT_FOUND when the provider is not enabled
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=expired and let the pending login finish when the state differs
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=expired and let the pending login finish when the state is missing
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=expired and let the pending login finish when another provider returns
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /me/profile?social=expired when a finished return is opened again after login
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=expired when a visitor returns without a pending login
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed and stay logged out when the ID token signature is wrong
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed and stay logged out when the ID token issuer is wrong
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed and stay logged out when the ID token audience is wrong
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed and stay logged out when the ID token is expired
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed and stay logged out when the ID token nonce is wrong
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed and stay logged out when the ID token is signed with RS512
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=cancelled when the visitor cancels at the provider
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed when the provider returns another error
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed when the token endpoint does not answer in 3 seconds
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=failed when the signing key endpoint does not answer in 3 seconds
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should redirect to /login?social=signup_closed and create no member when sign up is closed and the account is unknown
- [x] [예외] `GET /api/auth/social/{provider}/callback` — should leave no code, state, secret, token or subject in the application log when a login succeeds and another fails
- [x] [예외] `POST /api/auth/social/signup` — should return 409 MEMBER_NICKNAME_DUPLICATED and accept another nickname when the nickname is taken
- [x] [예외] `POST /api/auth/social/signup` — should return 409 SOCIAL_SIGNUP_EXPIRED when nothing is waiting
- [x] [예외] `POST /api/auth/social/signup` — should return 400 when the nickname breaks the sign up rule
- [x] [예외] `POST /api/auth/social/signup` — should return 403 SIGNUP_CLOSED and create no member when sign up closes while a visitor is waiting
- [x] [예외] `POST /api/members` — should return 403 SIGNUP_CLOSED and create no member when the sign up setting is empty
- [x] [예외] `nginx social callback` — should log the path without the query and still pass the query to the app when a provider returns
- [x] [예외] `nginx social callback` — should leave no query in the access and error logs when the return is rate limited
- [x] [예외] `nginx social callback` — should leave no query in the access and error logs when the app does not answer
- [x] [예외] `SocialLoginButtons` — should render nothing when the lookup fails
- [x] [예외] `SocialLoginButtons` — should show the error and stay clickable when the start fails
- [x] [예외] `SocialLoginNotice` — should show the reason when the address has cancelled, expired, signup_closed or failed
- [x] [예외] `LoginPage` — should show the reason and the social login buttons when a social login failed
- [x] [예외] `LoginPage` — should hide the sign up link when sign up is closed
- [x] [예외] `LoginPage` — should show the sign up link when the lookup fails
- [x] [예외] `SignUpPage` — should show 지금은 회원가입을 받지 않습니다 instead of the form when sign up is closed
- [x] [예외] `SignUpPage` — should show the form when the lookup fails
- [x] [예외] `SocialSignUpPage` — should show the duplicate message and accept another nickname when the nickname is taken
- [x] [예외] `SocialSignUpPage` — should move to /login?social=expired when the waiting sign up has expired
- [x] [예외] `MyPage` — should show 이미 끝났거나 시간이 지난 요청입니다 when the address has expired

### 리뷰 후 추가

- [x] [예외] `GET /api/auth/social/{provider}/callback` — should keep the browser able to log in when the same state returns with a new code while the first return is held at the company token endpoint and the first one finishes first
- [x] [예외] `SignUpPage` — should keep the typed values when the lookup failed and the window becomes visible again while the next lookup is still waiting
- [x] [예외] `SocialLoginButtons` — should not start again when a button is clicked after the start answered and the browser is still moving to the company page
- [x] [예외] `session` — should treat the session as absent and let the member log in when its creation time is missing in redis
- [x] [경계] `SocialLoginButtons` — should unblock the buttons when the browser restores the page after going back
- [x] [예외] `SocialLoginButtons` — should unblock the buttons when the page is still open 10 seconds after the start answered with the timers moved forward and no pageshow event

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `POST /api/auth/social/{provider}/start` — should return 403 FORBIDDEN_ORIGIN when the request comes from another origin | `backend/src/main/java/com/livestream/common/security/OriginValidationFilter.java:48` | #1 |
| [정상] `MyPage` — should show the email and the password form when the member has an email | `frontend/src/pages/MyPage.tsx:48,63` | #4 |
| [예외] `LoginPage` — should show the sign up link when the lookup fails | `frontend/src/pages/LoginPage.tsx:34` | 커밋 013f72d |
| [예외] `SignUpPage` — should show the form when the lookup fails | `frontend/src/pages/SignUpPage.tsx:30` | #1 |

---

## 기대값이 바뀌는 기존 테스트

없음. 테스트 설정이 가입을 열어 가입 API를 쓰는 기존 테스트의 기대값은 그대로다.

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `backend/src/test/java/com/livestream/member/AuthControllerTest.java:30` | `@WebMvcTest`가 `MemberSession`을 읽지 않으므로 `@Import(MemberSession.class)`를 더한다. `SecurityContextRepository` 가짜 빈은 그대로 쓴다 |
| `frontend/src/pages/LoginPage.test.tsx:7` | `../api/auth.ts` 가짜에 `fetchSocialLoginOptions`를 더한다 |
| `backend/src/test/resources/config/application.yml` | `APP_SIGNUP_ENABLED: true`를 더해 가입을 연다(이슈가 정함) |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. Google만 등록 → 두 화면 모두 Google 버튼만, 등록이 없으면 구역이 없음 | 테스트 | 서버: `enabledProviders` 셋, `GET /api/auth/social`<br>화면: `SocialLoginButtons` only Google·nothing when no provider, `LoginPage`·`SignUpPage` show the enabled social login buttons |
| 2. 처음 보는 계정 → 닉네임 화면, 아직 비로그인, 정하면 가입과 로그인, `email`은 `null` | 테스트 | 콜백 redirect to /signup/social and stay logged out, 가입 create a member with null email and log in, `SocialSignUpPage` open the main page |
| 3. 연결된 계정 → 로그인, 메인, 세션 ID가 다름, 유휴 7일 | 테스트 | 콜백 redirect to / and log in as the linked member, change the session id and set the idle timeout to 7 days |
| 4. 시작 주소의 값들, Host를 바꿔도 같음 | 테스트 | 시작 return a url with scope…(세 회사), same redirect uri when the request host is changed, different state, nonce and challenge |
| 5. state나 회사가 다르면 expired이고 남아 있음. 끝낸 요청은 내 정보로 | 테스트 | 콜백 state differs·state is missing·another provider(셋 다 이어서 로그인을 끝낸다), finished return is opened again, `MyPage` 문구 |
| 6. ID 토큰 다섯 경우 거절 | 테스트 | 콜백 signature·issuer·audience·expired·nonce. 뺀 경계: 만료 시각 전후 1초 — 라이브러리가 시계 차이 60초를 봐주고, 그 값은 이 이슈가 정하지 않는다 |
| 7. 취소·3초·10분 → 이유가 보이고 다시 누를 수 있음 | 테스트 | 콜백 cancelled, token endpoint·signing key endpoint 3초, `complete` 9분 59초와 정확히 10분, `SocialLoginNotice`, `LoginPage` show the reason and the social login buttons. 뺀 경계: 3초 전후 — 실제 시간으로 재면 흔들린다. 6초를 멈추는 가짜 서버에 5초 안에 답하는지로 상한이 걸렸는지를 본다 |
| 8. 닉네임 중복이면 알리고 다시 가입, 10분이면 로그인 화면으로 | 테스트 | 가입 409 and accept another nickname, `signUp` 9분 59초와 정확히 10분, `SocialSignUpPage` duplicate message·move to /login?social=expired |
| 9. 같은 계정 동시 2번 → 회원 하나, 둘 다 로그인 | 테스트 | 가입 two browsers at once(실제 Oracle·Redis, 스레드 둘), signed up elsewhere meanwhile |
| 10. 가입을 막음 → 403, signup_closed, 회원 없음, 연결된 회원은 로그인, 링크와 양식 없음, 없음·빈 값도 막음 | 테스트 | `POST /api/members` when the sign up setting is empty, 콜백 signup_closed·log in the linked member when sign up is closed, `isOpen` 셋, `LoginPage`·`SignUpPage` closed |
| 11. 소셜 회원의 내 정보와 비밀번호 변경 API | 테스트 | `MyPage` 없음, `changePassword` MEMBER_PASSWORD_NOT_SET. 409는 `ErrorCode`가 정한다 |
| 12. 비로그인 세션 10분, Redis 키 15분, 로그인한 세션은 7일 그대로 | 테스트 | 시작 limit the session to 10 minutes…·keep the 7 day idle timeout |
| 13. nginx 접속 기록과 앱 로그에 비밀값이 없음 | 테스트 | nginx social callback 셋(실제 `nginx.conf`와 nginx 이미지), 콜백 leave no code… in the application log. 전체 스택을 이어서 보지는 않는다 — 회사 주소를 설정으로 바꿀 수 없어(PRD M5) 전체 스택에는 가짜 회사를 붙일 수 없고, 실제 회사는 앱 등록 뒤에만 된다. nginx 쪽과 앱 쪽을 나눠 확인한다 |

**커버리지:** AC 13개 / 시나리오 82개 / 미커버 0개 / 테스트 아닌 확인 0개

**AC에 없는데 더한 시나리오** (모두 PRD M5나 시그니처 게이트에서 승인받은 것이다)

- `get`의 회사 주소, `verify`의 토큰 요청, RS512 거절, 회사의 다른 오류, 돌아온 주소에 `code` 없음
- `SocialClients`가 돌아오는 주소 없이 뜨지 않는 것, 켜지 않은 회사와 모르는 회사의 404
- 이메일 로그인이 로그인 시각을 남기고 기다리던 소셜 요청을 지우는 것, 늦게 온 가입 요청에 지금 회원을 답하는 것
- 기다리는 사이 가입이 막힌 경우, 스트리머 신청 목록의 `null` 이메일, DB 제약 둘
- nginx의 429와 앱 연결 실패 기록, 조회가 실패했을 때의 화면

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 남이 미리 심어 둔 세션으로 닉네임을 기다리는 가입을 가로챈다 | 시나리오 | [경계] `GET /api/auth/social/{provider}/callback` — should change the session id when an unknown social account returns |
| 가입 도중 겹쳐 회원만 생기고 소셜 계정은 연결되지 않는다 | 시나리오 | [정상] `POST /api/auth/social/signup` — should log in as the existing member and keep the new nickname unused when the same social account signed up elsewhere meanwhile |
| 이메일이 `null`인 회원이 이메일을 쓰는 기존 기능에서 오류를 낸다 | 시나리오 | 비밀번호 변경과 스트리머 신청 목록. 그 밖에 이메일을 읽는 곳은 이메일로 찾는 조회뿐이다 |
| 회사가 멈추면 요청 스레드가 오래 묶인다 | 시나리오 | 토큰 주소와 서명 키 주소의 3초 시나리오. 최악은 (연결 2초 + 응답 3초) × 2 = 10초다 |
| 비로그인으로 시작을 반복해 Redis에 세션을 쌓는다 | 이미 막힘 | `infra/nginx/nginx.conf`의 `/api/` 한도(IP당 초당 10건)와 세션 키 15분 |

---

## Red 기록

- 백엔드(`./gradlew test --tests …`, 파일 9개): 종료 코드 1. 새 테스트 63개 중 62개 실패, 1개는 선언한 대로 통과. `StreamerApplicationReviewIntegrationTest`·`MemberServiceTest`의 기존 테스트는 모두 통과
- 프론트(`npx vitest run …`, 파일 6개): 종료 코드 1. 새 테스트 19개 중 16개 실패, 3개는 선언한 대로 통과. `LoginPage`의 기존 테스트 2개는 통과

### 기존 구현으로 통과

- `should return 403 FORBIDDEN_ORIGIN when the request comes from another origin` — `backend/src/main/java/com/livestream/common/security/OriginValidationFilter.java:48`
- `should show the email and the password form when the member has an email` — `frontend/src/pages/MyPage.tsx:48,63`
- `should show the sign up link when the lookup fails` — `frontend/src/pages/LoginPage.tsx:34`
- `should show the form when the lookup fails` — `frontend/src/pages/SignUpPage.tsx:30`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

통과한 테스트를 고친 것은 없다. 나쁜 실패 하나를 고쳤다.

- `SocialLoginIntegrationTest`·`SocialSignUpClosedIntegrationTest` 전체 — 원인: 가짜 회사 빈을 만들 때 stub이 예외를 던져 컨텍스트가 뜨지 않았다 / 고친 것: `SocialClients`의 테스트용 입구를 완성된 등록 정보 대신 회사 주소를 받는 생성자로 바꿨다 / 고친 뒤 실패: 401(열리지 않은 경로), 제약 없음

### stub

`backend/src/main/java/com/livestream/member/`의 새 파일 16개(`SocialProvider`, `SignUpPolicy`, `SocialClients`, `SocialIdentityVerifier`, `SocialLoginFailedException`, `SocialLoginService`, `SocialLoginController`, `SocialAccountMapper`, `MemberSession`과 값 타입 7개), `ErrorCode`의 새 값 4개, `api/auth.ts`의 함수 3개, `SocialLoginNotice.tsx`, `SocialSignUpPage.tsx`

---

## Green 기록

- 백엔드 `com.livestream.member`·`com.livestream.common` 패키지와 `StreamerApplicationReviewIntegrationTest` 255개, 프론트 `src/pages`·`src/components`·`src/api` 736개 통과. 이번 이슈의 테스트 82개를 포함한다
- 다른 nginx 테스트(`NginxHls*`, `NginxRateLimitTest`)도 바꾼 `nginx.conf`로 통과했다
- 프론트 `lint`(기존 경고 2개)와 `build`, `docker compose config -q` 통과
- 커버리지: 설정에 명령이 없어 재지 않았다
- 의존성 감사: Trivy 0.70.0으로 `gradle.lockfile`을 검사했다. 기존 예외 외에 보고된 항목은 0건이다
- 1회차에 백엔드 1개(`should redirect to /login?social=failed when the signing key endpoint…`)와 프론트 7개가 실패했다. 백엔드는 준비 코드만(아래), 프론트는 운영 코드만 고쳤다. 가입 화면은 조회가 실패하면 뒤늦게 붙은 소셜 버튼이 다시 조회해 양식이 사라졌다 나타나기를 되풀이했다. 소셜 버튼을 처음부터 붙여 막았다

### 준비 코드 수정

- `backend/src/test/java/com/livestream/member/AuthControllerTest.java:33` — `@Import(MemberSession.class)`. 로그인 처리가 그 빈으로 옮겨 갔다(시나리오 문서에 적어 둔 것)
- `backend/src/test/java/com/livestream/member/FakeSocialCompany.java:183`, `SocialLoginIntegrationTest.java:456`(이름만) — 가짜 회사의 키 목록에서 두 번째 키를 뺐다. 목록에 있으면 앞의 테스트가 목록을 읽어 둔 뒤에는 앱이 다시 묻지 않아, "서명 키 주소가 답하지 않는다"는 상황이 만들어지지 않았다. 단언(이동 주소, 2.9~5초)은 그대로다

### 장치에 기대는 테스트

- `should create one member and log both in as it when two browsers sign up the same social account at once` — `V35__create_social_account.sql:15`의 `uk_social_account_subject`
- `should log in as the existing member and keep the new nickname unused when the same social account signed up elsewhere meanwhile` — `SocialLoginService.java:104`의 `transactionTemplate`(회원과 소셜 계정을 함께 되돌린다)
- `should reject a second account of the same provider when the member already has one` — `V35__create_social_account.sql:17`의 `uk_social_account_member`
- `should reject a row when only one of email and password hash is present` — `V35__create_social_account.sql:4`의 `ck_member_credentials`

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

백엔드 경로는 `backend/src/test/java/com/livestream/member/`(테스트)와 `backend/src/main/java/com/livestream/member/`(구현), 프론트 경로는 `frontend/src/` 기준으로 줄여 적는다.

### AC 1 — Google만 등록 → 두 화면 모두 Google 버튼만, 등록이 없으면 구역 없음

✅ 충족
- 테스트: `should list only GOOGLE…`(SocialClientsTest.java:32), `should be empty…when no provider is configured`(같은 파일:43), `should leave a provider out…`(:50), `should show only the Google button…`(components/SocialLoginButtons.test.tsx:34), `should render nothing when no provider is enabled`(:54), `should show the enabled social login buttons…`(pages/LoginPage.test.tsx:60, pages/SignUpPage.test.tsx:24)
- 구현: SocialClients.java:48-62, components/SocialLoginButtons.tsx, pages/LoginPage.tsx:69, pages/SignUpPage.tsx:22
- 근거: id와 시크릿 중 하나만 있는 경우까지 확인한다. 등록이 없으면 버튼과 "또는"이 모두 없는 것을 조회가 끝난 뒤에 단언한다

### AC 2 — 처음 보는 계정 → 닉네임 화면, 아직 비로그인, 닉네임을 정하면 가입과 로그인, `email`은 `null`

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:242(`/signup/social`로 가고 `me`가 401), :499(가입 뒤 `me`의 닉네임·역할과 `email`이 null), pages/SocialSignUpPage.test.tsx:42
- 구현: SocialLoginController.java:87-92·97-110, SocialLoginService.java:93-114, frontend `router.tsx:44`
- 근거: 실제 Oracle·Redis와 보안 필터를 지난다. 가짜는 회사 서버뿐이다

### AC 3 — 연결된 계정 → 그 회원으로 로그인, 메인, 세션 ID가 다름, 유휴 7일

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:251(`/`로 가고 회원 id가 같다), :262(ID가 바뀌고 옛 세션이 없고 7일이다)
- 구현: SocialLoginController.java:83-86, MemberSession.java:35-52

### AC 4 — 시작 주소의 값들, Host를 바꿔도 돌아오는 주소가 같음

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:140(세 회사 모두 scope·S256·redirect_uri·state·nonce), :162(Host 변경), :179(두 번 시작하면 state·nonce·challenge가 다르다)
- 구현: SocialClients.java:75-92(고정 주소, `requireProofKey`), SocialLoginController.java:47-59

### AC 5 — state나 회사가 다르면 expired이고 남아 있음, 끝낸 요청은 내 정보로

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:291(state 다름), :302(state 없음), :313(회사 다름). 셋 다 이어서 같은 로그인을 끝낸다. :324(다시 열면 `/me/profile?social=expired`), pages/MyPage.test.tsx:49(문구)
- 구현: SocialLoginController.java:74-80, pages/MyPage.tsx:47, components/SocialLoginNotice.tsx

### AC 6 — 서명·발급자·대상·만료·nonce가 틀린 ID 토큰 거절

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:348, 359, 371, 383, 397. 다섯 경우 모두 `/login?social=failed`와 `me` 401을 본다
- 구현: SocialIdentityVerifier.java:46-67(nonce), :106-114(서명·만료·발급자·대상)
- 근거: 연결된 회원의 번호로 만든 토큰이라, 확인이 빠지면 실제로 로그인되어 테스트가 실패한다. 서명 테스트는 같은 키 번호의 다른 키로 서명한다(FakeSocialCompany.java:41-42)
- 뺀 경계(만료 전후 1초): 이유가 성립한다. 시계 차이 60초는 라이브러리 값이고 AC가 정하지 않는다

### AC 7 — 취소·3초 무응답·10분 → cancelled·failed·expired, 이유가 보이고 다시 누를 수 있음

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:419(취소), :438(토큰 주소), :451(서명 키 주소), SocialLoginServiceTest.java:74(9분 59초)·87(정확히 10분), components/SocialLoginNotice.test.tsx:9(네 문구), pages/LoginPage.test.tsx:67(이유와 버튼이 함께 보인다)
- 구현: SocialLoginService.java:59-88·116-118, SocialIdentityVerifier.java:39-40·83-103
- 뺀 경계(3초 전후): 이유가 성립한다. 6초를 멈추는 서버에 2.9~5초로 답하는지를 봐서 제한이 없거나 많이 다르면 실패한다

### AC 8 — 닉네임 중복이면 알리고 다시 가입, 10분이 지나면 로그인 화면

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:574(409 뒤 다른 닉네임으로 200), SocialLoginServiceTest.java:112(9분 59초)·121(정확히 10분), pages/SocialSignUpPage.test.tsx:52(문구와 재시도)·67(`/login?social=expired`), components/SocialLoginNotice.test.tsx:9(문구)
- 구현: SocialLoginService.java:97-113, pages/SocialSignUpPage.tsx

### AC 9 — 같은 소셜 계정 동시 2번 → 회원 하나, 둘 다 그 회원으로 로그인

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:544(스레드 둘, 실제 Oracle·Redis. 둘 다 200, 회원 1명, 두 브라우저의 회원 id가 같다), :515(차례로 온 경우)
- 구현: SocialLoginService.java:103-113, `V35__create_social_account.sql:15`
- 근거: 미리 조회하지 않고 바로 넣으므로, 두 요청이 겹치든 차례로 오든 같은 제약과 같은 되돌리기를 지난다. 아래 변이 1·2·5가 모두 잡혔다

### AC 10 — 가입을 막음 → 403, signup_closed, 회원 없음, 연결된 회원은 로그인, 링크와 양식 없음, 없음·빈 값도 막힘

✅ 충족
- 테스트: SocialSignUpClosedIntegrationTest.java:98(빈 값으로 띄운 앱에서 403 `SIGNUP_CLOSED`, 회원 0), :130(signup_closed, 소셜 계정 0, 이어서 가입해도 409), :119(연결된 회원 로그인), :171(기다리는 사이 막힘), SignUpPolicyTest.java:16·23, pages/LoginPage.test.tsx:74(링크 없음), pages/SignUpPage.test.tsx:32(양식 없음)
- 구현: SignUpPolicy.java:15-27, MemberService.java:56, SocialLoginService.java:84·100, pages/LoginPage.tsx:36, pages/SignUpPage.tsx:19-22
- 근거: 값이 없을 때는 `application.yml:58`의 `${APP_SIGNUP_ENABLED:}`가 빈 문자열을 줘서 빈 값과 같은 길을 간다(설정을 읽어 확인). `/signup`으로 가는 링크는 LoginPage.tsx:36 하나뿐이다(grep)

### AC 11 — 소셜 회원의 내 정보와 비밀번호 변경 API

✅ 충족
- 테스트: pages/MyPage.test.tsx:34("없음", 비밀번호 변경 칸 없음)·42(이메일 회원은 보인다), MemberServiceTest.java:461(`MEMBER_PASSWORD_NOT_SET`), SocialLoginIntegrationTest.java:499(실제 `me`의 `email`이 null)
- 구현: pages/MyPage.tsx:50·66, MemberService.java:127-129, ErrorCode.java:22(409)
- 근거: API의 409를 HTTP로 직접 부르는 테스트는 없다. 컨트롤러는 서비스를 그대로 부르고(MemberController.java:43-47) 상태는 `ErrorCode`가 정하므로 판정은 바뀌지 않는다

### AC 12 — 비로그인 세션 10분, Redis 키 15분 이하, 로그인한 세션은 7일 그대로

✅ 충족
- 테스트: SocialLoginIntegrationTest.java:192(유휴 10분, 키의 남은 시간 1~900초), :203(로그인한 회원은 7일)
- 구현: SocialLoginController.java:54-57
- 근거: 실제 Redis의 키 만료를 읽는다

### AC 13 — nginx 접속 기록과 앱 로그에 인가 코드·state·시크릿·토큰·회원 번호가 없음

✅ 충족
- 테스트: NginxSocialCallbackTest.java:97(정상), :110(429), :123(502). 실제 `nginx.conf`와 배포와 같은 nginx 이미지를 쓴다. SocialLoginIntegrationTest.java:470(성공 1번, 실패 2번의 앱 로그)
- 구현: `infra/nginx/nginx.conf:11`(형식)·`64-65`·`130-138`, SocialIdentityVerifier.java:69-81(원본 예외와 회사 문구를 버린다)
- **나눠 확인한 것으로 되는가:** 된다. AC가 보는 기록은 nginx 접속 기록과 앱 로그 둘이고, 각각 실제 설정과 실제 코드로 본다. 두 테스트가 비워 둔 곳은 실제 Tomcat이다. 앱 쪽 테스트가 MockMvc라 Tomcat을 지나지 않는다
- 그 빈 곳은 이번 검증에서 직접 이어서 확인했다. 저장소 밖 사본에 임시 테스트를 두고 실제 `nginx.conf` → 중계 → 실제 Tomcat으로 뜬 앱(실제 Oracle·Redis) → 가짜 회사로 처음 가입 1번과 다시 로그인 1번을 했다. nginx 기록과 앱 로그 어디에도 인가 코드, state, nonce, 시크릿, 액세스 토큰, ID 토큰, 회원 번호가 없었다. nginx에는 `"GET /api/auth/social/google/callback HTTP/1.1" 302`로 남았다
- 확인하지 못한 것: `compose.yml`로 띄운 스택 그대로의 로그와 실제 회사와의 로그인. 사용자가 쓰는 스택을 건드리지 않았고, 실제 회사는 앱 등록이 필요하다. `compose.yml`과 `application.yml`에 로그 단계나 Tomcat 접속 기록을 켜는 설정은 없다(grep 0건)

### 변이 검사

저장소가 아니라 `git archive HEAD`로 만든 사본에서 했다. 테스트 Oracle은 실행마다 빈 사용자를 새로 만들어 V1부터 다시 적용하므로(TestcontainersConfiguration.java) V35를 바꿔도 체크섬이 부딪히지 않는다. 네 실행 모두 로그에 `checksum`이 0건이고, 실패는 전부 단언 실패다.

| # | 묶음 | 변이 | 실패해야 할 테스트 | 결과 |
| --- | --- | --- | --- | --- |
| 1 | A | `uk_social_account_subject` 제거 | 동시 가입, signed up elsewhere | 잡힘. 회원 2명(기대 1), 다른 회원으로 로그인(기대 5, 실제 6) |
| 2 | B | `transactionTemplate` 제거 | 동시 가입, signed up elsewhere | 잡힘. 회원 2명(기대 1), 쓰지 않아야 할 닉네임의 회원 1명(기대 0) |
| 3 | A | `uk_social_account_member` 제거 | second account of the same provider | 잡힘. 예외가 나지 않음 |
| 4 | A | `ck_member_credentials` 제거 | only one of email and password hash | 잡힘. 예외가 나지 않음 |
| 5 | C | 중복 뒤 그 소셜 계정의 회원을 찾는 부분 제거(AC 9) | 동시 가입, signed up elsewhere | 잡힘. 409(기대 200) |

묶음마다 적어 둔 테스트만 실패했고 나머지는 통과했다(A 38개 중 4, B 38개 중 2, C 38개 중 2). 되돌린 뒤 38개 모두 통과했다. 1·2·5는 같은 두 테스트를 실패시키므로 서로 다른 묶음에 뒀다.

### 요약

```
AC 13개 중 — ✅ 13 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

가짜 테스트는 없다. 아래는 판정을 바꾸지 않는 약한 단언이다.

- (선택) MemberServiceTest.java:461 — 409를 HTTP로 확인하지 않는다. 소셜로 가입한 브라우저로 `PUT /api/members/me/password`를 불러 409와 코드를 보면 조여진다
- (선택) SocialLoginIntegrationTest.java:470 — MockMvc라 Tomcat이 남기는 로그는 보지 않는다. 실제 포트로 띄워 부르면 조여진다

### 실행한 명령 목록

```
1. git status --short, git diff main...HEAD            → 작업 트리 깨끗함, 바뀐 구현·테스트·설정을 읽음
2. cat -n (구현 파일, 테스트 파일, nginx.conf, V35)     → 본문의 줄 번호 근거
3. grep dev-setup.md, cat TestcontainersConfiguration   → 실행마다 새 Oracle 사용자. 마이그레이션 변이가 가능함
4. grep -rn "/signup" frontend/src                      → 가입 화면으로 가는 링크는 LoginPage.tsx:36 하나
5. grep accesslog·logging (compose.yml, backend/src/main) → 0건
6. npx vitest run (이슈의 프론트 테스트 파일 6개)        → 21개 통과
7. git archive HEAD backend infra | tar -x (저장소 밖)   → 변이와 임시 테스트용 사본
8. ./gradlew test --tests "Social*" "SignUpPolicyTest*" "NginxSocialCallbackTest*" "MemberServiceTest*"
   "StreamerApplicationReviewIntegrationTest*" "AuthControllerTest*" + 임시 이어보기 테스트
                                                        → 117개 통과(임시 1개 포함)
9. ./gradlew test --tests "SocialLoginIntegrationTest*" 변이 묶음 A → 38개 중 4개 실패(예상대로)
10. 같은 명령, 묶음 B                                    → 38개 중 2개 실패(예상대로)
11. 같은 명령, 묶음 C                                    → 38개 중 2개 실패(예상대로)
12. 같은 명령, 되돌린 뒤                                 → 38개 통과
13. git status --short (저장소)                          → 이 절을 붙이기 전까지 변경 없음
```

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 테이블 `social_account`, `member.email`·`password_hash`의 `null` 허용, `ck_member_credentials` — backend/src/main/resources/db/migration/V35__create_social_account.sql
- ✅ 세션 속성 `pendingSocialLogin`·`pendingSocialSignUp`·`loggedInAt` — backend/src/main/java/com/livestream/member/MemberSession.java
- ✅ 새 API 4개 — backend/src/main/java/com/livestream/member/SocialLoginController.java
- ✅ 새 오류 코드 4개 — backend/src/main/java/com/livestream/common/error/ErrorCode.java
- ✅ `spring-security-oauth2-client`와 잠금 파일 — backend/build.gradle.kts, backend/gradle.lockfile
- ✅ `spring-security-oauth2-jose`(시그니처 게이트에서 승인) — backend/build.gradle.kts
- ✅ 세션에 넣는 코드를 뺀 것 — backend/src/main/java/com/livestream/member/AuthController.java
- ✅ 가입 막기, 비밀번호 없는 회원의 비밀번호 변경 — backend/src/main/java/com/livestream/member/MemberService.java
- ✅ `insert`의 `jdbcType` — backend/src/main/resources/mapper/member/MemberMapper.xml
- ✅ 비로그인 경로 4개 — backend/src/main/java/com/livestream/common/security/SecurityConfig.java
- ✅ 설정 — backend/src/main/resources/application.yml, compose.yml, .env.example
- ✅ 돌아오는 주소의 접속 기록, 429와 앱 연결 실패 기록도 가림(시그니처 게이트에서 승인) — infra/nginx/nginx.conf
- ✅ 개인정보 항목 — CLAUDE.md
- ✅ 공통 부품 표 한 줄(시그니처 게이트에서 승인) — docs/design.md
- ✅ 화면과 API 함수 — frontend/src/router.tsx, frontend/src/pages/LoginPage.tsx, frontend/src/pages/SignUpPage.tsx, frontend/src/pages/MyPage.tsx, frontend/src/components/SocialLoginButtons.tsx, frontend/src/api/auth.ts, frontend/src/api/members.ts
- ❌ 목록 밖: 쓰지 않게 된 `.notice` 스타일 삭제 — frontend/src/components/SocialLoginButtons.module.css
- ✅ 준비 코드만(`@Import(MemberSession.class)`) — backend/src/test/java/com/livestream/member/AuthControllerTest.java
- ✅ 준비 코드만(가입을 연다) — backend/src/test/resources/config/application.yml
- ✅ 준비 코드(`fetchSocialLoginOptions` 가짜)와 새 테스트 추가. 기존 단언은 그대로 — frontend/src/pages/LoginPage.test.tsx
- ✅ 새 테스트 추가만 — backend/src/test/java/com/livestream/member/MemberServiceTest.java, backend/src/test/java/com/livestream/channel/StreamerApplicationReviewIntegrationTest.java
- ✅ 이번 이슈가 만든 테스트의 준비 코드(a275f07). 서명 키 목록과 이름만 바뀌었고 단언·테스트 이름·확인하려는 입력(모르는 키 번호)은 그대로 — backend/src/test/java/com/livestream/member/FakeSocialCompany.java, backend/src/test/java/com/livestream/member/SocialLoginIntegrationTest.java

목록에 있으나 바뀌지 않음:
- `MemberMapper.java`(SQL만 바꾸면 되어 인터페이스는 그대로다)

이슈에 `## 자율 루프를 멈추는 조건`이 없어 `docs/conventions.md`의 `## 트래픽 경로와 장치`로 봤다. 걸린 것은 없다. 승인된 기존 테스트 기대값 변경은 "없음"이고, 실제로 바뀐 기대값도 없다.

### 🔴 1 — 회사 확인을 기다리는 동안 같은 state로 한 번 더 돌아오면 그 브라우저의 세션이 깨져 모든 요청이 500이 된다

- 위치: `backend/src/main/java/com/livestream/member/SocialLoginController.java:80`(지우기), `:82`(회사 호출), `:89`·`backend/src/main/java/com/livestream/member/MemberSession.java:37`(세션 ID 교체)
- 상황: 회사의 토큰 응답이 2초 걸리는 동안, 사용자가 회사 화면에서 "계속"을 한 번 더 누르거나 새로고침해 같은 state로 다시 돌아온다(새 인가 코드가 붙을 수도, 같은 코드일 수도 있다). 두 요청이 모두 진행 중인 로그인을 찾아 회사로 간다. 첫 요청이 먼저 끝나 세션 ID를 X에서 Y로 바꾸지만, 브라우저는 그 응답을 버렸으므로 Y를 받지 못한다 → 둘째 요청이 끝나면 두 갈래 모두 깨진 세션이 남는다.
  - 둘째 확인이 성공: 로그인되어 `/`로 가지만 새 쿠키 Z의 세션에 만든 시각이 없다. 유휴 만료를 7일로 늘려 둔 채라 최대 7일(키는 5분 더) 동안 `GET /api/members/me`를 포함해 세션을 읽는 모든 요청이 500이다
  - 둘째 확인이 실패(같은 코드라 회사가 거절): `/login?social=failed`로 가고 브라우저의 쿠키는 X 그대로인데, 지워진 X 자리에 만든 시각이 없는 조각이 다시 저장된다. 약 15분 동안(로그인한 세션에서 시작했으면 7일) 500이다
  - 두 경우 모두 이메일 로그인과 소셜 로그인 시작도 세션을 읽으므로 500이다. 사용자는 쿠키를 지우기 전에는 들어올 수 없다
- 근거:
  - `spring.session`에 flush 설정이 없어 기본값(응답할 때 저장)이다. 80행의 `removeAttribute`는 회사 호출이 끝나고 응답할 때에야 Redis에 반영된다. PRD M5의 "맞으면 바로 지워 한 번만 쓴다"가 회사를 부르는 최대 10초 동안 지켜지지 않는다. 앱이 2대라 JVM 안의 잠금으로는 막지 못한다
  - Spring Session 3.5.7 `RedisIndexedSessionRepository$RedisSession.saveChangeSessionId`는 rename 대상이 없으면(`ERR no such key`) 조용히 넘어가고, `saveDelta`는 바뀐 값만 `putAll`한다. 그래서 `creationTime`이 없는 해시가 생긴다
  - 그 키를 읽으면 `RedisSessionMapper.apply`가 `handleMissingKey("creationTime")`에서 `IllegalStateException`을 던진다. `getSession`과 `SessionRepositoryFilter`의 `getRequestedSession`에는 잡는 곳이 없다(바이트코드로 확인). 이 프로젝트에 mapper를 바꾸는 설정도 없다
  - 이메일 로그인에도 같은 저장 방식이 있지만 응답이 짧고 화면이 버튼을 막는다. 돌아오기는 주소 이동(GET)이라 화면이 막을 수 없고, 회사 응답을 기다리는 만큼 겹치는 시간이 길다
- 드문 정도: 회사 응답이 느릴 때의 재시도에서만 난다. 난 뒤에는 저절로 풀리지 않는다
- 고칠 때 볼 것: 회사로 가기 전에 state를 두 앱이 함께 보는 곳에서 한 번만 쓰이게 해야 둘째 요청이 회사로 가지 않는다. 그래도 세션 ID가 바뀌는 순간 옛 쿠키로 겹친 다른 요청이 같은 조각을 남길 수 있다. 필수 값이 빠진 세션을 없는 세션으로 읽게 하는 것(`setRedisSessionMapper`)까지 해야 500에 갇히지 않는다
- 제안 시나리오: - [ ] [예외] `GET /api/auth/social/{provider}/callback` — should keep the browser able to log in when the same state returns with a new code while the first return is held at the company token endpoint and the first one finishes first

### 🔴 2 — 켜진 회사 조회가 실패한 가입 화면에서 다른 탭에 다녀오면 입력하던 가입 양식이 비워진다

- 위치: `frontend/src/pages/SignUpPage.tsx:20`, `frontend/src/components/useSocialLoginOptions.ts:14`
- 상황: `GET /api/auth/social`이 실패한 채(429, 배포 중 502 등) 가입 화면이 열려 양식이 보인다. 이메일·비밀번호·닉네임을 입력하다 다른 탭(메일, 비밀번호 관리 도구)에 다녀온다 → 양식이 사라졌다가 빈 칸으로 다시 나타나고 입력한 값이 모두 없어진다. 네트워크가 끊겼다 이어질 때도 같다
- 근거: `main.tsx:9`의 `QueryClient`는 기본값이라 탭으로 돌아오면 오래된 조회를 다시 부른다. 데이터가 없는 조회는 `query-core` 5.106.1의 `fetchState`가 `status: 'pending'`, `error: null`로 되돌린다. 그러면 `signUpOpenIn`이 `undefined`가 되어 20행이 `SignUpForm`을 떼어 낸다. 입력값은 `SignUpForm`의 `useState`(29~31행)에 있어 함께 사라진다. `retry: false`는 이 재조회를 막지 않는다. PRD M5는 이 조회가 실패해도 회원가입은 그대로 보인다고 정했다
- 이번 변경 전에는 양식이 늘 그려져 있어 생기지 않았다. Green 기록의 "양식이 사라졌다 나타나기"를 고친 방법(소셜 버튼을 처음부터 붙인다)은 마운트 때의 재조회만 막는다
- 제안 시나리오: - [ ] [예외] `SignUpPage` — should keep the typed values when the lookup failed and the window becomes visible again while the next lookup is still waiting

### 🔴 3 — 소셜 버튼을 두 번 누르면 회사 로그인을 정상으로 마치고도 "이미 끝났거나 시간이 지난 요청"이 될 수 있다

- 위치: `frontend/src/components/SocialLoginButtons.tsx:40`(막는 조건), `:23`(이동)
- 상황: 버튼을 두 번 누른다. 첫 시작의 응답이 와서 회사 화면으로 옮기기 시작하면 버튼이 다시 열리고, 회사 화면이 뜨기 전에 둘째 클릭이 시작을 한 번 더 부른다. 서버는 진행 중인 로그인을 둘째 것으로 덮는데, 둘째 응답이 오기 전에 화면이 첫 주소로 넘어간다 → 사용자는 첫 state로 로그인을 마치고 돌아와 `/login?social=expired`를 본다. 카카오를 누른 직후 Google을 눌러도 같다
- 근거: `disabled={mutation.isPending}`은 응답을 받으면 풀린다. `window.location.assign`은 이동을 시작만 하고 바로 끝나므로, 회사 화면의 첫 응답이 올 때까지 버튼이 살아 있다. 서버의 `start`는 앞의 요청을 덮고(`SocialLoginController.java:52`), 돌아오기는 state가 다르면 `expired`다(`:77`)
- 드문 정도: 둘째 응답이 화면이 넘어가기 전에 오면 둘째 주소로 옮겨져 정상이다. 둘째 요청이 서버에 닿은 뒤 응답이 오기 전에 화면이 넘어갈 때만 난다. 다시 누르면 로그인된다
- 고칠 때 볼 것: 이동을 시작한 뒤에도 막아 두면 된다. 다만 회사 화면에서 뒤로 가기로 돌아오면 브라우저가 화면을 그대로 되살리므로(`pageshow`의 `persisted`) 그때는 다시 눌러져야 한다(AC 7)
- 제안 시나리오: - [ ] [예외] `SocialLoginButtons` — should not start again when a button is clicked after the start answered and the browser is still moving to the company page

### ⚪ 1 — 서명 키 주소가 멈추면 요청 스레드가 10초보다 오래 묶인다

- `SocialIdentityVerifier.java:35`의 "전체 상한은 10초다"와 시나리오 문서의 위험 표는 요청 하나만 본 값이다. `NimbusJwtDecoder`는 회사마다 서명 키를 5분만 담아 두고(`DEFAULT_CACHE_TIME_TO_LIVE` 300000), 다시 읽을 때 잠금 하나를 쓴다. 기다리는 쪽은 최대 15초(`DEFAULT_CACHE_REFRESH_TIMEOUT` 15000)를 기다린 뒤 직접 다시 읽는다
- 토큰 주소는 살아 있고 서명 키 주소만 멈췄을 때 여러 명이 함께 돌아오면, 늦은 요청은 토큰 5초 + 대기 15초 + 조회 5초로 25초 가까이 걸린다. 결과는 어차피 `failed`이고 끝은 있어 🔴로 올리지 않았다. 적어도 주석의 숫자는 틀리다

### ⚪ 2 — `SOCIAL_REDIRECT_BASE_URL` 끝에 `/`를 붙이면 돌아오는 주소가 `//api/…`가 된다

- `SocialClients.java:86`이 그대로 이어 붙인다. 서버는 뜨고, 회사가 등록하지 않은 주소라며 거절한다. 설정 실수에서만 나고 저장되는 것은 없다

### ⚪ 3 — 회사 확인이 끝난 뒤 DB 조회가 실패하면 화면 대신 JSON 500이 보인다

- `SocialLoginService.java:80`의 `findMember`가 던지는 예외는 `failed`로 옮기지 않는다. PRD M5는 나머지 실패를 `failed`로 적는다. DB가 멈추면 로그인 화면으로 보내도 할 수 있는 일이 없고 저장되는 것도 없어 기록만 한다

### ⚪ 4 — 측정 준비 스크립트가 가입 설정에 기댄다

- `perf/chat-prepare.js:16`·`perf/donation-prepare.js:9`는 가입 API로 회원을 만든다. `perf/compose.donation.yml:32`는 무료 충전을 직접 켜지만 가입은 루트 `.env`에 맡긴다. `.env`에 `APP_SIGNUP_ENABLED=true`가 없으면 준비가 403으로 멈춘다. 조용히 틀린 값을 재지는 않는다

### ⚪ 5 — 닉네임 규칙이 세 번째로 복사됐다

- `SocialSignUpRequest.java:8`, `SignUpRequest.java`, `ChangeNicknameRequest.java`가 같은 정규식과 문구를 가진다. 앞의 둘이 이미 이 방식이라 이번 변경만의 문제는 아니다. 규칙을 바꿀 때 세 곳을 함께 고쳐야 한다

### 요약

🔴 3 / 🟡 0 / ⚪ 5 · 범위 ❌ 1

범위 ❌ 1은 `SocialLoginButtons.tsx`에서 안내 문구를 빼며 쓰이지 않게 된 스타일을 지운 것이다. 이슈 목록에 `.css` 파일 이름이 없어 표시했다.

### 판단하지 않은 것

- AC 충족 여부 — `harness:ac-verifier`의 몫이다
- 비밀값, 의존성 취약점, 로그의 개인정보, 시작을 되풀이해 세션을 쌓는 것 — `/harness:security-review`의 몫이다
- 실제 회사와의 로그인(nonce를 돌려주는지, `openid`만으로 되는지) — PRD M5가 앱 등록 뒤 손으로 확인하기로 했다
- 연결·해제와 `loggedInAt`을 읽는 본인 확인 — #181의 범위다
- 이메일 로그인을 같은 세션에서 겹쳐 보낼 때도 🔴 1과 같은 깨진 세션이 생길 수 있는 것 — 이번 diff 전부터 있던 저장 방식이다. 🔴 1의 mapper 쪽을 고치면 함께 풀린다
- 🔴 셋은 코드와 라이브러리를 읽어 판정했다. 실제로 돌려 재현하지는 않았다(리뷰는 테스트를 돌리지 않는다)

### 실행한 명령 목록

```
1. git status --short, git diff main...HEAD --stat          → 작업 트리 깨끗함, 63개 파일
2. sed (issue-180.md, prd/member.md M1·M2·M5, conventions.md) → 시그니처·위험·결정·계층 규칙을 읽음
3. cat -n (com.livestream.member의 새 파일과 바뀐 파일, V35, 매퍼, application.yml) → 운영 코드를 읽음
4. git diff main...HEAD (nginx.conf, compose.yml, .env.example, build.gradle.kts, 잠금 파일, common, frontend/src) → 바뀐 줄을 읽음
5. git diff --diff-filter=M main...HEAD (테스트), git show a275f07 → 기존 테스트의 단언이 바뀐 곳 없음
6. grep -rnE "flush|RedisSessionMapper|SessionRepositoryCustomizer" backend/src/main → 0건. 세션 저장은 기본값
7. javap -c (spring-session-data-redis·core 3.5.7) → rename 실패를 넘기고 바뀐 값만 저장, creationTime이 없으면 IllegalStateException
8. javap -c (spring-security-oauth2-jose 6.5.11, nimbus-jose-jwt 9.37.4) → 서명 키 5분 보관, 잠금 대기 15초
9. grep (query-core 5.106.1의 fetchState·shouldFetchOn·focusManager), grep "new QueryClient" → 데이터 없는 조회는 다시 부를 때 pending, 앱은 기본 설정
10. grep "location.assign|pageshow" frontend/src            → 이동은 SocialLoginButtons 한 곳, pageshow 처리 없음
11. grep (이메일을 읽는 곳, getSession, 예외 처리기)         → null 이메일로 오류가 나는 다른 경로 없음
12. grep -rnE "api/members|SIGNUP" perf, compose*.yml        → 측정 준비 스크립트 둘이 가입 API를 씀
13. grep (SocialLoginIntegrationTest의 동시성, SignUpPage·SocialLoginButtons 테스트의 focus·두 번 누르기) → 🔴 셋을 짚는 테스트 없음
```

### 범위 판단

- `frontend/src/components/SocialLoginButtons.module.css` — 인정(2026-12-26 사용자). 안내 문구를 빼며 쓰이지 않게 된 `.notice`만 지웠고 화면은 달라지지 않는다

### 결함 처리

- 🔴 1 — 고침: 테스트 실패 확인 후 수정. 고치기 전에는 두 번째로 돌아온 브라우저의 다음 요청이 `IllegalStateException: creationTime key must not be null`로 끝났다(테스트 2개). 회사를 부르기 전에 Redis에서 state를 한 번만 차지하게 했고(`SocialReturnClaim`), 필수 값이 빠진 세션은 없는 세션으로 읽는다(`SessionConfig`). 두 번 돌아온 사용자는 `/login?social=expired`를 보고 다시 로그인한다. PRD M5에 한 줄 더했다(2026-12-26 사용자 승인)
- 🔴 2 — 고침: 테스트 실패 확인 후 수정. 고치기 전에는 입력 칸 셋이 모두 사라졌다. 한 번이라도 조회가 끝났으면 다시 조회하는 동안에도 양식을 둔다
- 🔴 3 — 고침: 테스트 실패 확인 후 수정. 고치기 전에는 시작을 3번 불렀다. 답을 받은 뒤에도 버튼을 막고, 뒤로 가기로 되살아난 화면(`pageshow`의 `persisted`)에서는 다시 연다

---

## 코드 리뷰 (재리뷰 2026-12-26)

> `harness:code-reviewer` 출력 원문 (2026-12-26). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

대상: `git diff eb323c6...HEAD`의 운영 코드(앞 리뷰의 🔴 1~3 수정)

### 범위 대조

- ✅ Redis 키 `social:return:{state}`(PRD M5 2026-12-26 줄) — backend/src/main/java/com/livestream/member/SocialReturnClaim.java
- ✅ 필수 값이 빠진 세션을 없는 세션으로 읽기 — backend/src/main/java/com/livestream/common/redis/SessionConfig.java
- ✅ 회사를 부르기 전에 state를 한 번만 차지 — backend/src/main/java/com/livestream/member/SocialLoginController.java
- ✅ 답을 받은 뒤에도 버튼을 막고 되살아난 화면에서 다시 연다 — frontend/src/components/SocialLoginButtons.tsx
- ✅ 다시 조회하는 동안 가입 양식을 둔다 — frontend/src/components/useSocialLoginOptions.ts
- ✅ 위 변경에 맞춘 주석 — frontend/src/pages/SignUpPage.tsx

새 마이그레이션, 새 API, 바뀐 응답 모양은 없다. 이 diff에 테스트 파일 변경도 없다.

### 앞 결함의 판정

| 앞 결함 | 판정 | 근거 |
| --- | --- | --- |
| 🔴 1 | 막힘 | 아래 |
| 🔴 2 | 막힘 | `isFetched`는 성공·실패 횟수의 합이 0보다 큰지다(`query-core` 5.106.1 `query.ts:499`). 다시 조회를 시작해도 횟수는 줄지 않아 `SignUpForm`이 떨어지지 않는다. 다시 조회해 `signupEnabled: false`가 오면 양식이 사라지는데, 가입이 막힌 것이라 맞다 |
| 🔴 3 | 막힘. 다만 새 결함 하나(아래 🔴 1) | 답을 받은 뒤 `isSuccess`가 버튼을 계속 막는다. `reset`은 observer에 묶인 함수라 이벤트에서 그대로 부를 수 있다 |

앞 🔴 1에서 본 것:

- **state 차지:** `SET NX`라 앱 2대에서도 하나만 통과한다. state가 세션의 값과 같을 때만 차지하므로 남이 임의의 키를 만들거나 남의 state를 먼저 쓰지 못한다. 표시는 차지한 때부터 10분이고 진행 중인 요청은 시작한 때부터 10분이라, 표시가 먼저 사라져 다시 통과하는 틈이 없다. Redis에 닿지 못하면 예외가 나서 503이다. 세션도 같은 Redis라 새로 생긴 의존이 아니다
- **진 요청이 남기는 조각:** 회사를 부르지 않고 `expired`로 끝난다. 세션 ID를 바꾸지 않으므로 새 쿠키도 내지 않는다. 이긴 요청이 ID를 바꾼 뒤에 저장하면 옛 ID에 `lastAccessedTime`만 있는 조각이 남지만, 없는 세션으로 읽혀 다음 로그인이 새 세션을 만든다
- **설정이 실제로 걸리는가:** `RedisIndexedHttpSessionConfiguration.sessionRepository`가 끝에서 customizer를 모두 부른다. 키 이름 셋은 `RedisSessionMapper`의 상수와 같고, 이 mapper가 없으면 던지는 값도 이 셋이다. 정상 세션은 셋을 늘 가지므로 이 처리에 걸리지 않는다
- **`null`을 받는 쪽:** `getSession`과 `onMessage`(생성·삭제·만료) 모두 `null`을 이미 처리한다. `findByIndexNameAndIndexValue`는 건너뛰고 `deleteById`는 그냥 끝난다. 그래서 비밀번호 변경과 스트리머 승인은 조각이 하나 섞여 있어도 나머지 세션을 지운다. 고치기 전에는 그 조각에서 예외가 나 멈췄다. 채팅은 조각을 `LOGIN_REQUIRED`로 거절한다
- **조각이 로그인으로 되살아나는가:** 아니다. `creationTime`은 새 세션을 처음 저장할 때만 쓰이고, 조각은 읽히지 않으므로 뒤에 채워지지 않는다

### 🔴 1 — 회사 화면이 뜨기 전에 이동을 멈추면 소셜 버튼이 모두 막힌 채 남는다

- 위치: `frontend/src/components/SocialLoginButtons.tsx:53`(막는 조건), `:32`(다시 여는 조건)
- 상황: Google을 눌렀는데 회사 화면이 늦게 뜬다. 사용자가 브라우저의 정지(또는 Esc)를 눌러 로그인 화면에 남고, 카카오로 바꾸거나 다시 누르려 한다 → 세 버튼이 모두 막혀 있고 이유도 나오지 않는다. 시간이 지나도 풀리지 않아 새로고침하거나 다른 화면에 다녀와야 한다
- 근거: 시작이 답하면 `mutation.isSuccess`가 참으로 남는다. 이것을 되돌리는 곳은 `pageshow`의 `persisted`뿐이다. 이동을 멈추면 화면이 떠난 적이 없으므로 `pageshow`가 오지 않는다. `frontend/src`에 다른 해제 경로는 없다. 이번 수정 전에는 답을 받으면 버튼이 열려 이 상황에서 다시 누를 수 있었다
- 드문 정도와 피해: 회사 화면이 느릴 때만 나고, 새로고침하면 풀리며, 이메일 로그인은 된다. 저장되는 데이터는 틀어지지 않는다. 화면 조작과 지연만으로 나고 이번 수정이 만든 것이라 🔴로 둔다. 이 리뷰의 🔴 기준에서 가장 가벼운 쪽이다
- 고칠 때 볼 것: 이동이 멈춘 것을 알려 주는 이벤트를 이 리뷰에서는 확인하지 못했다. 답을 받은 뒤 일정 시간이 지나면 다시 여는 것이 가장 단순하다. 10초는 제안값이다. 너무 짧으면 앞 리뷰의 🔴 3이 되살아난다. 지금 있는 `should not start again …` 테스트는 그대로 통과해야 한다
- 제안 시나리오: - [ ] [예외] `SocialLoginButtons` — should unblock the buttons when the page is still open 10 seconds after the start answered with the timers moved forward and no pageshow event

### ⚪ 1 — 돌아온 요청이 회사를 기다리는 동안 같은 브라우저에서 이메일로 로그인하면 그 로그인이 풀린다

- 상황: 소셜 로그인으로 돌아온 탭이 회사의 답을 기다린다(최대 10초). 같은 브라우저의 다른 탭에서 이메일로 로그인한다. 이메일 로그인이 세션 ID를 X에서 Y로 바꾼다. 뒤이어 끝난 소셜 요청은 이미 없는 X를 Z로 바꾸려다 조각만 저장하고 쿠키 Z를 준다 → 로그인에 성공했다는 응답을 받았는데 두 탭 모두 비로그인이다. 다시 로그인하면 된다. 같은 세션으로 로그인 요청 두 개가 겹칠 때도 같다
- 근거: `saveChangeSessionId`는 옛 키가 없으면 조용히 넘어가고 `saveDelta`는 바뀐 값만 저장한다. state는 하나뿐이라 `SocialReturnClaim`은 이 경우를 막지 않는다
- ⚪인 이유: 이번 수정이 만든 것이 아니다. 고치기 전에는 같은 상황에서 최대 7일 동안 500이었고, 지금은 다시 로그인하면 풀린다. 빠진 세션을 없는 것으로 읽는다는 승인된 결정(PRD M5)의 결과이고, 저장된 데이터와 권한은 틀어지지 않는다
- 함께 남는 것: 로그인 정보가 든 조각의 ID는 회원별 세션 목록(principal index)에 들어가고, 조각이 만료될 때 `onMessage`가 `null`을 받아 먼저 끝나므로 목록에서 빠지지 않는다. 읽는 쪽이 건너뛰므로 동작은 맞고 ID 하나가 남을 뿐이다. 고치기 전에도 예외로 끝나 지워지지 않았다

### 요약

🔴 1 / 🟡 0 / ⚪ 1 · 범위 ❌ 0

### 판단하지 않은 것

- 이 diff 밖의 이슈 180 코드 — 앞 리뷰가 봤고 이번 범위가 아니다. 앞 리뷰의 ⚪ 1~5도 다시 보지 않았다
- AC 충족 여부 — `harness:ac-verifier`의 몫이다
- 비밀값, 의존성 취약점, state가 Redis 키 이름에 들어가는 것 — `/harness:security-review`의 몫이다
- 두 번 돌아온 사용자가 `expired`를 보고 다시 로그인해야 하는 것 — PRD M5에서 사용자가 승인한 동작이다
- 🔴 1과 ⚪ 1은 코드와 라이브러리를 읽어 판정했다. 브라우저나 테스트로 재현하지 않았다

### 실행한 명령 목록

```
1. git status --short, git log, git diff eb323c6...HEAD (--stat, 운영 코드, docs) → 작업 트리 깨끗함, 운영 파일 6개와 시나리오 문서 1개
2. sed·grep (issue-180.md, prd/member.md M5, conventions.md)     → 앞 결함, 결함 처리, 2026-12-26 결정, 계층 규칙을 읽음
3. cat (SocialLoginController, MemberSession, SocialLoginService, RedisUnavailableFilter) → 차지·지우기·세션 ID 교체 순서를 읽음
4. grep "session" (StreamerApplicationReviewService, ChatService, MemberService), grep "spring:session" → 세션 저장소를 쓰는 곳 셋, 세션 키를 직접 읽는 곳은 채팅 스크립트 하나
5. grep "save-mode|SaveMode|flush-mode" backend/src/main          → 0건. 저장은 기본값(응답할 때, 바뀐 값만)
6. javap -c (spring-session-data-redis 3.5.7: RedisIndexedSessionRepository, RedisSession, RedisSessionMapper, RedisIndexedHttpSessionConfiguration) → null 처리, 키 상수, customizer 호출, rename 실패를 넘기는 것을 확인
7. cat (SocialLoginButtons, useSocialLoginOptions, SignUpPage, LoginPage, SocialSignUpPage) → 화면 수정을 읽음
8. grep (query-core 5.106.1의 isFetched, errorUpdateCount, mutationObserver의 reset) → 실패 횟수는 다시 조회해도 남음, reset은 묶인 함수
9. grep "pageshow|location.assign|window.stop|setTimeout" frontend/src, sed (SocialLoginButtons.test.tsx) → 버튼을 다시 여는 경로는 pageshow뿐, 멈춘 이동을 짚는 테스트 없음
```

### 결함 처리

- 🔴 1 — 고침: 테스트 실패 확인 후 수정(2026-12-26 사용자 결정). 답을 받고 10초가 지나도 화면이 그대로면 버튼을 다시 연다. 9초에는 아직 막혀 있는 것도 본다. 두 번 눌러도 한 번만 시작하는 기존 테스트는 그대로 통과한다. 세 번째 리뷰는 하지 않는다

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

**🔴 0 / 🟡 0 / ⚪ 3**

- 타입 검사(`compileJava compileTestJava`, `npx tsc -b`): 오류 0
- 의존성(`npm audit`, Trivy 0.70.0 `gradle.lockfile`): 새로 보고된 항목 0. 예외 대장(`backend/.trivyignore.yaml`)의 항목은 모두 재검토일(2027-03-10) 전이다. 이번에 더한 `spring-security-oauth2-client`·`jose` 때문에 대장에 더할 것은 없다
- 비밀값: 하드코딩 패턴과 알려진 접두사 0건. 커밋된 환경 파일은 `.env.example`뿐이고 회사 id와 시크릿은 빈 값이다. 시크릿에 클라이언트 노출 접두사가 없다
- 로그: 실패 로그는 회사 이름, 표준 모양의 오류 코드, 예외 종류만 남긴다. 회사가 준 문구와 원본 예외는 붙이지 않는다. nginx는 돌아오는 주소의 `?` 뒤를 남기지 않는다
- 권한: 비로그인으로 연 것은 조회·시작·돌아오기·가입 네 경로뿐이다. POST 둘은 출처 검사를 지나고, 돌아오기는 세션의 state와 맞춘다. 옮겨 가는 주소는 정해진 것만 쓰고, 돌아오는 주소는 요청의 Host로 만들지 않는다
- 입력: 닉네임은 이메일 가입과 같은 규칙으로 검사한다. SQL은 모두 바인딩이다

무시 가능으로 둔 것과 이유

- ⚪ 세션 쿠키에 `Secure`를 정하는 설정이 없다(`backend/src/main/resources/application.yml:46`). 이번 변경 전부터 있던 설정이고 이 이슈의 범위가 아니다. 로컬은 HTTP라 켤 수 없다. HTTPS로 배포할 때 확인해야 한다
- ⚪ 예외 대장이 3건을 넘는다. 모두 이번 변경 전에 판정한 것이고 이번에 늘지 않았다
- ⚪ `perf/`의 `console.log`는 측정 결과와 가입 인원수를 적는 도구 출력이다. 이번에 바꾼 파일이 아니고, 이번에 바꾼 프론트 코드에는 없다

- 전체 검증 결과: 백엔드 1641개, 프론트 745개 통과. 실패·건너뜀 0. 빌드, lint, 측정 스크립트 검사 통과

전체 검증: {verify} 통과, 코드 지문 0bb372523b52a2393258a1c85290ef4db0b067cd
