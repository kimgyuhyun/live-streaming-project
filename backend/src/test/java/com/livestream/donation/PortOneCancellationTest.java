package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.portone.sdk.server.payment.CancelPaymentResponse;
import io.portone.sdk.server.payment.CancelRequester;
import io.portone.sdk.server.payment.PaymentClient;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class PortOneCancellationTest {

    private static final String PAYMENT = "test-payment";
    private static final String REASON = "포인트 충전 결제 취소";
    private final ObjectMapper json = new ObjectMapper();

    @Nested
    class Cancel {

        private HttpServer server;
        private PaymentClient client;
        private final AtomicReference<RemoteResponse> remote = new AtomicReference<>();
        private final AtomicReference<Request> received = new AtomicReference<>();

        @BeforeEach
        void startLocalApi() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    received.set(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                            new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                    RemoteResponse response = remote.get();
                    byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(response.status(), body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            client = new PaymentClient("fixture-secret", "http://127.0.0.1:" + server.getAddress().getPort(), "test-store");
        }

        @AfterEach
        void stopLocalApi() {
            client.close();
            server.stop(0);
        }

        @Test
        @DisplayName("should request a full cancellation and classify the SDK cancellation statuses")
        void classifiesPaymentCancellation() throws Exception {
            for (var outcome : List.of(new Outcome("SUCCEEDED", PaymentCancellationResult.SUCCEEDED),
                    new Outcome("FAILED", PaymentCancellationResult.DECLINED),
                    new Outcome("REQUESTED", PaymentCancellationResult.UNKNOWN))) {
                remote.set(new RemoteResponse(200, """
                        {"cancellation": {"status": "%s", "id": "test-cancel", "totalAmount": 5000,
                          "taxFreeAmount": 0, "vatAmount": 0, "reason": "test",
                          "requestedAt": "2026-12-14T00:00:00Z", "cancelledAt": "2026-12-14T00:00:01Z"}}
                        """.formatted(outcome.status())));

                assertThat(PortOneCancellation.cancel(client, PAYMENT, 5_000L)).isEqualTo(outcome.result());

                Request request = received.get();
                assertThat(request.method()).isEqualTo("POST");
                assertThat(request.path()).isEqualTo("/payments/test-payment/cancel");
                var body = json.readTree(request.body());
                assertThat(body.hasNonNull("amount")).isFalse();
                assertThat(body.path("currentCancellableAmount").asLong()).isEqualTo(5_000L);
            }
        }

        @Test
        @DisplayName("should recognize an already cancelled payment and classify remote HTTP errors")
        void classifiesHttpErrors() throws Exception {
            remote.set(new RemoteResponse(409, """
                    {"type": "PAYMENT_ALREADY_CANCELLED", "message": "already cancelled"}
                    """));
            assertThat(PortOneCancellation.cancel(client, PAYMENT, null)).isEqualTo(PaymentCancellationResult.SUCCEEDED);
            var body = json.readTree(received.get().body());
            assertThat(body.hasNonNull("amount")).isFalse();
            assertThat(body.hasNonNull("currentCancellableAmount")).isFalse();

            remote.set(new RemoteResponse(502, """
                    {"type": "PG_PROVIDER", "message": "unavailable", "pgCode": "error", "pgMessage": "unavailable"}
                    """));
            assertThat(PortOneCancellation.cancel(client, PAYMENT, null)).isEqualTo(PaymentCancellationResult.UNKNOWN);

            for (int status : new int[]{408, 429, 500, 503}) {
                remote.set(new RemoteResponse(status, "{}"));
                assertThat(PortOneCancellation.cancel(client, PAYMENT, null))
                        .as("HTTP %d", status).isEqualTo(PaymentCancellationResult.UNKNOWN);
            }
            for (int status : new int[]{400, 409, 422}) {
                remote.set(new RemoteResponse(status, "{}"));
                assertThat(PortOneCancellation.cancel(client, PAYMENT, null))
                        .as("HTTP %d", status).isEqualTo(PaymentCancellationResult.REQUEST_ERROR);
            }
        }

        @Test
        @DisplayName("should treat a timed out cancellation as unknown and stop waiting")
        @SuppressWarnings("unchecked")
        void stopsAwaitingTimedOutCall() throws Exception {
            var delayedClient = mock(PaymentClient.class);
            CompletableFuture<CancelPaymentResponse> delayed = mock(CompletableFuture.class);
            when(delayedClient.cancelPayment(PAYMENT, null, null, null, REASON, CancelRequester.Admin.INSTANCE,
                    null, null, null, null, null)).thenReturn(delayed);
            when(delayed.get(5, TimeUnit.SECONDS)).thenThrow(new TimeoutException());

            assertThat(PortOneCancellation.cancel(delayedClient, PAYMENT, null)).isEqualTo(PaymentCancellationResult.UNKNOWN);
            verify(delayed).cancel(true);
        }

        @Test
        @DisplayName("should detect a requested cancellation in a paid SDK lookup")
        void detectsPendingCancellationInPaidLookup() {
            var gateway = new PortOnePaymentGateway("", "");
            ReflectionTestUtils.setField(gateway, "configuredClient", client);
            String paid = """
                    {"status": "PAID", "id": "test-payment", "transactionId": "test-tx",
                      "merchantId": "test-merchant", "storeId": "test-store",
                      "channel": {"type": "TEST", "pgProvider": "KAKAOPAY", "pgMerchantId": "test-pg"},
                      "version": "V2", "origin": {"platformType": "API", "ipAddress": "127.0.0.1"},
                      "orderName": "test", "customer": {}, "disputes": [],
                      "requestedAt": "2026-12-14T00:00:00Z", "updatedAt": "2026-12-14T00:00:01Z",
                      "statusChangedAt": "2026-12-14T00:00:01Z", "paidAt": "2026-12-14T00:00:01Z",
                      "currency": "KRW", "amount": {"total": 5000, "taxFree": 0, "discount": 0, "paid": 5000,
                        "cancelled": 0, "cancelledTaxFree": 0}, "cancellations": %s}
                    """;
            remote.set(new RemoteResponse(200, paid.formatted("[]")));
            assertThat(gateway.findPayment(PAYMENT)).hasValueSatisfying(payment -> {
                assertThat(payment.status()).isEqualTo(GatewayPayment.Status.PAID);
                assertThat(payment.cancellationPending()).isFalse();
            });

            String cancellation = """
                    [{"status": "%s", "id": "test-cancel", "totalAmount": 5000, "taxFreeAmount": 0,
                      "vatAmount": 0, "reason": "test", "requestedAt": "2026-12-14T00:00:02Z"}]
                    """;
            remote.set(new RemoteResponse(200, paid.formatted(cancellation.formatted("FAILED"))));
            assertThat(gateway.findPayment(PAYMENT)).hasValueSatisfying(payment ->
                    assertThat(payment.cancellationPending()).isFalse());

            remote.set(new RemoteResponse(200, paid.formatted(cancellation.formatted("REQUESTED"))));
            assertThat(gateway.findPayment(PAYMENT)).hasValueSatisfying(payment ->
                    assertThat(payment.cancellationPending()).isTrue());
        }
    }

    private record Outcome(String status, PaymentCancellationResult result) {}
    private record RemoteResponse(int status, String body) {}
    private record Request(String method, String path, String body) {}
}
