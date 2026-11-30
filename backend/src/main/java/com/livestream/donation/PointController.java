package com.livestream.donation;

import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

// 내 보유 포인트·충전(#72). 비로그인은 SecurityConfig의 anyRequest().authenticated()가 401로 막는다
@RestController
class PointController {

    private final PointService pointService;

    PointController(PointService pointService) {
        this.pointService = pointService;
    }

    @GetMapping("/api/me/points")
    PointBalanceResponse balance(@AuthenticationPrincipal LoginMember loginMember) {
        return new PointBalanceResponse(pointService.balance(loginMember.id()));
    }

    @PostMapping("/api/me/points/charges")
    ResponseEntity<ChargeResponse> charge(@RequestBody ChargeRequest request,
                                          @AuthenticationPrincipal LoginMember loginMember) {
        return ResponseEntity.status(HttpStatus.CREATED).body(pointService.charge(loginMember.id(), request.amount()));
    }
}
