package com.livestream.member;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 내 정보의 소셜 계정 연결과 해제(PRD member M5). 돌아오는 요청은 로그인과 함께 SocialLoginController가 받는다.
// 로그인한 요청이라 세션이 늘 있다
@RestController
@RequestMapping("/api/me/social")
class SocialLinkController {

    private final SocialLinkService socialLinkService;
    private final OAuth2AuthorizationRequestResolver requestResolver;

    SocialLinkController(SocialLinkService socialLinkService, SocialClients clients) {
        this.socialLinkService = socialLinkService;
        this.requestResolver = clients.requestResolver();
    }

    @GetMapping
    LinkedSocialAccounts linked(@AuthenticationPrincipal LoginMember loginMember) {
        return socialLinkService.linked(loginMember.id());
    }

    // 새로 시작하면 앞의 진행 중인 요청을 덮는다
    @PostMapping("/{provider}/start")
    SocialStartResponse start(@PathVariable String provider,
                              @Valid @RequestBody(required = false) SocialLinkRequest body,
                              @AuthenticationPrincipal LoginMember loginMember, HttpServletRequest request) {
        OAuth2AuthorizationRequest authorizationRequest = requestResolver.resolve(request, provider);
        HttpSession session = request.getSession(false);
        session.setAttribute(MemberSession.PENDING_SOCIAL_LOGIN, socialLinkService.begin(loginMember.id(),
                SocialProvider.fromPath(provider), authorizationRequest, proof(body, session, request)));
        return new SocialStartResponse(authorizationRequest.getAuthorizationRequestUri());
    }

    @PostMapping("/{provider}/unlink")
    ResponseEntity<Void> unlink(@PathVariable String provider,
                                @Valid @RequestBody(required = false) SocialLinkRequest body,
                                @AuthenticationPrincipal LoginMember loginMember, HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        socialLinkService.unlink(loginMember.id(), SocialProvider.fromPath(provider), session.getId(),
                proof(body, session, request));
        return ResponseEntity.noContent().build();
    }

    private static IdentityProof proof(SocialLinkRequest body, HttpSession session, HttpServletRequest request) {
        return new IdentityProof(body == null ? null : body.currentPassword(),
                (Instant) session.getAttribute(MemberSession.LOGGED_IN_AT), request.getRemoteAddr());
    }
}
