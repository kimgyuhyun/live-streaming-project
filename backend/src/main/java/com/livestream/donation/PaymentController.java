package com.livestream.donation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.member.LoginMember;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentController {

    private static final String PAYMENT_PATH = "/api/me/points/payments";

    private final PaymentService payments;
    private final PointRequestGuard requests;
    private final ObjectMapper json;

    PaymentController(PaymentService payments, PointRequestGuard requests, ObjectMapper json) {
        this.payments = payments;
        this.requests = requests;
        this.json = json;
    }

    @PostMapping(PAYMENT_PATH)
    ResponseEntity<String> startPayment(@RequestHeader(name = PointRequestKeys.HEADER, required = false) String key,
                                       @RequestBody StartPaymentRequest request,
                                       @AuthenticationPrincipal LoginMember loginMember) {
        PointRequestCommand command = new PointRequestCommand(loginMember.id(), PointRequestKeys.require(key),
                PointRequestKind.PAYMENT, RequestFingerprint.of(PAYMENT_PATH, request.canonical()));
        StoredResponse response = requests.handle(command, () -> payments.start(loginMember.id(), request));
        if (response.status() == 201) {
            payments.ensureRegistered(paymentId(response));
        }
        return response.toResponseEntity();
    }

    @PostMapping(PAYMENT_PATH + "/{paymentId}/complete")
    PaymentCompletionResponse completePayment(@PathVariable String paymentId,
                                              @AuthenticationPrincipal LoginMember loginMember) {
        return payments.complete(loginMember.id(), paymentId);
    }

    @PostMapping(PAYMENT_PATH + "/{paymentId}/cancel")
    ResponseEntity<?> cancelPayment(@RequestHeader(name = PointRequestKeys.HEADER, required = false) String key,
                                    @PathVariable String paymentId, @AuthenticationPrincipal LoginMember member) {
        String path = PAYMENT_PATH + "/" + paymentId + "/cancel";
        PointRequestCommand command = new PointRequestCommand(member.id(), PointRequestKeys.require(key),
                PointRequestKind.CANCEL, RequestFingerprint.of(path, ""));
        StoredResponse response = requests.handle(command, () -> payments.acceptCancellation(member.id(), paymentId));
        if (response.status() != 200) {
            return response.toResponseEntity();
        }
        return ResponseEntity.ok(payments.cancelAfterAcceptance(member.id(), paymentId));
    }

    private String paymentId(StoredResponse response) {
        try {
            return json.readValue(response.body(), StartPaymentResponse.class).paymentId();
        } catch (JsonProcessingException unreadable) {
            throw new IllegalStateException("Stored payment response is invalid", unreadable);
        }
    }
}
