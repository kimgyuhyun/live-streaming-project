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
- 조기 멈춤: 1회차에 보낸 수가 목표의 90% 미만이거나 p95 ≥ 1,500ms(기준의 5배)면 그 조합의 남은 반복을 건너뛰고 "불합격(조기 멈춤)".
- 거친 계단: 연결 2,000에서 초당 5·8·11·17·25·38·56, 단계 30초, 단계 사이 10초 쉼.
- 촘촘한 계단: 거친 계단에서 넘지 않은 마지막 단계와 처음 넘은 단계 사이를 4단계로, 단계 60초, 쉼 10초. 56까지 넘지 않으면 돌지 않고 "목표 최댓값 1.2배까지 넘지 않음"으로 적는다.
- 실제 소요가 예산의 1.5배를 넘으면 남은 회차를 돌지 않고 멈춘다.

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
