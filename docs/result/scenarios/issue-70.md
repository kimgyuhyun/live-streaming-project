# 이슈 #70 — 채팅 전달 지연을 규모별로 잰다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/70
> PRD: `docs/result/prd/chat.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 결정

- **사양 6절 "성능 기준"·이슈 합격 기준** — 한 방송에 연결 500·2,000(Spring 2개에 반씩) × 초당 메시지 10·50, 전달 지연 p95 300ms 이하. 조합마다 3분. 바꾸지 않는다.
- **PRD chat 작은 결정 "측정"** — k6 WebSocket. 받는 쪽이 `sentAt`과 받은 시각의 차이를 기록한다(같은 PC라 시계가 같다). 결과는 `perf/`.
- **PRD C2** — 메시지는 받은 서버가 Redis `chat:{채널ID}`에 발행만 하고, 구독으로 돌아온 메시지를 서버마다 자기 연결에 쓴다. 다시 여는 조건: Redis 발행·구독이 p95의 대부분을 차지하거나 한 서버의 쓰기가 밀릴 때.
- **PRD C3** — 메시지마다 Lua 한 번으로 세션·방송 중·닉네임·도배 제한을 확인한다. 다시 여는 조건: 이 스크립트가 p95의 큰 몫을 차지할 때. 기준을 넘으면 원인을 C2·C3의 다시 여는 조건에 비춰 적는다.
- **PLATFORM 10절·load-test 절차** — 합격 기준을 측정 전에 적고 k6 `thresholds`에 박는다. 스모크 → 계단(포화 지점) → 판정. 원시 결과·도구 버전·대상 커밋을 남긴다. 앱 코드·운영 nginx는 고치지 않는다(한 번에 한 가지만).

**잰 지연의 범위.** `sentAt`은 서버가 메시지를 받은 시각이다(`ChatService.sendScript`의 `System.currentTimeMillis()`, Lua 확인 전). 그래서 잰 값은 "서버 수신 → Lua 확인 → 발행·구독 → 연결마다 전달(`ChatWebSocketHandler.onMessage`, 연결마다 가상 스레드) → nginx → k6 수신"이다. 보내는 쪽 → 서버 구간은 들어가지 않는다.

### 측정 전에 정한 것 (2026-12-02 사용자 승인, 바꾸지 않는다)

**합격 기준 → k6 thresholds** (`perf/chat-load.js`, `MODE=target`)

| 기준 | k6 |
| --- | --- |
| p95 ≤ 300ms (합격 기준, 이것 하나) | `chat_delivery_ms{phase:measure}: ['p(95)<=300']` |
| (측정 유효 조건) 보낸 메시지가 거절되지 않았다 | `chat_send_rejected{phase:measure}: ['count==0']` — 받은 `ERROR` 프레임(`RATE_LIMITED` 등) |
| (측정 유효 조건) 연결이 모두 열렸다 | `ws_connect_failed: ['count==0']` |
| (측정 유효 조건) 목표 속도를 냈다 | `chat_sent{phase:measure}: ['count>=' + 목표의 90%]` |

끊긴 연결 수(`ws_unexpected_close`, 측정 중 서버 쪽에서 닫힌 연결)는 기록만 하고 합격 기준에 넣지 않는다(이슈 기준이 p95뿐이다).

**결정 1 — 어디서 재나.** 별도 compose 프로젝트 `-p live-streaming-perf`(사용자 스택 `live-streaming`과 분리), `compose.yml` + `perf/compose.perf.yml` + `perf/compose.chat.yml`. oracle·redis·mediamtx 호스트 포트 없음, nginx만 `127.0.0.1:18000`, 기본 망 `172.29.0.0/16`, nginx 이미지 이름을 따로. 자원 한도는 운영 값 그대로(api 2대 각 cpus 1.0·512m, redis 0.25·128m, nginx 0.25·64m). #81의 볼륨(`live-streaming-perf_oracle-data`)을 다시 쓴다. 방송 중 상태는 `demo/setup.mjs` + `--profile demo` 실제 송출로 둔다(송출이 없으면 1분 대조가 방송을 끝낸다). 끝나면 `down`(볼륨 옵션 없이). ott-* 컨테이너와 사용자 스택은 켜진 채로 재고 측정 환경에 적는다.

**결정 2 — nginx IP당 연결 10개 한도(이슈 "정할 것" 1): A안, 실제 nginx를 거친다.** k6를 nginx가 믿는 edge 대역(`10.250.0.0/24`, `infra/nginx/nginx.conf`의 `set_real_ip_from`)에 두고, 연결마다 `X-Forwarded-For`를 IP 하나에 10개 미만이 되게 나눠 싣는다. nginx `upstream api`의 round-robin이 api-1·api-2에 반씩 나눈다. 회차마다 nginx access log의 `upstream=`으로 나뉨을 센다. 불합격 조합이 있으면 그 조합만 Spring 직결(`TARGET=direct`, VU 홀짝으로 api-1·api-2에 반씩)로 1회 더 재서 nginx 몫을 가린다(진단, 판정에 쓰지 않는다).

**결정 3 — 보내는 회원·세션(이슈 "정할 것" 2): A안.** 보내는 회원 100명(필요한 최소 50의 2배). `perf/chat-prepare.js`가 공개 가입 API로 만들고(이미 있으면 409로 넘어감), 스택당 한 번 로그인해 세션을 gitignore된 파일에 둔다. 회차마다 그 파일을 다시 쓴다(세션 7일 > 측정 전체). 세션 파일은 결과 폴더에 넣지 않고 스택을 내리면 지운다. 1인 발신 간격은 `100 / RATE`초(초당 50이면 2초, 5초에 2.5개 — 한도 5개의 절반), 시작 시각을 엇갈린다. 정확히 초당 1개면 Lua의 `'(' .. now-5000` 경계 때문에 5초 전 메시지가 창에 남아 거절되므로 여유를 둔다.

**결정 4 — 연결 구성.** 연결 `CONNS`개 = 보내는 연결 100(로그인, 받기도 함) + 읽는 연결 `CONNS - 100`(비로그인). 모든 연결이 받은 메시지를 세고 지연을 기록한다. 본문은 `perf {vu}-{seq}`, 그 밖의 메시지(봇 등)는 지연에서 뺀다.

**결정 5 — 부하량·반복.**
- target: 연결 램프 20초 → 워밍업 30초(`phase:warmup`, 판정에서 뺀다) → 측정 3분(`phase:measure`).
- 판정 조합: 500×10, 500×50, 2000×10, 2000×50 각 3회. 3회 모두 통과해야 합격.
- 조기 멈춤: 1회차 p95 ≥ 1,500ms(기준의 5배)면 그 조합의 남은 반복을 건너뛰고 "불합격(조기 멈춤)". (2026-12-02 변경 — 아래 "측정 전 계획 변경")
- 거친 계단: 연결 2,000에서 초당 5·8·11·17·25·38·56, 단계 30초, 단계 사이 10초 쉼.
- 촘촘한 계단: 거친 계단에서 p95가 300ms를 처음 넘은 단계와 그 아래 단계 사이를 4단계로, 단계 60초, 쉼 10초. 56까지 넘지 않으면 돌지 않고 "목표 최댓값 1.2배까지 넘지 않음"으로 적는다.
- 실제 소요가 예산의 1.5배를 넘으면 남은 회차를 돌지 않고 멈춘다.

**측정 전 계획 변경 (2026-12-02, 1차 main 중단 뒤 사용자 승인 — 합격 기준 p95 ≤ 300ms는 그대로)**

1차 main에서 실행기가 결과 파일을 못 읽고 빈 값으로 분기했고(촘촘한 계단을 잘못된 값으로 돌았다), 벽시계 계단 때문에 회차 끝의 메시지를 덜 보냈다. 그 결과(`*-run1*`, `steps-run2-aborted`)는 판정에 쓰지 않는다. 다시 재기 전에 아래를 정했다.

- **도구 확인(회차마다, 걸리면 실행 전체를 멈춘다).** 결과를 못 읽음(파일·지표·값 없음), 결과 폴더가 이미 있음, k6 종료 코드가 0·99가 아님, 구간마다 보낸 수 ≠ 계획한 수(보낼 시각이 정해져 있어 정확히 같아야 한다), 못 보낸 메시지(`chat_send_skipped`) > 0, 연결 실패 > 0, 거절 > 0, 보내기 타이머 지연 p99 > **500ms**.
- **지연 한도 500ms의 근거.** 드라이런 2차(지표 줄인 뒤)에서 정상 단계 2~94ms, 초당 56에서 224ms였다. 그 약 2배로 잡고, 생성기가 밀렸던 드라이런 1차(3,947ms)보다는 한참 아래다.
- **"보낸 수 < 목표의 90%" 조건을 계단 분기·조기 멈춤에서 뺀다.** `ws.send`는 응답을 기다리지 않으므로 덜 보냈다면 서버 포화가 아니라 생성기 문제다. 위 도구 확인이 먼저 멈춘다. 분기·조기 멈춤은 p95만 본다. (k6 thresholds의 `chat_sent` 90% 줄은 유효 조건으로 남지만, 도구 확인이 더 엄격하다)
- **오차 구간 표시.** 판정은 p95 ≤ 300ms 그대로 한다. 다만 p95가 **290~312ms**면 결과 표에 "오차 구간 안"을 붙인다. 근거: 벽시계가 약 30초마다 최대 약 1초 뒤로 물려(`clock_step_ms`로 회차마다 기록), 계단을 걸친 표본 때문에 p95가 약 2~6ms 낮게 나올 수 있고, VM 시계가 약 4% 빠르다면(가설, 확인 안 함) +4%(300 → 312ms)까지 높게 나올 수 있다.
- **기록만 하는 것.** 구간별 받은 비율 = 받은 수 ÷ (보낸 수 × 연결 수), 끊긴 연결 수, 벽시계 계단 수·크기. 서버 유실일 수도 있어 멈추지 않는다.
- **드라이런.** main과 같은 흐름을 시간만 줄여(단계 15초, 판정 500×10·2000×50 각 1회, 측정 130초) 먼저 돈다. 2000×50은 불합격 → 직결 진단 경로를 한 번 타게 하려고 넣는다. 판정 규칙은 k6 없이 픽스처로도 확인한다(`perf/chat-run.sh selftest`).

**측정 중 변경 (2026-12-02, main 12회차 뒤 사용자 승인 — 합격 기준 p95 ≤ 300ms는 그대로)**

- 보내기 타이머 지연 한도(p99 > 500ms면 멈춤)를 **판정 구간(측정 구간·계단 단계)에만** 건다. 워밍업은 기록만 한다.
- 이유: main 12회차(2000×50 1회차)가 워밍업 지연 p99 1,713ms로 멈췄다. 워밍업은 연결 2,000개를 연 직후라 생성기가 가장 바쁜 구간이고 판정에서 빠진다. 같은 회차 측정 구간은 p99 332ms(p95 85ms)로 한도 안이었다. 그 회차의 측정 구간 p95 546ms는 생성기 지연 p95 85ms를 다 빼도 약 461ms로 오차 구간(≤ 312ms)을 넘어, 생성기 몫으로 판정이 뒤집히지 않는다.
- 그래서 12회차를 유효·불합격으로 세고, 앞 회차는 그대로 쓰며, 2000×50의 2·3회차와 직결 진단만 이어서 돈다(`perf/chat-run.sh resume-2000x50`). 측정 구간에서 한도를 넘으면 다시 멈춘다.

**측정 중 변경 2 (2026-12-02, 2000×50 2회차 뒤 사용자 승인 — 합격 기준은 그대로)**

- 2000×50 2회차는 도구 문제가 아니라 **서버 쪽 결과로 불합격**으로 센다. 워밍업 중(23:03:17) nginx 워커 3개가 메모리 한도(64MB, 운영 값)에서 OOM으로 죽어(`worker process … exited on signal 9`, `OOMKilled=true`) 연결 528개가 끊겼다. 보내는 회원의 연결도 끊겨 못 보낸 메시지가 생겼고, 실행기는 이것을 생성기 문제와 구분하지 못해 멈췄다. 같은 회차 생성기 지연 p99는 측정 구간 49ms였다.
- **3회차는 돌지 않는다.** 1회차가 이미 불합격(p95 546ms)이라 "3회 모두 통과해야 합격"이 뒤집히지 않고, 같은 nginx 한도에 다시 걸릴 것으로 본다. 대신 nginx를 거치지 않는 직결 진단 1회만 돈다(`perf/chat-run.sh direct-2000x50`).
- 직결 진단 전 nginx 상태: 컨테이너 running, 재시작 0, 마스터가 워커를 다시 띄움, 메모리 7.6MiB/64MiB, `http://localhost:18000/` 200.

