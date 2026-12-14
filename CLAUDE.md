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

## TDD 하네스

설정은 `.claude/harness.json`. 플러그인은 `C:\tdd-harness`(`/harness:*`). 설정의 `{conventions}`는 `docs/conventions.md`다.

- 승인 게이트는 `/harness:tdd-loop`에서 살아 있다. 각 스킬 안의 게이트가 그대로 동작한다.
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
