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

### 작업 전에 읽을 문서

이 파일에는 매번 필요한 규칙만 둔다. 아래 작업이면 시작하기 전에 해당 문서를 읽는다.

| 이런 작업이면 | 먼저 읽는다 |
| --- | --- |
| `backend/`·`frontend/` 코드를 만들거나 고친다 (패키지·마이그레이션·테스트 규칙, 트래픽 경로와 장치, 미디어) | `docs/conventions.md` |
| 화면을 만들거나 고친다 | `docs/conventions.md` + `docs/design.md` |
| 측정 이슈를 만들거나, 이슈 본문에 측정을 넣거나, `perf/`를 만들거나 돌린다 | `docs/perf-rules.md` |
| 새 PC·새 클론 설정, 테스트 Oracle 재사용, 미리보기(`launch.json`) 경로 | `docs/dev-setup.md` |

## 일하는 방식

- **로컬에서 먼저 완성한다.** CI/CD와 서버 배포는 로컬에서 어느 정도 완성한 뒤에 붙인다. 사용자가 하자고 하기 전에는 워크플로 파일(`.github/workflows`)을 만들지 않는다.
- **커밋·푸시는 사용자가 요청할 때만 한다.** 푸시가 원격에서 무언가(CI, 배포)를 실행시키면 푸시 전에 그 사실을 말한다.
- **상태는 확인하고 말한다.** 컨테이너·브랜치·파일 상태는 사용자가 터미널에서 직접 바꾸므로, 말하기 전에 `docker compose ps`·`git status` 등으로 확인한다.
- **구조·설정 작업**(골격, 설정, 문서)은 작업 브랜치를 `main`에 `git merge --no-ff`로 바로 합친다. PR을 만들지 않는다.
- **이슈 구현**은 아래 TDD 이슈 사이클을 따른다. `docs/result/build-order.md`의 루프 열이 `승인`이면 `/harness:tdd-loop`, `자율`이면 `/harness:tdd-auto-loop`로 돌린다.
- **변경 요청은 손대기 전에 `harness:triage`로 경로를 정한다**(경량 변경 / 가벼운 이슈 / 기획 3단계, 루프 `승인`·`자율`). 규칙은 그 스킬에만 있다. 경량 변경은 구조·설정 작업처럼 브랜치를 `main`에 `--no-ff`로 합친다. 등록된 이슈를 루프로 돌릴 때는 triage를 부르지 않는다. 그 이슈의 경로와 루프는 이미 `build-order.md`에 정해져 있다.
- **부하 측정은 몰림이 핵심인 도메인에만, 도메인당 측정 이슈 하나만 둔다.** 측정을 만들거나 넣기 전에 `docs/perf-rules.md`를 읽는다.
- **설정 키·API·CLI 플래그는 이 저장소가 고정한 버전으로 확인한다.** 버전은 `compose.yml` 이미지 태그와 `build.gradle.kts`·`package.json`에 있다. 그 버전의 문서나 실제 실행으로 확인하지 못한 것은 "확인 안 함"이라고 적는다. 테스트는 `@ServiceConnection`이 연결 설정을 덮어써서 `application.yml`의 키 이름이 틀려도 통과한다.
- **테스트를 약하게 고쳐서 통과시키지 않는다.** 하네스 밖의 작은 변경·수정에도 해당한다. 단언을 지우거나 느슨하게 하거나 `@Disabled`·`it.skip`을 붙이지 않는다. 동작이 바뀌어 기대값을 고친 것이면 무엇이 바뀌었는지 보고에 적는다.
- **코드 변경을 확인한 뒤에는 바뀐 쪽 Docker 컨테이너를 다시 빌드해** http://localhost:8000 에서 보이게 한다. 백엔드는 `docker compose up -d --build api-1 api-2`, 프론트는 `docker compose up -d --build nginx`.
- **화면 문구에 개발 사정을 쓰지 않는다**("포트폴리오라 실제 결제는 안 된다" 등). 실제 서비스처럼 쓴다.
- **부하 문제를 "지금 규모에서는 괜찮다"로 넘기지 않는다.** 대비책과 측정 계획을 함께 제안한다.
- **테스트용 Oracle 컨테이너는 사용자가 말할 때만 내린다.**

## 프로젝트 결정

