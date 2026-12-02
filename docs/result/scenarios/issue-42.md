# 이슈 #42 — 시청자 수 집계 구조를 확인한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/42
> PRD: `docs/result/prd/viewer.md`
> 상태: 시나리오 승인

## 시그니처

### 관련 결정과 측정 범위

- V1의 Spring 인스턴스 2대, 5초 집계 주기와 Redis 잠금, V2의 Redis 판 발행과 2분 만료를 사용해 로컬 PC에서 집계 구조를 확인한다.
- 진행 중 방송 1,000개와 합성 시청 세션 10,000개를 한 번 준비한다. Oracle의 회원·채널·진행 중 방송은 각각 1,000개씩 스택당 한 번 적재한다.
- 측정 스택은 `live-streaming-perf-viewer`로 격리한다. Spring API 2대, 기존 Compose의 Oracle·Redis, 가짜 MediaMTX를 사용한다. 기존 자원 설정을 적용하고 시작 전 `docker compose ps`와 Compose 프로젝트 목록으로 #100~#104 측정과 겹치는지 확인한다.
- 실행기는 `perf-guard preflight --stage pre-deploy --mode target --budget-min 30`으로 배포 전 단계와 예산을 선언한다. 측정 진입점은 하나다.
- 가짜 MediaMTX의 `GET /v3/hlssessions/list?page=N`은 `itemCount`, `pageCount`, `items`를 제공한다. 페이지 번호는 0부터이며, `path`와 `remoteAddr`가 정해진 합성 세션을 100건씩 100페이지로 반환한다. `/v3/paths/list`는 1분 정합화가 방송 규모를 유지하도록 진행 중 경로 1,000개 전부를 첫 응답에 `available`로 반환한다.
- 목록 API p95는 배포 후 재측정 항목으로 둔다. 이번 로컬 확인에는 k6, 반복·계단·드라이런, 성능 튜닝을 포함하지 않는다.

### 실행기와 결과 계약

| 대상 | 입출력과 판정 |
| --- | --- |
| `perf/viewer-run.sh` | 실행 진입점 하나가 격리 스택 기동과 일회 적재, 약 3분 관측, 로그와 메모리 수집, 판정표 생성을 순서대로 수행한다. 기동을 포함한 예상 예산은 30분이다. 첫 시작부터 누적 45분에 멈추고 중단 원인과 미수집 값을 기록한다. |
| 집계 시간 | 1,000개 방송과 10,000세션의 적재 완료 시점부터 두 인스턴스의 정상 스케줄러를 약 3분 관측한다. 적재 전에 남은 초기 0건 로그는 관측 구간 밖이다. 두 앱의 로그를 확인하며 Redis 잠금으로 성공 로그가 한쪽에만 남을 수 있다. 잠금 획득 직후부터 MediaMTX 응답 읽기, Oracle 조회, Redis 판 발행 완료까지를 기존 로그의 `elapsedMs`로 잰다. 관측 구간의 모든 집계 회차가 **5,000ms 이하**면 통과한다. |
| Redis 메모리 | 판 수가 쌓인 상태에서 살아 있는 모든 `viewers:{판}:rank`, `viewers:{판}:count` 키의 `MEMORY USAGE` 바이트 합을 기록한다. 합이 **10,000,000바이트 이하**면 통과한다. 살아 있는 판 수와 Redis `used_memory`도 함께 기록한다. 바이트 값이 빠지거나 한 종류의 키만 있는 판이 관측되면 오류로 표시하고 메모리 판정을 보류한다. |
| 기록 | `perf/issue-42/`에 대상 커밋, 도구 버전, 데이터 규모, 두 앱의 집계 로그와 Redis 원시 표본을 남긴다. README 한 쪽에 목적, 로컬 환경, 조건, 결과표와 한계를 담고 측정 유효성·제품 판정·AC 충족을 구분한다. |
| 검증 | `node C:/dev-standards/skills/load-test/scripts/perf-guard.mjs lint`로 `perf/` 변경을 확인한다. |

### 판정에 따른 처리

