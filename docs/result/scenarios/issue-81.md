# 이슈 #81 — 후원 동시성·같은 요청·인기 채널 부하를 서버 2개에서 잰다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/81
> PRD: `docs/result/prd/donation.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 결정

- **PRD D4** — 인기 채널 적립은 후원 트랜잭션 안에서 `EARN` 행에 바로 더한다. 이 이슈는 그 구조를 그대로 재고, 사양 기준(초당 100·500)과 별개로 p95가 300ms를 넘는 지점(한계)과 계정 행 잠금 대기(`enq: TX - row lock contention`)를 남긴다. 기준을 넘으면 대비책 B(적립 슬롯) 이슈를 연다.
- **PRD 작은 결정 "테스트"·"측정"** — DB 수준 방어는 한 JVM 재현(#72·#73·#74)으로 증명했고, 서버 2개는 compose의 Spring 2개에 k6로 한 번 더 본다. 결과는 `perf/`에(아래 결정 3).
- **PRD D1·D2** — 바꾸지 않는다. 이 이슈에는 앱 코드 변경이 없다.
- **PLATFORM 10절·load-test** — 합격 기준을 측정 전에 적고 k6 `thresholds`에 박는다. 워밍업, 계단, 포화 지점, 자원 지표, 원시 결과·도구 버전·대상 커밋을 남긴다. 한 번에 한 가지만 바꾼다(Hikari 풀 기본 10, Tomcat 스레드 기본 200을 그대로 잰다).

### 측정 전에 정한 것 (2026-12-02 사용자 승인, 바꾸지 않는다)

**합격 기준(이슈 값 그대로)** — 한 채널에 서로 다른 회원 2,000명이 초당 100·500건 후원을 3분(Spring 2개, 횟수 제한 켬): p95 ≤ 300ms, 보유 포인트 부족 외 실패 0건, 측정 뒤 보유·적립 포인트 = 원장의 합. k6 `thresholds`(`perf/donation-load.js`, `MODE=target`):

| 기준 | k6 |
| --- | --- |
| p95 ≤ 300ms | `http_req_duration{scenario:target}: ['p(95)<=300']` |
| 부족 외 실패 0 | 사용자 지표 `unexpected_failures{scenario:target}: ['count==0']` — 201도 409 `POINT_INSUFFICIENT`도 아닌 응답(429·5xx·네트워크 오류 포함) |
| (측정 유효 조건) 목표 속도를 냈다 | `dropped_iterations{scenario:target}: ['count==0']` — 합격 기준이 아니라 측정이 유효한지 |
| 원장 합 = 잔액 | k6 밖. 회차마다 `perf/donation-verify.sql`로 `mismatched = 0` |

응답 종류별 수는 카운터 `donation_responses`에 `outcome` 태그(상태 코드 또는 오류 코드)를 달아 요약에 남긴다.

**결정 1 — 어디서 재나.** 별도 compose 프로젝트 `-p live-streaming-perf`(사용자 스택 `live-streaming`과 분리). 덮어쓰기 `perf/compose.donation.yml`: oracle·redis·mediamtx 호스트 포트 없음(`!reset`), nginx만 `127.0.0.1:18000`(데모 채널 준비 스크립트용), 기본 망 `172.29.0.0/16`. 끝나면 `down`(볼륨 옵션 없이). ott-* 컨테이너는 켜진 채로 재고 측정 환경으로 적는다.

**결정 2 — Spring 2개에 붙는 방식(이슈의 "이 이슈에서 정할 것" 1).**
- 부하: 실제 nginx를 거친다(측정용 nginx 설정을 따로 두지 않는다). #31의 `perf/compose.perf.yml`처럼 k6를 nginx가 믿는 edge 대역(`10.250.0.0/24`)에 두고 `X-Forwarded-For`에 회원마다 다른 IP를 싣는다 → IP당 초당 10건 제한에 걸리지 않고(IP 하나가 초당 0.5건 미만), nginx가 api-1·api-2에 번갈아 나눈다. 운영과 같은 경로라 nginx 비용도 들어간다.
- 재현 1·2·3: k6가 기본 망에도 붙어 `http://api-1:8080`·`http://api-2:8080`에 절반씩 번갈아 직접 보낸다. `http.batch`로 100건 동시(`batchPerHost` 100). 나뉨이 확실하고, 한 회원 100건을 nginx로 보내면 IP 제한(burst 40)에 걸리기 때문이다.