규칙 문서는 `C:\dev-standards\standards\`에 있다. 코드를 만들거나 고치기 전에 `CORE.md`를 전체 읽는다. 아래의 `TESTING "부하 테스트"`는 같은 폴더에 있는 `TESTING.md`의 그 절을 뜻한다. 규칙 문서의 내용은 이 저장소에 옮겨 적지 않는다.

- PRD에 있는 결정은 PRD를, PRD에 없는 새 코드는 CORE.md를 따른다. 돈·권한·동시성·멱등성·개인정보에서 둘이 부딪히면 멈추고 묻는다.
- 부하 측정의 시점과 범위는 `docs/perf-rules.md`를, 합격 기준과 결과 기록은 TESTING "부하 테스트" 절을 따른다. 처리량과 동시 접속자 수는 배포 후 측정 전까지 README와 이력서에 쓰지 않는다.
- 실사용자는 없다(본인과 테스트·데모 계정). 공개 배포에서는 회원가입 API를 서버에서 막는다. 가입을 열기 전에 이 값을 공개 서비스로 바꾸고 SECURITY "개인정보" 절을 먼저 적용한다.
- 상시 검증 환경은 서버 자원 때문에 두지 않는다. 필요하면 다른 VM에 임시로 띄우고 지운다.

### 프로젝트 전제

PREMISES "프로젝트 전제" 절의 항목이다. 규칙이 이 값에 따라 갈린다. 값이 바뀌는 변경은 이 표를 먼저 고친 뒤 시작하고, "미정"인 값으로 갈리는 지점에서는 멈추고 묻는다.

| 항목 | 값 |
|---|---|
| 앱 인스턴스 수 | 2 (`api-1`·`api-2`) |
| 프론트엔드 형태 | 정적 파일(nginx가 서빙) |
| 사이트 경계 | 프론트와 API가 같은 사이트. 배포 도메인은 미정 |
| 인증 방식 | 서버 세션 + 세션 쿠키(유휴 7일, 쿠키 수명 365일, `SameSite=Lax`) |
| 결제 형태 | 단건(포트원 테스트 채널). 웹훅 받음 |
| Runner 위치 | 미정(배포 워크플로 없음) |
| 엣지 프록시 | 같은 호스트의 edge-caddy가 HTTPS를 받아 nginx로 넘긴다. 그 앞의 외부 프록시는 미정 |
| 실사용자와 개인정보 | 없음(본인과 테스트·데모 계정). 저장 항목: 이메일, 비밀번호 해시, 닉네임, 충전·후원 내역과 메시지, 로그인 시도 제한용 IP, 소셜 계정의 회원 번호, 최근 시청 영상(#195), 녹화한 방송의 채팅 글과 그때의 닉네임(#198, 아직 구현 전), 동영상 원댓글·답글의 본문·작성 회원 번호·작성·수정·삭제 시각(삭제한 글도 영상과 함께 영구 삭제), 회원별 댓글 요청 기록과 거절 당시 활동 제한 종료 시각(#191, 기획 중. 보관 기간은 PRD video VD8) |
| Redis 역할 | 세션, 캐시, 분산 락, 횟수 제한, 채팅 Pub/Sub, DB로 옮기기 전의 채팅(#197·#198, 아직 구현 전). AOF와 이름 있는 볼륨으로 저장한다 |
| DB 엔진 | Oracle |
| 데이터 접근 | MyBatis |
| 메시지 브로커 | 없음 |
| 환경 구성 | 로컬 + 프로덕션(아직 배포 전) |
| 가상 스레드 | 사용 안 함(채팅·알림 전송 일부에서만 직접 띄운다) |

### CORE.md 예외

- 후원·충전 요청의 금액과 메시지는 Service에서 검증한다. 실패도 멱등 기록에 남겨 재생한다.
- 썸네일 파일은 파일 잠금과 JVM 락을 함께 쓴다. 앱들이 같은 호스트의 같은 볼륨을 쓰는 동안만 유효하다.
- channel과 broadcast의 순환을 막는 `ViewerCountReader` 인터페이스는 허용한다.
- `ErrorCode`가 HTTP 상태를 함께 가진다. 상태와 code의 대응표는 이 enum이다. Service는 `ResponseStatusException`을 던지지 않는다.
- 웹훅, MediaMTX 내부 API, WebSocket 연결 거절은 본문 없이 상태 코드만 준다.
- 역할 변경은 같은 트랜잭션의 조건부 승인 UPDATE가 중복을 막는다. 역할을 바꾸는 경로가 승인 하나인 동안만 유효하다.
- 클래스 안에서만 쓰는 메서드의 boolean 파라미터는 허용한다.
- 충전·후원의 횟수 제한은 Redis에 닿지 못하면 통과시킨다. 잔액과 중복 처리는 DB가 막는다.
- 시큐리티의 마지막 규칙은 `denyAll()`이 아니라 `authenticated()`다. 운영자와 스튜디오 경로는 접두 경로로 역할을 검사하므로, 운영자용 경로는 `/api/operator/` 아래에만 만든다.
- 패키지 구조는 CORE.md 대신 이 프로젝트의 기존 구조를 따른다. 새 기능도 같고, 기존 파일을 옮기지 않는다.
- 기존 `@WebMvcTest`는 그대로 둔다. 새 `@WebMvcTest`는 요청값 검증, 인증·인가 실패, 응답 JSON 모양만 대표 사례로 확인한다. 업무 분기는 Service 단위 테스트로 확인한다.

## TDD 하네스

설정은 `.claude/harness.json`. 플러그인은 `C:\tdd-harness`(`/harness:*`). 설정의 `{conventions}`는 `docs/conventions.md`다.

- `/harness:tdd-loop`은 시나리오에서 승인을 받는다. 사람이 "PR 생성까지" 승인했으면 커밋·push·PR 생성까지 다시 묻지 않고, 스킬이 멈추라고 한 문제가 있을 때만 멈춘다. 머지는 승인 범위 밖이다.
- `/harness:tdd-auto-loop`은 **스킬을 부르는 것이 곧 승인이다.** 브랜치 생성·커밋·push·PR 생성·이슈 코멘트가 승인 범위 안이다.
- 자율 루프에서는 단계마다 커밋한다. 마지막에 한 번만 커밋하지 않는다.
- 승인 범위 밖(강제 푸시, 삭제, 이력 조작, PRD 기술 결정에 없는 의존성 추가, 외부 서비스 실호출)은 SKIP한다.
- 코드를 바꾸는 요청을 받으면 손대기 전에 `harness:triage`로 경로(경량 변경·가벼운 이슈·기획)와 루프를 정한다. 등록된 이슈를 루프로 돌릴 때는 부르지 않는다. 규칙은 그 스킬에만 있다. 프로젝트의 트래픽 경로와 장치는 `{conventions}`의 `## 트래픽 경로와 장치` 절에 둔다.
- Codex에서는 스킬을 `harness:` 없이 이름으로 부른다(`harness:triage` → `triage`, `/harness:tdd-loop` → `tdd-loop`).

