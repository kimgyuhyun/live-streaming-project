package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.donation.PointPaymentIntegrationTest.FakeGateway;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

// 결제 완료 통합 테스트와 같은 컨텍스트에서 Oracle 연결 풀과 가짜 게이트웨이를 재사용한다.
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
class PortOneRecoveryIntegrationTest {

    private static final String WEBHOOK = "/api/webhooks/portone";
    private static final String PAYMENT = "/api/me/points/payments/";
    private static final String ORIGIN = "http://localhost:8000";
    private static final String LOCK = "charge-payment:recheck:lock";
    private static final LocalDateTime NOW = LocalDateTime.parse("2001-01-02T12:00:00");
    private static final Instant REMOTE_CHANGE = Instant.parse("2001-01-02T12:00:00Z");
    private static final long AMOUNT = 5_000L;

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MemberService members;
    @Autowired private PointService points;
    @Autowired private FakeGateway gateway;
    @Autowired private ChargePaymentMapper payments;
    @Autowired private PaymentService confirmation;
    @Autowired private PaymentSettlement settlement;
    @Autowired private ChargePaymentRechecker rechecker;
    @Autowired private StringRedisTemplate redis;

    private long memberId;
    private String email;

    @BeforeEach
    void setUp() {
        redis.delete(LOCK);
        gateway.reset();
        String suffix = key().substring(0, 8);
        email = suffix + "@example.com";
        memberId = members.signUp(new SignUpRequest(email, "abcd1234", "웹훅" + suffix)).id();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("""
                DELETE FROM point_ledger WHERE charge_payment_id IN (
                    SELECT id FROM charge_payment WHERE member_id = ?
                )
                """, memberId);
        jdbc.update("DELETE FROM charge_payment WHERE member_id = ?", memberId);
        redis.delete(LOCK);
    }

    @Nested
    class Receive {
        @Test
        @DisplayName("should accept repeat completions and webhooks without crediting or cancelling again")
        void neverCreditsRetryOfRejectedCharge() throws Exception {
            String id = seeded("READY", NOW.minusMinutes(2), null);
            Cookie owner = login();
            gateway.payments.put(id, new GatewayPayment(GatewayPayment.Status.PAID, 100, "KRW", "TEST", REMOTE_CHANGE));
            complete(owner, id).andExpect(jsonPath("$.status").value("REJECTING"))
                    .andExpect(jsonPath("$.rejectReason").value("MISMATCH"));
            remote(id, GatewayPayment.Status.PAID);

            complete(owner, id).andExpect(jsonPath("$.status").value("REJECTING"));
            mvc.perform(signed(paidEvent(id))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REJECTING"));
            assertThat(state(id)).isEqualTo("REJECTING");
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, null));
            assertThat(attempts(id)).isOne();

            gateway.payments.put(id, new GatewayPayment(GatewayPayment.Status.CANCELLED, 0, null, null,
                    REMOTE_CHANGE.plusSeconds(1)));
            mvc.perform(signed("""
                    {"type": "Transaction.Cancelled", "timestamp": "2001-01-02T12:00:01Z",
                     "data": {"paymentId": "%s", "transactionId": "tx-test", "storeId": "store-test",
                              "cancellationId": "cancel-test"}}
                    """.formatted(id))).andExpect(status().isOk());
            remote(id, GatewayPayment.Status.PAID);
            complete(owner, id).andExpect(jsonPath("$.status").value("REJECTED"))
                    .andExpect(jsonPath("$.rejectReason").value("MISMATCH"));
            mvc.perform(signed(paidEvent(id))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REJECTED"));
            assertThat(state(id)).isEqualTo("REJECTED");
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, null));
            assertThat(points.balance(memberId)).isZero();
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should credit a ready payment when a signed paid webhook arrives without completing on screen")
        void creditsReadyByWebhook() throws Exception {
            String id = seeded("READY", NOW, null);
            remote(id, GatewayPayment.Status.PAID);

            mvc.perform(signed(paidEvent(id))).andExpect(status().isOk());

            assertCredit(id);
            assertThat(gateway.lookups).containsExactly(id);
            assertThat(checkedAt(id)).isNull();
        }

