package com.livestream.donation;

import io.portone.sdk.server.common.Currency;
import io.portone.sdk.server.errors.PaymentNotFoundException;
import io.portone.sdk.server.payment.CancelledPayment;
import io.portone.sdk.server.payment.FailedPayment;
import io.portone.sdk.server.payment.PaidPayment;
import io.portone.sdk.server.payment.PartialCancelledPayment;
import io.portone.sdk.server.payment.PayPendingPayment;
import io.portone.sdk.server.payment.Payment;
import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.payment.ReadyPayment;
import io.portone.sdk.server.payment.RequestedPaymentCancellation;
import jakarta.annotation.PreDestroy;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class PortOnePaymentGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(PortOnePaymentGateway.class);
    private static final String API_BASE = "https://api.portone.io";
    // SDK 0.24.2의 연결·요청·소켓 제한과 별도로 애플리케이션은 최대 5초만 기다린다.
    private static final int TIMEOUT_SECONDS = 5;
    private static final String REGISTER = "preRegister";
    private static final String LOOKUP = "findPayment";

    private final PaymentClient configuredClient;

    PortOnePaymentGateway(@Value("${app.portone.api-secret}") String apiSecret,
                          @Value("${app.portone.store-id}") String storeId) {
        this.configuredClient = apiSecret.isBlank() || storeId.isBlank()
                ? null : new PaymentClient(apiSecret, API_BASE, storeId);
    }

    @Override
    public void preRegister(String paymentId, long amount) {
        await(paymentId, REGISTER, client().preRegisterPayment(paymentId, amount, null, Currency.Krw.INSTANCE));
    }

    @Override
    public Optional<GatewayPayment> findPayment(String paymentId) {
        return await(paymentId, LOOKUP, client().getPayment(paymentId)).map(PortOnePaymentGateway::classify);
    }

    @Override
    public PaymentCancellationResult cancelPayment(String paymentId, Long currentCancellableAmount) {
        if (configuredClient == null) {
            return PaymentCancellationResult.REQUEST_ERROR;
        }
        return PortOneCancellation.cancel(configuredClient, paymentId, currentCancellableAmount);
    }

    private static GatewayPayment classify(Payment payment) {
        if (payment instanceof PaidPayment paid) {
            boolean cancellationPending = paid.getCancellations() != null && paid.getCancellations().stream()
                    .anyMatch(RequestedPaymentCancellation.class::isInstance);
            return new GatewayPayment(GatewayPayment.Status.PAID, paid.getAmount().getTotal(),
                    paid.getCurrency().getValue(), paid.getChannel().getType().getValue(), paid.getStatusChangedAt(),
                    cancellationPending);
        }
        GatewayPayment.Status status = switch (payment) {
            case ReadyPayment ignored -> GatewayPayment.Status.READY;
            case PayPendingPayment ignored -> GatewayPayment.Status.PENDING;
            case FailedPayment ignored -> GatewayPayment.Status.FAILED;
            case CancelledPayment ignored -> GatewayPayment.Status.CANCELLED;
            case PartialCancelledPayment ignored -> GatewayPayment.Status.PARTIAL_CANCELLED;
            default -> GatewayPayment.Status.UNKNOWN;
        };
        return new GatewayPayment(status, 0, null, null,
                payment instanceof Payment.Recognized recognized ? recognized.getStatusChangedAt() : null);
    }

    private static <T> Optional<T> await(String paymentId, String operation, CompletableFuture<T> request) {
        long start = System.nanoTime();
        try {
            T result = request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            log.debug("PortOne payment {} {} status=OK elapsedMs={}", paymentId, operation, elapsedMillis(start));
            return Optional.of(result);
        } catch (ExecutionException failed) {
            if (LOOKUP.equals(operation) && failed.getCause() instanceof PaymentNotFoundException) {
                log.debug("PortOne payment {} {} status=404 elapsedMs={}", paymentId, operation, elapsedMillis(start));
                return Optional.empty();
            }
            throw unavailable(paymentId, operation, "REQUEST_FAILED", start);
        } catch (TimeoutException timedOut) {
            request.cancel(true);
            throw unavailable(paymentId, operation, "TIMEOUT", start);
        } catch (InterruptedException interrupted) {
            request.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable(paymentId, operation, "INTERRUPTED", start);
        }
    }

    private static PaymentGatewayException unavailable(String paymentId, String operation, String code, long start) {
        log.warn("PortOne payment {} {} status={} elapsedMs={}", paymentId, operation, code, elapsedMillis(start));
        return new PaymentGatewayException(code);
    }

    private static long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private PaymentClient client() {
        if (configuredClient == null) {
            throw new PaymentGatewayException("NOT_CONFIGURED");
        }
        return configuredClient;
    }

    @PreDestroy
    void close() {
        if (configuredClient != null) {
            configuredClient.close();
        }
    }
}
