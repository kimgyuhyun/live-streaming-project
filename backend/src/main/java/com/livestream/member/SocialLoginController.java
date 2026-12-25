package com.livestream.member;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/social")
class SocialLoginController {

    @GetMapping
    SocialLoginOptions options() {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping("/{provider}/start")
    SocialStartResponse start(@PathVariable String provider, @AuthenticationPrincipal LoginMember loginMember,
                              HttpServletRequest request) {
        throw new UnsupportedOperationException("not implemented");
    }

    @GetMapping("/{provider}/callback")
    ResponseEntity<Void> callback(@PathVariable String provider, @RequestParam(required = false) String code,
                                  @RequestParam(required = false) String state,
                                  @RequestParam(required = false) String error,
                                  @AuthenticationPrincipal LoginMember loginMember,
                                  HttpServletRequest request, HttpServletResponse response) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping("/signup")
    MemberResponse signUp(@Valid @RequestBody SocialSignUpRequest body,
                          @AuthenticationPrincipal LoginMember loginMember,
                          HttpServletRequest request, HttpServletResponse response) {
        throw new UnsupportedOperationException("not implemented");
    }
}