| 관측 결과 | README 기록과 이슈 처리 |
| --- | --- |
| 두 기준 통과 | 결과를 기록하고 이슈를 닫는다. |
| 집계 시간 초과 | 어느 회차가 초과했는지와 근거를 기록한다. PRD viewer V1에 따른 집계 주기 연장과 1분 갱신 조건 확인을 다음 조치로 적고 이슈를 닫는다. |
| Redis 메모리 초과 | 살아 있는 판 수, 각 키 크기, 합계와 확인한 원인을 기록하고 이슈를 닫는다. |
| 양쪽 초과 | 집계 시간과 Redis 메모리의 초과 근거와 조치를 모두 기록하고 이슈를 닫는다. |
| 판정 불가 | 수집 실패·규모 불일치·시간 중단 등 원인과 미수집 값을 기록한다. 먼저 확인 가능한 기준의 결과도 함께 남기고 이슈를 닫는다. |

후속 이슈가 필요한 경우 배포 후 재측정 항목으로만 등록한다. 본문 첫 줄은 `ADR 변경: 없음`으로 두고 `backlog` 라벨을 붙인다.

제품 기준 초과와 AC 충족은 따로 판정한다. 유효한 기록이 기준을 넘었다면 관측과 기록에 관한 AC는 충족할 수 있다. 판정 불가인 항목은 어떤 증거가 빠졌는지 AC에도 표시한다.

## 테스트 시나리오

Red는 측정 스택 없이 재생할 수 있는 판정 입력 픽스처를 사용한다. 집계·메모리·재현 기록 AC는 실제 측정 결과에서 확인한다. 이 이슈의 판정 픽스처와 실행기는 하네스 `testGlobs` 밖에 있다.

| 구분 | 입력 픽스처 | 기대 판정 |
| --- | --- | --- |
| 집계 시간 | 모든 회차가 방송 1,000개·세션 10,000개이고 최대 `elapsedMs`가 4,999ms | 집계 통과 |
| 집계 시간 | 같은 규모에서 최대 `elapsedMs`가 5,000ms | 집계 통과 |
| 집계 시간 | 같은 규모에서 다른 회차는 기준 이하이고 한 회차의 `elapsedMs`가 5,001ms | 집계 기준 초과 |
| Redis 메모리 | 모든 판에 `rank`·`count`가 있으며 키별 메모리 합계가 9,999,999바이트 | 메모리 통과 |
| Redis 메모리 | 같은 조건에서 합계가 10,000,000바이트 | 메모리 통과 |
| Redis 메모리 | 같은 조건에서 합계가 10,000,001바이트 | 메모리 기준 초과 |
| 집계 입력 누락 | 관측 구간에 집계 기록이 없거나 필수 `elapsedMs`가 빠짐 | 집계 판정 불가. 누락을 기록하고 합격을 내지 않음 |
| Redis 입력 누락 | 메모리 표본이 없거나 살아 있는 판의 필수 키 또는 `MEMORY USAGE` 값이 빠짐 | 메모리 판정 불가. 누락을 기록하고 합격을 내지 않음 |
| 규모 불일치 | 한 회차에서 방송 1,000개·세션 9,999개 | 해당 집계 판정 불가. 실제 세션 수를 기록하고 합격을 내지 않음 |
| 규모 불일치 | 한 회차에서 방송 999개·세션 10,000개 | 해당 집계 판정 불가. 실제 방송 수를 기록하고 합격을 내지 않음 |

### 리뷰 후 추가

- [x] [경계] `collect_logs` — should reject the aggregation result when a six-second round starts one second before the observation cutoff and its completion is released five seconds after the cutoff
- [x] [예외] `viewer-report` — should hold the snapshot verdict when scheduled aggregation stops at 75 seconds without an error log and only a partial set of unexpired snapshots remains at 180 seconds

두 항목은 `perf/viewer-report.test.mjs`의 Node 테스트에서 확인한다. Docker 로그 명령의 시간 범위를 응답하는 픽스처로 Bash 수집기를 실행하고, 실제 판정 CLI에 임시 원시 파일을 입력한다.

#### 리뷰 결함 Red 재현

