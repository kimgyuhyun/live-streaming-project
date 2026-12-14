package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import io.portone.sdk.server.errors.WebhookVerificationException;
import io.portone.sdk.server.webhook.Webhook;
import io.portone.sdk.server.webhook.WebhookTransaction;
import io.portone.sdk.server.webhook.WebhookVerifier;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PortOneWebhookController {

    private static final int MAX_BODY_BYTES = 64 * 1024;

    private final PaymentService payments;
    private final WebhookVerifier verifier;

    PortOneWebhookController(PaymentService payments, @Value("${app.portone.webhook-secret}") String secret) {
        this.payments = payments;
        this.verifier = secret.isBlank() ? null : new WebhookVerifier(secret);
    }

    @PostMapping("/api/webhooks/portone")
    ResponseEntity<Map<String, PaymentStatus>> receive(HttpServletRequest request) throws IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            return ResponseEntity.status(413).build();
        }
        if (verify(request, body) instanceof WebhookTransaction transaction) {
            try {
                PaymentStatus status = payments.confirm(transaction.getData().getPaymentId());
                if (status == PaymentStatus.REJECTING || status == PaymentStatus.REJECTED) {
                    return ResponseEntity.ok(Map.of("status", status));
                }
            } catch (BusinessException e) {
                if (e.getCode() != ErrorCode.PAYMENT_NOT_FOUND) {
                    throw e;
                }
            } catch (PaymentGatewayException e) {
                throw new BusinessException(ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE);
            }
        }
        return ResponseEntity.ok().build();
    }

    private Webhook verify(HttpServletRequest request, byte[] body) {
        if (verifier == null) {
            throw new BusinessException(ErrorCode.WEBHOOK_SIGNATURE_INVALID);
        }
        try {
            // JSON을 파싱하기 전 원문을 검증한다. 잘못 인코딩된 바이트도 치환하지 않는다.
            String original = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
            return verifier.verify(original, request.getHeader(WebhookVerifier.HEADER_ID),
                    request.getHeader(WebhookVerifier.HEADER_SIGNATURE), request.getHeader(WebhookVerifier.HEADER_TIMESTAMP));
        } catch (WebhookVerificationException | CharacterCodingException | IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.WEBHOOK_SIGNATURE_INVALID);
        }
    }
}
