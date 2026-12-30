# 코드 컨벤션

`backend/`·`frontend/` 코드를 만들거나 고치기 전에 읽는다. 하네스 설정(`.claude/harness.json`)의 `conventions`가 이 파일을 가리킨다 — 하네스 스킬이 "`{conventions}`의 절"이라고 하면 이 파일의 절이다.

## 트래픽 경로와 장치

`harness:triage`의 기획 조건 3, 루프 기준, 자율 루프를 멈추는 조건이 이 목록을 읽는다.

- 사용자 수에 비례해 불리는 경로: 채널 조회, 방송 목록, 채팅 전달, 집계 회차
- PRD 기술 결정이 정한 장치: Redis 키, 잠금, 집계 회차, nginx 캐시, Lua 스크립트
- 예: 방송 카테고리를 고르고 채널 페이지·목록 행에 보이기는 가벼운 이슈(`자율`)다. 메인 목록을 카테고리로 거르기는 조건 3이라 기획이다 — 방송 목록의 순위 판(PRD viewer V2)이 전역 하나라 카테고리별 판이 필요하고 nginx 캐시 키도 늘어난다.

## 백엔드 컨벤션

Spring Boot 3.5.16, Java 21, MyBatis, Flyway, Oracle Free, Redis.

### 의존성 잠금과 감사

- 의존성을 추가하거나 버전을 바꿀 때는 JDK 21로 `backend/`에서 `./gradlew dependencies --write-locks`를 실행하고 `gradle.lockfile`을 같은 커밋에 넣는다. 잠금 상태가 어긋나면 하네스의 `verify`에서 `./gradlew build`가 실패한다.
- 감사 결과는 `gradle.lockfile`의 패키지 줄에서 `=` 뒤 설정 목록을 확인한다. `runtimeClasspath`가 없고 테스트나 애노테이션 프로세서 설정에만 있으면 빌드·테스트 전용이다. 운영 의존성의 유입 경로는 `./gradlew dependencyInsight --configuration runtimeClasspath --dependency <이름>`으로 확인한다.
- 감사는 기존 Trivy 0.70.0 이미지로 실행한다. OWASP dependency-check는 NVD API 키 관리와 수십 분의 초기 DB 다운로드가 필요하고, osv-scanner는 별도 설치가 필요해 제외했다.
- Spring Boot가 관리하는 버전을 덮어쓸 때는 같은 마이너 안에서 패치 버전만 올린다. 속성 바로 위 주석에 CVE와 덮어쓰기를 지울 조건을 적는다.
- 감사 예외는 `backend/.trivyignore.yaml`에 기록한다. 패키지 범위와 만료일(`expired_at`)을 지정하고, 만료 후 다시 보고된 항목은 도달 경로를 재판단한다.

### 패키지

`com.livestream.{도메인}` 아래에 계층을 둔다. 도메인은 PRD의 도메인 이름을 따른다(예: `member`, `channel`, `stream`, `chat`, `donation`).

```
com.livestream.member
├── MemberController      HTTP 입출력만
├── MemberService         규칙·트랜잭션
├── MemberMapper          MyBatis 매퍼 인터페이스 (SQL은 resources/mapper/{도메인}/*.xml)
└── Member, ...           도메인 객체·요청/응답 DTO(record)
```

첫 이슈에서 실제로 만들어 보고 어긋나면 이 절을 고친다.

### DB 마이그레이션

- Flyway, `backend/src/main/resources/db/migration/V{번호}__{설명}.sql`. 앱이 뜰 때 적용된다.
- **이미 적용된 마이그레이션 파일은 고치지 않는다.** 바꿀 게 있으면 새 번호로 추가한다.
- **행이 있는 DB에서도 적용되게 쓴다.** 테스트의 Oracle은 빈 DB로 시작하지만 `docker compose`의 Oracle 볼륨에는 데이터가 쌓여 있다. 기존 테이블에 `NOT NULL` 열이나 제약을 더할 때는 기본값을 주거나, 값을 채운 뒤 제약을 건다.
- 마이그레이션 "명령"은 따로 없다(`harness.json`의 `migrate`가 비어 있는 이유). SQL 파일을 만드는 것이 곧 마이그레이션이다.

### 테스트

- 위치: `backend/src/test/java/` 아래 **대상과 같은 패키지**. 파일 이름 `{대상}Test.java`.
- 시나리오 문장을 **테스트 메서드의 `@DisplayName`**에 그대로 넣는다. 하네스의 대조 스크립트가 이것만 읽는다. 메서드 이름은 영어로 짧게.
- 대상 메서드마다 `@Nested` 클래스로 묶는다. 클래스에 붙인 `@DisplayName`은 테스트 이름으로 세지 않는다.
- Red의 stub은 시그니처대로 만들고 본문은 `throw new UnsupportedOperationException("not implemented");` 한 줄이다. null이나 기본값을 돌려주지 않는다 — 그러면 Red의 실패가 "미구현"이 아닌 다른 이유로 난다.

```java
class MemberServiceTest {
    @Nested
    @DisplayName("login")
    class Login {
        @Test
        @DisplayName("should reject when password does not match")
        void rejectsWrongPassword() { ... }
    }
}
```

| 계층 | 도구 |
| --- | --- |
| 서비스·도메인 규칙 | JUnit 5 + AssertJ. Spring 없이 직접 생성, 의존성은 Mockito 또는 직접 만든 가짜 |
| 매퍼(SQL) | `@MybatisTest` + Testcontainers Oracle (첫 매퍼 이슈에서 `mybatis-spring-boot-starter-test` 추가) |
| 컨트롤러 | `@WebMvcTest` + MockMvc. 요청값 검증, 인증·인가 실패, 응답 JSON 모양만 대표 사례로 확인한다 |
| 여러 계층을 잇는 흐름·동시성 | `@SpringBootTest` + `@Import(TestcontainersConfiguration.class)` |