**결정 6 — 결과 위치.** 스크립트는 `perf/`, 원시 결과는 `docs/perf/issue-70/{회차}/`(summary.json, stats.csv, upstream.txt, meta.txt — 대상 커밋·k6 2.1.0·이미지 버전·떠 있던 컨테이너). 세션 쿠키는 `handleSummary`에서 지운다.

### 측정 계획

| 회차 | 목적 | 횟수 | 1회 시간 | 합 |
| --- | --- | --- | --- | --- |
| 스택 기동 + 데모 송출 + 회원·세션 준비 | 스택당 한 번 | 1 | 약 13분 | 13분 |
| 스모크 target | 도구 확인(연결 50, 초당 10, 워밍업 10초, 부하 30초), 판정 안 함 | 1 | 1.5분 | 1.5분 |
| 스모크 steps | 계단 모드 확인(2단계 × 20초) | 1 | 1.5분 | 1.5분 |
| 거친 계단 | 한계 구간 | 1 | 약 5.5분 | 5.5분 |
| 촘촘한 계단 | 한계 지점(조건부) | 0~1 | 약 5.5분 | 0~5.5분 |
| 판정 4조합 | 합격 기준, 조기 멈춤 | 각 3 | 약 4.2분 | 약 50분 |
| 진단 직결 | 불합격 조합의 nginx 몫(조건부) | 0~4 | 4.2분 | 0~17분 |

1회 시간 = k6 기동 약 5초 + 연결 램프 20초 + 워밍업 30초 + 부하 + 마무리(자원 표본·upstream 집계·메타) 약 15초. 예상 총 소요 약 77분, 조건부 회차를 다 더한 최대치 약 94분.

### 테스트 대상

없다(사용자 결정 ④ A). 모든 AC가 측정 기록이고, k6·셸 스크립트는 하네스 테스트 대상(`testGlobs`) 밖이다. 백엔드에 측정 결론을 좌우하는 코드 변경이 없다. 도구가 맞는지는 Red에서 먼저 박는 thresholds(합격 기준·유효 조건)와 스모크 체크리스트로 확인한다.

### 에러 케이스

없다. 측정 도구라 새 오류 코드를 만들지 않는다.

### 이 이슈에서 만들지 않는 것

- 앱 코드·운영 `compose.yml`·`infra/nginx/nginx.conf` 변경, 튜닝 — 기준을 넘으면 원인과 다음 조치만 적고 새 이슈 초안을 만든다
- 보내는 쪽 → 서버 구간 지연(`sentAt`이 서버 수신 시각이다)
- 화면

---

## 테스트 시나리오

자동 테스트 시나리오는 없다(위 "테스트 대상"). 측정 항목은 아래 AC 대조의 측정 기록으로 확인한다.

### 정상

없음

### 경계

없음

### 예외

없음

### 리뷰 후 추가

- [x] [예외] `plan` — should not count a combo as failed when the only crossed threshold is clock_step_ms