| 결함 | 입력 순서 | 수정 전 실제 판정 | 기대 판정 |
| --- | --- | --- | --- |
| 관측 경계를 넘은 집계가 누락됨 | 179초 집계 시작, 180초 관측 종료, 185초 완료 로그 공개. 소요 6,000ms | 종료 0, 집계 통과, 35회, 최대 100ms | 종료 1, 집계 기준 초과, 36회, 최대 6,000ms |
| 일부 판만 남아도 메모리가 통과함 | 오류 로그 없이 75초에 집계 종료. 2분 TTL을 적용하면 180초에 65·70·75초 판만 생존 | 종료 0, 메모리 통과, 3판 | 종료 2, 메모리 판정 불가, 관측값 3판 유지 |

`node --test --test-reporter=tap perf/viewer-report.test.mjs`에서 두 픽스처가 모두 위 판정 차이로 실패했다. Git Bash는 Docker를 대체하는 함수만 호출했다. 기존 측정 원시 자료와 제품 코드는 그대로 두었다.

## 기존 구현으로 이미 동작하는 시나리오

없음. 기존 제품 코드가 내는 집계 로그와 Redis 판은 이번 측정 도구의 입력이다.

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오와 근거 |
| --- | --- | --- |
| 1. 정상 스케줄러를 약 3분 돌리는 동안 두 앱 인스턴스의 모든 집계 회차에서 방송 수·세션 수·`elapsedMs`를 수집하고 합격 기준과 비교한다. | 측정 기록 | 적재 완료부터의 두 앱 원시 로그와 회차별 방송·세션·소요 시간 표. 시간 경계 3개, 집계 입력 누락 및 규모 불일치 픽스처로 판정 규칙을 확인한다. 방송과 세션 수는 정한 규모와의 일치 여부를 확인한다. |
| 2. 판이 쌓이면 살아 있는 판 수, `rank`·`count` 키별 `MEMORY USAGE`와 합계를 기록하고 합격 기준과 비교한다. Redis `used_memory`도 참고값으로 기록한다. | 측정 기록 | Redis 원시 표본의 살아 있는 판 수, 키별 바이트와 합계, 참고값 `used_memory`. 메모리 경계 3개와 Redis 입력 누락 픽스처로 판정 규칙을 확인한다. |
| 3. 시나리오, 도구 버전, 대상 커밋, 원시 자료와 결과 판정을 `perf/issue-42/`에 남긴다. 기준 초과나 판정 불가의 원인을 기록한다. | 측정 기록 | 회차 기록과 `perf/issue-42/README.md`에서 필수 기록, 유효성·제품·AC별 판정, 초과 또는 불가 시 원인과 해당 조치를 확인한다. 예산 중단 시 원인과 미수집 값을 확인한다. `perf-guard lint` 실행 결과도 남긴다. |

**계획 커버리지** — AC 3개 모두 측정 기록과 대조한다. Red에서는 숫자 경계, 누락과 목표 규모 불일치만 픽스처로 확인한다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 초기 0건 로그 또는 한쪽 앱 로그만 읽어 집계 판정을 왜곡함 | 관측 조건 | 적재 완료부터의 두 앱 로그를 수집한다. Redis 잠금을 획득한 쪽에만 성공 로그가 남을 수 있다. |
| Redis 판의 한쪽 키 또는 메모리 값 누락이 0바이트로 합산됨 | 픽스처와 측정 기록 | 누락을 판정 불가로 기록하고 실제 표본에 두 키가 모두 있는지 확인한다. |
| 프로필과 실제 방송·세션 수가 달라 다른 규모를 측정함 | 픽스처와 측정 기록 | 두 개수를 회차 로그에서 확인한다. 어느 하나라도 다르면 해당 집계에 합격을 기록하지 않는다. |

## Red 기록