        @Test
        @DisplayName("should leave points unchanged when the signed paid webhook lookup is ready")
        void ignoresStatusInBody() throws Exception {
            String id = seeded("READY", NOW, null);
            remote(id, GatewayPayment.Status.READY);

            mvc.perform(signed(paidEvent(id))).andExpect(status().isOk());

            assertThat(gateway.lookups).containsExactly(id);
            assertThat(state(id)).isEqualTo("READY");
            assertThat(points.balance(memberId)).isZero();
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should acknowledge unknown payment ids and non-payment events without a gateway lookup")
        void acknowledgesUnrelatedEvents() throws Exception {
            String id = seeded("READY", NOW, null);
            remote(id, GatewayPayment.Status.PAID);
            mvc.perform(signed(paidEvent(key()))).andExpect(status().isOk());
            mvc.perform(signed(paidEvent("foreign-payment"))).andExpect(status().isOk());
            mvc.perform(signed(event("Unrelated.Event", id))).andExpect(status().isOk());

            assertThat(gateway.lookups).isEmpty();
            assertThat(state(id)).isEqualTo("READY");
            assertThat(points.balance(memberId)).isZero();
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should credit an expired payment when a signed paid webhook arrives")
        void creditsLateWebhook() throws Exception {
            String id = seeded("EXPIRED", NOW.minusHours(2), NOW.minusHours(1));
            remote(id, GatewayPayment.Status.PAID);

            mvc.perform(signed(paidEvent(id))).andExpect(status().isOk());

            assertCredit(id);
            assertThat(checkedAt(id)).isEqualTo(NOW.minusHours(1));
        }

        @Test
        @DisplayName("should credit only once when fifty completions and fifty webhooks race for the same payment")
        void creditsOnceAcrossEntrypoints() throws Exception {
            String id = seeded("READY", NOW, null);
            remote(id, GatewayPayment.Status.PAID);
            Cookie session = login();
            CountDownLatch ready = new CountDownLatch(100);
            CountDownLatch start = new CountDownLatch(1);
            try (var pool = Executors.newFixedThreadPool(100)) {
                var requests = new ArrayList<java.util.concurrent.Future<Integer>>();
                for (int i = 0; i < 100; i++) {
                    boolean webhook = i % 2 == 0;
                    requests.add(pool.submit(() -> {
                        ready.countDown();
                        await(start);
                        var request = webhook ? signed(paidEvent(id))
                                : post(PAYMENT + id + "/complete").cookie(session).header("Origin", ORIGIN);
                        return mvc.perform(request).andReturn().getResponse().getStatus();
                    }));
                }
                try {
                    await(ready);
                } finally {
                    start.countDown();
                }
                List<Integer> statuses = new ArrayList<>();
                for (var request : requests) {
                    statuses.add(request.get(45, TimeUnit.SECONDS));
                }
                assertThat(statuses).hasSize(100).containsOnly(200);
            }

            assertThat(gateway.lookups).hasSize(100).containsOnly(id);
            assertCredit(id);
        }

        @Test
        @DisplayName("should accept a signed webhook up to sixty-four kibibytes and reject a larger body")
        void boundsBodySize() throws Exception {
            String event = paidEvent(key());
            for (int size : List.of(65_535, 65_536)) {
                mvc.perform(signed(padded(event, size))).andExpect(status().isOk());
            }
            mvc.perform(signed(padded(event, 65_537))).andExpect(status().isPayloadTooLarge());
            assertThat(gateway.lookups).isEmpty();
        }

        @Test
        @DisplayName("should reject wrong signatures missing headers and stale timestamps without querying the gateway")
        void rejectsInvalidSignature() throws Exception {
            String id = seeded("READY", NOW, null);
            remote(id, GatewayPayment.Status.PAID);
            String event = paidEvent(id);
            expectInvalid(signed(event + " ", event, "test-id", Instant.now().getEpochSecond()));
            expectInvalid(post(WEBHOOK).contentType(MediaType.APPLICATION_JSON).content(event));
            expectInvalid(signed(event, event, "test-id", Instant.now().minusSeconds(301).getEpochSecond()));
            mvc.perform(signed(event, event, "test-id", Instant.now().minusSeconds(299).getEpochSecond()))
                    .andExpect(status().isOk());

            assertThat(gateway.lookups).containsExactly(id);
            assertCredit(id);
        }

        @Test
        @DisplayName("should return service unavailable when the gateway lookup fails or reports an unknown status")
        void retriesWhenLookupIsUnavailable() throws Exception {
            String id = seeded("READY", NOW, null);
            gateway.failLookup.set(true);
            mvc.perform(signed(paidEvent(id))).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("PAYMENT_GATEWAY_UNAVAILABLE"));

            remote(id, GatewayPayment.Status.UNKNOWN);
            mvc.perform(signed(paidEvent(id))).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("PAYMENT_GATEWAY_UNAVAILABLE"));

            assertThat(gateway.lookups).containsExactly(id, id);
            assertThat(state(id)).isEqualTo("READY");
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should leave session and origin checks in place outside the exact webhook post route")
        void restrictsSecurityExceptions() throws Exception {
            mvc.perform(get(WEBHOOK)).andExpect(status().isUnauthorized());
            mvc.perform(put(WEBHOOK)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN_ORIGIN"));
            mvc.perform(post(WEBHOOK + "/other")).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN_ORIGIN"));
            mvc.perform(post(WEBHOOK + "/other").header("Origin", ORIGIN)).andExpect(status().isUnauthorized());
            mvc.perform(post(PAYMENT + key() + "/complete")).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN_ORIGIN"));
        }
    }

    @Nested
    class Recheck {
        @Test
        @DisplayName("should keep a newer cancelled observation when the older paid observation is processed late")
        void keepsNewerCancellationWhenPaidArrivesDuringSettlement() {
            String id = seeded("READY", NOW.minusMinutes(2), null);
            ChargePayment ready = payments.find(id).orElseThrow();
            GatewayPayment stalePaid = new GatewayPayment(GatewayPayment.Status.PAID, 100, "KRW", "TEST", REMOTE_CHANGE);
            Instant cancelledAt = REMOTE_CHANGE.plusSeconds(1);
            gateway.payments.put(id, new GatewayPayment(GatewayPayment.Status.CANCELLED, 0, null, null, cancelledAt));
            ChargePaymentMapper interleaved = mock(ChargePaymentMapper.class, delegatesTo(payments));
            OffsetDateTime changedAt = cancelledAt.atOffset(ZoneOffset.UTC);
            doAnswer(call -> {
                int updated = payments.finishRejection(ready.id(), changedAt);
                if (updated == 0) {
                    settlement.confirmPaid(ready, stalePaid);
                }
                return updated;
            }).when(interleaved).finishRejection(ready.id(), changedAt);
            var interleavedConfirmation = new PaymentService(interleaved, points, gateway, settlement, "", "", "");

            interleavedConfirmation.confirm(ready);

            assertThat(state(id)).isIn("REJECTED", "FAILED");
            OffsetDateTime observedAt = jdbc.queryForObject(
                    "SELECT gateway_status_changed_at FROM charge_payment WHERE payment_id = ?",
                    (row, index) -> row.getObject(1, OffsetDateTime.class), id);
            assertThat(observedAt).isEqualTo(changedAt);
            assertThat(settlement.confirmPaid(ready, stalePaid)).isFalse();
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should skip a committed cancellation attempt that a later round has superseded")
        void skipsSupersededCancellationAttempt() throws Exception {
            String id = rejecting(4, NOW.minusMinutes(1), null);
            ChargePayment payment = payments.find(id).orElseThrow();
            remote(id, GatewayPayment.Status.PAID);
            CountDownLatch committed = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            ChargePaymentMapper delayed = mock(ChargePaymentMapper.class, delegatesTo(payments));
            doAnswer(call -> {
                int updated = payments.recordCancellationAttempt(payment.id(), 4, NOW);
                committed.countDown();
                await(release);
                return updated;
            }).when(delayed).recordCancellationAttempt(payment.id(), 4, NOW);
            var delayedConfirmation = new PaymentService(delayed, points, gateway, settlement, "", "", "");

            try (var pool = Executors.newSingleThreadExecutor()) {
                var first = pool.submit(() -> delayedConfirmation.recheck(payment, NOW, () -> true));
                try {
                    await(committed);
                    assertThat(attempts(id)).isEqualTo(5);
                    jdbc.update("UPDATE charge_payment SET last_cancel_at = ? WHERE payment_id = ?", NOW, id);
                    confirmation.recheck(payments.find(id).orElseThrow(), NOW.plusHours(1), () -> true);
                } finally {
                    release.countDown();
                }
                first.get(10, TimeUnit.SECONDS);
            }

            assertThat(attempts(id)).isEqualTo(6);
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, AMOUNT));
        }

        @ParameterizedTest
        @ValueSource(ints = {60, 61})
        @DisplayName("should complete a cancelled rejection at one minute without another cancellation")
        void finishesUnknownCancellationFromLookup(int elapsedSeconds) {
            String id = seeded("READY", NOW.minusMinutes(2), null);
            gateway.payments.put(id, new GatewayPayment(GatewayPayment.Status.PAID, 100, "KRW", "TEST", REMOTE_CHANGE));
            confirmation.confirm(id);
            assertThat(state(id)).isEqualTo("REJECTING");
            assertThat(attempts(id)).isOne();
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, null));
            jdbc.update("UPDATE charge_payment SET last_cancel_at = ? WHERE payment_id = ?", NOW, id);
            gateway.payments.put(id, new GatewayPayment(GatewayPayment.Status.CANCELLED, 0, null, null,
                    REMOTE_CHANGE.plusSeconds(1)));
            gateway.lookups.clear();