---

## 기존 구현으로 이미 동작하는 시나리오

없음

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 연결 500·2,000 × 초당 10·50의 네 조합을 k6로 각 3분 → 조합마다 전달 지연 p50·p95·p99, 끊긴 연결 수, Spring·Redis CPU·메모리가 기록되고 합격 기준과 비교된다 | 측정 기록 | `## 채팅 전달 지연 측정` 절. 합격 기준 `chat_delivery_ms{phase:measure} p(95)<=300`(결정 5, 조합마다 3회). p50·p95·p99는 k6 요약(`summaryTrendStats`), 끊긴 연결은 `ws_unexpected_close`, CPU·메모리는 `perf/sample-stats.sh`(api-1·api-2·redis·nginx·k6). 서버 반반은 nginx `upstream=` 집계. 포화 지점은 `## 포화 지점` 절(거친·촘촘한 계단). 부하 지연은 자동 테스트로 묶으면 흔들린다.<br>뺀 경계: 연결·속도 값의 직전·이후 — 이슈 기준이 네 조합 고정이다. 속도 쪽 직전·이후는 계단(5~56/s)이 덮는다 |
| 2. 받는 쪽이 `sentAt`과 받은 시각의 차이로 전달 지연을 잰다(같은 PC라 시계가 같다) | 측정 기록 | `perf/chat-load.js`의 `chat_delivery_ms` = 받은 시각(`Date.now()`) − 메시지 `sentAt`. `## 측정 환경` 절에 잰 범위(서버 수신 → k6 수신)를 적는다. k6 코드라 하네스 테스트 대상 밖이고, 스모크에서 값이 0 이상·수백 ms 이하인지 본다 |
| 3. 시나리오·도구 버전·대상 커밋·원시 결과가 저장소(`perf/`)에 남고, 기준을 넘으면 원인과 다음 조치를 적는다 | 측정 기록 | 스크립트 `perf/compose.chat.yml`·`chat-prepare.js`·`chat-load.js`·`chat-run.sh`, 원시 결과 `docs/perf/issue-70/`(결정 6). `## 측정 환경` 절에 k6·이미지 버전, 대상 커밋, 떠 있던 컨테이너. 기준을 넘으면 `## 원인과 다음 조치` 절(load-test 병목 판정 표, PRD C2·C3 다시 여는 조건, 진단 직결 결과) |

**커버리지:** AC 3개 / 시나리오 0개 / 미커버 0개 / 테스트 아닌 확인 3개

---

## Red 기록

자동 테스트 시나리오는 0개다(사용자 결정 ④ A). 대신 합격 기준과 측정 유효 조건을 `perf/chat-load.js`의 `thresholds`에 먼저 박고, 본문은 stub(`throw new Error('not implemented')`)으로 두었다. `perf/chat-run.sh`도 stub이다.

- 확인: `k6 inspect -e MODE=target -e RATE=50`에서 `chat_delivery_ms{phase:measure}: p(95)<=300`, `chat_send_rejected{phase:measure}: count==0`, `chat_sent{phase:measure}: count>=8100`(50/s × 180초 × 0.9)이 나온다. `k6 run --iterations 1`은 `Error: not implemented`와 `thresholds on metrics 'chat_sent{phase:measure}' have been crossed`로 실패한다(좋은 실패).
- 처음 돌렸을 때 `no metric name "ws_connect_failed" found`로 thresholds가 파싱되지 않았다(나쁜 실패). 지표 선언(Counter·Trend)을 stub에 넣어 고쳤다.

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

---

## Green 기록

자동 테스트 대상이 없어(시그니처 "테스트 대상") 구현은 측정 도구와 측정 실행이다. 회귀: 프론트 `npm test` 36파일 268개 통과, 백엔드 `./gradlew test`는 `NginxRateLimitTest`·`NginxChatConnectionLimitTest` 두 클래스만 `initializationError`(측정 스택의 perf-edge 망 10.250.0.0/24와 테스트가 만드는 망이 겹침 — "Pool overlaps with other one on this address space")였고 나머지는 통과했다. 측정 스택을 내린 뒤 두 클래스를 다시 돌린 결과는 아래 "스택 내린 뒤 재실행"에 적는다. 커버리지 명령은 설정에 없다(`coverage` 비어 있음).

**스택 내린 뒤 재실행:** 측정 스택을 `down`(볼륨 옵션 없이)으로 내리고 세션 파일(`perf/.secrets/`)을 지운 뒤 `./gradlew test --tests "NginxRateLimitTest" --tests "NginxChatConnectionLimitTest"` → BUILD SUCCESSFUL, 21개 통과(실패·오류 0).

**측정 도구:** `perf/compose.chat.yml`, `perf/chat-prepare.js`, `perf/chat-load.js`, `perf/chat-run.sh`(smoke·selftest·dryrun·main·resume-2000x50·direct-2000x50), `perf/chat-check.mjs`, `.gitignore`(`perf/.secrets/`). 이 워크트리의 `.env`는 #81 측정 볼륨과 DB 비밀번호가 맞는 #81 워크트리의 것을 복사해 썼다(gitignore).

**측정 도구를 고친 것(합격 기준은 그대로):**

1. **보내는 형식.** 첫 스모크에서 보낸 메시지가 전부 `INVALID_MESSAGE`였다. 서버는 `{"text": ...}` JSON을 받는다(`ChatWebSocketHandler.handleTextMessage`). 화면과 같은 형식으로 고치고 스모크 두 모드를 다시 돌렸다(같은 폴더에 덮어씀).
2. **실행기가 결과를 못 읽음.** 전역 `export MSYS_NO_PATHCONV=1` 때문에 node에 넘긴 `/c/...` 경로가 변환되지 않아 summary.json을 못 읽었고, 빈 값으로 분기해 촘촘한 계단을 1·2·3·4/s로 돌았다(`steps-fine-run1-wrongvalues`). bash 5.2는 `$( )` 안에서 `set -e`를 꺼 판정 분기만 종료됐다. → 결과 읽기를 `perf/chat-check.mjs`로 옮기고, 못 읽으면 실행 전체를 멈추게 했다(`inherit_errexit` + 조건문 안 호출은 `|| exit 1`). `MSYS_NO_PATHCONV`는 docker 호출 두 곳에만 붙였다. `selftest`로 픽스처 확인.
3. **벽시계 계단.** 이 PC의 Docker VM은 벽시계(`Date.now()`)가 약 30초마다 0.6~1.6초씩 뒤로 물린다(k6 50ms 타이머로 90초 동안 재 확인, 측정 중 `clock_step_ms` 최솟값 −1,609ms). 긴 `setTimeout` 하나로 연결을 닫아 벽시계 기준으로 일찍 닫혔고, 회차 끝의 메시지를 덜 보냈다(1차: s56 1,167/1,680, 500×10 1,746/1,800). → 연결·보내기·닫기를 벽시계 시각까지 1초 이하로 나눠 기다리게 했다(`atWallTime`). 1차 결과(`*-run1*`)는 판정에 쓰지 않는다.
4. **생성기 부담.** 받은 메시지마다 Trend·Counter 두 지표를 기록해 초당 56(수신 약 11만 개/초)에서 보내기 타이머 지연 p99가 3,947ms였다(`dryrun-1st-genlag`). → `chat_received` Counter를 빼고 받은 수는 `chat_delivery_ms`의 count로 센다. 시그니처 측정 설계 A의 결정 4(모든 연결이 지연 기록)는 그대로다.
5. **도구 확인(임시 대책).** 회차마다 보낸 수 = 계획, 못 보냄·연결 실패·거절 0, 생성기 지연 p99 ≤ 500ms(측정 중 변경 뒤 워밍업 제외), k6 종료 코드 0·99, 결과 폴더 중복 금지. 회차마다 `progress.log`에 한 줄(받은 비율·끊긴 연결·벽시계 계단 포함).
6. 결과 폴더의 `meta.txt` `commit` 줄은 측정 당시 HEAD(a058a0f)다. 측정 도구는 커밋 전 작업 트리였고 이 Green의 feat 커밋에 들어갔다. 각 `meta.txt`에 `tool_note`로 적어 두었다.