### 이슈 사이클

`/harness:test-scenarios N` → `/harness:tdd-red N` → `/harness:tdd-green N` → `harness:ac-verifier` → `/harness:tdd-refactor N` → `/harness:security-review N` → `/harness:create-pr` → merge commit(`--no-ff`) → 이슈 클로즈

- **브랜치:** `feat/{domain}/issue-{N}`. 선행 이슈가 아직 머지 전이면 `main`이 아니라 선행 이슈 브랜치에서 딴다.
- **커밋:** `type: 설명` (type은 `feat`·`fix`·`test`·`refactor`·`docs`·`chore`). 이슈 PR에서는 `docs:` → `test:` → `feat:` → `refactor:` 순서로 TDD 단계가 남는다. 본문에 `closes #N`.
- **머지:** 이슈 PR은 merge commit(`--no-ff`). squash·rebase로 머지하지 않는다 — 단계별 커밋이 사라진다.

### 절차 스킬

하네스의 작업 agent(`harness:issue-worker`)에는 Skill 도구가 없어서 절차 스킬이 저절로 열리지 않는다. 해당 작업을 시작하기 전에 아래 파일을 읽고 따른다.

| 이런 작업이면 | 이 파일을 읽고 따른다 |
| --- | --- |
| 부하 측정(AC 확인 방법이 `측정 기록`인 k6 측정) | C:\tdd-harness\skills\load-test\SKILL.md + `docs/perf-rules.md` |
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
| 부하 측정 검사 | `node C:/tdd-harness/skills/load-test/scripts/perf-guard.mjs lint` (`harness.json` `verify`에 들어 있다) |

- `./gradlew`는 **JDK 21**이 필요하다. 명령 앞에 `JAVA_HOME="$HOME/.jdks/liberica-21.0.7"`을 붙여 실행한다. `JAVA_HOME`이 비어 있는 것은 의도다 — "JDK가 없다"고 결론 내거나 환경변수를 설정하라고 하지 않는다.
- **k6는 `perf/`의 실행기로만 띄운다.** 손으로 `k6 run`을 치면 금지 명령 훅이 막는다(이유는 `docs/perf-rules.md`).
- 컨테이너만 내릴 때는 `docker compose down`. **`-v`(볼륨 삭제)를 쓰지 않는다** — Oracle 데이터가 지워진다. 훅과 deny 규칙이 막는다.
