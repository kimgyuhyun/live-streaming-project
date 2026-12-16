package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.LiveStreamingApplication;
import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.oracle.OracleContainer;

@SpringBootTest(properties = {
        "PORTONE_API_SECRET=unit-test-secret",
        "PORTONE_STORE_ID=store-test",
        "PORTONE_KAKAOPAY_CHANNEL_KEY=channel-key-test",
        "PORTONE_WEBHOOK_SECRET=whsec_dW5pdC10ZXN0LXdlYmhvb2s=",
        "APP_FREE_CHARGE_ENABLED=true",
        "spring.datasource.hikari.minimum-idle=2"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, PointPaymentIntegrationTest.FakeGatewayConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PointPaymentIntegrationTest {

    private static final String PAYMENT_PATH = "/api/me/points/payments";
    private static final String ORIGIN = "http://localhost:8000";
    private static final String PASSWORD = "abcd1234";
    private static final Instant GATEWAY_TIME = Instant.parse("2026-12-13T01:00:00.123456780Z");
    private static final AtomicLong gatewaySequence = new AtomicLong();

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SqlSessionFactory sqlSessions;
    @Autowired private HikariDataSource dataSource;
    @Autowired private MemberService members;
    @Autowired private PointService points;
    @Autowired private PaymentService paymentService;
    @Autowired private ChargePaymentMapper paymentMapper;
    @Autowired private ChargePaymentRechecker rechecker;
    @MockitoSpyBean private PaymentSettlement settlement;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private ChannelMapper channels;
    @Autowired private FakeGateway gateway;
    @Autowired private OracleContainer oracle;
    @Autowired @Qualifier("redisContainer") private GenericContainer<?> redis;

    private Member owner;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        owner = member(mvc);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeGatewayConfiguration {
        @Bean
        @Primary
        FakeGateway fakePaymentGateway() {
            return new FakeGateway();
        }
    }

    static class FakeGateway implements PaymentGateway {
        record Registration(String paymentId, long amount, boolean insideTransaction) {}
        record Cancellation(String paymentId, Long currentCancellableAmount) {}
        record PausedLookup(String paymentId, CountDownLatch capturedLookup, CountDownLatch release) {
            PausedLookup(String paymentId) {
                this(paymentId, new CountDownLatch(1), new CountDownLatch(1));
            }
        }

        final Queue<Registration> registrations = new ConcurrentLinkedQueue<>();
        final Queue<String> lookups = new ConcurrentLinkedQueue<>();
        final Queue<Cancellation> cancellations = new ConcurrentLinkedQueue<>();
        final Map<String, GatewayPayment> payments = new ConcurrentHashMap<>();
        final AtomicBoolean failRegistration = new AtomicBoolean();
        final AtomicBoolean failLookup = new AtomicBoolean();
        final AtomicReference<PausedLookup> nextLookup = new AtomicReference<>();
        Set<String> unavailable = Set.of();
        Consumer<String> onLookup = id -> {};
        PaymentCancellationResult cancellationResult = PaymentCancellationResult.UNKNOWN;
        Consumer<String> onCancel = id -> {};

        public PaymentCancellationResult cancelPayment(String paymentId, Long currentCancellableAmount) {
            cancellations.add(new Cancellation(paymentId, currentCancellableAmount));
            onCancel.accept(paymentId);
            return cancellationResult;
        }

        @Override
        public void preRegister(String paymentId, long amount) {
            registrations.add(new Registration(paymentId, amount,
                    TransactionSynchronizationManager.isActualTransactionActive()));
            if (failRegistration.getAndSet(false)) {
                throw new PaymentGatewayException("test pre-registration timed out");
            }
        }

        @Override
        public Optional<GatewayPayment> findPayment(String paymentId) {
            lookups.add(paymentId);
            if (failLookup.getAndSet(false)) {
                throw new PaymentGatewayException("test lookup timed out");
            }
            GatewayPayment snapshot = payments.get(paymentId);
            // 정해 둔 결제의 조회만 멈춘다. 재확인 회차는 다른 후보 결제도 함께 조회하므로, 아무 결제의 다음 조회를 멈추면
            // 엉뚱한 결제가 멈추고 대상 결제는 멈추지 않은 채 지나간다
            PausedLookup pause = nextLookup.get();
            if (pause != null && pause.paymentId().equals(paymentId) && nextLookup.compareAndSet(pause, null)) {
                pause.capturedLookup().countDown();
                try {
                    if (!pause.release().await(15, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("paid lookup was not released");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("paid lookup interrupted", interrupted);
                }
            }
            onLookup.accept(paymentId);
            if (unavailable.contains(paymentId)) {
                throw new PaymentGatewayException("test lookup unavailable");
            }
            return Optional.ofNullable(snapshot);
        }

        void reset() {
            registrations.clear();
            lookups.clear();
            cancellations.clear();
            cancellationResult = PaymentCancellationResult.UNKNOWN;
            onCancel = id -> {};
            payments.clear();
            failRegistration.set(false);
            failLookup.set(false);
            nextLookup.set(null);
            unavailable = Set.of();
            onLookup = id -> {};
        }
    }

    private record Member(long id, Cookie session) {}

    @Nested
    class ChargeOptions {
        @Test
        @DisplayName("should list KakaoPay then TossPayments then NicePayments when all three channel keys are configured")
        void listsAllConfiguredChannels() throws Exception {
            try (var app = allPaymentChannelsServer()) {
                JsonNode body = response(mvcFor(app).perform(get("/api/me/points/charge-options")
                        .cookie(owner.session())).andExpect(status().isOk()));
                assertThat(body.path("methods")).isEqualTo(json.readTree("""
                        ["KAKAOPAY", "TOSSPAYMENTS", "NICEPAYMENTS"]
                        """));
            }
        }

        @Test
        @DisplayName("should list only KakaoPay then NicePayments when the TossPayments channel key is empty")
        void omitsEmptyTossPaymentsChannel() throws Exception {
            try (var app = secondServer("--PORTONE_TOSSPAYMENTS_CHANNEL_KEY=",
                    "--PORTONE_NICEPAYMENTS_CHANNEL_KEY=nice-channel-test")) {
                JsonNode body = response(mvcFor(app).perform(get("/api/me/points/charge-options")
                        .cookie(owner.session())).andExpect(status().isOk()));
                assertThat(body.path("methods")).isEqualTo(json.readTree("""
                        ["KAKAOPAY", "NICEPAYMENTS"]
                        """));
            }
        }

        @Test
        @DisplayName("should offer only KAKAOPAY and preserve free charge when only the KakaoPay channel is configured")
        void offersConfiguredChannel() throws Exception {
            mvc.perform(get("/api/me/points/charge-options").cookie(owner.session()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.methods.length()").value(1))
                    .andExpect(jsonPath("$.methods[0]").value("KAKAOPAY"))
                    .andExpect(jsonPath("$.freeCharge").value(true));
        }

        @Test
        @DisplayName("should offer no payment methods when the PortOne API secret is absent despite a configured channel")
        void hidesChannelWithoutSecret() throws Exception {
            try (var app = secondServer("--PORTONE_API_SECRET=")) {
                MockMvc target = mvcFor(app);
                target.perform(get("/api/me/points/charge-options").cookie(owner.session()))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.methods.length()").value(0))
                        .andExpect(jsonPath("$.freeCharge").value(true));
            }
        }
    }

    @Nested
    class StartPayment {
        @Test
        @DisplayName("should return 201 with the selected channel key and persist the selected method when starting a 5000 won payment with each new provider")
        void startsWithSelectedProvider() throws Exception {
            try (var app = allPaymentChannelsServer()) {
                MockMvc target = mvcFor(app);
                for (var provider : Map.of("TOSSPAYMENTS", "toss-channel-test",
                        "NICEPAYMENTS", "nice-channel-test").entrySet()) {
                    JsonNode body = response(start(target, owner, 5_000, provider.getKey(), key())
                            .andExpect(status().isCreated()));
                    assertThat(body.path("channelKey").asText()).isEqualTo(provider.getValue());
                    assertThat(payment(body.path("paymentId").asText())).containsEntry("METHOD", provider.getKey());
                }
            }
        }

        @Test
        @DisplayName("should return a 32-character payment ID after registering 5000 won when a member starts a valid KakaoPay payment")
        void startsAndRegisters() throws Exception {
            seedHold(owner, 2_000);
            JsonNode body = response(start(mvc, owner, 5_000, "KAKAOPAY", key()).andExpect(status().isCreated()));
            String paymentId = body.path("paymentId").asText();

            assertThat(paymentId).matches("[a-f0-9]{32}");
            assertThat(body.path("amount").asLong()).isEqualTo(5_000);
            assertThat(body.path("orderName").asText()).isNotBlank();
            assertThat(body.path("storeId").asText()).isEqualTo("store-test");
            assertThat(body.path("channelKey").asText()).isEqualTo("channel-key-test");
            assertThat(payment(paymentId)).containsEntry("STATUS", "READY")
                    .containsEntry("METHOD", "KAKAOPAY");
            assertThat(payment(paymentId).get("REGISTERED_AT")).isNotNull();
            assertThat(gateway.registrations).containsExactly(new FakeGateway.Registration(paymentId, 5_000, false));
            assertThat(points.balance(owner.id())).isEqualTo(2_000);
            assertThat(ledgerRows(paymentId)).isZero();
        }

        @Test
        @DisplayName("should start a payment when the charge amount is exactly the minimum or maximum")
        void allowsAmountBounds() throws Exception {
            assertThat(response(start(mvc, owner, 1_000, "KAKAOPAY", key())
                    .andExpect(status().isCreated())).path("amount").asLong()).isEqualTo(1_000);
            assertThat(response(start(mvc, owner, 100_000, "KAKAOPAY", key())
                    .andExpect(status().isCreated())).path("amount").asLong()).isEqualTo(100_000);
            assertThat(paymentCount(owner)).isEqualTo(2);
        }

        @Test
        @DisplayName("should reject without creating a payment when the amount is adjacent to a limit but is not a valid charge")
        void rejectsAmountsAdjacentToBounds() throws Exception {
            for (long amount : List.of(999L, 1_001L, 99_999L, 100_001L)) {
                expectCode(start(mvc, owner, amount, "KAKAOPAY", key()), 400, "INVALID_INPUT");
            }
            assertNoPayment(owner);
        }

        @Test
        @DisplayName("should allow checkout when the projected balance is just below or equal to the hold limit")
        void allowsBalanceBounds() throws Exception {
            seedHold(owner, 994_900);
            String first = begin(owner, 5_000);
            setHold(owner, 995_000);
            String second = begin(owner, 5_000);

            assertThat(first).isNotEqualTo(second);
            assertThat(points.balance(owner.id())).isEqualTo(995_000);
            assertThat(paymentCount(owner)).isEqualTo(2);
        }

        @Test
        @DisplayName("should reject without creating a payment when the projected balance is just above the hold limit or 10000 is added to 995000")
        void rejectsProjectedOverflow() throws Exception {
            seedHold(owner, 995_100);
            expectCode(start(mvc, owner, 5_000, "KAKAOPAY", key()), 409, "POINT_BALANCE_LIMIT");
            setHold(owner, 995_000);
            expectCode(start(mvc, owner, 10_000, "KAKAOPAY", key()), 409, "POINT_BALANCE_LIMIT");
            assertNoPayment(owner);
        }

        @Test
        @DisplayName("should replay the same payment ID and register it after a retry when the first pre-registration fails with 503")
        void retriesRegistration() throws Exception {
            gateway.failRegistration.set(true);
            String key = key();
            expectCode(start(mvc, owner, 5_000, "KAKAOPAY", key), 503, "PAYMENT_GATEWAY_UNAVAILABLE");
            String firstId = gateway.registrations.element().paymentId();
            assertThat(payment(firstId)).containsEntry("STATUS", "READY").containsEntry("REGISTERED_AT", null);
            JsonNode retried = response(start(mvc, owner, 5_000, "KAKAOPAY", key).andExpect(status().isCreated()));

            assertThat(retried.path("paymentId").asText()).isEqualTo(firstId);
            assertThat(gateway.registrations).containsExactly(
                    new FakeGateway.Registration(firstId, 5_000, false),
                    new FakeGateway.Registration(firstId, 5_000, false));
            assertThat(paymentCount(owner)).isOne();
            assertThat(payment(firstId).get("REGISTERED_AT")).isNotNull();
        }

        @Test
        @DisplayName("should replay the stored 201 without registering again when the payment is already registered")
        void replaysRegisteredPayment() throws Exception {
            String key = key();
            JsonNode first = response(start(mvc, owner, 5_000, "KAKAOPAY", key).andExpect(status().isCreated()));
            JsonNode replay = response(start(mvc, owner, 5_000, "KAKAOPAY", key).andExpect(status().isCreated()));

            assertThat(replay).isEqualTo(first);
            assertThat(gateway.registrations).hasSize(1);
            assertThat(paymentCount(owner)).isOne();
        }

        @Test
        @DisplayName("should reject without creating a payment when the amount is not a multiple of 1000")
        void rejectsPartialUnit() throws Exception {
            expectCode(start(mvc, owner, 1_500, "KAKAOPAY", key()), 400, "INVALID_INPUT");
            assertNoPayment(owner);
        }

        @Test
        @DisplayName("should reject without creating a payment when the requested gateway method or required store configuration is unavailable")
        void rejectsUnavailableMethodOrStore() throws Exception {
            for (String method : List.of("TOSSPAYMENTS", "NICEPAYMENTS")) {
                expectCode(start(mvc, owner, 5_000, method, key()), 400, "PAYMENT_METHOD_UNAVAILABLE");
            }
            try (var app = secondServer("--PORTONE_STORE_ID=")) {
                MockMvc target = mvcFor(app);
                expectCode(start(target, owner, 5_000, "KAKAOPAY", key()), 400, "PAYMENT_METHOD_UNAVAILABLE");
                assertThat(app.getBean(FakeGateway.class).registrations).isEmpty();
            }
            assertNoPayment(owner);
        }

        @Test
        @DisplayName("should reject without creating a payment when the idempotency key is absent or not a UUID")
        void rejectsBadKey() throws Exception {
            expectCode(start(mvc, owner, 5_000, "KAKAOPAY", null), 400, "POINT_REQUEST_KEY_REQUIRED");
            expectCode(start(mvc, owner, 5_000, "KAKAOPAY", "bad-key"), 400, "POINT_REQUEST_KEY_REQUIRED");
            assertNoPayment(owner);
        }

        @Test
        @DisplayName("should reject without creating a second payment when a used key is sent with a different amount or method")
        void rejectsChangedStartRequest() throws Exception {
            String key = key();
            start(mvc, owner, 5_000, "KAKAOPAY", key).andExpect(status().isCreated());
            expectCode(start(mvc, owner, 6_000, "KAKAOPAY", key), 422, "POINT_REQUEST_KEY_REUSED");
            expectCode(start(mvc, owner, 5_000, "NICEPAYMENTS", key), 422, "POINT_REQUEST_KEY_REUSED");
            assertThat(paymentCount(owner)).isOne();
            assertThat(gateway.registrations).hasSize(1);
        }
    }

    @Nested
    class CompletePayment {
        @Test
        @DisplayName("should credit the balance and link exactly one CHARGE entry when the gateway reports a matching paid transaction")
        void creditsPaidTransaction() throws Exception {
            seedHold(owner, 2_000);
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, paid(5_000));

            expectCompletion(complete(mvc, owner, paymentId), paymentId, "CREDITED", 7_000);
            assertCredit(paymentId, owner, 7_000);
        }

        @Test
        @DisplayName("should record one 5000 point charge and one minus 5000 point cancellation per payment and restore the starting balance when each new provider is paid and then cancelled")
        void creditsAndCancelsEachNewProvider() throws Exception {
            seedHold(owner, 2_000);
            try (var app = allPaymentChannelsServer()) {
                MockMvc target = mvcFor(app);
                var appGateway = app.getBean(FakeGateway.class);
                appGateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
                for (String method : List.of("TOSSPAYMENTS", "NICEPAYMENTS")) {
                    String paymentId = response(start(target, owner, 5_000, method, key()).andExpect(status().isCreated()))
                            .path("paymentId").asText();
                    appGateway.payments.put(paymentId, paid(5_000));

                    expectCompletion(complete(target, owner, paymentId), paymentId, "CREDITED", 7_000);
                    expectCompletion(cancel(target, owner, paymentId, key()), paymentId, "CANCELLED", 2_000);

                    assertThat(jdbc.queryForList("""
                            SELECT l.amount FROM point_ledger l JOIN charge_payment p ON p.id=l.charge_payment_id
                            WHERE p.payment_id=? AND l.kind='CHARGE'
                            """, Long.class, paymentId)).containsExactly(5_000L);
                    assertThat(cancellationAmounts(paymentId)).containsExactly(-5_000L);
                    assertThat(jdbc.queryForObject("""
                            SELECT COUNT(*) FROM point_ledger l JOIN charge_payment p ON p.id=l.charge_payment_id
                            WHERE p.payment_id=?
                            """, Integer.class, paymentId)).isEqualTo(2);
                    assertThat(points.balance(owner.id())).isEqualTo(2_000);
                }
            }
        }

        @Test
        @DisplayName("should return CREDITED without a second ledger entry when the same member completes the payment again")
        void repeatedCompletion() throws Exception {
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, paid(5_000));

            expectCompletion(complete(mvc, owner, paymentId), paymentId, "CREDITED", 5_000);
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "CREDITED", 5_000);
            assertCredit(paymentId, owner, 5_000);
        }

        @Test
        @DisplayName("should return 200 to all 100 requests and credit 5000 exactly once when completion for one payment races across two app instances")
        void twoServersCreditOnce() throws Exception {
            String paymentId = begin(owner, 5_000);
            GatewayPayment observation = paid(5_000);
            gateway.payments.put(paymentId, observation);
            try (var app = secondServer()) {
                MockMvc other = mvcFor(app);
                app.getBean(FakeGateway.class).payments.put(paymentId, observation);
                List<Reply> replies = race(100, i -> () -> reply(i % 2 == 0 ? mvc : other, owner, paymentId));
                System.out.printf("[defect-repro] requests=100 ok=%d credited=%d hold=%d CHARGE=%d ledgerTotal=%d failures=%s%n",
                        replies.stream().filter(r -> r.httpStatus() == 200).count(),
                        replies.stream().filter(r -> "CREDITED".equals(r.state())).count(),
                        points.balance(owner.id()), ledgerRows(paymentId), ledgerAmount(paymentId),
                        replies.stream().filter(r -> r.httpStatus() != 200).distinct().toList());
                assertThat(replies).containsOnly(new Reply(200, "CREDITED"));
                assertCredit(paymentId, owner, 5_000);
            } finally {
                // 테스트 컨텍스트 캐시에 남겨 둔 경합용 연결을 다음 Oracle 테스트 전에 반납한다.
                dataSource.getHikariPoolMXBean().softEvictConnections();
            }
        }

        @Test
        @DisplayName("should credit the payment when the resulting balance is just below or equal to the hold limit")
        void creditsAtBalanceLimit() throws Exception {
            seedHold(owner, 994_900);
            String below = begin(owner, 5_000);
            gateway.payments.put(below, paid(5_000));
            expectCompletion(complete(mvc, owner, below), below, "CREDITED", 999_900);
            assertCredit(below, owner, 999_900);

            Member exactOwner = member(mvc);
            seedHold(exactOwner, 995_000);
            String exact = begin(exactOwner, 5_000);
            gateway.payments.put(exact, paid(5_000));
            expectCompletion(complete(mvc, exactOwner, exact), exact, "CREDITED", 1_000_000);
            assertCredit(exact, exactOwner, 1_000_000);
        }

        @Test
        @DisplayName("should credit exactly one payment when two payments race for the remaining balance allowance")
        void twoPaymentsRaceForRoom() throws Exception {
            seedHold(owner, 995_000);
            List<String> paymentIds = List.of(begin(owner, 5_000), begin(owner, 5_000));
            paymentIds.forEach(id -> gateway.payments.put(id, paid(5_000)));

            List<Reply> replies = race(2, i -> () -> reply(mvc, owner, paymentIds.get(i)));

            assertThat(replies).containsExactlyInAnyOrder(new Reply(200, "CREDITED"), new Reply(200, "REJECTING"));
            assertThat(points.balance(owner.id())).isEqualTo(1_000_000);
            assertThat(paymentIds.stream().mapToInt(id -> ledgerRows(id)).sum()).isOne();
            String rejected = paymentIds.stream().filter(id -> "REJECTING".equals(payment(id).get("STATUS")))
                    .findFirst().orElseThrow();
            assertThat(payment(rejected)).containsEntry("REJECT_REASON", "LIMIT").containsEntry("CREDITED_AT", null);
        }

        @Test
        @DisplayName("should cancel one of two paid charges competing for the last ten thousand points")
        void cancelsChargeAboveTheLimitAfterCommit() throws Exception {
            seedHold(owner, 990_000);
            List<String> ids = List.of(begin(owner, 10_000), begin(owner, 10_000));
            ids.forEach(id -> gateway.payments.put(id, paid(10_000)));
            gateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
            gateway.onCancel = id -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(jdbc.queryForMap("""
                        SELECT status, cancel_attempts, cancel_requested_at, last_cancel_at
                        FROM charge_payment WHERE payment_id = ?
                        """, id)).containsEntry("STATUS", "REJECTING")
                        .containsEntry("CANCEL_ATTEMPTS", BigDecimal.ONE)
                        .doesNotContainEntry("CANCEL_REQUESTED_AT", null)
                        .doesNotContainEntry("LAST_CANCEL_AT", null);
            };

            List<Reply> replies = race(2, i -> () -> reply(mvc, owner, ids.get(i)));

            assertThat(replies).containsExactlyInAnyOrder(new Reply(200, "CREDITED"), new Reply(200, "REJECTED"));
            assertThat(points.balance(owner.id())).isEqualTo(1_000_000);
            assertThat(ids.stream().mapToInt(id -> ledgerRows(id)).sum()).isOne();
            String rejected = ids.stream().filter(id -> "REJECTED".equals(payment(id).get("STATUS")))
                    .findFirst().orElseThrow();
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(rejected, 10_000L));
            complete(mvc, owner, rejected).andExpect(status().isOk())
                    .andExpect(jsonPath("$.paymentId").value(rejected))
                    .andExpect(jsonPath("$.status").value("REJECTED"))
                    .andExpect(jsonPath("$.amount").value(10_000))
                    .andExpect(jsonPath("$.balance").value(1_000_000))
                    .andExpect(jsonPath("$.rejectReason").value("LIMIT"));
            assertThat(gateway.cancellations).hasSize(1);
        }

        @Test
        @DisplayName("should fully cancel a mismatched payment without a local amount guard")
        void fullyCancelsMismatchedPayment(CapturedOutput logs) throws Exception {
            String id = begin(owner, 5_000);
            gateway.payments.put(id, paid(100));
            gateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;

            var response = complete(mvc, owner, id);
            expectCompletion(response, id, "REJECTED", 0);
            response.andExpect(jsonPath("$.rejectReason").value("MISMATCH"));

            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, null));
            assertThat(payment(id)).containsEntry("STATUS", "REJECTED").containsEntry("CREDITED_AT", null);
            assertThat(points.balance(owner.id())).isZero();
            assertThat(ledgerRows(id)).isZero();
            assertThat(logs.getAll()).containsPattern("(?m)ERROR[^\r\n]*" + id + "[^\r\n]*MISMATCH");
        }

        @Test
        @DisplayName("should record MISMATCH without crediting when the paid amount differs or the currency or channel mode does not match")
        void rejectsMismatches(CapturedOutput logs) throws Exception {
            List<GatewayPayment> mismatches = List.of(paid(100), paid(4_999), paid(5_001),
                    observation(GatewayPayment.Status.PAID, 5_000, "USD", "TEST"),
                    observation(GatewayPayment.Status.PAID, 5_000, "KRW", "LIVE"));
            for (GatewayPayment mismatch : mismatches) {
                String paymentId = begin(owner, 5_000);
                gateway.payments.put(paymentId, mismatch);
                expectCompletion(complete(mvc, owner, paymentId), paymentId, "REJECTING", 0);
                assertRejected(paymentId, "MISMATCH", 0);
                assertThat(logs.getAll()).containsPattern("(?m)ERROR[^\r\n]*" + paymentId + "[^\r\n]*MISMATCH");
            }
        }

        @Test
        @DisplayName("should record LIMIT without crediting when the balance rises above the allowance after payment starts")
        void rejectsHigherBalance(CapturedOutput logs) throws Exception {
            seedHold(owner, 995_000);
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, paid(5_000));
            setHold(owner, 995_100);

            expectCompletion(complete(mvc, owner, paymentId), paymentId, "REJECTING", 995_100);
            assertRejected(paymentId, "LIMIT", 995_100);
            assertThat(logs.getAll()).containsPattern("(?m)ERROR[^\r\n]*" + paymentId + "[^\r\n]*LIMIT");
        }

        @Test
        @DisplayName("should return READY without changing payment or points when the gateway reports READY or PENDING or returns no payment or fails")
        void leavesUnconfirmedPaymentReady() throws Exception {
            seedHold(owner, 7_000);
            String paymentId = begin(owner, 5_000);
            Map<String, Object> before = payment(paymentId);
            for (var state : List.of(GatewayPayment.Status.READY, GatewayPayment.Status.PENDING)) {
                gateway.payments.put(paymentId, observation(state, 5_000, "KRW", "TEST"));
                expectCompletion(complete(mvc, owner, paymentId), paymentId, "READY", 7_000);
                assertThat(payment(paymentId)).isEqualTo(before);
            }
            gateway.payments.remove(paymentId);
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "READY", 7_000);
            assertThat(payment(paymentId)).isEqualTo(before);
            gateway.failLookup.set(true);
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "READY", 7_000);
            assertThat(payment(paymentId)).isEqualTo(before);
            assertThat(gateway.lookups).containsExactly(paymentId, paymentId, paymentId, paymentId);
            assertThat(points.balance(owner.id())).isEqualTo(7_000);
            assertThat(ledgerRows(paymentId)).isZero();
        }

        @Test
        @DisplayName("should record FAILED without crediting when the gateway reports a failed or externally cancelled uncredited payment")
        void marksFailedAndCancelled() throws Exception {
            for (var state : List.of(GatewayPayment.Status.FAILED, GatewayPayment.Status.CANCELLED,
                    GatewayPayment.Status.PARTIAL_CANCELLED)) {
                String paymentId = begin(owner, 5_000);
                gateway.payments.put(paymentId, observation(state, 5_000, "KRW", "TEST"));
                expectCompletion(complete(mvc, owner, paymentId), paymentId, "FAILED", 0);
                assertThat(payment(paymentId)).containsEntry("STATUS", "FAILED").containsEntry("CREDITED_AT", null);
                assertThat(ledgerRows(paymentId)).isZero();
            }
            assertThat(points.balance(owner.id())).isZero();
        }

        @Test
        @DisplayName("should leave the payment failed without crediting when an older paid lookup returns after a cancellation is confirmed")
        void olderPaidLookupDoesNotOverwriteCancellation() throws Exception {
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, paid(5_000));
            var pause = new FakeGateway.PausedLookup(paymentId);
            gateway.nextLookup.set(pause);
            try (var worker = Executors.newSingleThreadExecutor()) {
                var first = worker.submit(() -> reply(mvc, owner, paymentId));
                try {
                    assertThat(pause.capturedLookup().await(10, TimeUnit.SECONDS)).isTrue();
                    gateway.payments.put(paymentId, observation(GatewayPayment.Status.CANCELLED, 5_000, "KRW", "TEST"));
                    expectCompletion(complete(mvc, owner, paymentId), paymentId, "FAILED", 0);
                } finally {
                    pause.release().countDown();
                }

                Reply reply = first.get(15, TimeUnit.SECONDS);
                System.out.printf("[defect-repro] stalePaid=%s hold=%d CHARGE=%d%n",
                        reply.state(), points.balance(owner.id()), ledgerRows(paymentId));
                assertThat(reply).isEqualTo(new Reply(200, "FAILED"));
                assertThat(payment(paymentId)).containsEntry("STATUS", "FAILED").containsEntry("CREDITED_AT", null);
                assertThat(points.balance(owner.id())).isZero();
                assertThat(ledgerRows(paymentId)).isZero();
            }
        }

        @Test
        @DisplayName("should credit a failed payment when a new lookup reports a matching paid transaction")
        void freshPaidLookupCanCreditFailedPayment() throws Exception {
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, observation(GatewayPayment.Status.FAILED, 5_000, "KRW", "TEST"));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "FAILED", 0);

            gateway.payments.put(paymentId, paid(5_000));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "CREDITED", 5_000);
            assertCredit(paymentId, owner, 5_000);
        }

        @Test
        @DisplayName("should retain the newer external cancellation when an older paid response reaches an already failed payment late")
        void retainsTimeOfCancellationWhileAlreadyFailed(CapturedOutput logs) throws Exception {
            String paymentId = begin(owner, 5_000);
            Instant newerCancellation = GATEWAY_TIME.plusNanos(3);
            gateway.payments.put(paymentId, observationAt(GatewayPayment.Status.FAILED, GATEWAY_TIME));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "FAILED", 0);

            Reply delayed = completeAfterCompetingFailure(paymentId,
                    observationAt(GatewayPayment.Status.PAID, GATEWAY_TIME.plusNanos(2)),
                    observationAt(GatewayPayment.Status.CANCELLED, newerCancellation));

            System.out.printf("[defect-repro] failedThenCancelled=%s hold=%d CHARGE=%d%n",
                    delayed.state(), points.balance(owner.id()), ledgerRows(paymentId));
            assertThat(delayed).isEqualTo(new Reply(200, "FAILED"));
            assertThat(payment(paymentId)).containsEntry("STATUS", "FAILED").containsEntry("CREDITED_AT", null);
            assertThat(points.balance(owner.id())).isZero();
            assertThat(ledgerRows(paymentId)).isZero();
            assertThat(gatewayStatusTime(paymentId)).isEqualTo(newerCancellation);
            assertThat(logs.getAll()).doesNotContain("Payment " + paymentId + " cancelled externally before credit");
        }

        @Test
        @DisplayName("should credit the newer paid result when the older failed result commits before the paid response resumes")
        void doesNotDiscardNewerPaidResponse() throws Exception {
            String paymentId = begin(owner, 5_000);
            Instant newerPaid = GATEWAY_TIME.plusNanos(2);
            Reply delayed = completeAfterCompetingFailure(paymentId,
                    observationAt(GatewayPayment.Status.PAID, newerPaid),
                    observationAt(GatewayPayment.Status.FAILED, GATEWAY_TIME.plusNanos(1)));

            System.out.printf("[defect-repro] newerPaidAfterFailed=%s hold=%d CHARGE=%d%n",
                    delayed.state(), points.balance(owner.id()), ledgerRows(paymentId));
            assertThat(delayed).isEqualTo(new Reply(200, "CREDITED"));
            assertCredit(paymentId, owner, 5_000);
            assertThat(gatewayStatusTime(paymentId)).isEqualTo(newerPaid);
        }

        @Test
        @DisplayName("should require a strictly newer gateway timestamp when paid and failed observations have the same timestamp")
        void keepsExistingStateOnEqualTime() throws Exception {
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, observationAt(GatewayPayment.Status.FAILED, GATEWAY_TIME));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "FAILED", 0);

            gateway.payments.put(paymentId, observationAt(GatewayPayment.Status.PAID, GATEWAY_TIME));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "FAILED", 0);
            assertThat(gatewayStatusTime(paymentId)).isEqualTo(GATEWAY_TIME);
            assertThat(ledgerRows(paymentId)).isZero();

            Instant newerPaid = GATEWAY_TIME.plusNanos(1);
            gateway.payments.put(paymentId, observationAt(GatewayPayment.Status.PAID, newerPaid));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "CREDITED", 5_000);
            assertCredit(paymentId, owner, 5_000);
            assertThat(gatewayStatusTime(paymentId)).isEqualTo(newerPaid);
        }

        @Test
        @DisplayName("should return 404 without consulting the gateway when the payment belongs to a different member or is unknown")
        void protectsOtherMembers() throws Exception {
            Member other = member(mvc);
            String paymentId = begin(other, 5_000);
            gateway.payments.put(paymentId, paid(5_000));
            expectCode(complete(mvc, owner, paymentId), 404, "PAYMENT_NOT_FOUND");
            expectCode(complete(mvc, owner, key().replace("-", "")), 404, "PAYMENT_NOT_FOUND");

            assertThat(gateway.lookups).isEmpty();
            assertThat(payment(paymentId)).containsEntry("STATUS", "READY");
            assertThat(ledgerRows(paymentId)).isZero();
            assertThat(points.balance(other.id())).isZero();
        }
    }

    @Nested
    class ChargePaymentLedger {
        @Test
        @DisplayName("should reject a second paid CHARGE for the same payment when it is inserted directly in Oracle")
        void databaseRejectsDuplicatePaidCharge() throws Exception {
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, paid(5_000));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "CREDITED", 5_000);

            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after, charge_payment_id)
                    SELECT account_id, point_transfer_seq.NEXTVAL, kind, amount, balance_after, charge_payment_id
                    FROM point_ledger WHERE charge_payment_id = (SELECT id FROM charge_payment WHERE payment_id = ?)
                    """, paymentId))
                    .isInstanceOf(DuplicateKeyException.class)
                    .hasMessageContaining("UK_POINT_LEDGER_CHARGE_PAYMENT");
            assertThat(ledgerRows(paymentId)).isOne();
        }

        @Test
        @DisplayName("should allow multiple free CHARGE entries when the payment reference is null")
        void databaseAllowsFreeCharges() throws Exception {
            String paymentId = begin(owner, 5_000);
            gateway.payments.put(paymentId, paid(5_000));
            expectCompletion(complete(mvc, owner, paymentId), paymentId, "CREDITED", 5_000);
            points.charge(owner.id(), 1_000);
            points.charge(owner.id(), 2_000);

            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM point_ledger l JOIN point_account a ON a.id = l.account_id
                    WHERE a.member_id = ? AND l.kind = 'CHARGE' AND l.charge_payment_id IS NULL
                    """, Integer.class, owner.id())).isEqualTo(2);
            assertThat(points.balance(owner.id())).isEqualTo(8_000);
            assertThat(ledgerRows(paymentId)).isOne();
        }
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private Member member(MockMvc target) throws Exception {
        String suffix = key().substring(0, 8);
        String email = suffix + "@example.com";
        long memberId = members.signUp(new SignUpRequest(email, PASSWORD, "결제" + suffix)).id();
        Cookie session = target.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr("2001:db8::" + suffix.substring(0, 4));
                            return request;
                        })
                        .header(HttpHeaders.ORIGIN, ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("SESSION");
        assertThat(session).isNotNull();
        return new Member(memberId, session);
    }

    private ResultActions start(MockMvc target, Member member, long amount, String method, String key) throws Exception {
        MockHttpServletRequestBuilder request = post(PAYMENT_PATH).cookie(member.session())
                .header(HttpHeaders.ORIGIN, ORIGIN).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("amount", amount, "method", method)));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return target.perform(request);
    }

    private ResultActions complete(MockMvc target, Member member, String paymentId) throws Exception {
        return target.perform(post(PAYMENT_PATH + "/{paymentId}/complete", paymentId)
                .cookie(member.session()).header(HttpHeaders.ORIGIN, ORIGIN));
    }

    private JsonNode response(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private String begin(Member member, long amount) throws Exception {
        JsonNode body = response(start(mvc, member, amount, "KAKAOPAY", key()).andExpect(status().isCreated()));
        return body.path("paymentId").asText();
    }

    private void expectCode(ResultActions result, int statusCode, String code) throws Exception {
        result.andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(code));
    }

    private void expectCompletion(ResultActions result, String id, String state, long balance) throws Exception {
        result.andExpect(status().isOk()).andExpect(jsonPath("$.paymentId").value(id))
                .andExpect(jsonPath("$.status").value(state))
                .andExpect(jsonPath("$.amount").value(5_000))
                .andExpect(jsonPath("$.balance").value(balance));
    }

    private Map<String, Object> payment(String id) {
        return jdbc.queryForMap("SELECT * FROM charge_payment WHERE payment_id = ?", id);
    }

    private int paymentCount(Member member) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM charge_payment WHERE member_id = ?", Integer.class, member.id());
    }

    private void assertNoPayment(Member member) {
        assertThat(paymentCount(member)).isZero();
        assertThat(gateway.registrations).isEmpty();
    }

    @Nested
    @DisplayName("cancelPayment")
    class CancelPayment {
        @Test
        @DisplayName("should return cancelled with zero available points one cancellation ledger entry and one full refund when cancelling a credited 5000 point charge")
        void refundsFullCharge() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            gateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
            gateway.onCancel = ignored -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(payment(id)).containsEntry("STATUS", "CANCELLING");
                assertThat(held(owner)).isEqualTo(5_000);
            };

            expectCompletion(cancel(owner, id, key()), id, "CANCELLED", 0);
            assertCancellation(id, 5_000, 0);
            assertThat(held(owner)).isZero();
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, 5_000L));
        }

        @Test
        @DisplayName("should replay the current cancelled payment without a second refund when the accepted key is sent again after confirmation")
        void replayReadsCurrentStatus() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            String requestKey = key();
            expectCompletion(cancel(owner, id, requestKey), id, "CANCELLING", 0);
            observeCancelled(id);
            mvc.perform(signedCancellation(id)).andExpect(status().isOk());
            expectCompletion(cancel(owner, id, requestKey), id, "CANCELLED", 0);
            assertCancellation(id, 5_000, 0);
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, 5_000L));
        }

        @Test
        @DisplayName("should accept a credited payment one second before the 168 hour deadline")
        void justBeforeExpiry() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            LocalDateTime now = paymentMapper.databaseNow();
            creditTime(id, now.minusHours(168).plusSeconds(1));
            assertThat(paymentService.acceptCancellation(owner.id(), id, now).status()).isEqualTo(PaymentStatus.CANCELLING);
            assertThat(held(owner)).isEqualTo(5_000);
        }

        @Test
        @DisplayName("should reject a credited payment exactly at the 168 hour deadline")
        void exactExpiry() throws Exception {
            assertExpiredAt(0);
        }

        @Test
        @DisplayName("should reject a credited payment one second after the 168 hour deadline")
        void justAfterExpiry() throws Exception {
            assertExpiredAt(-1);
        }

        private void assertExpiredAt(int seconds) throws Exception {
            String id = creditForCancellation(owner, 5_000);
            LocalDateTime now = paymentMapper.databaseNow().withNano(0);
            creditTime(id, now.minusHours(168).plusSeconds(seconds));
            assertThatThrownBy(() -> paymentService.acceptCancellation(owner.id(), id, now))
                    .isInstanceOfSatisfying(BusinessException.class, failure ->
                            assertThat(failure.getCode().name()).isEqualTo("CHARGE_CANCEL_EXPIRED"));
            assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
            assertThat(held(owner)).isZero();
            assertThat(gateway.cancellations).isEmpty();
        }

        @Test
        @DisplayName("should let only one request succeed in each of 100 cancellation and donation races and reconcile the ledger and held points")
        void refundRacesWithDonation() throws Exception {
            long channel = liveChannel();
            int bothSucceeded = 0;
            int refundsOnly = 0;
            int donationsOnly = 0;
            int mismatches = 0;
            gateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
            try (var app = secondServer()) {
                MockMvc other = mvcFor(app);
                for (int round = 0; round < 100; round++) {
                    Member donor = member(mvc);
                    String id = creditForCancellation(donor, 10_000);
                    List<Reply> replies = race(2, i -> () -> i == 0
                            ? cancellationReply(mvc, donor, id)
                            : reply(donate(other, donor, channel, 10_000)));
                    boolean refunded = gateway.cancellations.stream().anyMatch(call -> call.paymentId().equals(id));
                    boolean donated = replies.get(1).httpStatus() == 201;
                    if (refunded && donated) bothSucceeded++;
                    if (refunded && !donated) refundsOnly++;
                    if (donated && !refunded) donationsOnly++;
                    if (points.balance(donor.id()) != 0 || held(donor) != 0 || ledgerTotal(donor) != rawHold(donor)) {
                        mismatches++;
                    }
                    if (refunded) {
                        assertThat(replies.getFirst()).isEqualTo(new Reply(200, "CANCELLED"));
                        assertThat(cancellationAmounts(id)).containsExactly(-10_000L);
                    } else {
                        assertThat(replies.getFirst()).isEqualTo(new Reply(409, "CHARGE_CANCEL_POINTS_USED"));
                        assertThat(cancellationAmounts(id)).isEmpty();
                    }
                    if (!donated) assertThat(replies.get(1)).isEqualTo(new Reply(409, "POINT_INSUFFICIENT"));
                }
            }
            System.out.printf("[defect-repro] rounds=100 both=%d refundOnly=%d donationOnly=%d mismatches=%d%n",
                    bothSucceeded, refundsOnly, donationsOnly, mismatches);
            assertThat(bothSucceeded).isZero();
            assertThat(refundsOnly + donationsOnly).isEqualTo(100);
            assertThat(mismatches).isZero();
        }

        @Test
        @DisplayName("should return 200 to all 100 distinct keys with one refund and one cancellation ledger entry for the same charge")
        void duplicateKeysAcrossInstances() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            gateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
            try (var app = secondServer()) {
                MockMvc other = mvcFor(app);
                FakeGateway otherGateway = app.getBean(FakeGateway.class);
                otherGateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
                otherGateway.onCancel = ignored -> gateway.cancellations.add(new FakeGateway.Cancellation(id, 5_000L));
                var replies = race(100, i -> () -> cancellationReply(i % 2 == 0 ? mvc : other, owner, id));
                assertThat(replies).hasSize(100).allSatisfy(reply -> {
                    assertThat(reply.httpStatus()).isEqualTo(200);
                    assertThat(reply.state()).isIn("CANCELLING", "CANCELLED");
                });
            }
            assertCancellation(id, 5_000, 0);
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, 5_000L));
            assertThat(held(owner)).isZero();
        }

        @Test
        @DisplayName("should restore available points at the account cap and replay the rejection without another gateway request")
        void restoresAtCap() throws Exception {
            for (long total : List.of(999_900L, 1_000_000L)) {
                Member payer = member(mvc);
                String id = creditForCancellation(payer, 5_000);
                setHold(payer, total - 1_000);
                String requestKey = key();
                gateway.cancellationResult = PaymentCancellationResult.DECLINED;
                gateway.onCancel = ignored -> {
                    try {
                        freeCharge(payer, 1_000).andExpect(status().isCreated())
                                .andExpect(jsonPath("$.balance").value(total - 5_000));
                    } catch (Exception failure) {
                        throw new AssertionError(failure);
                    }
                };
                expectCode(cancel(payer, id, requestKey), 409, "CHARGE_CANCEL_REJECTED");
                expectCode(cancel(payer, id, requestKey), 409, "CHARGE_CANCEL_REJECTED");
                assertThat(points.balance(payer.id())).isEqualTo(total);
                assertThat(held(payer)).isZero();
                assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
                assertThat(payment(id).get("CANCEL_FAILED_AT")).isNotNull();
                assertThat(cancellationAmounts(id)).isEmpty();
                assertThat(gateway.cancellations).filteredOn(call -> call.paymentId().equals(id)).hasSize(1);
            }
        }

        @Test
        @DisplayName("should reject a 5000 point cancellation after a 1000 point donation without calling the gateway or moving points")
        void rejectsSpentCharge() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            donate(mvc, owner, liveChannel(), 1_000).andExpect(status().isCreated());
            expectCode(cancel(owner, id, key()), 409, "CHARGE_CANCEL_POINTS_USED");
            assertNoCancellation(id, 4_000);
        }

        @Test
        @DisplayName("should reject at 4900 available points and accept at 5100 for a 5000 point charge and expose the same decision in history")
        void agreesWithHistoryAroundMinimumBalance() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            donate(mvc, owner, liveChannel(), 100).andExpect(status().isCreated());
            assertThat(historyItem(owner, id).path("cancellable").booleanValue()).isFalse();
            expectCode(cancel(owner, id, key()), 409, "CHARGE_CANCEL_POINTS_USED");
            assertNoCancellation(id, 4_900);

            freeCharge(owner, 1_000).andExpect(status().isCreated());
            donate(mvc, owner, liveChannel(), 800).andExpect(status().isCreated());
            assertThat(historyItem(owner, id).path("cancellable").booleanValue()).isTrue();
            gateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
            expectCompletion(cancel(owner, id, key()), id, "CANCELLED", 100);
            assertCancellation(id, 5_000, 100);
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, 5_000L));
        }

        @Test
        @DisplayName("should reject another member's payment and a rejected payment without side effects")
        void rejectsForeignAndRejected() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            Member stranger = member(mvc);
            expectCode(cancel(stranger, id, key()), 404, "PAYMENT_NOT_FOUND");
            assertNoCancellation(id, 5_000);
            String rejected = begin(owner, 5_000);
            jdbc.update("UPDATE charge_payment SET status='REJECTED', reject_reason='LIMIT' WHERE payment_id=?", rejected);
            expectCode(cancel(owner, rejected, key()), 409, "CHARGE_CANCEL_NOT_ALLOWED");
            assertThat(payment(rejected)).containsEntry("STATUS", "REJECTED");
            assertThat(points.balance(owner.id())).isEqualTo(5_000);
            assertThat(held(owner)).isZero();
            assertThat(cancellationAmounts(rejected)).isEmpty();
            assertThat(gateway.cancellations).isEmpty();
        }

        @Test
        @DisplayName("should return cancelling on gateway timeout and prevent a donation from spending the held points")
        void timeoutProtectsHold() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            expectCompletion(cancel(owner, id, key()), id, "CANCELLING", 0);
            expectCode(donate(mvc, owner, liveChannel(), 5_000), 409, "POINT_INSUFFICIENT");
            assertThat(rawHold(owner)).isEqualTo(5_000);
            assertThat(held(owner)).isEqualTo(5_000);
            assertThat(cancellationAmounts(id)).isEmpty();
            assertThat(gateway.cancellations).hasSize(1);
        }

        @Test
        @DisplayName("should reject absent malformed and reused keys without reaching the gateway")
        void enforcesKey() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            expectCode(cancel(owner, id, null), 400, "POINT_REQUEST_KEY_REQUIRED");
            expectCode(cancel(owner, id, "malformed"), 400, "POINT_REQUEST_KEY_REQUIRED");
            assertNoCancellation(id, 5_000);
            String other = creditForCancellation(owner, 5_000);
            String requestKey = key();
            cancel(owner, id, requestKey).andExpect(status().isOk());
            expectCode(cancel(owner, other, requestKey), 422, "POINT_REQUEST_KEY_REUSED");
            assertThat(payment(other)).containsEntry("STATUS", "CREDITED");
            assertThat(cancellationAmounts(other)).isEmpty();
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, 5_000L));
        }

        @Test
        @DisplayName("should accept a cancellation even when the ordinary point request limit is exhausted")
        void skipsRateLimit() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            for (int i = 1; i < 30; i++) freeCharge(owner, 1_000).andExpect(status().isCreated());
            expectCode(freeCharge(owner, 1_000), 429, "POINT_RATE_LIMITED");
            gateway.cancellationResult = PaymentCancellationResult.SUCCEEDED;
            expectCompletion(cancel(owner, id, key()), id, "CANCELLED", 29_000);
            assertCancellation(id, 5_000, 29_000);
        }
    }

    @Nested
    @DisplayName("recheck")
    class RecheckCancellation {
        @Test
        @DisplayName("should finalize a timed out cancellation without another refund when the gateway later reports cancelled")
        void settlesAfterUnknown() throws Exception {
            String id = pendingCancellation();
            LocalDateTime last = resetCancellationTimes(id, 1);
            observeCancelled(id);
            recheckAt(last.plusMinutes(1));
            assertCancellation(id, 5_000, 0);
            assertThat(held(owner)).isZero();
            assertThat(gateway.cancellations).hasSize(1);
        }

        @Test
        @DisplayName("should send the fifth cancellation request and keep the hold when only four requests have been made")
        void makesFifthAttempt() throws Exception {
            String id = pendingCancellation();
            LocalDateTime last = resetCancellationTimes(id, 4);
            recheckAt(last.plusSeconds(59));
            assertThat(gateway.cancellations).hasSize(1);
            recheckAt(last.plusMinutes(1));
            assertThat(attempts(id)).isEqualTo(5);
            assertThat(gateway.cancellations).containsExactly(
                    new FakeGateway.Cancellation(id, 5_000L), new FakeGateway.Cancellation(id, 5_000L));
            assertThat(payment(id)).containsEntry("STATUS", "CANCELLING");
            assertThat(held(owner)).isEqualTo(5_000);
        }

        @Test
        @DisplayName("should release points and mark history as failed after five attempts when the payment stays paid without a pending cancellation")
        void releasesAfterFifthAttempt() throws Exception {
            String id = releasedCancellation();
            assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
            assertThat(points.balance(owner.id())).isEqualTo(5_000);
            assertThat(held(owner)).isZero();
            assertThat(cancellationAmounts(id)).isEmpty();
            assertThat(gateway.cancellations).hasSize(1);
            assertThat(historyItem(owner, id).path("cancelFailed").booleanValue()).isTrue();
        }

        @Test
        @DisplayName("should keep points held without another refund while the gateway reports a requested cancellation even beyond five attempts")
        void pendingDoesNotRelease() throws Exception {
            String id = pendingCancellation();
            LocalDateTime last = resetCancellationTimes(id, 6);
            GatewayPayment paid = paid(5_000);
            gateway.payments.put(id, new GatewayPayment(paid.status(), paid.amount(), paid.currency(),
                    paid.channelType(), paid.statusChangedAt(), true));
            recheckAt(last.plusMinutes(1));
            recheckAt(last.plusHours(1).plusMinutes(1));
            assertThat(payment(id)).containsEntry("STATUS", "CANCELLING");
            assertThat(held(owner)).isEqualTo(5_000);
            assertThat(gateway.cancellations).hasSize(1);
            assertThat(attempts(id)).isEqualTo(6);
        }

        @Test
        @DisplayName("should retain the hold and log an error at one hour when gateway lookups keep failing")
        void alertsOnPersistentFailure(CapturedOutput output) throws Exception {
            String id = pendingCancellation();
            LocalDateTime began = resetCancellationTimes(id, 1);
            gateway.unavailable = Set.of(id);
            recheckAt(began.plusMinutes(59).minusSeconds(1));
            assertThat(errorsFor(output, id)).isEmpty();
            recheckAt(began.plusHours(1).minusSeconds(1));
            assertThat(errorsFor(output, id)).isEmpty();
            recheckAt(began.plusHours(1));
            assertThat(errorsFor(output, id)).hasSize(1);
            int lookupsAtFirstAlert = java.util.Collections.frequency(gateway.lookups, id);
            recheckAt(began.plusHours(2).minusSeconds(1));
            assertThat(java.util.Collections.frequency(gateway.lookups, id)).isEqualTo(lookupsAtFirstAlert);
            recheckAt(began.plusHours(2));
            assertThat(errorsFor(output, id)).hasSize(2);
            assertThat(payment(id)).containsEntry("STATUS", "CANCELLING");
            assertThat(held(owner)).isEqualTo(5_000);
            assertThat(gateway.cancellations).hasSize(1);
        }

        @Test
        @DisplayName("should reconcile a released cancellation at the hourly check within twenty four hours and skip the expired window")
        void checksReleasedPaymentHourly() throws Exception {
            String id = releasedCancellation();
            LocalDateTime failed = paymentTime(id, "CANCEL_FAILED_AT");
            observeCancelled(id);
            recheckAt(failed.plusHours(1).minusSeconds(1));
            assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
            recheckAt(failed.plusHours(1));
            assertCancellation(id, 5_000, 0);

            for (int delta : List.of(-1, 0, 1)) {
                owner = member(mvc);
                String candidate = releasedCancellation();
                LocalDateTime candidateFailed = paymentTime(candidate, "CANCEL_FAILED_AT");
                observeCancelled(candidate);
                recheckAt(candidateFailed.plusHours(24).plusSeconds(delta));
                assertThat(payment(candidate)).containsEntry("STATUS", delta < 0 ? "CANCELLED" : "CREDITED");
                assertThat(points.balance(owner.id())).isEqualTo(delta < 0 ? 0 : 5_000);
            }
        }
    }

    @Nested
    @DisplayName("receive")
    class ReceiveCancellation {
        @Test
        @DisplayName("should finalize a released cancellation when a signed webhook confirms it within twenty four hours and available points suffice")
        void settlesReleasedPayment() throws Exception {
            String id = releasedCancellation();
            observeCancelled(id);
            mvc.perform(signedCancellation(id)).andExpect(status().isOk());
            assertCancellation(id, 5_000, 0);
            assertThat(points.balance(owner.id())).isZero();
            assertThat(held(owner)).isZero();
            assertThat(gateway.cancellations).hasSize(1);
        }

        @Test
        @DisplayName("should reconcile a released cancellation notified by a signed webhook one second before the end of the 24 hour window")
        void settlesReleasedPaymentNearDeadline() throws Exception {
            String id = releasedCancellation();
            observeCancelled(id);
            LocalDateTime releasedAt = paymentMapper.databaseNow().minusHours(24).plusSeconds(1);
            jdbc.update("""
                    UPDATE charge_payment SET cancel_failed_at=?, last_checked_at=?,
                        last_cancel_at=?, cancel_requested_at=? WHERE payment_id=?
                    """, releasedAt, releasedAt, releasedAt.minusMinutes(1), releasedAt.minusMinutes(5), id);
            mvc.perform(signedCancellation(id)).andExpect(status().isOk());
            assertCancellation(id, 5_000, 0);
            assertThat(points.balance(owner.id())).isZero();
            assertThat(held(owner)).isZero();
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, 5_000L));
        }

        @Test
        @DisplayName("should settle a confirmed refund exactly once when a webhook is paused after reading CANCELLING until the fifth-attempt recheck releases the hold")
        void settlesRefundWhenReleaseCommitsFirst() throws Exception {
            String id = pendingCancellation();
            LocalDateTime lastAttempt = resetCancellationTimes(id, 5);
            var paidLookup = new FakeGateway.PausedLookup(id);
            gateway.nextLookup.set(paidLookup);
            var webhookRead = new CountDownLatch(1);
            var releaseWebhook = new CountDownLatch(1);
            doAnswer(invocation -> {
                ChargePayment observed = invocation.getArgument(0);
                assertThat(observed.status()).isEqualTo(PaymentStatus.CANCELLING);
                webhookRead.countDown();
                assertThat(releaseWebhook.await(15, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
            }).when(settlement).finishCancellation(argThat(payment -> payment.paymentId().equals(id)), any());

            try (var pool = Executors.newFixedThreadPool(2)) {
                try {
                    var recheck = pool.submit(() -> recheckAt(lastAttempt.plusMinutes(1)));
                    assertThat(paidLookup.capturedLookup().await(15, TimeUnit.SECONDS)).isTrue();
                    observeCancelled(id);
                    var webhook = pool.submit(() -> mvc.perform(signedCancellation(id)).andExpect(status().isOk()));
                    assertThat(webhookRead.await(15, TimeUnit.SECONDS)).isTrue();
                    assertThat(held(owner)).isEqualTo(5_000);

                    paidLookup.release().countDown();
                    recheck.get(15, TimeUnit.SECONDS);
                    assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
                    assertThat(held(owner)).isZero();
                    assertThat(cancellationAmounts(id)).isEmpty();

                    releaseWebhook.countDown();
                    webhook.get(15, TimeUnit.SECONDS);
                    System.out.printf("refund-release race: status=%s available=%d held=%d ledgerRows=%d%n",
                            payment(id).get("STATUS"), points.balance(owner.id()), held(owner), cancellationAmounts(id).size());
                    assertCancellation(id, 5_000, 0);
                    assertThat(points.balance(owner.id())).isZero();
                    assertThat(held(owner)).isZero();
                    mvc.perform(signedCancellation(id)).andExpect(status().isOk());
                    assertCancellation(id, 5_000, 0);
                    assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, 5_000L));
                } finally {
                    paidLookup.release().countDown();
                    releaseWebhook.countDown();
                }
            }
        }

        @Test
        @DisplayName("should log an unsolicited cancellation for a credited payment without changing points or status")
        void unsolicitedCancellation(CapturedOutput output) throws Exception {
            String id = creditForCancellation(owner, 5_000);
            observeCancelled(id);
            mvc.perform(signedCancellation(id)).andExpect(status().isOk());
            assertThat(gateway.lookups).containsExactly(id, id);
            assertNoCancellation(id, 5_000);
            assertThat(errorsFor(output, id)).hasSize(1);
        }

        @Test
        @DisplayName("should log a late cancellation with insufficient available points without taking points reserved for another cancellation")
        void lateCancellationCannotSpendAnotherHold(CapturedOutput output) throws Exception {
            String id = releasedCancellation();
            String other = creditForCancellation(owner, 5_000);
            cancel(owner, other, key()).andExpect(status().isOk());
            donate(mvc, owner, liveChannel(), 1_000).andExpect(status().isCreated());
            observeCancelled(id);
            mvc.perform(signedCancellation(id)).andExpect(status().isOk());
            assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
            assertThat(payment(other)).containsEntry("STATUS", "CANCELLING");
            assertThat(rawHold(owner)).isEqualTo(9_000);
            assertThat(held(owner)).isEqualTo(5_000);
            assertThat(cancellationAmounts(id)).isEmpty();
            assertThat(errorsFor(output, id)).hasSize(1);
        }
    }

    @Nested
    @DisplayName("findCharges")
    class FindCancellationHistory {
        @Test
        @DisplayName("should expose cancellation only for credited paid charges within 168 hours with enough available points")
        void exposesEligibleHistory() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            var history = historyItem(owner, id);
            assertThat(history.path("cancellable").isBoolean()).isTrue();
            assertThat(history.path("cancellable").booleanValue()).isTrue();
            assertThat(history.path("cancelFailed").isBoolean()).isTrue();
            assertThat(history.path("cancelFailed").booleanValue()).isFalse();
            for (long available : List.of(4_900L, 5_000L, 5_100L)) {
                setHold(owner, available);
                assertThat(historyItem(owner, id).path("cancellable").booleanValue()).isEqualTo(available >= 5_000);
            }
            LocalDateTime now = paymentMapper.databaseNow();
            for (int offset : List.of(1, 0, -1)) {
                creditTime(id, now.minusHours(168).plusSeconds(offset));
                assertThat(historyItem(owner, id).path("cancellable").booleanValue()).isEqualTo(offset > 0);
            }
            creditTime(id, now);
            freeCharge(owner, 1_000).andExpect(status().isCreated());
            assertThat(historyItems(owner)).anySatisfy(item -> {
                assertThat(item.path("method").asText()).isEqualTo("FREE");
                assertThat(item.path("cancellable").booleanValue()).isFalse();
            });
            cancel(owner, id, key()).andExpect(status().isOk());
            assertThat(historyItem(owner, id).path("cancellable").booleanValue()).isFalse();
        }

        @Test
        @DisplayName("should disable cancellation exactly at the 168 hour cutoff using the same fixed timestamp for preparing credit time and requesting history")
        void expiresAtExactHistoryCutoff() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            LocalDateTime now = paymentMapper.databaseNow().withNano(0);
            var month = YearMonth.now(ZoneId.of("Asia/Seoul"));
            var parameters = Map.of("memberId", owner.id(),
                    "period", HistoryPeriod.of(month.getYear(), month.getMonthValue(), null));
            var configuration = sqlSessions.getConfiguration();
            var statement = configuration.getMappedStatement(PointMapper.class.getName() + ".findCharges");
            var boundSql = statement.getBoundSql(parameters);
            var parameterHandler = configuration.newParameterHandler(statement, parameters, boundSql);
            // Oracle's clock advances between statements. Freeze just the clock in the mapped query.
            String sql = boundSql.getSql().replace("CAST(SYSTIMESTAMP AS TIMESTAMP)",
                    "TIMESTAMP '" + Timestamp.valueOf(now) + "'");
            assertThat(sql).isNotEqualTo(boundSql.getSql());
            for (int offset : List.of(1, 0, -1)) {
                creditTime(id, now.minusHours(168).plusSeconds(offset));
                assertThat(jdbc.query(sql, parameterHandler::setParameters,
                        (row, index) -> row.getBoolean("cancellable"))).containsExactly(offset > 0);
            }
        }

        @Test
        @DisplayName("should hide cancellation on a credited charge when another cancellation holds enough points to make available balance insufficient")
        void excludesPointsReservedForAnotherCancellation() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            String other = creditForCancellation(owner, 5_000);
            cancel(owner, other, key()).andExpect(status().isOk());
            donate(mvc, owner, liveChannel(), 100).andExpect(status().isCreated());

            assertThat(rawHold(owner)).isEqualTo(9_900);
            assertThat(held(owner)).isEqualTo(5_000);
            var history = historyItem(owner, id);
            assertThat(history.path("status").asText()).isEqualTo("CREDITED");
            assertThat(history.path("cancellable").isBoolean()).isTrue();
            assertThat(history.path("cancellable").booleanValue()).isFalse();
        }
    }

    @Nested
    @DisplayName("balance")
    class AvailableBalance {
        @Test
        @DisplayName("should return available points for reads charges donations and completion while preserving raw balances in the ledger")
        void reportsAvailableWithRawLedger() throws Exception {
            String id = creditForCancellation(owner, 5_000);
            String other = creditForCancellation(owner, 5_000);
            cancel(owner, id, key()).andExpect(status().isOk());
            mvc.perform(get("/api/me/points").cookie(owner.session())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.balance").value(5_000));
            freeCharge(owner, 1_000).andExpect(status().isCreated()).andExpect(jsonPath("$.balance").value(6_000));
            donate(mvc, owner, liveChannel(), 1_000).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.balance").value(5_000));
            expectCompletion(complete(mvc, owner, other), other, "CREDITED", 5_000);
            assertThat(balanceAfter(owner, "CHARGE")).isEqualTo(11_000);
            assertThat(balanceAfter(owner, "DONATE")).isEqualTo(10_000);
            setHold(owner, 1_000_000);
            expectCode(freeCharge(owner, 1_000), 409, "POINT_BALANCE_LIMIT");
            expectCode(start(mvc, owner, 1_000, "KAKAOPAY", key()), 409, "POINT_BALANCE_LIMIT");
        }
    }

    private ResultActions cancel(Member member, String id, String requestKey) throws Exception {
        return cancel(mvc, member, id, requestKey);
    }

    private ResultActions cancel(MockMvc target, Member member, String id, String requestKey) throws Exception {
        var request = post(PAYMENT_PATH + "/{paymentId}/cancel", id)
                .cookie(member.session()).header(HttpHeaders.ORIGIN, ORIGIN);
        if (requestKey != null) request.header("Idempotency-Key", requestKey);
        return target.perform(request);
    }

    private long liveChannel() throws Exception {
        Member streamer = member(mvc);
        Channel channel = new Channel(streamer.id(), "후원" + key().substring(0, 8), "");
        channels.insert(channel);
        mvc.perform(post("/internal/mediamtx/available").param("path", "live/" + channel.getId()))
                .andExpect(status().isNoContent());
        return channel.getId();
    }

    private ResultActions donate(MockMvc target, Member donor, long channel, long amount) throws Exception {
        return target.perform(post("/api/channels/{channelId}/donations", channel)
                .cookie(donor.session()).header(HttpHeaders.ORIGIN, ORIGIN).header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("amount", amount))));
    }

    private ResultActions freeCharge(Member member, long amount) throws Exception {
        return mvc.perform(post("/api/me/points/charges").cookie(member.session())
                .header(HttpHeaders.ORIGIN, ORIGIN).header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("amount", amount))));
    }

    private Reply cancellationReply(MockMvc target, Member donor, String id) throws Exception {
        return reply(cancel(target, donor, id, key()));
    }

    private Reply reply(ResultActions actions) throws Exception {
        var result = actions.andReturn().getResponse();
        var body = json.readTree(result.getContentAsByteArray());
        return new Reply(result.getStatus(), body == null ? "" : body.path("status").asText(body.path("code").asText()));
    }

    private String creditForCancellation(Member member, long amount) throws Exception {
        String id = begin(member, amount);
        gateway.payments.put(id, paid(amount));
        complete(mvc, member, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CREDITED"));
        return id;
    }

    private void creditTime(String id, LocalDateTime when) {
        jdbc.update("UPDATE charge_payment SET credited_at=? WHERE payment_id=?", when, id);
    }

    private String pendingCancellation() throws Exception {
        String id = creditForCancellation(owner, 5_000);
        cancel(owner, id, key()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLING"));
        return id;
    }

    private LocalDateTime resetCancellationTimes(String id, int attempts) {
        LocalDateTime began = paymentMapper.databaseNow().withNano(0);
        jdbc.update("""
                UPDATE charge_payment SET cancel_attempts=?, cancel_requested_at=?, last_cancel_at=?, last_checked_at=NULL
                WHERE payment_id=?
                """, attempts, began, began, id);
        return began;
    }

    private String releasedCancellation() throws Exception {
        String id = pendingCancellation();
        recheckAt(resetCancellationTimes(id, 5).plusMinutes(1));
        assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
        return id;
    }

    private void recheckAt(LocalDateTime now) {
        redisTemplate.delete("charge-payment:recheck:lock");
        rechecker.recheck(now);
    }

    private LocalDateTime paymentTime(String id, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM charge_payment WHERE payment_id=?",
                (row, index) -> row.getObject(1, LocalDateTime.class), id);
    }

    private int attempts(String id) {
        return jdbc.queryForObject("SELECT cancel_attempts FROM charge_payment WHERE payment_id=?", Integer.class, id);
    }

    private void observeCancelled(String id) {
        gateway.payments.put(id, observation(GatewayPayment.Status.CANCELLED, 5_000, "KRW", "TEST"));
    }

    private MockHttpServletRequestBuilder signedCancellation(String paymentId) throws Exception {
        String payload = json.writeValueAsString(Map.of("type", "Transaction.Cancelled",
                "timestamp", Instant.now().toString(),
                "data", Map.of("paymentId", paymentId, "transactionId", "tx-test", "storeId", "store-test",
                        "cancellationId", "cancel-test")));
        String eventId = key();
        long timestamp = Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("unit-test-webhook".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String message = eventId + "." + timestamp + "." + payload;
        String signature = Base64.getEncoder().encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        return post("/api/webhooks/portone").contentType(MediaType.APPLICATION_JSON).content(payload)
                .header("webhook-id", eventId).header("webhook-timestamp", timestamp).header("webhook-signature", "v1," + signature);
    }

    private List<String> errorsFor(CapturedOutput output, String id) {
        return output.getAll().lines().filter(line -> line.contains("ERROR") && line.contains(id)).toList();
    }

    private long balanceAfter(Member member, String kind) {
        return jdbc.queryForObject("""
                SELECT l.balance_after FROM point_ledger l JOIN point_account a ON l.account_id=a.id
                WHERE a.member_id=? AND l.kind=? ORDER BY l.id DESC FETCH FIRST 1 ROW ONLY
                """, Long.class, member.id(), kind);
    }

    private long held(Member member) {
        return jdbc.queryForObject("SELECT held FROM point_account WHERE member_id=? AND type='HOLD'", Long.class, member.id());
    }

    private long rawHold(Member member) {
        return jdbc.queryForObject("SELECT balance FROM point_account WHERE member_id=? AND type='HOLD'", Long.class, member.id());
    }

    private long ledgerTotal(Member member) {
        return jdbc.queryForObject("""
                SELECT SUM(l.amount) FROM point_ledger l JOIN point_account a ON a.id=l.account_id
                WHERE a.type='HOLD' AND a.member_id=?
                """, Long.class, member.id());
    }

    private List<Long> cancellationAmounts(String id) {
        return jdbc.queryForList("""
                SELECT l.amount FROM point_ledger l JOIN charge_payment p ON p.id=l.charge_payment_id
                WHERE p.payment_id=? AND l.kind='CHARGE_CANCEL'
                """, Long.class, id);
    }

    private void assertCancellation(String id, long amount, long remaining) {
        assertThat(payment(id)).containsEntry("STATUS", "CANCELLED");
        assertThat(cancellationAmounts(id)).containsExactly(-amount);
        assertThat(jdbc.queryForObject("""
                SELECT l.balance_after FROM point_ledger l JOIN charge_payment p ON p.id=l.charge_payment_id
                WHERE p.payment_id=? AND l.kind='CHARGE_CANCEL'
                """, Long.class, id)).isEqualTo(remaining);
    }

    private void assertNoCancellation(String id, long expectedBalance) {
        assertThat(payment(id)).containsEntry("STATUS", "CREDITED");
        assertThat(points.balance(owner.id())).isEqualTo(expectedBalance);
        assertThat(cancellationAmounts(id)).isEmpty();
        assertThat(gateway.cancellations).isEmpty();
    }

    private JsonNode historyItems(Member member) throws Exception {
        var yearMonth = YearMonth.now(ZoneId.of("Asia/Seoul"));
        return response(mvc.perform(get("/api/me/points/charges").cookie(member.session())
                .param("year", String.valueOf(yearMonth.getYear())).param("month", String.valueOf(yearMonth.getMonthValue())))
                .andExpect(status().isOk())).path("items");
    }

    private JsonNode historyItem(Member member, String id) throws Exception {
        for (var item : historyItems(member)) {
            if (item.path("paymentId").asText().equals(id)) return item;
        }
        throw new AssertionError("Missing charge history for " + id);
    }

    private void seedHold(Member member, long amount) {
        jdbc.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'HOLD', ?)", member.id(), amount);
        jdbc.update("""
                INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)
                SELECT id, point_transfer_seq.NEXTVAL, 'CHARGE', ?, ? FROM point_account
                WHERE member_id = ? AND type = 'HOLD'
                """, amount, amount, member.id());
    }

    private void setHold(Member member, long amount) {
        jdbc.update("UPDATE point_account SET balance = ? WHERE member_id = ? AND type = 'HOLD'", amount, member.id());
    }

    private Integer ledgerRows(String paymentId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM point_ledger l JOIN charge_payment p ON l.charge_payment_id = p.id
                WHERE p.payment_id = ? AND l.kind = 'CHARGE'
                """, Integer.class, paymentId);
    }

    private Long ledgerAmount(String paymentId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(l.amount), 0) FROM point_ledger l JOIN charge_payment p ON l.charge_payment_id = p.id
                WHERE p.payment_id = ? AND l.kind = 'CHARGE'
                """, Long.class, paymentId);
    }

    private void assertCredit(String id, Member member, long balance) {
        assertThat(payment(id)).containsEntry("STATUS", "CREDITED").containsEntry("REJECT_REASON", null);
        assertThat(payment(id).get("CREDITED_AT")).isNotNull();
        assertThat(points.balance(member.id())).isEqualTo(balance);
        assertThat(ledgerRows(id)).isOne();
        assertThat(ledgerAmount(id)).isEqualTo(5_000);
        assertThat(jdbc.queryForObject("""
                SELECT l.balance_after FROM point_ledger l JOIN charge_payment p ON l.charge_payment_id = p.id
                WHERE p.payment_id = ? AND l.kind = 'CHARGE'
                """, Long.class, id)).isEqualTo(balance);
    }

    private void assertRejected(String paymentId, String reason, long balance) {
        assertThat(payment(paymentId)).containsEntry("STATUS", "REJECTING").containsEntry("REJECT_REASON", reason)
                .containsEntry("CREDITED_AT", null);
        assertThat(points.balance(owner.id())).isEqualTo(balance);
        assertThat(ledgerRows(paymentId)).isZero();
    }

    private static GatewayPayment paid(long total) {
        return observation(GatewayPayment.Status.PAID, total, "KRW", "TEST");
    }

    private static GatewayPayment observation(GatewayPayment.Status status, long total, String currency, String channel) {
        return new GatewayPayment(status, total, currency, channel, GATEWAY_TIME.plusNanos(gatewaySequence.incrementAndGet()));
    }

    private static GatewayPayment observationAt(GatewayPayment.Status status, Instant time) {
        return new GatewayPayment(status, 5_000, "KRW", "TEST", time);
    }

    private Instant gatewayStatusTime(String paymentId) {
        return jdbc.queryForObject("SELECT gateway_status_changed_at FROM charge_payment WHERE payment_id = ?",
                (row, rowNumber) -> row.getObject(1, OffsetDateTime.class).toInstant(), paymentId);
    }

    private Reply completeAfterCompetingFailure(String paymentId, GatewayPayment delayed, GatewayPayment competing)
            throws Exception {
        gateway.payments.put(paymentId, delayed);
        var pause = new FakeGateway.PausedLookup(paymentId);
        gateway.nextLookup.set(pause);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var first = worker.submit(() -> reply(mvc, owner, paymentId));
            try {
                assertThat(pause.capturedLookup().await(10, TimeUnit.SECONDS)).isTrue();
                gateway.payments.put(paymentId, competing);
                expectCompletion(complete(mvc, owner, paymentId), paymentId, "FAILED", 0);
            } finally {
                pause.release().countDown();
            }
            return first.get(15, TimeUnit.SECONDS);
        }
    }

    private ConfigurableApplicationContext allPaymentChannelsServer() {
        return secondServer("--PORTONE_TOSSPAYMENTS_CHANNEL_KEY=toss-channel-test",
                "--PORTONE_NICEPAYMENTS_CHANNEL_KEY=nice-channel-test");
    }

    private ConfigurableApplicationContext secondServer(String... overrides) {
        List<String> properties = new ArrayList<>(List.of("--server.port=0",
                "--spring.datasource.url=" + oracle.getJdbcUrl(),
                "--spring.datasource.username=" + oracle.getUsername(),
                "--spring.datasource.password=" + oracle.getPassword(),
                "--spring.data.redis.host=" + redis.getHost(),
                "--spring.data.redis.port=" + redis.getMappedPort(6379),
                "--spring.datasource.hikari.maximum-pool-size=60",
                "--spring.datasource.hikari.minimum-idle=2",
                "--PORTONE_API_SECRET=unit-test-secret",
                "--PORTONE_STORE_ID=store-test",
                "--PORTONE_KAKAOPAY_CHANNEL_KEY=channel-key-test",
                "--APP_FREE_CHARGE_ENABLED=true",
                "--app.scheduling.enabled=false"));
        for (String override : overrides) {
            String property = override.substring(0, override.indexOf('=') + 1);
            properties.removeIf(arg -> arg.startsWith(property));
            properties.add(override);
        }
        return new SpringApplicationBuilder(LiveStreamingApplication.class, FakeGatewayConfiguration.class)
                .registerShutdownHook(false).run(properties.toArray(String[]::new));
    }

    private static MockMvc mvcFor(ConfigurableApplicationContext app) {
        return MockMvcBuilders.webAppContextSetup((WebApplicationContext) app)
                .addFilters(app.getBean(SessionRepositoryFilter.class))
                .apply(springSecurity()).build();
    }

    private record Reply(int httpStatus, String state) {}

    private Reply reply(MockMvc target, Member member, String paymentId) throws Exception {
        var result = complete(target, member, paymentId).andReturn().getResponse();
        var body = json.readTree(result.getContentAsByteArray());
        return new Reply(result.getStatus(), body == null ? "" : body.path("status").asText(body.path("code").asText()));
    }

    private static List<Reply> race(int requests, IntFunction<java.util.concurrent.Callable<Reply>> call)
            throws Exception {
        var ready = new CountDownLatch(requests);
        var start = new CountDownLatch(1);
        List<Future<Reply>> futures = new ArrayList<>(requests);
        try (var workers = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                var request = call.apply(i);
                futures.add(workers.submit(() -> {
                    ready.countDown();
                    if (!start.await(15, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("race did not start");
                    }
                    return request.call();
                }));
            }
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            List<Reply> replies = new ArrayList<>(requests);
            for (Future<Reply> future : futures) {
                replies.add(future.get(45, TimeUnit.SECONDS));
            }
            return replies;
        }
    }
}