**다시 잰 것:** main을 처음부터 다시 돌렸다(1차는 2번 결함으로 중단, 2차 `steps-run2-aborted`는 도구 수정을 위해 사용자가 멈춤). 드라이런은 3번 돌았다(`dryrun-1st-genlag` 생성기 포화로 중단, `dryrun-2nd-oldtool` 통과했으나 도구 수정 전, `dryrun` 통과).

## 측정 환경

- **대상:** 앱 코드는 origin/main `9b38e2d`와 같다(이 브랜치는 backend·infra·compose.yml을 바꾸지 않는다). 측정 도구는 이 이슈의 feat 커밋.
- **도구:** k6 v2.1.0(`grafana/k6:2.1.0`, go1.26.4), `k6/websockets`, VU 하나에 연결 20개.
- **스택:** 별도 compose 프로젝트 `live-streaming-perf`(compose.yml + perf/compose.perf.yml + perf/compose.chat.yml). 운영 한도 그대로 — api 2대(Spring Boot 3.5.16, Java 21.0.13) 각 cpus 1.0·512m, redis 8.8.4-alpine 0.25·128m, nginx 1.30.7-alpine 0.25·64m(워커 12개 × 1,024연결), Oracle Free 1.0·2g. 데모 채널 3을 실제 송출(`--profile demo`)로 방송 중 상태로 두었다.
- **데이터:** 보내는 회원 100명(chat0~99, 세션은 스택당 한 번 로그인), 나머지는 비로그인 읽기 연결. 한 방송.
- **같이 켜져 있던 것:** 사용자 스택 `live-streaming-*`(데모 송출 포함), ott-* 14개, fixer-postgres. PC 12코어, Docker VM 메모리 약 11.7GB. OBS·Chrome 켜짐(측정 직전 확인 때 거의 쉬는 상태).
- **잰 범위:** `sentAt`은 서버가 메시지를 받은 시각(Lua 확인 전)이다. 잰 지연 = 서버 수신 → Lua 확인 → Redis 발행·구독 → 연결마다 전달 → nginx → k6 수신. 보내는 쪽 → 서버 구간은 들어가지 않는다.
- **시계 한계:** 벽시계가 약 30초마다 최대 약 1.6초 뒤로 물려, 계단을 걸친 표본은 음수(또는 작게) 잡힌다(`chat_delivery_negative`, 수신의 약 0~1.2%). 그래서 p95 290~312ms는 "오차 구간 안"으로 표시한다(측정 전 계획 변경).
- **자원 표본:** `perf/sample-stats.sh`, 약 3초 간격(`docker stats` 한 번에 컨테이너 9개). CPU %는 코어 1개 기준(api 한도 100%, nginx·redis 한도 25%).

## 채팅 전달 지연 측정

합격 기준: 측정 구간(3분) 전달 지연 p95 ≤ 300ms, 조합마다 3회 모두 통과해야 합격. 원시 결과 `docs/perf/issue-70/target-*`, 회차 줄 `docs/perf/issue-70/progress.log`.

| 조합 | 회차 | 보냄/계획 | p50 | p95 | p99 | max | 끊긴 연결 | 서버 나뉨 | 판정 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 500×10 | 1 | 1,800/1,800 | 5 | 10 | 14 | 290 | 0 | 250/250 | 통과 |
| 500×10 | 2 | 1,800/1,800 | 5 | 10 | 18 | 222 | 0 | 250/250 | 통과 |
| 500×10 | 3 | 1,800/1,800 | 5 | 10 | 14 | 81 | 0 | 250/250 | 통과 |
| 500×50 | 1 | 9,000/9,000 | 22 | 110 | 132 | 304 | 0 | 250/250 | 통과 |
| 500×50 | 2 | 9,000/9,000 | 17 | 104 | 121 | 276 | 0 | 250/250 | 통과 |
| 500×50 | 3 | 9,000/9,000 | 14 | 102 | 113 | 296 | 0 | 250/250 | 통과 |
| 2000×10 | 1 | 1,800/1,800 | 106 | 292 | 389 | 804 | 0 | 1000/1000 | 통과(오차 구간 안) |
| 2000×10 | 2 | 1,800/1,800 | 106 | 294 | 396 | 938 | 0 | 1000/1000 | 통과(오차 구간 안) |
| 2000×10 | 3 | 1,800/1,800 | 107 | 297 | 400 | 805 | 0 | 1000/1000 | 통과(오차 구간 안) |
| 2000×50 | 1 | 9,000/9,000 | 213 | **546** | 793 | 2,654 | 0 | 1000/1000 | 불합격 |
| 2000×50 | 2 | 4,680/9,000 | 120 | 309 | 431 | 942 | **528** | 735/737 | 불합격(서버 쪽 — nginx OOM으로 연결 끊김) |
| 2000×50 | 3 | — | | | | | | | 생략(측정 중 변경 2) |

(단위 ms. 2000×50 2회차의 p95는 끊기고 남은 연결 기준이라 다른 회차와 비교하지 않는다. 워밍업 구간 p95는 4,001ms였다.)

| 조합 | 결과 |
| --- | --- |
| 500×10 | **합격** |
| 500×50 | **합격** |
| 2000×10 | **합격** — 3회 모두 p95 292~297ms로 "오차 구간 안"(290~312). 기준선에 붙어 있다 |
| 2000×50 | **불합격** — p95 546ms, 2회차에 nginx가 OOM으로 죽어 연결 528개가 끊겼다 |

**자원(평균/최대 CPU %, 메모리 최대):**

| 조합·회차 | api-1 | api-2 | redis | nginx | k6(생성기) | nginx 메모리 | api 메모리 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 500×10 r1 | 5/9 | 5/10 | 1/3 | 10/22 | 35/56 | 21.8MiB | 498·507MiB |
| 500×50 r1 | 20/29 | 20/30 | 2/4 | 21/30 | 113/189 | 23.9MiB | 507·511MiB |
| 2000×10 r1 | 16/35 | 16/32 | 1/3 | 21/29 | 114/174 | 63.9MiB | 505·510MiB |
| 2000×50 r1 | 61/107 | 60/103 | 2/4 | 22/28 | 381/753 | 65.6MiB | 508·501MiB |
| 2000×50 r2 | 29/81 | 29/96 | 1/6 | 17/29 | 187/546 | 66.4MiB(OOM) | 505·494MiB |

나머지 회차는 각 폴더 `stats.csv`. 생성기 지연 p99(측정 구간)는 500×10 2ms, 500×50 10~18ms, 2000×10 7~18ms, 2000×50 r1 332ms, r2 49ms.

**직결 진단(2000×50, nginx 거치지 않음, 판정에 쓰지 않음):** 생성기 포화로 **해석 불가**. 측정 구간 생성기 지연 p99 2,059ms(p95 900ms), k6 CPU 평균 528%·최대 789%, 거절 3건, p95 978ms. nginx를 거치지 않으니 k6가 초당 약 10만 개를 더 빨리 받아 생성기가 먼저 포화했다. 참고값으로만: 드라이런(측정 130초, 판정 아님)의 같은 조합은 nginx 경유 p95 457ms, 직결 p95 194ms였다(`docs/perf/issue-70/dryrun/`).

## 포화 지점

연결 2,000에서 초당 메시지를 올렸다(`steps` 단계 30초, `steps-fine` 단계 60초, 단계 사이 10초 쉼).

| 초당 | 5 | 8 | 11 | 12.2 | 13.4 | 14.6 | 15.8 | 17 | 25 | 38 | 56 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| p95(ms) | 151 | 204 | 295 | 298 | 303 | 303 | 299 | 304 | 313 | 430 | 569 |
| p99(ms) | 197 | 299 | 399 | 401 | 412 | 416 | 400 | 420 | 496 | 742 | 858 |

