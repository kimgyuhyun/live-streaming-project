# live-streaming-project

OBS로 송출한 방송을 웹에서 실시간으로 보고 채팅하는 1인 라이브 플랫폼. 백엔드 취업용 포트폴리오, 기간 3주.

## 문서

| 무엇 | 어디 |
| --- | --- |
| 기획 (기능 범위, 기술 스택, 일정, 검증 결과 요약) | `docs/plan.html` |
| 로컬 인프라 검증 기록 (측정값·방법) | `docs/spikes/infra-validation.md` |
| 화면 디자인 규칙 (레이아웃, 색·간격 변수, 공통 부품, 벤치마킹) | `docs/design.md` |
| 확정 사양 + 용어 정의 | `docs/result/spec-fixed.md` |
| 도메인별 PRD (확정된 ADR 포함) | `docs/result/prd/{도메인}.md` |
| 3안 비교 원본 | `docs/result/adr/{도메인}.md` |
| 이슈 목록 · 순서 | `docs/result/issues.md` · `docs/result/build-order.md` |
| 이슈별 시그니처·시나리오 | `docs/result/scenarios/issue-{N}.md` |

구현 전에 해당 도메인의 PRD 기술 결정을 먼저 읽는다. 이미 내려진 결정과 어긋나는 코드는 나중에 뜯게 된다.

## 일하는 방식

- **로컬에서 먼저 완성한다.** CI/CD와 서버 배포는 로컬에서 어느 정도 완성한 뒤에 붙인다. 사용자가 하자고 하기 전에는 워크플로 파일(`.github/workflows`)을 만들지 않는다.
- **커밋·푸시는 사용자가 요청할 때만 한다.** 푸시가 원격에서 무언가(CI, 배포)를 실행시키면 푸시 전에 그 사실을 말한다.
- **상태는 확인하고 말한다.** 컨테이너·브랜치·파일 상태는 사용자가 터미널에서 직접 바꾸므로, 말하기 전에 `docker compose ps`·`git status` 등으로 확인한다.
- **구조·설정 작업**(골격, 설정, 문서)은 작업 브랜치를 `main`에 `git merge --no-ff`로 바로 합친다. PR을 만들지 않는다.
- **이슈 구현**은 아래 TDD 이슈 사이클을 따른다. `docs/result/build-order.md`의 루프 열이 `승인`이면 `/harness:tdd-loop`, `자율`이면 `/harness:tdd-auto-loop`로 돌린다.
- **작은 변경은 하네스를 타지 않는다.** 아래 네 가지를 모두 만족할 때만이다. 테스트를 먼저 하나 쓰고 구현한 뒤, 구조·설정 작업처럼 브랜치를 `main`에 `--no-ff`로 합친다. 하나라도 걸리면 이슈로 만들어 하네스로 한다.
  1. 새 규칙이 없다 — 판정·제한·계산·정렬 기준·상태 전이를 새로 만들지 않는다
  2. 저장 구조가 바뀌지 않는다 — 테이블·컬럼·마이그레이션·Redis 키 추가 없음
  3. API 계약이 바뀌지 않는다 — 새 엔드포인트도, 응답 모양 변경도 없다
  4. 빌드 순서에 있는 이슈가 아니다
  - 예: 이미 받는 값을 화면에 하나 더 보이기, 문구·배치 바꾸기, 있는 컴포넌트를 다른 화면에 붙이기. 코드 줄 수로 정하지 않는다 — #40은 35줄이지만 "IP당 5개" 제한 규칙이라 하네스 대상이다.
