package com.livestream.donation;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.LoginMember;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

// 내 보유 포인트·충전(#72). 비로그인은 SecurityConfig의 anyRequest().authenticated()가 401로 막는다
@RestController
class PointController {

    private static final String CHARGE_PATH = "/api/me/points/charges";

    private final PointService pointService;
    private final PointRequestGuard pointRequestGuard;
    private final boolean freeChargeEnabled;
    private final List<PaymentMethod> paymentMethods;

    PointController(PointService pointService, PointRequestGuard pointRequestGuard,
                    @Value("${app.charge.free-enabled}") boolean freeChargeEnabled,
                    @Value("${app.portone.api-secret}") String portoneSecret,
                    @Value("${app.portone.kakaopay-channel-key}") String kakaoChannelKey,
                    @Value("${app.portone.tosspayments-channel-key}") String tossChannelKey,
                    @Value("${app.portone.nicepayments-channel-key}") String niceChannelKey) {
        this.pointService = pointService;
        this.pointRequestGuard = pointRequestGuard;
        this.freeChargeEnabled = freeChargeEnabled;
        this.paymentMethods = PaymentMethod.available(portoneSecret, Map.of(
                PaymentMethod.KAKAOPAY, kakaoChannelKey,
                PaymentMethod.TOSSPAYMENTS, tossChannelKey,
                PaymentMethod.NICEPAYMENTS, niceChannelKey));
    }

    @GetMapping("/api/me/points")
    PointBalanceResponse balance(@AuthenticationPrincipal LoginMember loginMember) {
        return new PointBalanceResponse(pointService.balance(loginMember.id()));
    }

    @GetMapping("/api/me/points/charge-options")
    ChargeOptionsResponse chargeOptions() {
        return new ChargeOptionsResponse(paymentMethods, freeChargeEnabled);
    }

    record ChargeOptionsResponse(List<PaymentMethod> methods, boolean freeCharge) {
    }

    // 켜진 무료 충전은 같은 Idempotency-Key로 다시 오면 처음 결과를 돌려준다(#74, PRD D2)
    @PostMapping(CHARGE_PATH)
    ResponseEntity<String> charge(@RequestHeader(name = PointRequestKeys.HEADER, required = false) String key,
                                  @RequestBody ChargeRequest request,
                                  @AuthenticationPrincipal LoginMember loginMember) {
        if (!freeChargeEnabled) {
            throw new BusinessException(ErrorCode.FREE_CHARGE_DISABLED);
        }
        PointRequestCommand command = new PointRequestCommand(loginMember.id(), PointRequestKeys.require(key),
                PointRequestKind.CHARGE, RequestFingerprint.of(CHARGE_PATH, request.canonical()));
        return pointRequestGuard.handle(command, () -> pointService.charge(loginMember.id(), request.amount()))
                .toResponseEntity();
    }
}
