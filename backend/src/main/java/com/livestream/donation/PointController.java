package com.livestream.donation;

import com.livestream.member.LoginMember;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PointController {

    private final PointService pointService;

    PointController(PointService pointService) {
        this.pointService = pointService;
    }

    @GetMapping("/api/me/points")
    PointBalanceResponse balance(@AuthenticationPrincipal LoginMember loginMember) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping("/api/me/points/charges")
    ResponseEntity<ChargeResponse> charge(@RequestBody ChargeRequest request,
                                          @AuthenticationPrincipal LoginMember loginMember) {
        throw new UnsupportedOperationException("not implemented");
    }
}