- **컨트롤러 테스트에서 업무 분기를 확인하지 않는다.** 업무 분기는 Service 단위 테스트로 확인한다. 이미 있는 `@WebMvcTest`는 이 기준에 맞추려고 고치지 않는다.
- **예외 단언은 구체적인 타입으로 한다.** `assertThrows(Exception.class, …)`·`assertThrows(RuntimeException.class, …)`·`isInstanceOf(Exception.class)`는 어떤 에러든 통과한다. 이 프로젝트의 예외 클래스를 쓰고, 필요하면 메시지나 에러 코드까지 확인한다.
- 한 테스트는 한 가지만 검사한다.
- Oracle 컨테이너는 뜨는 데 오래 걸린다. 같은 설정의 `@SpringBootTest`끼리는 Spring 컨텍스트 캐시로 컨테이너를 같이 쓴다. 테스트에서 Oracle 사용자를 따로 만들 때는 이름에 실행마다 다른 값을 붙인다 — 컨테이너를 Gradle 실행끼리 같이 쓴다(`PointAccountSlotMigrationTest`). 테스트마다 설정을 바꿔 컨텍스트를 새로 띄우지 않는다.
- **테스트는 `.env`를 읽지 않는다.** 테스트 설정(`src/test/resources/config/application.yml`)이 켜는 `test` 프로필이 `application.yml`의 `.env` 가져오기를 끈다(`LiveStreamingApplicationTests`가 지킨다). 테스트와 전체 검증은 작업 폴더에서 그대로 돌리고, `.env`를 피하려고 프로젝트 복사본을 만들지 않는다.
- **한 개가 50초 넘게 걸리는 테스트는 관련 파일이 `main`과 달라졌을 때만 돈다.** `@Tag("slow-…")`를 붙이고 `build.gradle.kts`의 `slowTestPaths`에 태그와 그 테스트가 지키는 경로를 적는다. 빠진 태그는 실행 첫머리의 `Skipping slow tests`에 나온다. `--tests`로 고르면 그대로 돈다. **배포 전에는 `./gradlew build -PallTests`로 모두 돌린다.**

## 프론트 컨벤션

React + Vite + TypeScript. E2E(Playwright)는 `frontend/playwright.config.ts`가 생기면 하네스의 E2E 게이트가 켜진다.

화면을 만들거나 고치기 전에 `docs/design.md`(레이아웃·스타일 규칙)를 읽는다.

- 로그인한 회원의 데이터는 쿼리 키에 회원 ID를 넣는다. 다른 탭에서 계정이 바뀔 수 있다.
- 저장 응답을 캐시에 넣기 전에 그 키의 진행 중인 조회를 취소한다(`await queryClient.cancelQueries`). 늦게 온 옛 조회가 방금 저장한 값을 덮는다. 같은 값을 바꾸는 요청이 겹칠 수 있으면 응답을 넣지 말고 다시 조회한다.

### 테스트

Vitest + jsdom + `@testing-library/react`(#12에서 넣음). 설정은 `vite.config.ts`의 `test`.

- 위치: 대상과 **같은 폴더**에 `{대상}.test.ts`(JSX가 있으면 `.test.tsx`). 하네스는 `frontend/src/*.test.ts(x)`를 테스트로 센다.
- E2E는 `frontend/e2e/{도메인}.spec.ts`에 둔다. Vitest의 단위 테스트 수집 범위에서 E2E를 분리할 수 있도록 단위 테스트는 `.test.ts(x)`로 이름을 구분한다. Vitest 기본 수집 범위는 `.spec.ts`도 가져가므로, E2E를 처음 만들 때 `frontend/vite.config.ts`의 `test.exclude`에 `e2e/**`를 더한다.
- 대상 함수·컴포넌트마다 `describe('{이름}')`로 묶고, 시나리오 문장을 **`it('…')`에 그대로** 넣는다. 하네스의 대조 스크립트가 `it`·`test` 이름을 읽는다.
- Red의 stub 본문은 `throw new Error('not implemented')` 한 줄이다.
- `describe`·`it`·`expect`·`vi`는 `vitest`에서 import한다(전역 설정을 켜지 않았다). 그래서 Testing Library가 자동 정리를 하지 않는다 — 렌더하는 파일은 `afterEach(cleanup)`을 둔다.
- 화면 상태를 고르는 규칙은 순수 함수나 얇은 훅으로 뽑아 테스트한다(예: `pages/broadcastView.ts`). jsdom에는 MediaSource가 없어 `hls.js`는 `vi.mock`으로 가짜를 쓴다.
- API는 `vi.mock('../api/{파일}.ts')`로 바꾼다. 폴링은 `vi.useFakeTimers({ shouldAdvanceTime: true })` + `vi.advanceTimersByTimeAsync`로 넘긴다.

## 미디어 (MediaMTX)

- 송출 주소 `rtmp://{서버}/live/{채널ID}?key={스트림키}`. 키 검증은 MediaMTX가 Spring에 HTTP로 묻는다(`publish`만).
- 키 재발급 순서: DB에서 이전 키 무효화 → MediaMTX API로 송출 연결 끊기.
- 화질 자동 전환(ABR)은 하지 않는다. 근거와 측정값은 `docs/spikes/infra-validation.md`.