- 초당 11~25에서 p95가 295~313ms로 기준선에 붙어 있고(전부 오차 구간 안), 초당 38에서 430ms로 분명히 넘는다. **연결 2,000에서 p95 300ms 한계는 초당 약 11~25 사이, 분명한 초과는 38부터**다.
- 처리량은 끝까지 따라갔다(모든 단계 보낸 수 = 계획, 받은 비율 98.9~100%). 지연만 늘었다.
- 같은 메시지량이어도 연결 수가 지연을 좌우한다: 500×50(전달 2.5만 건/초) p95 약 105ms, 2000×10(2만 건/초) 약 294ms.
- 그 시점 자원(거친 계단 전체): api 평균 23~24%·최대 97~101%, nginx 평균 18%·최대 29%(한도 25%), redis 1%, nginx 메모리 63.9MiB(한도 64MiB).

## 원인과 다음 조치

load-test 병목 판정 표와 PRD C2·C3의 다시 여는 조건에 비춰 본다.

1. **nginx 메모리 64MB가 연결 2,000을 감당하지 못한다(가장 먼저).** 연결 2,000인 모든 회차에서 nginx 메모리가 63.9~66.4MiB로 한도에 붙었고, 2000×50 2회차에서 워커 3개가 OOM으로 죽어(`worker process … exited on signal 9`, `OOMKilled=true`) 연결 528개가 끊겼다. 연결 500에서는 21~24MiB였다. 운영에서도 같은 한도(compose.yml `mem_limit: 64m`)라 시청자 2,000명 방송에서 채팅 연결이 한꺼번에 끊길 수 있다. → 새 이슈: nginx 메모리 한도를 연결 수 기준으로 다시 정하고(측정으로), 연결당 버퍼(`proxy_buffer_size` 등)를 확인한다.
2. **nginx CPU 0.25코어가 전달 지연의 큰 몫이다.** 연결 2,000이면 메시지량과 관계없이 nginx CPU가 최대 28~29%(한도 25%)로 묶였다. 드라이런 참고값(판정 아님)에서 2000×50 경유 p95 457ms 대 직결 194ms였다. "오류율만 급증"이 아니라 "양쪽(api·redis) CPU는 여유인데 지연 증가" 칸에 가깝고, 그 사이에 있는 것이 nginx다. → 새 이슈: nginx CPU 한도를 연결 수 기준으로 다시 재고, 같은 조건 재측정으로 비교한다(한 번에 한 가지).
3. **2000×50에서는 api도 1코어 한도에 닿는다.** api 평균 60%·최대 103~107%. 연결마다 가상 스레드를 하나씩 띄워 쓰는 전달(`ChatWebSocketHandler.onMessage`)이 초당 10만 건이다. Redis는 1~3%라 PRD C2의 "Redis 발행·구독이 p95의 대부분" 조건에는 해당하지 않고, C2의 다른 조건("한 서버의 쓰기가 밀리면")에 가깝다. → nginx 조치 뒤 재측정에서도 넘으면 서버 증설 또는 전달 방식(연결별 가상 스레드 대신 묶음 전송)을 C2와 함께 다시 본다.
4. **측정 도구 한계.** 연결 2,000 × 초당 50 이상은 k6 한 개(코어 약 8개까지 씀)가 받는 쪽 처리에서 먼저 포화해, 직결 진단을 해석할 수 없었다. → 새 이슈: 일부 연결만 지연을 기록(표본)하거나 생성기를 둘로 나눠, 직결 진단과 조치 뒤 재측정을 할 수 있게 한다.
5. **api 메모리.** 모든 회차에서 api 컨테이너 메모리가 494~511MiB(한도 512MiB)로 붙어 있었다(페이지 캐시 포함 값이라 OOM 직전이라고 단정하지 않는다). OOM은 없었다. 1·2 재측정 때 같이 본다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-02). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

모든 AC의 확인 방법이 `측정 기록`이다. 자동 테스트 시나리오는 0개이며(사용자 결정), 판정은 근거 절의 수치를 `docs/perf/issue-70/` 원시 결과(summary.json·stats.csv·upstream.txt·progress.log)와 대조해서 했다. 측정을 다시 돌리지 않았다. 변이 검사는 지정되지 않아 하지 않았다.

### AC 1 — Given 연결 500·2,000 × 초당 메시지 10·50의 네 조합, When k6로 각각 3분 돌리면, Then 조합마다 전달 지연 p50·p95·p99, 끊긴 연결 수, Spring·Redis CPU·메모리가 기록되고 합격 기준과 비교된다

✅ 충족
- 근거 절: `## 채팅 전달 지연 측정` (issue-70.md:190-230), `## 포화 지점` (232-244)
- 측정 시간: `perf/chat-load.js:37` `MEASURE_SECONDS` 기본 180, 각 판정 회차 `meta.txt` `script` 줄 `-e MEASURE_SECONDS=180 -e WARMUP_SECONDS=30` (예: `target-2000-50-r1/meta.txt`)
- 합격 기준 비교: `perf/chat-load.js:77` `chat_delivery_ms{phase:measure}: ['p(95)<=300']` ("300ms 이하"와 같은 경계, `<=`). 각 summary.json의 threshold `ok` 값이 판정 열과 일치한다 — 500×10·500×50·2000×10 9회 `ok:true`, 2000×50 r1·r2 `ok:false`
- 수치 대조: 판정 11회차 전부에서 문서 표의 보냄/계획, p50·p95·p99·max, 끊긴 연결(`ws_unexpected_close`), 서버 나뉨(upstream.txt)이 summary.json과 일치한다(예: 2000×50 r1 measure p50 213·p95 546·p99 793·max 2654, uc 0, upstream 1000/1000. r2 sent 4680/9000, uc 528, upstream 735/737, warmup p95 4001)
- 자원: 문서의 자원 표 5행(500×10 r1, 500×50 r1, 2000×10 r1, 2000×50 r1·r2)을 stats.csv로 다시 계산해 api-1·api-2·redis·nginx·k6 평균/최대 CPU와 nginx·api 메모리 최대가 모두 일치한다. 나머지 회차는 각 폴더 stats.csv에 api·redis CPU·메모리 표본이 있다(`perf/chat-run.sh:56`이 회차마다 `perf/sample-stats.sh` 실행)
- 2000×50은 2회만 있다(r3 생략). AC는 "각각 3분"을 요구하고 3회 반복은 결정 5의 판정 규칙이다. r1이 이미 불합격이라 "3회 모두 통과" 판정이 뒤집히지 않으며 생략은 이슈 댓글 "측정 중 변경 2"로 사용자 승인됐다 — 갭이 아니다
- 뺀 경계: 연결·속도 값의 직전·이후 — 이슈 기준이 네 조합 고정이라 성립한다. 속도 쪽은 `steps`(5~56/s)·`steps-fine`(12.2~15.8/s) summary.json에 단계별 p95가 있고 문서 표와 일치한다

### AC 2 — Given 측정, Then 받는 쪽이 `sentAt`과 받은 시각의 차이로 전달 지연을 잰다(같은 PC라 시계가 같다)

