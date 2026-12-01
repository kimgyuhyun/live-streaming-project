package com.livestream.donation;

import com.livestream.member.LoginMember;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

// 후원(#73). 비로그인은 SecurityConfig의 anyRequest().authenticated()가 401로 막는다
@RestController
class DonationController {

    private final DonationService donationService;
    private final PointRequestGuard pointRequestGuard;

    DonationController(DonationService donationService, PointRequestGuard pointRequestGuard) {
        this.donationService = donationService;
        this.pointRequestGuard = pointRequestGuard;
    }

    // 같은 Idempotency-Key로 다시 오면 처음 결과(성공·저장된 실패)를 그대로 돌려준다(#74, PRD D2).
    // 지문에 경로(채널)가 들어가 같은 키로 다른 채널에 보내면 422다
    @PostMapping("/api/channels/{channelId}/donations")
    ResponseEntity<String> donate(@PathVariable long channelId,
                                  @RequestHeader(name = PointRequestKeys.HEADER, required = false) String key,
                                  @RequestBody DonationRequest request,
                                  @AuthenticationPrincipal LoginMember loginMember) {
        String path = "/api/channels/" + channelId + "/donations";
        PointRequestCommand command = new PointRequestCommand(loginMember.id(), PointRequestKeys.require(key),
                PointRequestKind.DONATION, RequestFingerprint.of(path, request.canonical()));
        return pointRequestGuard.handle(command,
                        () -> donationService.donate(loginMember.id(), channelId, request.amount(), request.message()))
                .toResponseEntity();
    }
}
