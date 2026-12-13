package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.common.error.BusinessException;
import com.livestream.member.LoginRequest;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import jakarta.servlet.http.Cookie;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

// 진짜 Oracle·Redis 컨테이너와 보안 필터·Spring Session 필터를 모두 거친다. 회원은 매번 새로 만든다.
// 동시성 테스트는 테스트 트랜잭션 없이 스레드마다 서비스를 불러 각자 커밋하게 한다(defect-repro)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ContextConfiguration(initializers = PointIntegrationTest.WithoutExternalFreeChargeSetting.class)
class PointIntegrationTest {

    // 기본값을 검사하는 컨텍스트에서 개발용 .env나 시스템 환경의 설정 하나만 제외한다.
    static class WithoutExternalFreeChargeSetting implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            var sources = context.getEnvironment().getPropertySources();
            for (var source : sources) {
                if (source instanceof MapPropertySource map && map.getSource().containsKey("APP_FREE_CHARGE_ENABLED")) {
                    var settings = new HashMap<>(map.getSource());
                    settings.remove("APP_FREE_CHARGE_ENABLED");
                    sources.replace(source.getName(), source instanceof SystemEnvironmentPropertySource
                            ? new SystemEnvironmentPropertySource(source.getName(), settings)
                            : new MapPropertySource(source.getName(), settings));
                }
            }
        }
    }

    private static final String ALLOWED_ORIGIN = "http://localhost:8000";
    private static final String PASSWORD = "abcd1234";
    private static final String SESSION_COOKIE = "SESSION";
    private static final String POINTS_PATH = "/api/me/points";
    private static final String CHARGE_PATH = "/api/me/points/charges";
    private static final String CHARGE_OPTIONS_PATH = "/api/me/points/charge-options";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MemberService memberService;

    @Autowired
    private PointService pointService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static String unique() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
    }

    // 로그인 시도는 IP별로도 센다. 테스트끼리 같은 Redis를 쓰므로 요청마다 다른 IP로 보낸다
    private static RequestPostProcessor randomIp() {
        String ip = "10." + ThreadLocalRandom.current().nextInt(256) + "." + ThreadLocalRandom.current().nextInt(256)
                + "." + ThreadLocalRandom.current().nextInt(1, 255);
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private record Member(long id, Cookie session) {
    }

    // 새로 가입하고 로그인한 회원
    private Member newMember() throws Exception {
        String email = "p" + unique() + "@example.com";
        long id = memberService.signUp(new SignUpRequest(email, PASSWORD, "포인" + unique())).id();
        Cookie session = mockMvc.perform(post("/api/auth/login")
                        .with(randomIp())
                        .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(SESSION_COOKIE);
        return new Member(id, session);
    }

    // 보유 포인트를 target까지 서비스 충전으로 채운다(원장 합이 처음부터 보유와 같게)
    private void chargeUpTo(long memberId, long target) {
        long left = target;
        while (left > 0) {
            long amount = Math.min(left, PointService.CHARGE_MAX);
            pointService.charge(memberId, amount);
            left -= amount;
        }
    }

    private ResultActions charge(MockMvc mvc, Cookie session, String amount) throws Exception {
        return mvc.perform(post(CHARGE_PATH)
                .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                .cookie(session)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":" + amount + "}"));
    }

    private long holdBalanceOf(long memberId) {
        return jdbcTemplate.queryForObject(
                "SELECT NVL(MAX(balance), 0) FROM point_account WHERE member_id = ? AND type = 'HOLD'",
                Long.class, memberId);
    }

    private long ledgerSumOf(long memberId) {
        return jdbcTemplate.queryForObject("""
                SELECT NVL(SUM(l.amount), 0) FROM point_ledger l
                JOIN point_account a ON a.id = l.account_id
                WHERE a.member_id = ? AND a.type = 'HOLD'""", Long.class, memberId);
    }

    private long ledgerLinesOf(long memberId) {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM point_ledger l
                JOIN point_account a ON a.id = l.account_id
                WHERE a.member_id = ? AND a.type = 'HOLD'""", Long.class, memberId);
    }

    // 결과 기록용. 성공은 "success", 실패는 오류 코드 또는 예외 이름으로 센다
    private Map<String, Integer> runAtOnce(int threads, IntConsumer task) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        Map<String, Integer> outcomes = new ConcurrentHashMap<>();
        try {
            for (int i = 0; i < threads; i++) {
                int index = i;
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        task.accept(index);
                        outcomes.merge("success", 1, Integer::sum);
                    } catch (BusinessException e) {
                        outcomes.merge(e.getCode().name(), 1, Integer::sum);
                    } catch (Exception e) {
                        outcomes.merge(e.getClass().getSimpleName(), 1, Integer::sum);
                    } finally {
                        done.countDown();
                    }
                });
            }
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("준비되지 않은 스레드가 있다");
            }
            start.countDown();
            if (!done.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("끝나지 않은 스레드가 있다");
            }
        } finally {
            pool.shutdownNow();
        }
        return outcomes;
    }

    // 사양 재현 기준 2: 보유 990,000에서 10,000 충전 10건을 동시에. 기록할 수치를 함께 남긴다
    private Map<String, Integer> raceTenChargesFrom990000(long memberId) throws InterruptedException {
        chargeUpTo(memberId, 990_000);
        long started = System.nanoTime();
        Map<String, Integer> outcomes = runAtOnce(10, i -> pointService.charge(memberId, 10_000));
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        System.out.printf("[defect-repro] charge race outcomes=%s balance=%d ledgerSum=%d ledgerLines=%d elapsedMs=%d%n",
                outcomes, holdBalanceOf(memberId), ledgerSumOf(memberId), ledgerLinesOf(memberId), elapsedMs);
        return outcomes;
    }

    @Nested
    @DisplayName("chargeOptions")
    class ChargeOptions {

        @Test
        @DisplayName("should return 200 with empty methods and freeCharge false when free charging is not configured")
        void showsDefaultOptions() throws Exception {
            Member member = newMember();

            mockMvc.perform(get(CHARGE_OPTIONS_PATH).cookie(member.session()))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"methods\":[],\"freeCharge\":false}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 401 when a visitor who is not logged in reads charge options")
        void rejectsAnonymousOptions() throws Exception {
            mockMvc.perform(get(CHARGE_OPTIONS_PATH)).andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @DisplayName("charge without free charging configured")
    class DisabledCharge {

        @Test
        @DisplayName("should return 404 FREE_CHARGE_DISABLED and leave points, ledger and request records unchanged when free charging is not configured")
        void rejectsChargeBeforeAnyWrite() throws Exception {
            Member member = newMember();

            charge(mockMvc, member.session(), "5000")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("FREE_CHARGE_DISABLED"));

            assertThat(holdBalanceOf(member.id())).isZero();
            assertThat(ledgerLinesOf(member.id())).isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM point_request WHERE member_id = ?", Long.class, member.id())).isZero();
        }
    }

    @Nested
    @TestPropertySource(properties = "app.charge.free-enabled=true")
    @DisplayName("PointIntegration")
    class Points {

        @Autowired
        private MockMvc enabledMockMvc;

        private ResultActions charge(Cookie session, String amount) throws Exception {
            return PointIntegrationTest.this.charge(enabledMockMvc, session, amount);
        }

        @Test
        @DisplayName("should return 201 and increase the balance by 5,000 when free charging is enabled")
        void chargesFiveThousandWhenEnabled() throws Exception {
            Member member = newMember();

            charge(member.session(), "5000")
                    .andExpect(status().isCreated())
                    .andExpect(content().json("{\"amount\":5000,\"balance\":5000}", JsonCompareMode.STRICT));

            assertThat(holdBalanceOf(member.id())).isEqualTo(5_000);
        }

        @Test
        @DisplayName("should return 201 with amount 1000 and balance 1000 when a member with 0 points charges 1,000")
        void chargesFirstThousand() throws Exception {
            Member member = newMember();

            charge(member.session(), "1000")
                    .andExpect(status().isCreated())
                    .andExpect(content().json("{\"amount\":1000,\"balance\":1000}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should write one CHARGE ledger line of +1,000 with balance_after 1,000 when a member with 0 points charges 1,000")
        void writesChargeLedgerLine() throws Exception {
            Member member = newMember();

            charge(member.session(), "1000").andExpect(status().isCreated());

            Map<String, Object> line = jdbcTemplate.queryForMap("""
                    SELECT l.kind, l.amount, l.balance_after FROM point_ledger l
                    JOIN point_account a ON a.id = l.account_id
                    WHERE a.member_id = ? AND a.type = 'HOLD'""", member.id());
            assertThat(line).containsEntry("KIND", "CHARGE")
                    .hasEntrySatisfying("AMOUNT", v -> assertThat(((Number) v).longValue()).isEqualTo(1_000L))
                    .hasEntrySatisfying("BALANCE_AFTER", v -> assertThat(((Number) v).longValue()).isEqualTo(1_000L));
        }

        @Test
        @DisplayName("should return the charged balance when a member reads their points after charging")
        void readsChargedBalance() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 12_000);

            mockMvc.perform(get(POINTS_PATH).cookie(member.session()))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"balance\":12000}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return balance 0 when a member with no point account reads their points")
        void readsZeroWithoutAccount() throws Exception {
            Member member = newMember();

            mockMvc.perform(get(POINTS_PATH).cookie(member.session()))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"balance\":0}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 201 when a member charges 100,000")
        void chargesMaximumAtOnce() throws Exception {
            Member member = newMember();

            charge(member.session(), "100000").andExpect(status().isCreated());
        }

        @Test
        @DisplayName("should make the balance exactly 1,000,000 when a member with 995,000 charges 5,000")
        void reachesLimitExactly() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 995_000);

            charge(member.session(), "5000").andExpect(status().isCreated());

            assertThat(holdBalanceOf(member.id())).isEqualTo(1_000_000L);
        }

        @Test
        @DisplayName("should succeed exactly once and reject the other 9 with POINT_BALANCE_LIMIT when a member with 990,000 sends ten 10,000 charges at the same time")
        void raceSucceedsOnce() throws Exception {
            Member member = newMember();

            Map<String, Integer> outcomes = raceTenChargesFrom990000(member.id());

            assertThat(outcomes).isEqualTo(Map.of("success", 1, "POINT_BALANCE_LIMIT", 9));
        }

        @Test
        @DisplayName("should end at 1,000,000 with the ledger sum equal to the balance when a member with 990,000 sends ten 10,000 charges at the same time")
        void raceKeepsLedgerAndLimit() throws Exception {
            Member member = newMember();

            raceTenChargesFrom990000(member.id());

            assertThat(new long[] {holdBalanceOf(member.id()), ledgerSumOf(member.id())})
                    .containsExactly(1_000_000L, 1_000_000L);
        }

        @Test
        @DisplayName("should charge every request when a member with no point account sends five 1,000 charges at the same time")
        void firstChargesRace() throws Exception {
            Member member = newMember();

            Map<String, Integer> outcomes = runAtOnce(5, i -> pointService.charge(member.id(), 1_000));

            assertThat(outcomes).isEqualTo(Map.of("success", 5));
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT and keep the balance and ledger when a member charges 999")
        void rejectsBelowMinimum() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 3_000);

            charge(member.session(), "999")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

            assertThat(new long[] {holdBalanceOf(member.id()), ledgerLinesOf(member.id())}).containsExactly(3_000L, 1L);
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT and keep the balance and ledger when a member charges 1,500")
        void rejectsNonUnit() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 3_000);

            charge(member.session(), "1500")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

            assertThat(new long[] {holdBalanceOf(member.id()), ledgerLinesOf(member.id())}).containsExactly(3_000L, 1L);
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT and keep the balance and ledger when a member charges 100,001")
        void rejectsAboveMaximum() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 3_000);

            charge(member.session(), "100001")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

            assertThat(new long[] {holdBalanceOf(member.id()), ledgerLinesOf(member.id())}).containsExactly(3_000L, 1L);
        }

        @Test
        @DisplayName("should return 409 POINT_BALANCE_LIMIT and keep 995,000 when a member with 995,000 charges 10,000")
        void rejectsOverLimit() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 995_000);

            charge(member.session(), "10000")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POINT_BALANCE_LIMIT"));

            assertThat(holdBalanceOf(member.id())).isEqualTo(995_000L);
        }

        @Test
        @DisplayName("should return 401 when a visitor who is not logged in reads points")
        void rejectsAnonymousRead() throws Exception {
            mockMvc.perform(get(POINTS_PATH)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("should return 401 when a visitor who is not logged in charges points")
        void rejectsAnonymousCharge() throws Exception {
            mockMvc.perform(post(CHARGE_PATH)
                            .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":1000}"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("should reject an SQL update that sets a HOLD balance to 1,000,001")
        void checkRejectsOverLimit() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 1_000);

            assertThatThrownBy(() -> jdbcTemplate.update(
                    "UPDATE point_account SET balance = 1000001 WHERE member_id = ? AND type = 'HOLD'", member.id()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("CK_POINT_ACCOUNT_HOLD_MAX");
        }

        @Test
        @DisplayName("should reject an SQL update that sets a HOLD balance to -1")
        void checkRejectsNegative() throws Exception {
            Member member = newMember();
            chargeUpTo(member.id(), 1_000);

            assertThatThrownBy(() -> jdbcTemplate.update(
                    "UPDATE point_account SET balance = -1 WHERE member_id = ? AND type = 'HOLD'", member.id()))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("CK_POINT_ACCOUNT_BALANCE_MIN");
        }
    }
}