✅ 충족
- 측정 코드: `perf/chat-load.js:207-217` — `onmessage`에서 `now = Date.now()`, `deliveryMs.add(now - m.sentAt, { phase })`. phase는 `sentAt` 기준(`:216`). `perf ` 본문만 센다(`:215`, 봇 메시지 제외)
- `sentAt` 출처: `backend/src/main/java/com/livestream/chat/ChatService.java:96` — `System.currentTimeMillis()`를 Lua 스크립트 인자(ARGV[3], `:38` `sentAt=tonumber(ARGV[3])`)로 넘긴다. 서버 수신 시각(Lua 확인 전)이라는 문서 설명(issue-70.md:20, 186)과 일치
- 같은 시계: k6는 같은 compose 프로젝트의 컨테이너(`perf/compose.chat.yml` `k6`, `perf/compose.perf.yml:20` `grafana/k6:2.1.0`)라 api와 같은 Docker VM 커널 시계를 쓴다
- 시계 한계 기록: 벽시계 계단(`chat_delivery_negative`, 예: 2000×50 r1 211,421 / 17,986,000 = 약 1.2%, measure min −1,260ms)을 `## 측정 환경` "시계 한계"(issue-70.md:187)와 "오차 구간 290~312ms"(58)로 적어 두었다. 판정은 p95 ≤ 300 그대로이고 2000×10 3회(292·294·297)는 "오차 구간 안"으로 표시됐다

### AC 3 — Given 측정, Then 시나리오·도구 버전·대상 커밋·원시 결과가 저장소(`perf/`)에 남고, 기준을 넘으면 원인과 다음 조치를 적는다

✅ 충족
- 시나리오·도구: `perf/compose.chat.yml`, `perf/chat-prepare.js`, `perf/chat-load.js`, `perf/chat-run.sh`, `perf/chat-check.mjs` — `git ls-files perf`에 있음, `git diff --stat 9b38e2d HEAD`에 추가로 나옴. 측정 설계는 issue-70.md 시그니처 절
- 도구 버전: `## 측정 환경` (issue-70.md:182-183) — k6 v2.1.0(`perf/compose.perf.yml:20`과 일치), redis 8.8.4-alpine(`compose.yml:60`), nginx 1.30.7-alpine(`infra/nginx/Dockerfile:9`), Java 21.0.13(`backend/Dockerfile:9`)과 일치
- 대상 커밋: 각 `meta.txt` `commit a058a0f…` + `tool_note`(앱 코드는 origin/main 9b38e2d와 같음). `git diff --stat 9b38e2d HEAD`에 backend·infra·compose.yml 변경이 없어 "앱 코드는 9b38e2d와 같다"가 성립한다
- 원시 결과: `docs/perf/issue-70/` 판정 회차 11개 + steps·steps-fine·direct-2000-50, `progress.log`. 결과 위치는 결정 6(`docs/perf/issue-70/`)대로다
- 원인과 다음 조치: 2000×50이 기준을 넘었고 `## 원인과 다음 조치` (issue-70.md:246-254)에 원인 5개와 조치가 있다. nginx 메모리(stats.csv nginx 메모리 최대 63.9~66.4MiB 확인), nginx CPU, api CPU(2000×50 r1 api 평균 60~61%·최대 103~107% 확인), Redis 1~3%로 C2 "Redis 발행·구독이 p95의 대부분" 조건 아님, 생성기 한계(direct 측정 구간 send_lag p99 2059, progress.log [14/14])

### 요약

```
AC 3개 중 — ✅ 3 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음(⚠️·❌ 없음).

### 가짜 테스트 목록

자동 테스트가 없어 가짜 테스트는 없다. 판정을 바꾸지 않는 기록상의 약점만 적는다.

- (선택) 자원 표의 평균·최대 CPU는 회차 전체(연결 램프·워밍업 포함, stats.csv 첫 표본부터) 기준이다. 측정 구간(3분)만의 값이 아니라는 것이 `## 채팅 전달 지연 측정` 자원 표에 적혀 있지 않다. 표 머리에 "회차 전체 표본 기준"을 붙이거나 측정 구간만 다시 계산하면 된다
- (선택) Redis 메모리가 문서 자원 표에 없다(CPU만 있음). stats.csv에는 있다(예: 2000×50 r1 redis 최대 8.9MiB). 표에 redis 메모리 열을 더하면 AC 1 문구와 표가 일대일로 맞는다
- (선택) 결정 6은 `meta.txt`에 "k6 2.1.0·이미지 버전·떠 있던 컨테이너"를 넣는다고 했으나 실제 meta.txt에는 commit·시각·script·channel·exit·tool_note만 있다. 같은 정보는 `## 측정 환경`과 stats.csv 컨테이너 이름에 있으므로 AC는 충족한다. 결정 6 문장을 실제에 맞추거나 다음 측정부터 meta.txt에 넣는다
- (선택) `## 원인과 다음 조치` 머리(issue-70.md:248)는 "PRD C2·C3의 다시 여는 조건에 비춰 본다"고 하지만 본문은 C2만 판단하고 C3(Lua 스크립트가 p95의 큰 몫인가)는 판단이 없다. "Lua 구간을 따로 재지 않아 C3 조건은 판단할 수 없다" 또는 근거 한 줄을 더하면 된다
- (선택) 2000×50 r2의 원인 "nginx 워커 OOM(`exited on signal 9`, `OOMKilled=true`)"의 원문(nginx 로그·`docker inspect`)이 저장소에 없다(`*.log`는 `.gitignore:16`으로 빠짐). 저장소 안 근거는 stats.csv nginx 메모리 66.4MiB와 `ws_unexpected_close` 528뿐이다. 해당 로그 줄을 결과 폴더의 텍스트 파일로 남기면 된다

### 실행한 명령 목록

1. `cat .claude/harness.json && gh issue view 70 --comments` → scenariosDir=docs/result/scenarios, 댓글 3개(측정 전에 정한 것·계획 변경·측정 중 변경 1·2)
2. `gh issue view 70 --json title,body` / `wc -l issue-70.md` / `ls docs/perf/issue-70/` → AC 3개, 문서 254줄, 결과 폴더 25개
3. Read `docs/result/scenarios/issue-70.md` → AC 대조표 3행 모두 `측정 기록`, 근거 절 존재
4. `git diff --stat 9b38e2d HEAD` / `cat progress.log` / `cat target-2000-50-r1/meta.txt` → 변경은 .gitignore·docs·perf만(앱 코드 없음), progress.log 14회차 줄, meta에 commit a058a0f·MEASURE_SECONDS=180
5. `ls perf/` / `git ls-files perf …` / `git check-ignore -v …/k6.log` / `cat -n perf/chat-load.js` → 도구 5개 추적됨, k6.log는 `.gitignore:16 *.log`, 지연 계산 `:217`, threshold `:77`
6. `node scratchpad/ext.mjs` (판정 11회차·direct·steps·steps-fine summary.json 추출) + upstream.txt 출력 → 문서 표의 모든 p50·p95·p99·max·보냄·끊긴 연결·나뉨 일치, threshold ok 값이 판정과 일치
7. `head stats.csv` / `head perf/sample-stats.sh` / `grep sample-stats perf/chat-run.sh` → 표본은 회차 전체, `chat-run.sh:56`에서 3600초 동안 기록
8. `node scratchpad/st.mjs` (stats.csv 7개 회차 평균·최대 계산) → 문서 자원 표 5행 전부 일치
9. `grep sentAt|currentTimeMillis backend/…/chat` / `cat perf/compose.chat.yml` / summary.json negative·min 조회 → `ChatService.java:96` 서버 수신 시각, k6는 같은 compose 프로젝트 컨테이너, 2000×50 r1 negative 211,421건·min −1,260ms
10. `grep C3|Lua issue-70.md` / `grep image: compose.yml perf/compose.perf.yml` / `grep OOM target-2000-50-r2/` / `git log -1 -- perf/chat-load.js` → 원인 절 본문에 C3 판단 없음, 이미지 버전 일치, 결과 폴더(추적 파일)에 OOM 문구 없음, 도구 마지막 커밋 4dfbf04
11. `grep FROM infra/nginx/ backend/Dockerfile` / `grep selftest perf/chat-run.sh` → nginx 1.30.7-alpine, temurin 21.0.13, selftest 함수 `:167`

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-02). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