            rechecker.recheck(NOW.plusSeconds(59));
            assertThat(gateway.lookups).isEmpty();
            assertThat(state(id)).isEqualTo("REJECTING");
            redis.delete(LOCK);
            rechecker.recheck(NOW.plusSeconds(elapsedSeconds));

            assertThat(state(id)).isEqualTo("REJECTED");
            assertThat(gateway.lookups).containsExactly(id);
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, null));
            assertThat(attempts(id)).isOne();
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should retry a paid rejection once and skip a pending cancellation")
        void retriesOnlyPaidWithoutCancellationInProgress() {
            String retry = rejecting(1, NOW.minusMinutes(1), null);
            String pending = rejecting(1, NOW.minusMinutes(1), null);
            remote(retry, GatewayPayment.Status.PAID);
            gateway.payments.put(pending, new GatewayPayment(GatewayPayment.Status.PAID, AMOUNT, "KRW", "TEST",
                    REMOTE_CHANGE, true));
            gateway.cancellationResult = PaymentCancellationResult.DECLINED;

            rechecker.recheck(NOW);

            assertThat(gateway.lookups).containsExactlyInAnyOrder(retry, pending);
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(retry, AMOUNT));
            assertThat(attempts(retry)).isEqualTo(2);
            assertThat(attempts(pending)).isOne();
            assertThat(state(retry)).isEqualTo("REJECTING");
            assertThat(state(pending)).isEqualTo("REJECTING");
            assertThat(checkedAt(pending)).isEqualTo(NOW);
        }

        @ParameterizedTest
        @ValueSource(ints = {3600, 3601})
        @DisplayName("should log five outstanding attempts and continue only after one hour")
        void slowsUnsuccessfulCancellationAfterFiveAttempts(int elapsedSeconds, CapturedOutput output) {
            String id = rejecting(4, NOW.minusMinutes(1), null);
            remote(id, GatewayPayment.Status.PAID);
            gateway.cancellationResult = PaymentCancellationResult.DECLINED;

            rechecker.recheck(NOW);

            assertThat(attempts(id)).isEqualTo(5);
            assertThat(state(id)).isEqualTo("REJECTING");
            assertThat(errorLines(output, id)).anyMatch(line -> line.endsWith("after 5 attempts"));
            jdbc.update("UPDATE charge_payment SET last_cancel_at = ? WHERE payment_id = ?", NOW, id);
            gateway.lookups.clear();
            redis.delete(LOCK);
            rechecker.recheck(NOW.plusMinutes(59).plusSeconds(59));
            assertThat(gateway.lookups).isEmpty();
            assertThat(gateway.cancellations).hasSize(1);
            assertThat(attempts(id)).isEqualTo(5);

            redis.delete(LOCK);
            LocalDateTime sixthAttemptAt = NOW.plusSeconds(elapsedSeconds);
            rechecker.recheck(sixthAttemptAt);

            assertThat(gateway.lookups).containsExactly(id);
            assertThat(gateway.cancellations).containsExactly(new FakeGateway.Cancellation(id, AMOUNT),
                    new FakeGateway.Cancellation(id, AMOUNT));
            assertThat(attempts(id)).isEqualTo(6);
            assertThat(state(id)).isEqualTo("REJECTING");

            jdbc.update("UPDATE charge_payment SET last_cancel_at = ? WHERE payment_id = ?", sixthAttemptAt, id);
            gateway.lookups.clear();
            redis.delete(LOCK);
            rechecker.recheck(sixthAttemptAt.plusMinutes(59).plusSeconds(59));
            assertThat(gateway.lookups).isEmpty();
            assertThat(gateway.cancellations).hasSize(2);
            assertThat(attempts(id)).isEqualTo(6);

            redis.delete(LOCK);
            rechecker.recheck(sixthAttemptAt.plusHours(1));
            assertThat(gateway.lookups).containsExactly(id);
            assertThat(gateway.cancellations).hasSize(3).allMatch(new FakeGateway.Cancellation(id, AMOUNT)::equals);
            assertThat(attempts(id)).isEqualTo(7);
        }

        @Test
        @DisplayName("should credit ready payments from two minutes old and skip younger payments")
        void checksReadyAfterTwoMinutes() {
            String minute = seeded("READY", NOW.minusMinutes(1), null);
            String before = seeded("READY", NOW.minusSeconds(119), null);
            String at = seeded("READY", NOW.minusMinutes(2), null);
            String after = seeded("READY", NOW.minusSeconds(121), null);
            for (String id : List.of(minute, before, at, after)) {
                remote(id, GatewayPayment.Status.PAID);
            }

            rechecker.recheck(NOW);

            assertThat(gateway.lookups).containsExactlyInAnyOrder(at, after);
            assertThat(state(minute)).isEqualTo("READY");
            assertThat(state(before)).isEqualTo("READY");
            for (String id : List.of(at, after)) {
                assertThat(state(id)).isEqualTo("CREDITED");
                assertThat(chargeRows(id)).isEqualTo(1);
                assertThat(checkedAt(id)).isEqualTo(NOW);
            }
            assertThat(points.balance(memberId)).isEqualTo(10_000L);
        }

        @Test
        @DisplayName("should expire ready payments from thirty minutes old when the gateway is ready or returns not found")
        void expiresUnstartedAfterThirtyMinutes() {
            for (GatewayPayment.Status gatewayStatus : new GatewayPayment.Status[]{null, GatewayPayment.Status.READY}) {
                String before = seeded("READY", NOW.minusMinutes(30).plusSeconds(1), null);
                String at = seeded("READY", NOW.minusMinutes(30), null);
                String after = seeded("READY", NOW.minusMinutes(30).minusSeconds(1), null);
                if (gatewayStatus != null) {
                    for (String id : List.of(before, at, after)) {
                        remote(id, gatewayStatus);
                    }
                }

                rechecker.recheck(NOW);
                redis.delete(LOCK);

                assertThat(gateway.lookups).contains(before, at, after);
                assertThat(state(before)).isEqualTo("READY");
                assertThat(state(at)).isEqualTo("EXPIRED");
                assertThat(state(after)).isEqualTo("EXPIRED");
                assertThat(checkedAt(at)).isEqualTo(NOW);
            }
            assertThat(points.balance(memberId)).isZero();
        }

        @Test
        @DisplayName("should preserve pending and unavailable ready payments until twenty-four hours and log their expiry")
        void givesUnresolvedPaymentsOneDay(CapturedOutput output) {
            var ages = List.of(NOW.minusMinutes(31), NOW.minusDays(1).plusSeconds(1), NOW.minusDays(1),
                    NOW.minusDays(1).minusSeconds(1));
            var pending = ages.stream().map(created -> seeded("READY", created, null)).toList();
            var unavailable = ages.stream().map(created -> seeded("READY", created, null)).toList();
            pending.forEach(id -> remote(id, GatewayPayment.Status.PENDING));
            gateway.unavailable = Set.copyOf(unavailable);

            rechecker.recheck(NOW);

            assertThat(gateway.lookups).hasSize(8).containsAll(pending).containsAll(unavailable);
            for (List<String> ids : List.of(pending, unavailable)) {
                assertThat(ids.stream().map(PortOneRecoveryIntegrationTest.this::state))
                        .containsExactly("READY", "READY", "EXPIRED", "EXPIRED");
                assertThat(ids.stream().map(PortOneRecoveryIntegrationTest.this::checkedAt)).containsOnly(NOW);
                for (String id : ids.subList(2, 4)) {
                    assertThat(errorLines(output, id)).hasSize(1);
                }
                for (String id : ids.subList(0, 2)) {
                    assertThat(errorLines(output, id)).isEmpty();
                }
            }
            assertThat(points.balance(memberId)).isZero();
        }

        @Test
        @DisplayName("should fail an externally cancelled payment and log the transition only once across rechecks")
        void logsExternalCancellationOnce(CapturedOutput output) {
            String id = seeded("READY", NOW.minusMinutes(2), null);
            remote(id, GatewayPayment.Status.CANCELLED);

            rechecker.recheck(NOW);
            assertThat(state(id)).isEqualTo("FAILED");
            redis.delete(LOCK);
            rechecker.recheck(NOW.plusHours(1));

            assertThat(gateway.lookups).containsExactly(id, id);
            assertThat(state(id)).isEqualTo("FAILED");
            assertThat(errorLines(output, id)).hasSize(1);
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should credit expired and failed payments checked at least one hour ago within their first day")
        void checksLatePaymentsHourlyWithinOneDay() {
            for (String state : List.of("EXPIRED", "FAILED")) {
                String early = seeded(state, NOW.minusHours(3), NOW.minusHours(1).plusSeconds(1));
                String due = seeded(state, NOW.minusHours(3), NOW.minusHours(1));
                String oldCheck = seeded(state, NOW.minusHours(3), NOW.minusHours(1).minusSeconds(1));
                String lastSecond = seeded(state, NOW.minusDays(1).plusSeconds(1), null);
                String oneDay = seeded(state, NOW.minusDays(1), null);
                String older = seeded(state, NOW.minusDays(1).minusSeconds(1), null);
                for (String id : List.of(early, due, oldCheck, lastSecond, oneDay, older)) {
                    remote(id, GatewayPayment.Status.PAID);
                }

                gateway.lookups.clear();
                rechecker.recheck(NOW);
                redis.delete(LOCK);

                assertThat(gateway.lookups).containsExactlyInAnyOrder(due, oldCheck, lastSecond);
                assertThat(List.of(state(early), state(oneDay), state(older))).containsOnly(state);
                assertThat(List.of(state(due), state(oldCheck), state(lastSecond))).containsOnly("CREDITED");
                assertThat(checkedAt(due)).isEqualTo(NOW);
            }
            assertThat(points.balance(memberId)).isEqualTo(30_000L);
        }

        @Test
        @DisplayName("should let only one of two instances holding the same Redis lock round query the gateway")
        void locksAcrossInstances() throws Exception {
            String id = seeded("READY", NOW.minusMinutes(2), null);
            remote(id, GatewayPayment.Status.PAID);
            var pause = new PointPaymentIntegrationTest.FakeGateway.PausedLookup(id);
            gateway.nextLookup.set(pause);
            // 별개 클라이언트에서 같은 Redis의 잠금을 본다.
            var otherRedis = new StringRedisTemplate(redis.getRequiredConnectionFactory());
            var other = new ChargePaymentRechecker(payments, confirmation, otherRedis);
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = pool.submit(() -> rechecker.recheck(NOW));
                try {
                    await(pause.capturedLookup());
                    assertThat(redis.getExpire(LOCK, TimeUnit.SECONDS)).isBetween(1L, 55L);
                    pool.submit(() -> other.recheck(NOW)).get(5, TimeUnit.SECONDS);
                } finally {
                    pause.release().countDown();
                }
                first.get(10, TimeUnit.SECONDS);
            }
            assertThat(gateway.lookups).containsExactly(id);
            assertCredit(id);
        }

        @Test
        @DisplayName("should query at most one hundred candidates in groups of ten with ready and least recently checked payments first")
        void capsRoundAndPrioritizesOldChecks() throws Exception {
            String late = seeded("EXPIRED", NOW.minusHours(3), null);
            List<String> ready = new ArrayList<>();
            for (int i = 0; i < 101; i++) {
                ready.add(seeded("READY", NOW.minusHours(4), NOW.minusSeconds(101 - i)));
            }
            CountDownLatch firstTen = new CountDownLatch(10);
            CountDownLatch release = new CountDownLatch(1);
            Set<String> firstGroup = Set.copyOf(ready.subList(0, 10));
            gateway.onLookup = id -> {
                if (firstGroup.contains(id)) {
                    firstTen.countDown();
                    await(release);
                }
            };
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var running = pool.submit(() -> rechecker.recheck(NOW));
                try {
                    await(firstTen);
                    assertThat(gateway.lookups).hasSize(10).containsExactlyInAnyOrderElementsOf(firstGroup);
                } finally {
                    release.countDown();
                }
                running.get(30, TimeUnit.SECONDS);
            }

            assertThat(gateway.lookups).hasSize(100).containsExactlyInAnyOrderElementsOf(ready.subList(0, 100));
            assertThat(gateway.lookups).doesNotContain(late, ready.getLast());
        }

        @Test
        @DisplayName("should stop starting new lookups when the round reaches forty-five seconds")
        void stopsAtRoundDeadline() {
            List<String> firstGroup = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                firstGroup.add(seeded("READY", NOW.minusHours(2), null));
            }
            String next = seeded("READY", NOW.minusHours(1), null);
            AtomicLong nanoseconds = new AtomicLong();
            gateway.onLookup = id -> nanoseconds.set(TimeUnit.SECONDS.toNanos(45));

            rechecker.recheck(NOW, nanoseconds::get);

            assertThat(gateway.lookups).hasSizeBetween(1, 10).allMatch(firstGroup::contains);
            assertThat(gateway.lookups).doesNotContain(next);
            assertThat(checkedAt(next)).isNull();
        }

        @Test
        @DisplayName("should skip the gateway lookup when a latch holds the local payment read until the round clock reaches forty-five seconds")
        void skipsGatewayAfterSlowLocalRead() throws Exception {
            String id = seeded("READY", NOW.minusMinutes(2), null);
            remote(id, GatewayPayment.Status.PAID);
            var nanoseconds = new AtomicLong();
            var read = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            ChargePaymentMapper delayed = mock(ChargePaymentMapper.class, delegatesTo(payments));
            doAnswer(call -> {
                var payment = payments.find(id);
                read.countDown();
                await(release);
                return payment;
            }).when(delayed).find(id);
            var delayedConfirmation = new PaymentService(delayed, points, gateway, settlement, "", "", "");
            var job = new ChargePaymentRechecker(delayed, delayedConfirmation, redis);

            try (var pool = Executors.newSingleThreadExecutor()) {
                var running = pool.submit(() -> job.recheck(NOW, nanoseconds::get));
                try {
                    await(read);
                    nanoseconds.set(TimeUnit.SECONDS.toNanos(45));
                } finally {
                    release.countDown();
                }
                running.get(10, TimeUnit.SECONDS);
            }

            assertThat(gateway.lookups).isEmpty();
            assertThat(checkedAt(id)).isNull();
            assertThat(state(id)).isEqualTo("READY");
            assertThat(chargeRows(id)).isZero();
        }

        @Test
        @DisplayName("should keep the payment ready when a latch pauses the older READY recheck after marking it until its Redis lock expires and another recheck records PENDING")
        void preservesNewerPendingAcrossExpiredLock() throws Exception {
            String id = seeded("READY", NOW.minusMinutes(31), null);
            remote(id, GatewayPayment.Status.READY);
            var marked = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            ChargePaymentMapper delayed = mock(ChargePaymentMapper.class, delegatesTo(payments));
            doAnswer(call -> {
                payments.markRechecked(id, NOW);
                marked.countDown();
                await(release);
                return null;
            }).when(delayed).markRechecked(id, NOW);
            var older = new ChargePaymentRechecker(delayed, confirmation, redis);
            var newerRedis = new StringRedisTemplate(redis.getRequiredConnectionFactory());
            var newer = new ChargePaymentRechecker(payments, confirmation, newerRedis);
            LocalDateTime nextRound = NOW.plusMinutes(1);

            try (var pool = Executors.newSingleThreadExecutor()) {
                var first = pool.submit(() -> older.recheck(NOW));
                try {
                    await(marked);
                    assertThat(checkedAt(id)).isEqualTo(NOW);
                    assertThat(redis.expire(LOCK, Duration.ZERO)).isTrue();
                    remote(id, GatewayPayment.Status.PENDING);
                    newer.recheck(nextRound);
                    assertThat(checkedAt(id)).isEqualTo(nextRound);
                    assertThat(state(id)).isEqualTo("READY");
                } finally {
                    release.countDown();
                }
                first.get(10, TimeUnit.SECONDS);
            }

            assertThat(gateway.lookups).containsExactly(id, id);
            assertThat(checkedAt(id)).isEqualTo(nextRound);
            assertThat(state(id)).isEqualTo("READY");
            assertThat(chargeRows(id)).isZero();
        }
    }

    private static String paidEvent(String id) {
        return event("Transaction.Paid", id);
    }

    private static String event(String type, String id) {
        return """
                {
                  "type": "%s",
                  "timestamp": "2001-01-02T12:00:00Z",
                  "data": {"paymentId": "%s", "transactionId": "tx-test", "storeId": "store-test"}
                }
                """.formatted(type, id);
    }

    private static String padded(String event, int bytes) {
        return event + " ".repeat(bytes - event.length());
    }

    private MockHttpServletRequestBuilder signed(String event) throws Exception {
        return signed(event, event, "test-" + key(), Instant.now().getEpochSecond());
    }

    private static MockHttpServletRequestBuilder signed(String body, String signedBody, String id, long timestamp)
            throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("unit-test-webhook".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String message = id + "." + timestamp + "." + signedBody;
        String signature = Base64.getEncoder().encodeToString(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        return post(WEBHOOK).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("webhook-id", id).header("webhook-timestamp", timestamp)
                .header("webhook-signature", "v1," + signature);
    }

    private void expectInvalid(MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WEBHOOK_SIGNATURE_INVALID"));
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", "abcd1234"))))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("SESSION");
    }

    private String seeded(String state, LocalDateTime createdAt, LocalDateTime checkedAt) {
        String id = key();
        jdbc.update("""
                INSERT INTO charge_payment (payment_id, member_id, method, amount, status, created_at, last_checked_at)
                VALUES (?, ?, 'KAKAOPAY', ?, ?, ?, ?)
                """, id, memberId, AMOUNT, state, createdAt, checkedAt);
        return id;
    }

    private String rejecting(int attempts, LocalDateTime lastCancel, LocalDateTime lastCheck) {
        String id = seeded("REJECTING", NOW.minusHours(2), lastCheck);
        jdbc.update("""
                UPDATE charge_payment SET reject_reason = 'LIMIT', cancel_attempts = ?,
                    cancel_requested_at = ?, last_cancel_at = ? WHERE payment_id = ?
                """, attempts, NOW.minusHours(2), lastCancel, id);
        return id;
    }

    private int attempts(String id) {
        return jdbc.queryForObject("SELECT cancel_attempts FROM charge_payment WHERE payment_id = ?", Integer.class, id);
    }

    private org.springframework.test.web.servlet.ResultActions complete(Cookie owner, String id) throws Exception {
        return mvc.perform(post(PAYMENT + id + "/complete").header("Origin", ORIGIN).cookie(owner))
                .andExpect(status().isOk());
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private void remote(String id, GatewayPayment.Status status) {
        gateway.payments.put(id, new GatewayPayment(status, AMOUNT, "KRW", "TEST", REMOTE_CHANGE));
    }

    private String state(String id) {
        return jdbc.queryForObject("SELECT status FROM charge_payment WHERE payment_id = ?", String.class, id);
    }

    private LocalDateTime checkedAt(String id) {
        return jdbc.queryForObject("SELECT last_checked_at FROM charge_payment WHERE payment_id = ?",
                (row, index) -> row.getObject(1, LocalDateTime.class), id);
    }

    private int chargeRows(String id) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM point_ledger l JOIN charge_payment p ON p.id = l.charge_payment_id
                WHERE p.payment_id = ? AND l.kind = 'CHARGE'
                """, Integer.class, id);
    }

    private void assertCredit(String id) {
        assertThat(state(id)).isEqualTo("CREDITED");
        assertThat(points.balance(memberId)).isEqualTo(5_000L);
        assertThat(chargeRows(id)).isEqualTo(1);
    }

    private static List<String> errorLines(CapturedOutput output, String id) {
        return output.getAll().lines().filter(line -> line.contains(" ERROR ") && line.contains(id)).toList();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test latch timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("test latch interrupted", e);
        }
    }
}