- `perf/viewer-check.test.mjs`에서 시간 경계 3개, 메모리 경계 3개, 집계 누락 2개, 메모리 누락 3개와 규모 불일치 2개를 검증한다. `perf/viewer-check.mjs`에는 `judgeAggregation(rounds)`와 `judgeMemory(snapshots)`의 stub만 둔다.
- Node v22.17.0으로 각 픽스처를 이름으로 골라 실행하고, 마지막에 `node --test --test-reporter=tap perf/viewer-check.test.mjs`로 전체를 확인했다. 13개 실행, 13개 실패, 0개 건너뜀, 종료 코드 1. 모든 실패는 `Error: not implemented`였다.
- `node C:/tdd-harness/scripts/check-scenarios.mjs 42 main`은 종료 코드 1과 `시나리오 문장을 하나도 읽지 못했습니다`를 출력했다. 측정 시나리오는 표로 기록했고 `perf/`의 Node 테스트는 현재 `testGlobs` 대상 밖이다. 픽스처 실행 결과로 검증했다.
- `node C:/dev-standards/skills/load-test/scripts/perf-guard.mjs lint`는 위반 0으로 통과했다. 경계 픽스처는 Node에서 실행했다.

### 기존 구현으로 통과

없음

### 선언했지만 실패

없음

### Red에서 고친 테스트

없음

## Green 기록

- 판정 픽스처 13개 중 13개 통과. 시간·메모리 경계, 값 누락과 규모 검증을 각각 무력화하는 뮤테이션 6종에서 총 7개가 실패했고, 원복 뒤 13개가 다시 통과했다. Node·Bash 구문 검사와 `perf-guard lint`도 통과했다.
- 단일 측정을 1회 실행했다. 집계 36회 최대 984ms, 살아 있는 Redis 판 24개의 메모리 합계 3,482,424바이트였다. 종료 코드 0. 두 앱 로그의 규모·시간, Redis 키별 합계와 스크립트 해시를 원시 자료에서 다시 확인했다. [측정 기록](../../../perf/issue-42/README.md)에 결과와 한계를 남겼다.
- 제품 코드 변경 전 회귀 실행에서 백엔드 825개 중 Redis 잠금 TTL 테스트 1개가 4,119ms로 실패했다(상한 4,000ms). 해당 테스트는 단독 재실행에서 통과했고, 측정 스택 종료 후 백엔드 전체 재실행에서도 825개 모두 통과했다. 프런트엔드 전체 테스트는 제품 코드가 같은 상태에서 실행한 결과(268개 통과)를 재사용했다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-03). 구현자 이견은 `### 구현자 이견`에 기록한다.

### AC 1 — 약 3분 동안 두 인스턴스의 모든 집계 회차를 기록하고 기준과 비교

**측정 유효: 유효 | 제품 기준: 통과 | AC 충족: ✅**

- `perf/viewer-run.sh:85`에서 적재하고 `:94`에서 관측을 시작한다. `:99`에서 끝을 기록하고 `:110`과 `:111`에서 같은 구간의 두 인스턴스 로그를 수집한다. `ViewerCountScheduler.java:23`의 5초 스케줄러와 `ViewerCounter.java:36`의 Redis 잠금에 따라 잠금을 잡은 인스턴스만 집계를 수행한다.
- `perf/issue-42/raw/meta.txt:21`의 시작·종료 시각 차이는 181.703초다. `raw/api-1-aggregation.tsv`의 36개 행은 모두 이 구간에 있고, 모든 행이 세션 10,000개·방송 1,000개다. 인접 성공 로그 간격은 4.299–5.487초였다. `raw/api-2-aggregation.tsv`는 정상 기동한 두 번째 앱의 관측 로그로 추적되고 성공 행이 0개다. 두 앱의 기동 상태는 `raw/measurement-compose-ps.txt:2`와 `:3`에 남았다.
- 원시 자료에서 `elapsedMs`를 다시 계산한 범위는 98–984ms이며 최댓값은 기준 5,000ms 이하다. `raw/result.json:2`의 판정, 회차 수, 최댓값과 일치한다. `perf/viewer-check.test.mjs:8`부터 `:24`까지 4,999·5,000·5,001ms의 통과·초과를, `:26`부터 `:46`까지 누락과 규모 불일치를 확인했다. `perf/viewer-check.mjs:4`에서 각 회차를 확인하고 최댓값을 판정한다.

### AC 2 — 살아 있는 판 수, 키별 메모리, 합계와 `used_memory`를 기록하고 기준과 비교

**측정 유효: 유효 | 제품 기준: 통과 | AC 충족: ✅**