이 이슈는 `srcGlobs`(`backend/src/main`, `frontend/src`) 안의 운영 코드를 바꾸지 않았다. 부른 쪽 요청에 따라 측정 도구(`perf/compose.chat.yml`, `perf/chat-prepare.js`, `perf/chat-load.js`, `perf/chat-run.sh`, `perf/chat-check.mjs`, `.gitignore`)를 리뷰 대상으로 삼았다. 측정 결론을 좌우하는 계산·분기, 비밀값, 운영 스택·볼륨에 닿을 위험을 중심으로 봤다.

### 🔴 1 — 항상 참이어야 할 `clock_step_ms` 기준이 실제로는 실패할 수 있고, 그러면 실행기가 p95를 통과한 조합을 "불합격"으로 센다
- 위치: `perf/chat-load.js:72`, `perf/chat-run.sh:145-147`
- 상황: 한 회차 동안 벽시계가 뒤로 물리지 않고, 생성기가 바빠 1초 타이머가 50ms 넘게 늦게 돈 적만 있다(이 PC가 아닌 Linux 호스트나 VM 시계가 고쳐진 뒤의 재측정에서 그럴 가능성이 크다). 그러면 `clock_step_ms`에 양수 표본만 쌓여 `min<=0`이 깨지고, k6가 99로 끝난다. `chat-check.mjs check`는 이 지표를 보지 않으므로 통과시킨다. 그 결과 `plan()`이 "도구 확인을 통과했으니 99는 p95 불합격"으로 보고 `COMBO_FAILED=1`로 만든다. 그 조합은 `failed combos`에 올라 직결 진단까지 돈다. k6 요약 끝줄도 `thresholds FAILED: clock_step_ms`가 된다.
- 근거: `watchClock`(`chat-load.js:150-163`)은 `step = now - prev - 1000`을 계산한다. 그래서 타이머 지연도 양수 계단으로 기록된다. 실제로 이번 결과의 `clock_step_ms` max는 2000×50 r1 1,092, r2 953, direct 1,760, steps 331이다. 이번 측정에서는 모든 회차에 뒤로 물린 계단(min −614 ~ −1,609)이 있었으므로 `min<=0`이 깨진 적이 없다. 기록된 판정에는 영향이 없다는 것을 summary.json 29개로 확인했다. 그러나 `chat-load.js:81`의 의도("항상 참인 기준")와 달리 `min<=0`은 항상 참이 아니다. 또 `chat-run.sh:145`는 99가 p95 하나 때문이라고 가정한다. 같은 상황의 `clock_steps` count도 타이머 지연을 벽시계 계단으로 함께 센다.
- 제안 시나리오: - [ ] [예외] `plan` — should not count a combo as failed when the only crossed threshold is clock_step_ms

### 🟡 1 — 판정 비교가 오류를 "기준 안"으로 읽는다(fail-open)
- 위치: `perf/chat-run.sh:106`(`fine_steps`), `:119`(`early_stop`), `:34`(`value`의 `2>&1`)
- 어긋난 규칙: 측정 전 계획 변경 "결과를 못 읽으면 실행 전체를 멈춘다"와 이 파일 머리의 "빈 값으로 분기하지 않는다". `value()`는 node의 stderr를 stdout과 합쳐 값으로 돌려준다. node가 성공하면서 stderr에 경고를 한 줄이라도 찍으면 `P95`가 숫자가 아니게 된다. 그러면 `node -e "process.exit($P95 > 300 ? 0 : 1)"`가 문법 오류로 1을 돌려주고, 이 1은 "300 이하·조기 멈춤 아님"으로 읽힌다. 지금 환경에서 그런 경고가 나는 경로는 찾지 못해 🔴로 두지 않는다.
- 바꿀 방향: `value()`는 stdout만 값으로 쓰고 stderr는 `stop` 메시지에만 쓴다. 비교는 `chat-check.mjs` 안에서 한다(예: `compare <file> <지표> <통계> <기준>`, 0/10/1 같은 세 갈래 종료 코드). 그러면 오류가 "기준 안"이나 "기준 밖" 어느 쪽에도 섞이지 않는다.

### ⚪ 1 — 거절(`ERROR`) 프레임의 구간을 받은 시각으로 정해, 구간 밖에 도착한 거절은 도구 확인에서 빠진다
- `chat-load.js:211`은 `phaseAt(start, now)`로 구간을 정한다. 반면 `chat-check.mjs:292`는 계획 구간의 `chat_send_rejected{phase:…}`만 본다. 계단 모드의 마지막 메시지(단계 끝 − 1/rate초)에 대한 거절이 쉼 구간(`other`)에 도착하면 아무도 세지 않는다. 거절 응답은 보낸 사람에게 바로 가므로 가능성은 낮다. 보낸 시각(`at`) 기준으로 태그를 달거나 `chat_send_rejected` 전체 count도 함께 보면 막힌다.

### ⚪ 2 — 생성기 지연 한도(측정 구간 p99 500ms)가 합격 기준 300ms보다 크다
- 받은 시각은 `onmessage`가 돈 시각(`chat-load.js:208`)이다. 그래서 생성기 이벤트 루프 지연이 전달 지연에 그대로 더해진다. 한도 500ms 안이어도 생성기 몫으로 p95가 300ms를 넘을 수 있다. 계획 변경에서 승인된 값이고, 2000×50 r1은 생성기 지연을 빼고 다시 따져 봤다(측정 중 변경). 다음 재측정에서 기준선 근처(290~312ms) 결과를 해석할 때 같은 방식으로 빼 볼 것을 기록한다.

### ⚪ 3 — 이번 실행 전용 분기가 실행기에 남아 있다
- `chat-run.sh:219-234`의 `resume-2000x50`·`direct-2000x50`은 `RUN_NO=12/13`·`RUN_TOTAL=15/14`를 고정했고 이번 측정의 중단 상황에만 맞는다. 기록으로 남긴 것이라면 사용법 줄(`:236`)에 없는 것만 맞추면 된다. 다음 재측정 전에 지우거나 일반화할지는 판단이 갈린다.

### 확인했고 문제 없던 것
- 지연 계산: `deliveryMs.add(now - m.sentAt)`(`chat-load.js:217`). 구간은 `sentAt` 기준이고 `perf ` 본문만 센다. k6와 api는 같은 Docker VM 시계를 쓴다. 음수 표본이 p95를 낮추는 것은 오차 구간(290~312ms)으로 이미 문서화했다.
- 보낸 수 대조: `plannedCount`와 `scheduleSends`가 같은 식(`n < rate × 길이`)을 쓴다. 보내는 연결이 열리지 않으면 그 회원의 몫이 통째로 빠지므로 `sent ≠ planned`로 걸린다.
- 못 읽음 처리: `inherit_errexit`과 `|| exit 1`을 확인했다. `selftest`가 통과했고(없는 파일·값 없는 요약 → 종료 1), EXIT trap도 종료 코드를 바꾸지 않는다(사용법 오류는 2 그대로).
- 운영 스택·볼륨: `-p live-streaming-perf`로 띄우므로 볼륨(`oracle-data`)과 api 이미지가 프로젝트 이름으로 나뉜다(`compose.yml`에 api `image:`·`container_name` 없음). nginx 이미지는 `live-streaming-perf-nginx:local`로 따로 쓴다. 호스트 포트는 `127.0.0.1:18000` 하나뿐이다. 내리는 명령에 볼륨 옵션이 없다.
- 비밀값: 세션은 `perf/.secrets/`(gitignore)에만 쓰고, `chat-prepare.js` stdout에는 개수만 찍는다. `chat-load.js`는 세션을 파일에서 읽고 `setup_data`를 지운다. 비밀번호는 `PERF_PASSWORD` 환경변수에서 온다. 커밋된 `docs/perf/issue-70/`에 `SESSION=`·`PERF_PASSWORD=`가 없다.

### 요약

`🔴 1 / 🟡 1 / ⚪ 3`

