package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.LiveStreamingApplication;
import com.livestream.TestcontainersConfiguration;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.test.web.servlet.MockMvc;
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
    @Autowired private HikariDataSource dataSource;
    @Autowired private MemberService members;
    @Autowired private PointService points;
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
        record PausedLookup(CountDownLatch capturedLookup, CountDownLatch release) {
            PausedLookup() {
                this(new CountDownLatch(1), new CountDownLatch(1));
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
            PausedLookup pause = nextLookup.getAndSet(null);
            if (pause != null) {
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
            var pause = new FakeGateway.PausedLookup();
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
        var pause = new FakeGateway.PausedLookup();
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