- `perf/viewer-run.sh:104`는 하나의 Redis `EVAL_RO`로 표본을 수집한다. `perf/viewer-memory.lua:3`에서 살아 있는 판 ID를 찾고 `:12`와 `:13`에서 각 키의 `MEMORY USAGE`를 읽으며 `:18`에서 Redis 전체 `used_memory`를 읽는다. `raw/redis-memory.json:1`의 표본은 관측 종료 약 476ms 뒤에 기록됐고 서로 다른 판 24개에 두 키 값이 모두 있었다.
- 원시 자료에서 `rank` 2,445,888바이트와 `count` 1,036,536바이트를 다시 합산한 3,482,424바이트는 기준 10,000,000바이트 이하다. 살아 있는 판 수와 참고값 `used_memory` 4,583,856바이트도 `raw/result.json:7`과 일치한다. `perf/viewer-check.test.mjs:48`부터 `:64`까지 9,999,999·10,000,000·10,000,001바이트의 경계를, `:66`부터 `:80`까지 표본·값 누락을 확인했다.

### AC 3 — 측정 조건, 도구 버전, 대상 커밋, 원시 자료와 판정을 보관

**측정 유효: 유효 | 제품 기준: 두 항목 통과 | AC 충족: ✅**

- `perf/issue-42/README.md:3`에 환경·버전·대상 커밋, `:5`에 측정 조건과 소요 시간, `:9`와 `:10`에 기준과 관측값, `:14`부터 `:18`까지 세 판정·후속 행동·한계가 있다. `:16`에서 두 앱 로그, Redis 원시 표본, 판정과 승인 시나리오를 연결한다. 기준 초과 또는 판정 불가에 해당하는 관측 결과는 없었다.
- 측정 진입점은 `perf/viewer-run.sh`이며 `raw/progress.tsv:1`부터 `:8`까지 실행 순서, 총 274초, 종료 코드 0이 기록돼 있다. `raw/meta.txt:1`의 앱 대상 커밋과 구현 완료 커밋 사이에서 `backend/`와 `compose.yml`의 내용이 일치하고, `:13`부터 `:20`까지 스크립트 해시 8개가 실행 도구의 현재 파일과 일치한다. 판정 도구로 원시 자료를 재생한 결과와 별도 계산 결과 모두 기록된 판정과 일치했다.

### 요약

AC 3개 중 ✅ 3 / ⚠️ 0 / ❌ 0. 두 제품 기준 통과. 추가 시나리오 제안과 가짜 테스트 발견 사항 없음. 실측 재실행과 변이 검사는 생략했다.

### 실행한 명령 목록

1. `Get-Content`와 `rg`로 `C:/tdd-harness/agents/ac-verifier.md`, `.claude/harness.json`, #42 이슈·시나리오·실행기·판정·테스트·원시 자료·README를 읽어 근거와 파일 위치를 확인했다. 첫 검색에서 경로에 포함한 `backend/src/main/java/com/livestream/viewer`는 존재하지 않았다. 스케줄러와 잠금 구현은 `backend/src/main/java/com/livestream/broadcast/`에서 확인했다.
2. `git status --short --branch`, `git rev-parse HEAD`, `git diff --name-only d279108...HEAD`로 검증 대상 기능 브랜치의 커밋 `95cd6ad`와 변경 범위를 확인했다.
3. `node --test --test-reporter=spec perf/viewer-check.test.mjs`는 13개 통과, 실패·건너뜀 0개였다. `node perf/viewer-report.mjs perf/issue-42/raw`는 두 통과 판정을 재현했고 `node C:/dev-standards/skills/load-test/scripts/perf-guard.mjs lint`는 위반 0개를 보고했다.
4. `gh issue view 42 --json title,body,state,url`로 GitHub #42 본문의 세 AC가 로컬 이슈 문서와 일치함을 확인했다.
5. 원시 자료를 읽는 별도 `node --input-type=module` 검산으로 두 앱의 집계 36·0회, 181.703초, 98–984ms, 살아 있는 판 24개와 바이트 합계, 스크립트 해시 8개, 고유 채널 ID 1,000개, 총 274초를 확인했다. 인접 간격 계산을 보정해 다시 실행한 결과는 4.299–5.487초였다.
6. `git diff --exit-code de94c4e 95cd6ad -- backend compose.yml`은 차이 없이 종료했고 `git ls-files --stage perf/issue-42/raw/api-2-aggregation.tsv`로 빈 두 번째 앱 로그가 추적됨을 확인했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-03). 구현자 이견은 아래 별도 절에 기록한다.

