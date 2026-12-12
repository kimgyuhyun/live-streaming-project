package com.livestream.donation;

import com.livestream.member.LoginMember;
import java.util.List;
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

    PointController(PointService pointService, PointRequestGuard pointRequestGuard) {
        this.pointService = pointService;
        this.pointRequestGuard = pointRequestGuard;
    }

    @GetMapping("/api/me/points")
    PointBalanceResponse balance(@AuthenticationPrincipal LoginMember loginMember) {
        return new PointBalanceResponse(pointService.balance(loginMember.id()));
    }

    @GetMapping("/api/me/points/charge-options")
    ChargeOptionsResponse chargeOptions() {
        throw new UnsupportedOperationException("not implemented");
    }

    record ChargeOptionsResponse(List<String> methods, boolean freeCharge) {
    }

    // 같은 Idempotency-Key로 다시 오면 처음 결과(성공·저장된 실패)를 그대로 돌려준다(#74, PRD D2)
    @PostMapping(CHARGE_PATH)
    ResponseEntity<String> charge(@RequestHeader(name = PointRequestKeys.HEADER, required = false) String key,
                                  @RequestBody ChargeRequest request,
                                  @AuthenticationPrincipal LoginMember loginMember) {
        PointRequestCommand command = new PointRequestCommand(loginMember.id(), PointRequestKeys.require(key),
                PointRequestKind.CHARGE, RequestFingerprint.of(CHARGE_PATH, request.canonical()));
        return pointRequestGuard.handle(command, () -> pointService.charge(loginMember.id(), request.amount()))
                .toResponseEntity();
    }
}
