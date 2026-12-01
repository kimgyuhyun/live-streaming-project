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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-02). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

측정 스택은 이미 내려가 있어 k6·compose를 다시 돌리지 않았다. 판정은 이 문서의 기록, `docs/perf/issue-81/` 원시 결과(summary.json·k6.log·stats.csv·locks.csv·lock-event.csv·verify.txt·repro-check.txt·meta.txt), `perf/` 스크립트, `DonationPerfSqlTest` 실행·변이 검사로 했다. 측정 절의 수치는 원시 결과에서 다시 뽑아 대조했다(아래 명령 목록).

### AC 1 — Given compose의 Spring 2개, When 사양 재현 기준 1·2·3을 k6로 두 서버에 나눠 보내면, Then 결과가 방어 뒤 기대와 같고 단위 재현 표 옆에 기록된다

✅ 충족 (확인 방법: 측정 기록)
- 근거 절: `## 서버 2개 재현` (issue-81.md:191-199). 단위 재현(#72·#73·#74) 열과 서버 2개 열이 한 표에 나란히 있다.
- 나눠 보냄: `perf/donation-repro.js:41` `server(j) = SPRINGS[j % 2]`, `SPRINGS = ['http://api-1:8080','http://api-2:8080']`(`perf/donation-common.js:8`). `batch: 100, batchPerHost: 100`(donation-repro.js:23-24)으로 100건 동시.
- 기대값은 측정 전에 thresholds로 박혀 있다(donation-repro.js:25-39). `repro-r1..3/summary.json`에서 모든 threshold `ok`, `meta.txt` 3회 모두 `k6 exit 0`:
  - 재현 1: 201=20, `POINT_INSUFFICIENT`=10, `POINT_RATE_LIMITED`=70, 보유 0 (3회 동일)
  - 재현 2: 201=1, `POINT_BALANCE_LIMIT`=9, 보유 1,000,000 (3회 동일)
  - 재현 3: `repro3_distinct_donations`=1, other=0, 보유 4,900. 201 39·53·56 / 409 61·47·44 — 표 값과 일치
- `repro-check.txt` 3회: repro1 후원 20줄·보유=원장 합 0, repro2 충전 11줄·1,000,000, repro3 후원 1줄·4,900. `verify.txt` 3회 accounts 4 / mismatched 0.
- 재현 1의 기대가 사양(보유 5,000 → 50/50)이 아니라 B안(보유 2,000 → 20/10/70)인 것은 `측정 전에 정한 것` 결정 7의 사용자 승인 사항이다. 횟수 제한(1분 30회) 때문에 사양 숫자로는 부족이 생기지 않는다는 이유가 성립한다.
- 참고: 처음 3회(`repro-wait61-r1..3`)는 재현 1이 20/9/71로 1건 어긋났고, Green 기록 4번에 원인(준비 충전이 1분 창에 남음, Redis 59.4초 간격 확인)과 대기 수정이 남아 있으며 앞 결과도 보존돼 있다. 방어가 아니라 준비 시각 문제라는 설명이 원시 결과와 맞는다(차감·상한·같은 요청 판정은 그때도 기대대로라는 기록).

### AC 2 — Given 회원 2,000명, 한 채널, When 초당 100·500건으로 각각 3분 후원하면, Then 조합마다 p50·p95·p99, 응답 종류별 수, Spring·Oracle CPU, 행 잠금 대기가 기록되고 합격 기준과 비교된다

✅ 충족 (확인 방법: 측정 기록)
- 근거 절: `## 후원 부하 측정` (issue-81.md:201-218). 조합(100·500) × 3회 행에 p50·p95·p99·max, 응답 종류, 부족 외 실패, dropped, 어긋난 계정, api-1/api-2·Oracle·nginx·k6 CPU, 잠금 대기 세션, `enq: TX` 누적, 판정이 모두 있다.
- 합격 기준은 측정 전에 박혀 있다: `perf/donation-load.js:68-73` `p(95)<=300`(AC의 "300ms 이하"와 경계가 같다 — `<`가 아니라 `<=`), `unexpected_failures count==0`, `dropped_iterations count==0`(유효 조건). `unexpected_failures`는 201·`POINT_INSUFFICIENT` 외 모든 응답을 센다(donation-load.js:117).
- 원시 결과 대조: `target-100-r1..3/summary.json` p95 51.6·43.7·117.0, 모든 threshold ok, 201 18,001 = `http_reqs{scenario:target}` 18,001. `target-500-r1..3` p95 8,518·8,594·8,020 FAIL, dropped 62,682·63,563·61,587 FAIL, unexpected 0, 201 = http_reqs. 표와 일치.
- 자원 지표 재계산(setup done + 30초 ~ +210초 구간 평균): target-100-r1 api 24/25%·Oracle 38%·k6 10%·잠금 0.1/14·활성 2.1, `lock-event.csv` 차 4,570건 / 25.47초. target-500-r1 api 49/50%·Oracle 100%·잠금 15.0/18·활성 19.3. 표와 일치.
- 참고(판정을 바꾸지 않음): 500/s는 k6가 VU 1,000개로 목표의 약 30%만 보내 측정 유효 조건(dropped 0)을 못 채웠다. 표 아래 주석에 적혀 있다. 보낸 요청만으로도 p95가 기준의 27배라 "불합격" 결론은 바뀌지 않지만, 500/s의 "부족 외 실패 0"은 실제로 보낸 약 2.7만 건에 대한 값이다.

### AC 3 — Given 각 측정 뒤, Then 계정별 잔액 = 원장 합을 SQL로 확인한 결과가 남는다(어긋난 계정 0)

✅ 충족 (확인 방법: 테스트 + 측정 기록)
- SQL: `perf/donation-verify.sql:4-9`. `PointMapper.xml:124-131` `findLedgerMismatches`와 같은 식(LEFT JOIN + `NVL(SUM(l.amount),0)` + `balance <>`)을 전체 계정에 센다.
- 테스트(`backend/src/test/java/com/livestream/donation/DonationPerfSqlTest.java`), 기준 실행 9개 통과(Verify 7, Reset 2):
  - `should count zero mismatched accounts when every balance equals its ledger sum` (:118) — 원장 여러 줄(100+200) 합까지
  - `should report how many accounts it checked` (:131) — accounts 3
  - `should count a balance that is off by one point from its ledger sum as mismatched` (:143) — 5,001 vs 5,000
  - `should count an account with a nonzero balance and no ledger lines as mismatched` (:152)
  - `should not count an account with a zero balance and no ledger lines` (:161) — (1, 0) 전체 비교
  - `should count a hold account whose balance differs from its ledger sum` (:170), `should count an earned account whose balance differs from its ledger sum` (:181) — 맞는 계정을 옆에 두고 정확히 1
  - reset: `should leave no donations, ledger lines, point requests or point accounts` (:216), `should keep members, channels and broadcasts` (:227)
- 변이 검사(지정된 AC 3, 대상 `perf/donation-verify.sql`) — 4개 변이 모두 테스트가 잡았다:

  | 변이 | 실패한 테스트 |
  | --- | --- |
  | M1 `balance <> ledger_sum` → `balance < ledger_sum` | off-by-one(5,001>5,000), nonzero balance without ledger (2개) |
  | M2 `LEFT JOIN` → `JOIN` | zero balance without ledger(accounts 0), nonzero balance without ledger (2개) |
  | M3 `NVL(SUM(l.amount),0)` → `SUM(l.amount)` | nonzero balance without ledger (1개) |
  | M4 `WHERE a.type = 'HOLD'` 추가 | earned mismatch, report accounts checked (2개) |

  변이마다 `cleanTest`로 다시 돌렸고, 끝난 뒤 원본으로 되돌려 `git status --short`가 비어 있음을 확인했다.
- 측정 기록: `verify.txt`가 모든 회차에 있고 모두 mismatched 0 — repro-r1..3(accounts 4), target-100-r1..3·target-500-r1..3·steps·steps-down·steps-fine(accounts 2,001). `perf/donation-run.sh`가 k6 뒤에 항상 verify SQL을 돌린다(`set +e`로 k6 실패와 무관하게, run.sh 4단계). 측정 표의 "어긋난 계정" 칸과 일치.
- 뺀 경계("어긋남 여럿")의 이유는 성립한다 — 셈이 `SUM(CASE…)`라 개수에 따라 분기하지 않고, 0과 1은 각각 확인된다.

### AC 4 — Given 같은 조건, When 초당 건수를 500부터 올리면, Then p95가 300ms를 넘는 지점(인기 채널 한계)이 기록된다

✅ 충족 (확인 방법: 측정 기록)
- 근거 절: `## 인기 채널 한계` (issue-81.md:220-242). 500부터 900까지 올린 `steps`(모든 단계에서 이미 p95 7.2~15.9초), 결정 5대로 내려간 `steps-down`(200·300·400, 모두 초과), 사용자 추가 승인 `steps-fine`(120·140·160·180).
- 원시 결과 대조: `steps-fine/k6.log` s140 p95 138.2 dropped 0, s160 p95 3,993.0 dropped 2,665 — 표와 일치. "한계는 초당 140과 160 사이"로 기록되어 있고 포화(처리량 약 150~185/s에서 멈춤)·Oracle CPU·잠금 대기도 단계마다 있다. 모든 단계 응답 201뿐, verify mismatched 0.
- 경계: AC가 요구하는 것은 "넘는 지점"의 기록이다. 넘지 않는 마지막 단계(140)와 넘는 첫 단계(160)를 모두 기록해 지점을 양쪽에서 끼웠다. 해상도는 20/s, 1회 측정(결정 5의 반복 횟수)이라는 점과 단계 사이에 쉬지 않아 180 처리량이 160보다 높은 점은 문서에 "확인하지 않았다"로 적혀 있다.

### AC 5 — Given 측정, Then 시나리오·도구 버전·대상 커밋·원시 결과가 `perf/`에 남고, 기준을 넘으면 원인과 다음 조치(PRD D4 대비책 B 이슈 열기)를 적는다

✅ 충족 (확인 방법: 측정 기록)
- 스크립트: `perf/donation-{common,load,prepare,repro}.js`, `donation-{run,sql}.sh`, `donation-{verify,reset,repro-check}.sql`, `compose.donation.yml`, `sample-{stats,locks}.sh` 존재.
- 원시 결과: `docs/perf/issue-81/` 17개 디렉터리(smoke·repro·repro-wait61·target·steps 계열), 각 디렉터리에 summary.json·k6.log·stats.csv·locks.csv·lock-event.csv·verify.txt·meta.txt. 위치가 `perf/`가 아니라 `docs/perf/`인 것은 측정 전 승인된 결정 3(#29·#31 관례, k6 컨테이너가 `./docs/perf`를 `/out`으로 연결)이다.
- 도구 버전: `## 측정 환경`(issue-81.md:178-189) k6 `grafana/k6:2.1.0`(compose.perf.yml:20에 고정), Oracle·Redis·nginx 이미지 태그(compose.yml:40·60과 일치). 대상 커밋: 각 `meta.txt`에 `66604dcf…`, 문서에 앱 코드가 `origin/main` `3befb6b`와 같다는 설명. 데이터 규모·켜져 있던 다른 컨테이너도 있다.
- 원인과 다음 조치: `## 원인과 다음 조치`(issue-81.md:244-249) — 병목(EARN 행 잠금 + Oracle CPU 한도, load-test 판정 표 해당 칸), 100 합격·500 불합격, D4 대비책 B 이슈 **#97**. `gh issue view 97` → "인기 채널 적립을 슬롯 16개로 나눠 행 잠금 줄을 없앤다(PRD D4 대비책 B)", OPEN.

### 요약

```
AC 5개 중 — ✅ 5 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

가짜 테스트 없음. `DonationPerfSqlTest` 9개는 모두 구체 값을 단언하고(`isZero`, `isEqualTo(1)`, `isEqualTo(new VerifyResult(1, 0))`, `containsOnly(0L)`), 변이 4개를 모두 잡았다.

- (선택) `meta.txt`의 `commit 66604dc`는 측정 스크립트가 들어 있지 않은 커밋이다(`git ls-tree 66604dc perf/`에 donation-load.js·donation-repro.js·donation-run.sh 등이 없고 verify.sql은 stub). 측정은 커밋 전 작업 트리로 돌았다. 앱 코드 기준으로는 맞고 문서도 "측정 스크립트는 같은 이슈의 feat 커밋"이라고 밝혔지만, 원시 결과만 보고 재현하려는 사람에게는 스크립트 커밋(`5595791`)을 측정 환경 표에 같이 적어 두면 분명해진다. Green 기록 6번(handleSummary 수정)처럼 측정 뒤 바뀐 스크립트 부분이 요약 출력뿐이라는 것도 그 줄에 같이 적을 수 있다.
- (선택) 500/s 행은 측정 유효 조건(dropped 0)을 못 채운 측정이다. 결론(불합격)은 바뀌지 않지만, 표 주석 외에 판정 칸이나 요약에 "목표 속도의 약 30%만 보냄 — 유효 조건 미달"을 한 번 더 적으면 "부족 외 실패 0"이 500/s 전량에 대한 값으로 읽히지 않는다.

### 실행한 명령 목록

1. `cat .claude/harness.json; gh issue view 81; ls docs/perf/issue-81 perf; wc -l docs/result/scenarios/issue-81.md` → 설정 확인(scenariosDir=docs/result/scenarios), AC 5개, 원시 결과 17개 디렉터리, perf 스크립트 15개
2. Read `docs/result/scenarios/issue-81.md` → AC 대조표·측정 절 확인
3. `ls` 각 결과 디렉터리 + `cat */verify.txt`(repro-r*, target-*, steps*) → 모든 회차 mismatched 0 (repro accounts 4, 나머지 2,001)
4. `cat repro-r{1,2,3}/repro-check.txt meta.txt k6.log 끝`, `cat perf/donation-repro.js` → 원장 줄 수·보유, k6 exit 0, thresholds 기대값·짝홀 분배 확인
5. `node`로 repro·target 9개 `summary.json`의 threshold·값 추출 → 재현 기대값 전부 ok, 100/s 전부 ok, 500/s p95·dropped FAIL, 수치가 표와 일치
6. `cat perf/donation-load.js perf/donation-common.js`, target-100-r1 raw 파일 머리, `grep "setup done"` → 기준식·`unexpected_failures` 정의, lock-event 차 4,570/25.47초
7. `node`로 target-100-r1·target-500-r1의 stats.csv·locks.csv 측정 구간 평균 재계산 → CPU·잠금 대기가 표와 일치
8. `cat steps*/smoke meta.txt + k6.log 요약` → 단계별 p95(140=138.2, 160=3,993.0) 등 표와 일치
9. Grep `단위 재현|재현 기준` in docs → 사양 재현 기준 표(spec-fixed.md:268) 확인
10. `sed spec-fixed.md 260-300; grep 성능; grep D4 prd/donation.md; gh issue view 97` → 사양 기대·성능 기준·D4 대비책 B, #97 OPEN
11. `cat perf/donation-run.sh perf/compose.donation.yml; grep k6 meta; git log -- perf docs/perf/issue-81` → 회차마다 verify 실행 흐름, meta에 k6 버전 없음(문서·compose에 있음)
12. `grep image compose.perf.yml compose.yml; cat perf/donation-verify.sql perf/donation-reset.sql` → k6 2.1.0 고정, SQL 본문
13. `grep -A12 findLedgerMismatches PointMapper.xml; cat -n DonationPerfSqlTest.java` → 같은 식 확인, 테스트 본문 확인
14. `./gradlew test --tests "DonationPerfSqlTest*"` (기준) → BUILD SUCCESSFUL, Verify 7·Reset 2 통과
15. 변이 스크립트 준비(원본을 scratchpad에 백업)
16. 변이 M1~M4 각각 `./gradlew cleanTest test --tests "DonationPerfSqlTest*"` → 4개 모두 실패 1~2개로 잡힘, 매번 원본 복구
17. `git status --short; git ls-tree 66604dc perf/; git diff --stat 66604dc 5595791 -- perf backend/src/main` → 작업 트리 깨끗, 66604dc에 측정 스크립트 없음·verify.sql stub, 앱 코드 차이 없음

---

## Refactor

리팩토링 대상 없음. 이 이슈가 바꾼 파일 중 `srcGlobs`(`backend/src/main`, `frontend/src`)에 드는 것이 없다(`git diff origin/main...HEAD --name-only` — 테스트 1개, `perf/` 스크립트·SQL, 문서, 원시 결과, `.env.example`). 앱 코드를 바꾸지 않는 측정 이슈다.

---

## 보안 점검

- 타입: `./gradlew compileJava compileTestJava` 통과, `npx tsc -b` 통과
- 의존성: `npm audit` 0건. 새 의존성 없음(k6는 이미 쓰던 `grafana/k6:2.1.0` 이미지)
- 비밀값: `srcGlobs`·`perf/`·`docs/perf/issue-81/`에 비밀번호·키 패턴 없음. `.env`는 커밋 대상이 아니다(브랜치 diff에 없음)

### 🔴 즉시 수정

없음

### 🟡 권장 수정

| 파일·줄 | 문제 | 왜 이 분류 | 어떻게 |
| --- | --- | --- | --- |
| `perf/donation-reset.sql` 전체 | 포인트 표 네 개를 조건 없이 모두 지운다. 실행기(`perf/donation-sql.sh`)가 프로젝트를 `live-streaming-perf`로 고정해 막지만, 파일을 다른 DB(사용자 개발 DB 등)에 직접 돌리면 원장이 사라진다 | 운영 코드 경로가 아니고 실행 경로가 하나뿐이라 지금 위험은 낮다. 그러나 되돌릴 수 없는 삭제다 | 대비책 B(#97) 재측정 때 실행기에 "회원 중 `@perf.local`이 2,000명 이상일 때만 지운다" 같은 확인을 넣는 것을 검토 |
| `AuthController.login`(관찰, 이 이슈에서 바꾸지 않음) | 이미 로그인한 세션 쿠키를 실은 로그인 요청이 **동시에** 여럿 오면 `changeSessionId`가 겹쳐 Redis 세션 해시가 반쪽(`creationTime` 없음)이 되고, 그 세션으로 오는 요청이 500(`IllegalStateException: creationTime key must not be null`)이 된다. 첫 스모크에서 k6 쿠키 통 때문에 실제로 났다(Green 기록 1) | 자기 세션만 깨지고(다른 회원 영향 없음) 브라우저에서는 같은 쿠키로 동시 로그인이 드물다. 그래도 401이 아니라 500이 나간다 | 깨진 세션을 읽을 때 500 대신 세션 없음으로 다루는지(Spring Session 설정·필터) 따로 이슈로 확인. 재현: 같은 `SESSION` 쿠키를 실은 로그인 20건을 동시에 보낸 뒤 그 쿠키로 아무 API |

### ⚪ 무시 가능

| 파일·줄 | 내용 | 이유 |
| --- | --- | --- |
| `.env.example` `PERF_PASSWORD=change-me1` | 값이 있는 예시 | 기존 항목(`DEMO_PASSWORD=change-me1` 등)과 같은 자리표시 값. 실제 값은 `.env`(git 제외)에만 |
| `perf/donation-common.js` `SESSION=` | 비밀값 패턴 검색에 걸림 | 쿠키 이름을 붙이는 템플릿 문자열이다. 값이 아니다 |
| `docs/perf/issue-81/*/summary.json` | 측정 회원 이메일(`repro1@perf.local` 등) | 측정용 가짜 계정. 세션 쿠키(`setup_data`)는 지웠다(Green 기록 6) |
| `perf/compose.donation.yml` `APP_ALLOWED_ORIGINS`에 `localhost:18000` | 허용 출처 추가 | 측정 전용 덮어쓰기 파일에만 있다. 운영·개발 compose는 그대로 |
| `perf/donation-sql.sh` | DB 비밀번호를 다룸 | 명령 인자가 아니라 표준 입력으로 sqlplus에 넘긴다(프로세스 목록에 남지 않는다). k6에도 컨테이너 환경변수로만 넘긴다 |
| 측정용 Oracle 볼륨 `live-streaming-perf_oracle-data` | 스택을 내린 뒤에도 남음 | `-v`를 쓰지 않는 규칙. 측정 회원·포인트 데이터뿐이다. 필요 없으면 사용자가 지운다 |