### 🔴 1 — 관측 종료 직전에 시작한 집계가 합격 판정에서 빠질 수 있다

- 위치 — `perf/viewer-run.sh:30`, `perf/viewer-run.sh:98`, `perf/viewer-run.sh:110`
- 상황 — 앞선 회차들이 5초 이내이고 마지막 회차가 관측 종료 1초 전에 시작해 6초 만에 성공한다. 종료 시각까지의 완료 로그만 남으므로 마지막 회차는 누락되고 집계가 통과한다.
- 근거 — 기존 앱은 잠금을 획득한 후부터의 `elapsedMs`를 완료 로그에서만 남긴다(`ViewerCounter.java:39`, `ViewerCounter.java:54`). 실행기는 관측을 끝낼 때 시각을 먼저 정하고, 그 이후 완료 로그를 `docker logs --until`로 잘라낸다. 판정기는 남아 있는 성공 회차의 최댓값만 비교한다(`perf/viewer-check.mjs:4`–`13`). 종료 전에 시작한 회차의 완료까지 포함하거나 해당 회차를 관찰할 수 없으면 판정을 보류하는 방식으로 구간을 닫아야 한다.
- 제안 시나리오 — - [ ] [경계] `collect_logs` — should reject the aggregation result when a six-second round starts one second before the observation cutoff and its completion is released five seconds after the cutoff

### 🔴 2 — 판이 충분히 쌓이기 전에 집계가 멈춰도 두 기준이 통과할 수 있다

- 위치 — `perf/viewer-run.sh:96`–`104`, `perf/viewer-report.mjs:31`–`40`, `perf/viewer-check.mjs:17`
- 상황 — 처음 75초간 집계가 5초마다 5초 이내에 끝나고, 두 인스턴스의 집계 작업이 로그를 더 남기지 않은 채 정지한다. 180초 단일 시점에는 TTL 2분으로 인해 초기에 만들어진 일부 판이 여전히 존재한다. 실행기는 완료된 집계와 남은 판만 판정해 두 지표를 모두 통과시킬 수 있다. 이 표본으로는 2분 TTL 구간에 판이 쌓였을 때의 메모리를 판정할 수 없다.
- 근거 — 실행기의 대기 조건은 경과 시간뿐이다. 집계 판정은 성공 로그가 한 개 이상이고, Redis 판정은 완전한 판이 한 개 이상이면 각각 계산한다. 관측 종료 직전까지 집계가 진행됐는지와 표본이 정상 집계 구간에서 쌓였는지를 확인해야 한다. 정상 주기의 편차까지 막는 정확히 24판 조건은 필요하지 않다.
- 제안 시나리오 — - [ ] [예외] `viewer-report` — should hold the snapshot verdict when scheduled aggregation stops at 75 seconds without an error log and only a partial set of unexpired snapshots remains at 180 seconds

### ⚪ 1 — 보관된 결과로 재판정할 수 있고, 동일 위치의 재측정은 보호한다

- `perf/viewer-run.sh:7`, `perf/viewer-run.sh:116`–`120`에서 기존 관측 기록을 덮어쓰지 않는다. 같은 체크아웃에서는 이미 커밋된 `progress.tsv`가 있어 실행기가 재측정을 거부한다. 이번 단일 실측과 원시 자료 재판정에는 영향이 없다.

### 요약

- 🔴 2 / 🟡 0 / ⚪ 1
- 두 결함은 성공 판정이 제한된 로그 또는 판 표본을 근거로 내려질 수 있는 경로다. 저장된 실측은 종료 직전까지 36회 집계와 24판을 기록했다. 기존 실측에서 위 상황이 발생했다고 확인할 근거는 없다.

### 판단하지 않은 것

