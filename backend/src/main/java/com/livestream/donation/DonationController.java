package com.livestream.donation;

import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

// 후원(#73). 비로그인은 SecurityConfig의 anyRequest().authenticated()가 401로 막는다
@RestController
class DonationController {

    private final DonationService donationService;

    DonationController(DonationService donationService) {
        this.donationService = donationService;
    }

    @PostMapping("/api/channels/{channelId}/donations")
    ResponseEntity<DonationResponse> donate(@PathVariable long channelId, @RequestBody DonationRequest request,
                                            @AuthenticationPrincipal LoginMember loginMember) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(donationService.donate(loginMember.id(), channelId, request.amount(), request.message()));
    }
}