### 판단하지 않은 것
- 측정 수치와 AC 충족 여부: `harness:ac-verifier`의 몫이고, 이미 `## AC 검증`에 있다
- 비밀값 유출의 세부 점검(로그·의존성): `/harness:security-review`의 몫이다. 위에는 측정 결론과 운영 스택에 닿는 범위만 적었다
- `perf/donation-common.js`·`perf/sample-stats.sh`·`perf/compose.perf.yml`의 내부: 이번 diff 밖(#31·#81)이다. 쓰는 방식(`PASSWORD`·`NGINX`·망)만 확인했다
- 결과 폴더에 판정에 쓰지 않는 회차(`*-run1*`, `dryrun*`, `steps-run2-aborted`)를 커밋한 것: 코드 결함이 아니고, 문서가 판정 제외를 밝혀 두었다
- k6가 표본 없는 지표의 threshold를 어떻게 평가하는가(벽시계 계단이 0개인 회차): 문서로 확인하지 않았다. 🔴 1은 양수 표본만 있는 경우로 한정했다

### 실행한 명령 목록
1. `cat .claude/harness.json && git diff origin/main...HEAD --stat && grep -n '^## ' docs/result/scenarios/issue-70.md` → srcGlobs 밖(perf·docs·.gitignore)만 바뀜, 문서 절 위치 확인
2. Read `docs/result/scenarios/issue-70.md` → 결정 1~6, 계획 변경, 측정 중 변경, AC 검증 확인
3. `cat -n perf/compose.chat.yml perf/chat-prepare.js && git diff origin/main...HEAD -- .gitignore` → 포트·이미지 이름 분리, 세션 파일 경로, `perf/.secrets/` gitignore
4. `cat -n perf/chat-load.js` → 지연 계산 `:217`, `clock_step_ms: ['min<=0']` `:72`, 거절 구간 `:211`
5. `cat -n perf/chat-run.sh perf/chat-check.mjs` → 99를 p95 불합격으로 보는 `:145-147`, 비교 `node -e` `:106`·`:119`, `value`의 `2>&1` `:34`
6. `cat -n perf/compose.perf.yml; grep … compose.yml; grep … perf/donation-common.js` → api에 image·container_name 없음, `name: live-streaming`, 볼륨 프로젝트 범위, `PASSWORD = __ENV.PERF_PASSWORD`
7. `node -e …` (summary.json 29개의 `clock_steps`·`clock_step_ms` min/max·threshold ok) + `grep -rlE 'SESSION=|PERF_PASSWORD=' docs/perf/issue-70` → 모든 회차 `min<=0` ok(min 음수), 양수 max 최대 1,760. 비밀값 문자열 없음
8. `perf/chat-run.sh selftest; perf/chat-run.sh bogus; git status --short` → selftest ok(종료 0), 사용법 오류 종료 2, 작업 트리 변경은 issue-70.md뿐

### 결함 처리

- 🔴 1 — 고침: 리뷰어 제안 시나리오를 `### 리뷰 후 추가`에 붙이고 `perf/chat-run.sh selftest` 픽스처(k6 exit 99 + p95 250)로 먼저 실패를 확인했다(`selftest FAIL: should not count a combo as failed … (종료 코드 0, 0=불합격으로 셈)`). 불합격 판정을 k6 종료 코드가 아니라 summary의 `chat_delivery_ms{phase:measure}` p95 > 300으로 직접 읽게 바꾸고(`combo_failed`), 기록용 기준 `clock_step_ms`를 항상 참인 `count>=0`으로 바꿨다. 고친 뒤 selftest 통과. selftest는 하네스 testGlobs 밖이라 실행 기록으로 남긴다. 이번 측정 결과에는 영향이 없었다(summary 29개 모두 최솟값 −614~−1,609ms).
- 🟡 1 — 같은 수정에서 고침: 판정 비교를 `compare`로 모아, 비교를 못 하면(문법 오류·숫자가 아님) "기준 안"으로 읽지 않고 실행 전체를 멈춘다. `value()`는 stderr를 값에 섞지 않는다. 고치기 전 `compare "not-a-number > 300"`이 거짓(11)으로 읽히는 것을 확인했고, 고친 뒤 selftest에서 종료 1.

## Refactor

리팩토링 대상 없음. `git diff origin/main...HEAD --name-only` 중 srcGlobs(`backend/src/main`, `frontend/src`)에 든 파일이 0개다. 바뀐 코드는 `perf/` 측정 도구뿐이고, 리팩터 단계는 srcGlobs 밖을 고치지 않는다.

손대지 않고 남긴 것:
- 코드 리뷰 🟡 1(판정 비교 fail-open): 리팩터가 아니라 결함이라 `### 결함 처리`에서 🔴 1과 같은 수정으로 이미 고쳤다.
- 코드 리뷰 ⚪ 1~3: 판단 대기. ⚪ 3(`resume-2000x50`·`direct-2000x50` 전용 분기)은 다음 재측정 이슈에서 지우거나 일반화한다.

## 보안 점검

### 실행한 것
1. 타입 검사(`gradlew compileJava compileTestJava` + `npx tsc -b`): 둘 다 종료 0.
2. 의존성 감사(`cd frontend && npm audit`): `found 0 vulnerabilities`. 예외 대장(`securityExceptions`)은 비어 있다. 이번 브랜치는 의존성을 바꾸지 않았다.
3. 하드코딩 비밀값·알려진 접두사 grep: srcGlobs와 `perf/`에서 0건.
4. `.env` 커밋 여부: 작업 트리 미추적·스테이징 0건, `git diff origin/main...HEAD --name-only`에 `.env` 계열 0건. 작업 트리의 `.env`는 gitignore 대상이다.
5. 측정 결과·로그 비밀값 점검. 대상은 `docs/perf/issue-70/` 전체이고, `*.log` gitignore 때문에 `git add -f`로 넣는 로그 34개(`progress.log`·`progress-run2-aborted.log`·`dryrun*/progress.log`·회차별 `k6.log`, 합계 310KB)도 포함한다.
   - `SESSION=`·`set-cookie`·`cookie`·`PERF_PASSWORD`·`password`·`secret`·`token`·`Bearer` 대소문자 무시 grep: 0건.
   - 루트 `.env`에 있는 8자 이상의 값 7개(`ORACLE_PASSWORD`·`DB_PASSWORD`·`OPERATOR_EMAIL`·`OPERATOR_PASSWORD`·`DEMO_PASSWORD`·`MEDIAMTX_API_PASSWORD`·`PERF_PASSWORD`)를 결과 폴더, `perf/`, 이 문서에서 고정 문자열로 찾았다. 모두 0건이다.
   - 32자 이상 불투명 문자열: 커밋 해시(meta.txt), 컨테이너 이름(stats.csv), summary.json의 그룹 `id` `d41d8cd9…`만 나왔다. 그룹 `id`는 빈 문자열의 MD5로, k6가 기본 그룹에 붙이는 값이다. 비밀값이 아니다.
   - 테스트 회원 이메일(`chat{i}@perf.local`)도 결과 폴더에 0건이다.
   - 세션 파일 `perf/.secrets/chat-sessions.json`은 측정 뒤 지웠다. 폴더는 gitignore에 있다.
6. 이 프로젝트에서 특히 볼 것(클라이언트 노출 접두사, 평문 비밀번호, 개인정보 로깅, 에러 응답, 쿠키 옵션, 입력 검증): srcGlobs 변경이 없어 대상이 없다.

### 🔴 즉시 수정 필요
없음.

### 🟡 권장 수정
없음.

### ⚪ 무시 가능
- `perf/chat-load.js`의 회원 비밀번호는 환경변수(`PERF_PASSWORD`, `perf/donation-common.js`)에서만 온다. 코드에 값이 없다.
- `docs/perf/issue-70/*/summary.json`의 `"id": "d41d8cd9…"`는 k6 기본 그룹 id(빈 문자열 MD5)다. 비밀값이 아니다.