- AC 충족 판정은 독립 AC 검증 결과를 따른다.
- 비밀값·의존성·개인정보 검토는 보안 점검 범위다.
- 제품 앱 자체와 목록 API p95, k6, 반복·튜닝은 이번 변경 범위 밖이다. 테스트·Gradle·Docker·실측은 재실행하지 않았다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:/tdd-harness/agents/code-reviewer.md` — 리뷰 절차와 기록 범위를 확인했다.
2. `Get-Content -Raw -Encoding UTF8 .claude/harness.json`, `git diff d279108...95cd6ad --stat`, `git status --short --branch` — 운영 코드와 수정 가능한 기록 파일의 범위를 확인했다.
3. `rg -n`과 `Get-Content -Encoding UTF8`로 #42 이슈·시나리오, viewer PRD V1·V2, CLAUDE.md의 측정 규칙을 읽었다.
4. `rg -n '^'`로 실행기·판정기·가짜 MediaMTX·Compose·Oracle 적재·Redis 표본 코드의 줄과 입력 계약을 확인했다.
5. `rg -n`으로 기존 집계 완료 로그, 스케줄 주기, Redis TTL과 preflight의 스택 필터를 확인했다. `Get-Content -Encoding UTF8`로 실제 마지막 집계·관측 시각·판 표본을 대조했다.
6. `git diff --check`와 `rg -n '^## 코드 리뷰'`로 기록 전 공백 상태와 기존 리뷰 절 유무를 확인했다.

## 결함 처리

- 🔴 1 — 고침. Redis 표본을 먼저 수집하고 10초 뒤까지 두 앱의 완료 로그를 수집한다. 집계는 완료 시각에서 `elapsedMs`를 뺀 추정 시작이 원래 관측 구간에 속할 때 비교한다. 마지막 추정 시작부터 컷오프까지 4초 락이 유지되는지와 인접 시작 간격이 8초 미만인지 확인한다. 관측 종료를 확인할 수 없으면 판정을 보류하고 이미 읽은 최대값을 남긴다. 179초 시작·185초 완료 픽스처는 수정 전 35회·100ms 통과에서 수정 후 **36회·6,000ms 기준 초과(종료 1)**로 바뀌었다.
- 🔴 2 — 고침. Redis 표본 시각에서 2분을 거슬러 올라간 구간의 집계 완료 기록이 이어지고, 방송·세션 규모와 살아 있는 판 수가 실제 발행 기록에 맞는지 확인한다. 75초 뒤 집계가 멈춘 픽스처는 수정 전 3판·통과에서 수정 후 **3판·판정 불가(종료 2)**로 바뀌었다.

Node 경계·회귀 픽스처 15개가 모두 통과했다. 로그 수집 여유와 Redis 발행 확인을 각각 제거하면 해당 테스트가 실패해 원복했다. 기존 원시 자료를 다시 읽었을 때 집계 36회 최대 984ms, Redis 24판 총 3,482,424바이트로 두 기준 모두 통과했다. Bash·Node 문법 검사, `perf-guard lint`, `git diff --check`를 통과했다. 새 Docker·Gradle 실행과 실측은 하지 않았다.

## 리팩토링 검토

판정과 수집에 필요한 두 결함 보완을 기준으로 읽기 흐름과 중복을 확인했다. 별도로 승인받을 구조 변경은 없었다.

## 보안 점검

- **즉시 수정** — 0건. JDK 21 Gradle의 `compileJava compileTestJava`와 프런트엔드 `tsc -b`가 통과했다. `npm audit`가 보고한 취약점은 0건이다. #42 커밋 대상에 `.env`, 개인 키 파일, 알려진 자격증명 패턴이 없다.
- **권장 수정** — 0건. 이번 변경은 격리 측정 도구와 기록에 한정된다. 측정 Compose의 서비스는 호스트에 포트를 공개하지 않는다.
- **무시 가능** — 격리 스택의 적재용 비밀번호 해시 문자열과 합성 주소는 픽스처다. Oracle 연결 비밀번호는 컨테이너 환경에서 SQL*Plus 표준 입력으로 전달하며, 수집 자료에는 집계 수치와 정해진 오류 필드만 남긴다.