**결정 3 — 결과 위치.** 스크립트는 `perf/`, 원시 결과는 #29·#31과 같이 `docs/perf/issue-81/{repro-r1..3, target-100-r1..3, target-500-r1..3, steps}/`(k6 컨테이너가 `./docs/perf`를 `/out`으로 연결하는 관례).

**결정 4 — 회원·세션·미리 충전(이슈의 "이 이슈에서 정할 것" 2).**
- 회원: `perf/donation-prepare.js`로 한 번. 공개 가입 API로 `perf{i}@perf.local`(닉네임 `perf{i}`) 2,000명 + 재현용 3명. 이미 있으면 409로 넘어간다. 비밀번호는 환경변수 `PERF_PASSWORD`(커밋하지 않는다).
- 세션·충전: 측정마다 `setup()`에서 로그인 2,000번(세션은 Redis라 두 서버가 함께 쓴다) + 회원마다 충전 1번(target 10,000, steps 20,000). 후원은 1건 100포인트. 1인 3분 최대 45건 = 4,500, steps 최대 105건 = 10,500. `setup()` 요청은 thresholds가 시나리오 태그로 걸러 집계에서 빠진다.
- 회원 배분: 반복 번호 mod 2,000으로 차례로 돌린다. 무작위면 초당 500건에서 1분 30회를 넘는 회원이 확률적으로 생겨 429가 섞인다. 차례로 돌리면 초당 500건 = 1인 1분 정확히 15회.
- 방송 중 채널: 측정 프로젝트에서 `DEMO_BASE_URL=http://localhost:18000 node --env-file=.env demo/setup.mjs 1`로 데모 채널 하나를 만들고 `--profile demo`로 실제 송출한다(송출이 없으면 1분 대조가 방송을 끝낸다, #29 기록).

**결정 5 — 부하량·워밍업·반복.**
- target: 워밍업 초당 50건 30초(`scenario:warmup`, 판정에서 뺀다) → 초당 `RATE`(100 또는 500) 3분, constant-arrival-rate.
- steps: 워밍업 → 500·600·700·800·900, 단계당 60초. 위 끝이 900인 이유: 회원 2,000명·1분 30회 조건에서 초당 1,000건부터는 횟수 제한에 정확히 걸려 "같은 조건"이 깨진다(900 = 1인 1분 27회). 500에서 이미 넘으면 200·300·400으로 내려가 찾는다. 900까지 안 넘으면 "이 조건에서 900 초과"로 적고, 회원을 늘려 더 볼지는 그때 묻는다.
- 반복: 재현 3회, 초당 100·500 각 3회(3회 모두 통과해야 합격, 표에는 회차별 값과 중앙값), steps 1회.

**결정 6 — 측정 사이 초기화.** 측정 1회 = 초기화 → `setup()` → 측정 → verify SQL. 초기화는 측정 전용 DB에서 `perf/donation-reset.sql`(donation·point_ledger·point_request·point_account 전부 삭제) + Redis `point:rate:*` 삭제. 회원·채널·방송은 남긴다. 원장을 지우지 않는다는 규칙은 운영 DB 규칙이고, 이 파일은 실행기가 `-p live-streaming-perf`에서만 부른다.

**결정 7 — 재현 기준 1은 B안(사용자 결정).** 횟수 제한(1인 1분 30회, `PointRateLimiter`에 고정, 끄는 설정 없음) 때문에 한 회원 100건 중 30건만 처리 대상이 된다. 사양 숫자(보유 5,000)로는 부족이 생기지 않아 "0 밑으로 내려가지 않는다"를 증명하지 못하므로 **보유 2,000**에서 100포인트 100건을 동시에 보낸다. 기대: 성공 20, `POINT_INSUFFICIENT` 10, `POINT_RATE_LIMITED` 70, 보유 0. 재현 기준 2(보유 990,000, 10,000 충전 10건 → 성공 1, 보유 1,000,000)·3(같은 키 100건 → 원장 후원 1건, 나머지는 처리 중 409 또는 첫 결과 재생)은 사양 기대 그대로. 준비 충전도 횟수에 들어가므로 준비 뒤 61초 기다렸다 보낸다. 기대값은 `perf/donation-repro.js` thresholds에 박는다(예: `repro1_success: ['count==20']`).

**결정 8 — 자원 지표.** `perf/sample-stats.sh`에 세 번째 인자(컨테이너 이름 패턴, 기본값은 지금처럼 `live-streaming`)를 더해 측정 프로젝트만 남긴다(k6 컨테이너 포함 — 생성기가 병목인지 본다). `perf/sample-locks.sh`는 1초마다 `v$session`에서 `enq: TX - row lock contention` 대기 세션 수를, 측정 전후 `v$system_event`의 같은 이벤트 대기 건수·시간 차이를 남긴다(oracle 컨테이너 sqlplus, SYSTEM — 앱 사용자에게는 V$ 권한이 없다).

### 테스트 대상 — 측정 결론을 좌우하는 SQL 두 파일

verify SQL이 틀려 늘 0을 내면 AC 3이 거짓이 된다. 그래서 이 둘만 테스트로 잡는다. k6·셸 스크립트는 하네스 테스트 대상(`testGlobs`) 밖이라 스모크와 실제 측정으로 확인한다.

```sql
-- perf/donation-verify.sql — 한 행: accounts(검사한 계정 수), mismatched(balance <> 원장 합인 계정 수)
-- PointMapper.findLedgerMismatches와 같은 식을 전체 계정(HOLD·EARN)에. 원장 줄이 없는 계정은 합 0.
-- sqlplus와 JDBC가 같이 읽도록 순수 SQL 한 문장, 끝에 ;
SELECT COUNT(*) AS accounts,
       NVL(SUM(CASE WHEN balance <> ledger_sum THEN 1 ELSE 0 END), 0) AS mismatched
FROM (SELECT a.id, a.balance, NVL(SUM(l.amount), 0) AS ledger_sum
      FROM point_account a LEFT JOIN point_ledger l ON l.account_id = a.id
      GROUP BY a.id, a.balance);
```

```sql
-- perf/donation-reset.sql — 측정 전용 프로젝트에서만. 외래 키 순서로 지운다
DELETE FROM donation;
DELETE FROM point_ledger;
DELETE FROM point_request;
DELETE FROM point_account;
COMMIT;
```

```java
// backend/src/test/java/com/livestream/donation/DonationPerfSqlTest.java
// @SpringBootTest + @AutoConfigureMockMvc + @Import(TestcontainersConfiguration.class) — 다른 통합 테스트와 같은 컨텍스트 캐시
// 테스트마다 @Transactional(롤백): 공유 DB의 다른 테스트 데이터(대조 테스트가 일부러 어긋나게 둔 계정 등)와 서로 영향이 없다.
// 테스트 안에서 reset 파일로 비운 뒤 픽스처를 넣는다. 파일은 ../perf/*.sql을 읽어 JdbcTemplate·ScriptUtils로 실행한다.
// (reset의 COMMIT은 테스트에서 실행하지 않는다 — 문장 목록에서 뺀다)
class DonationPerfSqlTest {
    @Nested @DisplayName("donation-verify.sql") class Verify { ... }
    @Nested @DisplayName("donation-reset.sql") class Reset { ... }
}
```

### 에러 케이스

없다. 측정 도구라 새 오류 코드를 만들지 않는다.

### 이 이슈에서 만들지 않는 것

- 앱 코드 변경, Hikari 풀·Tomcat 스레드 조정 — 한 번에 한 가지만(PLATFORM 10절). 기준을 넘으면 원인과 다음 조치만 적는다
- D4 대비책 B(적립 슬롯) — 기준을 넘으면 이슈만 연다
- 재현 기준 4(타임아웃 재시도) — 이슈 범위는 1·2·3
- 화면

---

## 테스트 시나리오

### 정상

- [x] [정상] `donation-verify.sql` — should count zero mismatched accounts when every balance equals its ledger sum
- [x] [정상] `donation-verify.sql` — should report how many accounts it checked
- [x] [정상] `donation-reset.sql` — should leave no donations, ledger lines, point requests or point accounts
- [x] [정상] `donation-reset.sql` — should keep members, channels and broadcasts

### 경계

- [x] [경계] `donation-verify.sql` — should count a balance that is off by one point from its ledger sum as mismatched
- [x] [경계] `donation-verify.sql` — should count an account with a nonzero balance and no ledger lines as mismatched
- [x] [경계] `donation-verify.sql` — should not count an account with a zero balance and no ledger lines

### 예외

- [x] [예외] `donation-verify.sql` — should count a hold account whose balance differs from its ledger sum
- [x] [예외] `donation-verify.sql` — should count an earned account whose balance differs from its ledger sum

---

## 기존 구현으로 이미 동작하는 시나리오

없음

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. compose의 Spring 2개, 재현 기준 1·2·3을 k6로 두 서버에 나눠 보내면 방어 뒤 기대와 같고 단위 재현 표 옆에 기록된다 | 측정 기록 | `## 서버 2개 재현` 절. 기대값은 `perf/donation-repro.js` thresholds(결정 7 — 기준 1은 B안 보유 2,000: 성공 20·부족 10·429 70·보유 0, 기준 2: 성공 1·보유 1,000,000, 기준 3: 원장 후원 1건). 3회. 표에 단위 재현(#72·#73·#74 방어 뒤) 열과 서버 2개 열을 나란히 둔다. 회차마다 verify SQL. 자동 테스트로 묶지 않는 이유: compose 스택 전체와 서버 2개가 있어야 하고, 단위 재현은 이미 테스트로 있다(PRD 작은 결정 "테스트") |
| 2. 회원 2,000명·한 채널, 초당 100·500건 각 3분 → 조합마다 p50·p95·p99, 응답 종류별 수, Spring·Oracle CPU, `enq: TX` 대기가 기록되고 합격 기준과 비교된다 | 측정 기록 | `## 후원 부하 측정` 절. 합격 기준은 위 표(k6 thresholds `p(95)<=300`, `unexpected_failures count==0`). 조합마다 3회. 지연은 k6 요약, 응답 종류는 `donation_responses{outcome}`, CPU는 `sample-stats.sh`, 잠금 대기는 `sample-locks.sh`. 부하 지연은 자동 테스트로 묶으면 흔들린다 |
| 3. 각 측정 뒤 계정별 잔액 = 원장 합을 SQL로 확인한 결과가 남는다(어긋난 계정 0) | 테스트 + 측정 기록 | SQL이 맞는지: `[정상] donation-verify.sql — should count zero mismatched accounts when every balance equals its ledger sum`, `[정상] … should report how many accounts it checked`, `[경계] … off by one point …`, `[경계] … nonzero balance and no ledger lines …`, `[경계] … zero balance and no ledger lines`, `[예외] … hold account …`, `[예외] … earned account …`. 초기화가 맞는지: `[정상] donation-reset.sql` 두 개. 결과: 회차마다 `docs/perf/issue-81/{회차}/verify.txt`와 각 측정 절의 표 "어긋난 계정" 칸.<br>뺀 경계: "어긋남 0 / 1 / 여럿" 중 여럿 — HOLD·EARN 각 하나를 어긋나게 둔 두 예외 시나리오가 각각 1을 확인하고, 셈은 `SUM(CASE…)`라 개수에 따라 달라지지 않는다 |
| 4. 같은 조건에서 초당 건수를 500부터 올리면 p95가 300ms를 넘는 지점(인기 채널 한계)이 기록된다 | 측정 기록 | `## 인기 채널 한계` 절. 결정 5 계단(500→900, 60초씩, 1회). 단계마다 p50·p95·p99·처리량·CPU·잠금 대기, 넘는 지점. 500에서 이미 넘으면 200·300·400으로 내려간다 |
| 5. 시나리오·도구 버전·대상 커밋·원시 결과가 `perf/`에 남고, 기준을 넘으면 원인과 다음 조치(PRD D4 대비책 B 이슈 열기)를 적는다 | 측정 기록 | 스크립트는 `perf/`, 원시 결과는 `docs/perf/issue-81/`(결정 3). `## 측정 환경` 절에 k6·Oracle 이미지 버전, 대상 커밋 SHA, 데이터 규모, 켜져 있던 다른 컨테이너. 기준을 넘으면 `## 원인과 다음 조치` 절(load-test 병목 판정 표 + D4 대비책 B 이슈 번호) |

**커버리지:** AC 5개 / 시나리오 9개 / 미커버 0개 / 테스트 아닌 확인 5개(AC 3은 테스트 + 측정 기록)

---

## Red 기록

`DonationPerfSqlTest`(9개)는 컨테이너를 띄우는 통합 테스트라 다 쓰고 파일 단위로 한 번 돌렸다. stub(`perf/donation-verify.sql`·`perf/donation-reset.sql`)은 `CAST('not implemented' AS NUMBER)`를 실행해 9개 모두 `ORA-01722 … not implemented`로 실패했다(좋은 실패). `check-scenarios.mjs 81 main`: 시나리오 9 · 테스트 9 · 불일치 0.

- 시그니처 주석과 다른 점 하나: verify 테스트는 reset 파일 대신 테스트 안의 `DELETE` 네 줄로 포인트 표를 비운다(롤백된다). verify 테스트가 reset 구현에 기대지 않게 하려는 것이고, 검사 대상 SQL은 그대로다.
- `ScriptUtils.splitSqlScript(String, …)`가 이 Spring 버전에 없어(컴파일 오류) reset 파일은 주석 줄을 빼고 `;`로 나눠 실행한다. `COMMIT`은 테스트 트랜잭션 롤백을 위해 뺀다.

### 기존 구현으로 통과
없음

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

---

## Green 기록

- `perf/donation-verify.sql`·`perf/donation-reset.sql` 구현 → `DonationPerfSqlTest` 9개 통과. 회귀: 백엔드 `./gradlew test` BUILD SUCCESSFUL, 프론트 `npm test` 36파일 265개 통과(worktree에 node_modules가 없어 `npm ci` 뒤). 커버리지 명령은 설정에 없다(`coverage` 비어 있음).
- 측정 도구: `perf/compose.donation.yml`, `perf/donation-common.js`, `perf/donation-prepare.js`, `perf/donation-load.js`, `perf/donation-repro.js`, `perf/donation-repro-check.sql`, `perf/donation-sql.sh`, `perf/donation-run.sh`, `perf/sample-locks.sh`, `perf/sample-stats.sh`(세 번째 인자 추가), `.env.example`(`PERF_PASSWORD`).
- 측정 도구를 고친 것(측정 조건·합격 기준은 그대로):
  1. **k6 쿠키 통.** 첫 스모크에서 충전이 500(`creationTime key must not be null`)으로 멈췄다. k6는 VU마다 쿠키 통을 두고 받은 `Set-Cookie`를 다음 요청에 자동으로 싣는다. 한 VU가 2,000명을 차례로 로그인하니 앞 회원의 세션 쿠키가 다음 로그인에 실려 그 세션의 ID가 바뀌었다(`AuthController`의 `changeSessionId`). 같은 쿠키가 실린 로그인이 동시에 여럿 가면 세션 해시가 반쪽이 된다. 요청마다 빈 쿠키 통을 주고 세션은 `Cookie` 헤더로만 싣게 고쳤다(`params()`).
  2. **nginx 별칭.** k6가 `nginx`로 붙으면 기본 망 주소가 잡혀 nginx가 `X-Forwarded-For`를 믿지 않는다. perf-edge 망에만 있는 별칭 `nginx-edge`로 붙는다.
  3. **잠금 표본 간격.** `docker exec … sqlplus`가 한 번에 약 9초 걸려 1초 표본이 10초가 됐다. sqlplus 하나를 열어 두고 질의를 흘려 보내게 고쳤다(실측 약 1초 간격, 3분에 167~172개).
  4. **재현 대기.** `sleep(61)`만 두었을 때 재현 1이 3회 모두 성공 20·부족 9·횟수 제한 71로 기대(20·10·70)와 1건 어긋났다. Redis의 `point:rate:{repro1}`를 0.5초마다 떠 보니 준비 충전과 후원 100건의 간격이 59.4초라 충전 1건이 창에 남아 처리 대상이 29건이었다. 마지막 준비 충전에서 65초를 시계로 재게 고치고 3회 다시 쟀다. 앞 결과는 `docs/perf/issue-81/repro-wait61-*`에 그대로 둔다(방어가 아니라 측정 준비의 문제 — 차감·상한·같은 요청 판정은 그때도 기대대로였다).
  5. Git Bash가 `/nolog`·`/perf` 같은 컨테이너 경로를 윈도 경로로 바꿔 `MSYS_NO_PATHCONV=1`을 넣었다.
  6. k6 요약(`summary.json`)에 setup이 돌려준 세션 쿠키 2,000개(`setup_data`)가 들어갔다. 결과 파일을 커밋하므로 `handleSummary`에서 지우고, 이미 쓴 파일에서도 지웠다(측정 전용 스택의 세션이고 스택을 내리면 쓸 데가 없다).

## 측정 환경

| 항목 | 값 |
| --- | --- |
| 대상 커밋 | `66604dc`(앱 코드는 `origin/main` `3befb6b`와 같다 — 이 이슈는 앱 코드를 바꾸지 않는다). 측정 스크립트는 같은 이슈의 feat 커밋 |
| 구성 | 별도 compose 프로젝트 `live-streaming-perf`(`perf/compose.donation.yml`). api 2대(각 `cpus: 1.0`·512MB, Hikari 풀 기본 10, Tomcat 스레드 기본 200), Oracle `gvenzl/oracle-free:23.26.4-slim-faststart`(`cpus: 1.0`·2GB), Redis `redis:8.8.4-alpine`, nginx(`nginx:1.30.7-alpine` 기반, `cpus: 0.25`), MediaMTX + 데모 송출(채널 3) |
| 도구 | k6 `grafana/k6:2.1.0`(`sha256:65c920dc067d…`), 같은 호스트의 컨테이너. edge 대역에서 nginx로(부하), api-1·api-2 직접(재현) |
| 호스트 | 12코어, Docker 메모리 12.5GB. 측정 중 사용자 스택 `live-streaming`과 ott-* 컨테이너가 켜져 있었다(유휴). Codex #75 작업은 끝난 뒤 |
| 데이터 | 회원 2,003명(부하 2,000 + 재현 3) + 데모 스트리머·운영자, 채널 1, 방송 1. 측정마다 포인트 표·횟수 제한 키를 비우고 시작 |
| 원시 결과 | `docs/perf/issue-81/{smoke, repro-r1..3, repro-wait61-*, target-100-r1..3, target-500-r1..3, steps, steps-down}/` — `summary.json`(k6), `k6.log`, `stats.csv`(약 2초 `docker stats`), `locks.csv`(약 1초 `v$session`), `lock-event.csv`(앞뒤 `v$system_event`), `verify.txt`, `meta.txt` |

자원 지표는 `setup done` 시각(k6.log) 뒤 워밍업 30초를 빼고 측정 구간만 평균했다. CPU는 코어 하나 = 100%. 잠금 대기 수는 `enq: TX - row lock contention`으로 기다리는 세션 수(활성 세션 중), 누적 대기는 그 회차의 `v$system_event` 증가분(setup·워밍업 포함).

## 서버 2개 재현

사양 재현 기준 1·2·3을 api-1·api-2에 절반씩(요청 순번 짝·홀) 직접, `http.batch` 100건 동시. 3회 모두 k6 thresholds 통과(`k6 exit 0`), 회차마다 어긋난 계정 0.

| # | 상황 | 단위 재현(한 JVM, 방어 뒤) | 서버 2개(k6, 3회) |
| --- | --- | --- | --- |
| 1 | 한 회원 100포인트 후원 100건 동시 | #73: 보유 5,000 → 성공 50, 부족 50, 보유 0(횟수 제한 없이) | **B안** 보유 2,000 → 3회 모두 성공 20, `POINT_INSUFFICIENT` 10, `POINT_RATE_LIMITED` 70, 보유 0, 원장 후원 20줄, 원장 합 = 보유 |
| 2 | 보유 990,000에서 10,000 충전 10건 동시 | #72: 성공 1, `POINT_BALANCE_LIMIT` 9, 보유 1,000,000 | 3회 모두 성공 1, `POINT_BALANCE_LIMIT` 9, 보유 1,000,000, 원장 충전 11줄, 원장 합 = 보유 |
| 3 | 같은 키 후원 100건 동시(보유 5,000) | #74: 원장 1줄, 나머지 처리 중 또는 첫 결과 재생 | 3회 모두 원장 후원 1줄, 201의 `donationId` 1종, 나머지 `POINT_REQUEST_IN_PROGRESS`(201 39·53·56 / 409 61·47·44), 그 밖 0, 보유 4,900 |

## 후원 부하 측정

한 채널(3)에 회원 2,000명, 1건 100포인트, 차례로 돌림, 횟수 제한 켬, 워밍업 50/s 30초 뒤 3분. 합격 기준: p95 ≤ 300ms, 부족 외 실패 0, 어긋난 계정 0.

| 조합 | 회차 | 처리량(/s) | p50 | p95 | p99 | max | 응답 | 부족 외 실패 | 못 보낸 요청(dropped) | 어긋난 계정 | api-1 / api-2 | Oracle | nginx | k6 | 잠금 대기 세션(평균/최대, 활성 평균) | `enq: TX` 누적(건 / 초) | 판정 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 100/s | 1 | 100.0 | 14.4 | 51.6 | 141.1 | 659.8 | 201 18,001 | 0 | 0 | 0 / 2,001 | 24 / 25% | 38% | 3% | 10% | 0.1 / 14, 2.1 | 4,570 / 25.5 | ✅ |
| 100/s | 2 | 100.0 | 14.1 | 43.7 | 133.1 | 394.2 | 201 18,001 | 0 | 0 | 0 / 2,001 | 24 / 24% | 37% | 3% | 10% | 0.0 / 5, 1.9 | 3,818 / 13.4 | ✅ |
| 100/s | 3 | 100.0 | 15.1 | 117.0 | 436.1 | 1,649.9 | 201 18,001 | 0 | 0 | 0 / 2,001 | 24 / 24% | 41% | 3% | 10% | 0.4 / 17, 2.9 | 12,441 / 62.4 | ✅ |
| **100/s 중앙값** | | 100.0 | 14.4 | **51.6** | 141.1 | | | 0 | 0 | 0 | | | | | | | **합격** |
| 500/s | 1 | 151.8 | 6,432 | 8,518 | 10,089 | 13,534 | 201 27,319 | 0 | 62,682 | 0 / 2,001 | 49 / 50% | 100% | 5% | 19% | 15.0 / 18, 19.3 | 409,735 / 2,779 | ❌ |
| 500/s | 2 | 146.9 | 6,654 | 8,594 | 9,193 | 12,007 | 201 26,438 | 0 | 63,563 | 0 / 2,001 | 44 / 45% | 91% | 4% | 19% | 13.0 / 19, 19.5 | 365,166 / 2,360 | ❌ |
| 500/s | 3 | 157.8 | 6,244 | 8,020 | 9,205 | 12,458 | 201 28,413 | 0 | 61,587 | 0 / 2,001 | 48 / 49% | 99% | 5% | 22% | 14.4 / 18, 19.2 | 427,254 / 2,703 | ❌ |
| **500/s 중앙값** | | 151.8 | 6,432 | **8,518** | 9,205 | | | 0 | 약 6.3만 | 0 | | | | | | | **불합격** |

(지연은 ms. 응답 종류는 `donation_responses{outcome}` — 3분 동안 201 말고는 없었다. 500/s에서 k6는 VU 1,000개가 모두 응답을 기다려 목표의 약 30%만 보냈다.)

스모크(같은 조건 100/s, 스택을 띄운 직후 첫 측정, 판정에 쓰지 않음): p95 1,032ms, dropped 261, 잠금 대기 평균 1.8. 워밍업 30초로는 막 뜬 JVM·Oracle을 데우기에 모자랐다 — 이후 회차는 앞 회차가 데운 상태다.

## 인기 채널 한계

같은 조건(회원 2,000명, 횟수 제한 켬, 회원 차례로)에서 단계당 60초. 판정하지 않고 기록한다.

| 초당 목표 | 처리량(/s) | p50 | p95 | p99 | max | dropped | api-1 / api-2 | Oracle | 잠금 대기 세션(평균/최대, 활성) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 100 (target 3회 중앙값) | 100.0 | 14.4 | 51.6 | 141.1 | — | 0 | 24 / 25% | 38% | 0.1 / 14, 2.1 |
| 120 | 120.0 | 11.0 | 27.4 | 131.1 | 190.8 | 0 | 31 / 31% | 51% | 0.4 / 16, 2.0 |
| 140 | 140.0 | 11.4 | **138.2** | 342.5 | 656.0 | 0 | 35 / 35% | 59% | 1.9 / 19, 3.9 |
| 160 | 115.6 | 2,472 | **3,993** | 4,604 | 6,560 | 2,665 | 33 / 34% | 99% | 14.9 / 19, 18.9 |
| 180 | 175.3 | 1,388 | 2,072 | 2,605 | 3,743 | 283 | 45 / 47% | 95% | 14.5 / 18, 18.8 |
| 200 | 170.9 | 2,203 | **4,163** | 4,577 | 6,015 | 1,744 | 44 / 50% | 100% | 16.9 / 19, 19.3 |
| 300 | 179.1 | 2,274 | 6,107 | 6,523 | 7,896 | 7,257 | 45 / 47% | 95% | 15.1 / 19, 19.3 |
| 400 | 178.8 | 4,159 | 6,702 | 7,374 | 8,986 | 13,273 | 44 / 44% | 91% | 13.6 / 18, 19.0 |
| 500 | 177.3 | 5,964 | 7,216 | 7,608 | 9,536 | 19,364 | 47 / 49% | 99% | 17.0 / 19, 19.5 |
| 600 | 183.4 | 6,509 | 8,693 | 9,494 | 10,622 | 24,998 | 45 / 48% | 100% | 17.2 / 19, 19.6 |
| 700 | 186.8 | 7,511 | 9,971 | 12,075 | 13,133 | 30,794 | 47 / 49% | 101% | 16.7 / 18, 19.6 |
| 800 | 169.4 | 9,711 | 14,085 | 16,585 | 18,180 | 37,838 | 46 / 48% | 98% | 15.1 / 19, 19.5 |
| 900 | 173.5 | 10,203 | 15,914 | 18,413 | 19,885 | 43,592 | 47 / 45% | 93% | 13.9 / 19, 18.5 |

(500~900은 `steps`, 200~400은 결정 5대로 내려가 잰 `steps-down`, 120~180은 사용자 승인으로 더 좁혀 잰 `steps-fine`(`enq: TX` 누적 272,902건 / 1,826초). 모든 단계 응답은 201뿐, 어긋난 계정 0.)

**포화 지점:** 처리량이 초당 약 150~185건에서 더 늘지 않고 지연만 늘어난다. **인기 채널 한계(p95 300ms를 넘는 지점)는 초당 140(p95 138ms, 잠금 대기 평균 1.9세션)과 160(p95 3.99초, 처리량 115.6/s, Oracle CPU 99%, 잠금 대기 14.9세션) 사이**다. 140에서 160으로 넘어가며 잠금 대기가 연결 풀(20)을 거의 다 채우고 지연이 수십 배로 뛴다. 180의 처리량이 160보다 높은 것은 160 단계에서 쌓인 줄이 풀린 몫이 섞였기 때문으로 추정한다(단계 사이에 쉬지 않는다. 확인하지 않았다).

## 원인과 다음 조치

- **병목: 인기 채널 `EARN` 행 하나의 잠금 + Oracle CPU 한도.** 포화 구간에서 Oracle CPU가 한도(`cpus: 1.0`)에 붙고(91~101%), api 두 대는 약 45~50%로 여유가 있다. 활성 세션 약 19개(= api 2대 × Hikari 10) 가운데 평균 13~17개가 `enq: TX - row lock contention`으로 기다린다. 모든 후원이 스트리머의 `EARN` 행 하나를 잠그므로 처리량이 "그 행을 잡고 커밋까지 걸리는 시간"으로 묶이고(초당 약 180건 = 한 건 약 5.5ms), 줄이 연결 풀을 다 차지해 나머지 요청은 연결을 기다린다. load-test 판정 표의 "DB CPU 높고 앱 CPU 낮음" + "락 대기"에 해당한다.
- 초당 100에서는 잠금 대기가 거의 없다(평균 0~0.4세션). 사양 기준 중 **100은 합격, 500은 불합격**이다.
- **다음 조치(PRD D4 다시 여는 조건 "측정에서 사양 기준을 넘으면 B"):** 대비책 B — `EARN`을 슬롯 16개로 나누고 후원마다 무작위 슬롯 하나에 더한다(적립 포인트 = 슬롯 합, 원장·요청 기록·API는 그대로) — 이슈를 열었다: **#97**. 같은 조건(Oracle CPU 1코어 포함)으로 다시 재서 이 표와 비교한다(한 번에 한 가지만: 풀·스레드·Oracle CPU는 그대로 둔다).
- 참고로 함께 볼 것(이번에 바꾸지 않는다): Hikari 풀 10·Tomcat 200 기본값과 연결 획득 대기 상한(ARCHITECTURE 12절 — 정해 둔 적이 없다), 로컬 Oracle `cpus: 1.0`. 배포 서버(2코어)에서 다시 잰다(PRD D4 Consequences).