- **이슈로 가는 새 기능은 기획 3단계(`harness:feature-planner`)와 가벼운 이슈 중 하나로 간다.** 이슈 초안에 "건드리는 것"(테이블·열, Redis 키, 엔드포인트, 고칠 기존 파일)을 먼저 적고 그 목록으로 판정한다. 아래 중 하나라도 해당하면 기획 3단계다.
  1. 돈·포인트·원장을 바꾸거나, 한 번만 처리돼야 하는 요청이 있다
  2. 여러 요청이나 서버 2대가 같은 값을 동시에 바꾸거나 세는 규칙을 새로 만든다
  3. PRD 기술 결정을 바꾸거나, 시청자 수에 비례해 불리는 경로(채널 조회, 방송 목록, 채팅 전달, 집계 회차)에서 요청당 DB·Redis 왕복 수, 캐시 키, 읽는 저장소 중 하나가 바뀐다
  4. 버린 대안을 이유 한 줄로 버리지 못한다(비교표가 필요하다)
  5. 이슈 하나(1일)에 들어가지 않는다
  - 모두 아니면 **가벼운 이슈**다. 기획 단계 없이 이슈 하나를 연다. 본문 첫 줄은 `경로: 가벼운 이슈 (기획 조건 1~5 해당 없음)`이고, "건드리는 것", "이 이슈에서 정한 것"(결정마다 이유와 버린 대안 한 줄), "하지 않는 것", Given-When-Then AC, 관련 PRD를 적는다. 머지 뒤 관련 PRD 기술 결정 표에 한 줄을 더한다(#35처럼).
  - 루프: PRD 기술 결정이 정한 장치(Redis 키, 잠금, 집계 회차, nginx 캐시, Lua 스크립트) 안에 덧붙이거나 권한 경계(누가 무엇을 할 수 있나)를 새로 그으면 `승인`, 아니면 `자율`이다.
  - 자율 루프는 "건드리는 것"에 없는 테이블·Redis 키·엔드포인트가 필요해지거나, 조건 3의 경로나 위 장치를 고쳐야 하거나, 기존 테스트의 기대값을 바꿔야 하면 멈추고 사람에게 넘긴다. 그때 다시 분류한다. ac-verifier·code-reviewer는 "건드리는 것"과 실제 diff를 대조한다.
  - 예: 방송 카테고리를 고르고 채널 페이지·목록 행에 보이기는 가벼운 이슈(`자율`)다. 메인 목록을 카테고리로 거르기는 조건 3이라 기획이다 — 방송 목록의 순위 판(PRD viewer V2)이 전역 하나라 카테고리별 판이 필요하고 nginx 캐시 키도 늘어난다.
- **부하 측정은 몰림이 핵심인 도메인에만, 도메인당 측정 이슈 하나만 둔다.** 기능 이슈마다 측정하지 않는다. 기능 이슈 본문에 "측정 설계"나 측정 AC를 넣는 것도 측정 이슈를 하나 더 만드는 것으로 센다. 그 도메인에 측정 이슈가 이미 있으면(끝난 것 포함) 새 기능은 재지 않고 "하지 않는 것"에 "배포 후 측정"으로 적는다(`gh issue create` 때 `perf-guard issue-check`가 막는다). 측정 결과가 바꿀 PRD 기술 결정(ADR)이 없으면 측정을 만들지 않는다. 측정 이슈에는 "측정 설계" 칸(단계·검증할 ADR·결과별 행동·시간 상한)을 둔다(기획 스킬 "측정 이슈").
  - **배포 전(지금)은 구조 확인만 한다.** 스모크 1번 + 목표 부하 1번으로 락 대기·커넥션 풀 대기·요청당 DB 왕복을 본다. 구조를 고친 이슈만 같은 조건으로 전후 비교 1번씩. 계단·반복 판정·튜닝은 하지 않고, 예산은 30분 이하. 측정 이슈 안에서 값이 요청에서 나오지 않으면(주기 작업 시간, 메모리) k6 없이 읽는다. 측정을 해도 된다는 근거가 아니다. 실행기는 load-test 스킬의 `templates/pre-deploy-run.sh`를 복사해 만들고 `perf-guard preflight --stage pre-deploy`로 선언한다. preflight는 이 범위를 넘는 모드·회차와 첫 회차부터 45분 넘게 흐른 측정을 막는다.
  - **배포 후에는 기준선 + spike만 한다.** 계단과 반복 판정은 여기서 한다. soak는 하지 않는다.
  - 기준을 넘으면 원인과 다음 조치를 `perf/` 결과에 적고 그 이슈를 끝낸다. 후속 이슈는 이슈의 "결과별 행동"에 적힌 것만 만든다.
  - 빌드 순서에 넣는 후속 이슈는 본문 첫 줄에 `ADR 변경: ADR-{번호} → {대안}`이 있는 것뿐이다(예: #97 슬롯 분할). 나머지는 첫 줄에 `ADR 변경: 없음`을 적고 `backlog` 라벨로 열어 `build-order.md`의 "배포 후 재측정" 목록에 둔다. `gh issue create`는 금지 명령 훅이 이 줄과 라벨을 검사하고(`perf-guard issue-check`), 빌드 순서 주 표는 perf lint가 검사한다. 로컬 측정은 앱·DB·k6가 한 PC를 나눠 써서 서버 수치와 다르다.
- **설정 키·API·CLI 플래그는 이 저장소가 고정한 버전으로 확인한다.** 버전은 `compose.yml` 이미지 태그와 `build.gradle.kts`·`package.json`에 있다. 그 버전의 문서나 실제 실행으로 확인하지 못한 것은 "확인 안 함"이라고 적는다. 테스트는 `@ServiceConnection`이 연결 설정을 덮어써서 `application.yml`의 키 이름이 틀려도 통과한다.
- **테스트를 약하게 고쳐서 통과시키지 않는다.** 하네스 밖의 작은 변경·수정에도 해당한다. 단언을 지우거나 느슨하게 하거나 `@Disabled`·`it.skip`을 붙이지 않는다. 동작이 바뀌어 기대값을 고친 것이면 무엇이 바뀌었는지 보고에 적는다.

## TDD 하네스

설정은 `.claude/harness.json`. 플러그인은 `C:\tdd-harness`(`/harness:*`).

- 승인 게이트는 `/harness:tdd-loop`에서 살아 있다. 각 스킬 안의 게이트가 그대로 동작한다.
- `/harness:tdd-auto-loop`은 **스킬을 부르는 것이 곧 승인이다.** 브랜치 생성·커밋·push·PR 생성·이슈 코멘트가 승인 범위 안이다.
- 자율 루프에서는 단계마다 커밋한다. 마지막에 한 번만 커밋하지 않는다.
- 승인 범위 밖(강제 푸시, 삭제, 이력 조작, PRD 기술 결정에 없는 의존성 추가, 외부 서비스 실호출)은 SKIP한다.

### 이슈 사이클

`/harness:test-scenarios N` → `/harness:tdd-red N` → `/harness:tdd-green N` → `harness:ac-verifier` → `/harness:tdd-refactor N` → `/harness:security-review N` → `/harness:create-pr` → merge commit(`--no-ff`) → 이슈 클로즈

- **브랜치:** `feat/{domain}/issue-{N}`. 선행 이슈가 아직 머지 전이면 `main`이 아니라 선행 이슈 브랜치에서 딴다.
- **커밋:** `type: 설명` (type은 `feat`·`fix`·`test`·`refactor`·`docs`·`chore`). 이슈 PR에서는 `docs:` → `test:` → `feat:` → `refactor:` 순서로 TDD 단계가 남는다. 본문에 `closes #N`.
- **머지:** 이슈 PR은 merge commit(`--no-ff`). squash·rebase로 머지하지 않는다 — 단계별 커밋이 사라진다.

### 절차 스킬

하네스의 작업 agent(`harness:issue-worker`)에는 Skill 도구가 없어서 절차 스킬이 저절로 열리지 않는다. 해당 작업을 시작하기 전에 아래 파일을 읽고 따른다.

| 이런 작업이면 | 이 파일을 읽고 따른다 |
| --- | --- |
| 부하 측정(AC 확인 방법이 `측정 기록`인 k6 측정) | C:\dev-standards\skills\load-test\SKILL.md |
| 동시성·중복 요청 결함 재현(리뷰가 낸 🔴 포함) | C:\dev-standards\skills\defect-repro\SKILL.md |

## 명령

| 무엇 | 명령 |
| --- | --- |
| 전체 실행 | `cp .env.example .env` 후 `docker compose up --build` → http://localhost:8000 |
| 인프라만 | `docker compose up oracle redis mediamtx` |
| 백엔드 실행 | `cd backend && ./gradlew bootRun` (루트 `.env`를 읽는다) |
| 백엔드 테스트 | `cd backend && ./gradlew test` (Testcontainers가 Oracle·Redis를 띄운다. Docker 필요) |
| 테스트 클래스 하나 | `cd backend && ./gradlew test --tests "AuthServiceTest"` (`@Nested` 안쪽 테스트까지 돈다) |
| 프론트 | `cd frontend && npm run dev` / `npm run lint` / `npm run build` / `npm test`(Vitest) |
| 부하 측정 검사 | `node C:/dev-standards/skills/load-test/scripts/perf-guard.mjs lint` (`harness.json` `verify`에 들어 있다. `perf/` 스크립트와 함께 빌드 순서에 남은 측정 이슈의 "측정 설계"·"ADR 변경:" 줄도 본다. 측정 실행기는 시작할 때 `preflight`, 스모크 뒤 `prep-ratio`를 부른다. 기존 위반은 `perf/.perf-guard-allow`에 이유와 함께) |

- **k6는 `perf/`의 실행기로만 띄운다.** 손으로 `k6 run`(컨테이너 안 포함)을 치면 하네스 금지 명령 훅이 막는다 — 실행기가 하는 측정 전 점검과 준비 시간 검사를 건너뛰기 때문이다. 스택당 한 번 하는 준비 스크립트(`*prepare.js`)만 손으로 띄운다.
- **새 PC·새 클론에서 커밋 훅을 켠다:** `git config core.hooksPath .githooks`. `perf/`가 바뀐 커밋이면 `.githooks/pre-commit`이 perf lint를 돌린다. 안 켜면 경고 없이 꺼져 있다(하네스 `verify`의 lint만 남는다).
- **새 PC에서 테스트 Oracle 재사용을 켠다:** `~/.testcontainers.properties`에 `testcontainers.reuse.enable=true` 한 줄. 켜면 Gradle 실행이 끝나도 테스트용 Oracle 컨테이너(약 2.4GB 메모리)가 남아 다음 실행이 기동 60초 남짓을 건너뛴다. 실행마다 빈 사용자(`T_…`)를 새로 만들어 쓰므로 데이터·마이그레이션이 섞이지 않는다(`TestcontainersConfiguration`). 안 켜면 지금처럼 실행마다 새로 띄운다. 메모리가 필요하면 `docker stop`으로 내리고, 내린 컨테이너는 다시 쓰지 않으니 `docker rm`으로 지운다.

- `./gradlew`는 **JDK 21**이 필요하다. 이 PC는 `JAVA_HOME`·PATH를 일부러 잡아 두지 않았고, JDK는 IntelliJ가 받아 둔 `~/.jdks/liberica-21.0.7`이다. 명령 앞에 `JAVA_HOME="$HOME/.jdks/liberica-21.0.7"`을 붙여 실행한다. `harness.json`의 Gradle 명령은 `JAVA_HOME`이 없으면 이 경로를 쓴다. "JDK가 없다"고 결론 내거나 환경변수를 설정하라고 하지 않는다.
- `.claude/launch.json`(앱의 브라우저 미리보기로 `backend`·`frontend` 서버를 띄우는 설정)에는 **이 PC 전용 절대 경로가 두 개** 있다. `backend`의 `runtimeExecutable`(`C:/live-streaming-project/backend/gradlew.bat`)과 `env.JAVA_HOME`(`C:/Users/USER/.jdks/liberica-21.0.7`)이다. 다른 PC에서는 저장소 위치와 JDK 21 경로에 맞게 이 둘을 고친다. JSON이라 파일 안에 주석을 달 수 없어 여기 적는다.
- 컨테이너만 내릴 때는 `docker compose down`. **`-v`(볼륨 삭제)를 쓰지 않는다** — Oracle 데이터가 지워진다. 훅과 deny 규칙이 막는다.

## 백엔드 컨벤션

Spring Boot 3.5.16, Java 21, MyBatis, Flyway, Oracle Free, Redis.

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
| 컨트롤러 | `@WebMvcTest` + MockMvc |
| 여러 계층을 잇는 흐름·동시성 | `@SpringBootTest` + `@Import(TestcontainersConfiguration.class)` |

- **예외 단언은 구체적인 타입으로 한다.** `assertThrows(Exception.class, …)`·`assertThrows(RuntimeException.class, …)`·`isInstanceOf(Exception.class)`는 어떤 에러든 통과한다. 이 프로젝트의 예외 클래스를 쓰고, 필요하면 메시지나 에러 코드까지 확인한다.
- 한 테스트는 한 가지만 검사한다.
- Oracle 컨테이너는 뜨는 데 오래 걸린다. 같은 설정의 `@SpringBootTest`끼리는 Spring 컨텍스트 캐시로 컨테이너를 같이 쓴다. 테스트에서 Oracle 사용자를 따로 만들 때는 이름에 실행마다 다른 값을 붙인다 — 컨테이너를 Gradle 실행끼리 같이 쓴다(`PointAccountSlotMigrationTest`). 테스트마다 설정을 바꿔 컨텍스트를 새로 띄우지 않는다.

## 프론트 컨벤션

React + Vite + TypeScript. E2E(Playwright)는 `frontend/playwright.config.ts`가 생기면 하네스의 E2E 게이트가 켜진다.

화면을 만들거나 고치기 전에 `docs/design.md`(레이아웃·스타일 규칙)를 읽는다.

### 테스트

Vitest + jsdom + `@testing-library/react`(#12에서 넣음). 설정은 `vite.config.ts`의 `test`.

- 위치: 대상과 **같은 폴더**에 `{대상}.test.ts`(JSX가 있으면 `.test.tsx`). 하네스는 `frontend/src/*.test.ts(x)`를 테스트로 센다.
- 대상 함수·컴포넌트마다 `describe('{이름}')`로 묶고, 시나리오 문장을 **`it('…')`에 그대로** 넣는다. 하네스의 대조 스크립트가 `it`·`test` 이름을 읽는다.
- `describe`·`it`·`expect`·`vi`는 `vitest`에서 import한다(전역 설정을 켜지 않았다). 그래서 Testing Library가 자동 정리를 하지 않는다 — 렌더하는 파일은 `afterEach(cleanup)`을 둔다.
- 화면 상태를 고르는 규칙은 순수 함수나 얇은 훅으로 뽑아 테스트한다(예: `pages/broadcastView.ts`). jsdom에는 MediaSource가 없어 `hls.js`는 `vi.mock`으로 가짜를 쓴다.
- API는 `vi.mock('../api/{파일}.ts')`로 바꾼다. 폴링은 `vi.useFakeTimers({ shouldAdvanceTime: true })` + `vi.advanceTimersByTimeAsync`로 넘긴다.

## 미디어 (MediaMTX)

- 송출 주소 `rtmp://{서버}/live/{채널ID}?key={스트림키}`. 키 검증은 MediaMTX가 Spring에 HTTP로 묻는다(`publish`만).
- 키 재발급 순서: DB에서 이전 키 무효화 → MediaMTX API로 송출 연결 끊기.
- 화질 자동 전환(ABR)은 하지 않는다. 근거와 측정값은 `docs/spikes/infra-validation.md`.
