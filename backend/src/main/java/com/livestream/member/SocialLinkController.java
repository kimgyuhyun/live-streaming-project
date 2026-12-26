package com.livestream.member;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/social")
class SocialLinkController {

    @GetMapping
    LinkedSocialAccounts linked(@AuthenticationPrincipal LoginMember loginMember) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping("/{provider}/start")
    SocialStartResponse start(@PathVariable String provider,
                              @RequestBody(required = false) SocialLinkRequest body,
                              @AuthenticationPrincipal LoginMember loginMember, HttpServletRequest request) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping("/{provider}/unlink")
    ResponseEntity<Void> unlink(@PathVariable String provider,
                                @RequestBody(required = false) SocialLinkRequest body,
                                @AuthenticationPrincipal LoginMember loginMember, HttpServletRequest request) {
        throw new UnsupportedOperationException("not implemented");
    }
}
