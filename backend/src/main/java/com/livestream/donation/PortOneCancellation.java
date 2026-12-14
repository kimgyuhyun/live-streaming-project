package com.livestream.donation;

import io.portone.sdk.server.errors.CancelPaymentException;
import io.portone.sdk.server.errors.PaymentAlreadyCancelledException;
import io.portone.sdk.server.errors.PgProviderException;
import io.portone.sdk.server.errors.UnknownException;
import io.portone.sdk.server.payment.CancelRequester;
import io.portone.sdk.server.payment.FailedPaymentCancellation;
import io.portone.sdk.server.payment.PaymentClient;
import io.portone.sdk.server.payment.SucceededPaymentCancellation;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

final class PortOneCancellation {

    private static final int TIMEOUT_SECONDS = 5;
    private static final String REASON = "포인트 충전 결제 취소";
    // SDK 0.24.2의 UnknownException은 인식하지 못한 응답의 HTTP 상태를 메시지에만 보존한다.
    private static final Pattern UNKNOWN_HTTP = Pattern.compile("Unknown API error \\(HTTP (4\\d{2})\\)");

    private PortOneCancellation() {
    }

    static PaymentCancellationResult cancel(PaymentClient client, String paymentId, Long currentCancellableAmount) {
        // amount를 생략하면 결제의 취소 가능 금액 전부를 취소한다.
        var request = client.cancelPayment(paymentId, null, null, null, REASON, CancelRequester.Admin.INSTANCE,
                null, currentCancellableAmount, null, null, null);
        try {
            return switch (request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).getCancellation()) {
                case SucceededPaymentCancellation ignored -> PaymentCancellationResult.SUCCEEDED;
                case FailedPaymentCancellation ignored -> PaymentCancellationResult.DECLINED;
                default -> PaymentCancellationResult.UNKNOWN;
            };
        } catch (ExecutionException failed) {
            return classifyFailure(failed.getCause());
        } catch (TimeoutException timedOut) {
            request.cancel(true);
            return PaymentCancellationResult.UNKNOWN;
        } catch (InterruptedException interrupted) {
            request.cancel(true);
            Thread.currentThread().interrupt();
            return PaymentCancellationResult.UNKNOWN;
        }
    }

    private static PaymentCancellationResult classifyFailure(Throwable failure) {
        return switch (failure) {
            case PaymentAlreadyCancelledException ignored -> PaymentCancellationResult.SUCCEEDED;
            case PgProviderException ignored -> PaymentCancellationResult.UNKNOWN;
            case UnknownException unknown -> {
                var http = UNKNOWN_HTTP.matcher(unknown.getMessage());
                if (http.matches() && !http.group(1).equals("408") && !http.group(1).equals("429")) {
                    yield PaymentCancellationResult.REQUEST_ERROR;
                }
                yield PaymentCancellationResult.UNKNOWN;
            }
            case CancelPaymentException ignored -> PaymentCancellationResult.REQUEST_ERROR;
            default -> PaymentCancellationResult.UNKNOWN;
        };
    }
}
