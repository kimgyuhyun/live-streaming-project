package com.livestream.member;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// 소셜 로그인의 시작과 돌아오기(PRD member M5). 돌아오기는 내 정보에서 시작한 연결도 받는다.
// 세션에 두는 값과 이동할 주소를 맡고, 판정은 SocialLoginService가 한다
@RestController
@RequestMapping("/api/auth/social")
class SocialLoginController {

    private final SocialLoginService socialLoginService;
    private final SocialClients clients;
    private final MemberSession memberSession;
    private final SocialReturnClaim returnClaim;
    private final OAuth2AuthorizationRequestResolver requestResolver;

    SocialLoginController(SocialLoginService socialLoginService, SocialClients clients, MemberSession memberSession,
                          SocialReturnClaim returnClaim) {
        this.socialLoginService = socialLoginService;
        this.clients = clients;
        this.memberSession = memberSession;
        this.returnClaim = returnClaim;
        this.requestResolver = clients.requestResolver();
    }

    @GetMapping
    SocialLoginOptions options() {
        return socialLoginService.options();
    }

    // 새로 시작하면 앞의 진행 중인 요청을 덮는다
    @PostMapping("/{provider}/start")
    SocialStartResponse start(@PathVariable String provider, @AuthenticationPrincipal LoginMember loginMember,
                              HttpServletRequest request) {
        OAuth2AuthorizationRequest authorizationRequest = requestResolver.resolve(request, provider);
        HttpSession session = request.getSession();
        session.setAttribute(MemberSession.PENDING_SOCIAL_LOGIN,
                socialLoginService.begin(SocialProvider.fromPath(provider), authorizationRequest));
        if (loginMember == null) {
            // 버튼만 누르고 떠난 사람의 세션이 7일 남지 않게 한다. 로그인하면 MemberSession이 되돌린다
            session.setMaxInactiveInterval((int) SocialLoginService.PENDING_LIMIT.toSeconds());
        }
        return new SocialStartResponse(authorizationRequest.getAuthorizationRequestUri());
    }

    // 회사와 state가 맞지 않으면 진행 중인 요청을 남긴다. 다른 창이나 다른 사이트가 진행 중인 로그인을 끊지 못하게 한다.
    // 맞으면 한 번만 쓴다. 함께 돌아온 요청은 SocialReturnClaim이, 끝난 뒤 다시 온 요청은 세션에서 지운 것이 막는다
    @GetMapping("/{provider}/callback")
    ResponseEntity<Void> callback(@PathVariable String provider, @RequestParam(required = false) String code,
                                  @RequestParam(required = false) String state,
                                  @RequestParam(required = false) String error,
                                  @AuthenticationPrincipal LoginMember loginMember,
                                  HttpServletRequest request, HttpServletResponse response) {
        SocialProvider returned = SocialProvider.fromPath(provider);
        clients.get(returned);
        HttpSession session = request.getSession(false);
        PendingSocialLogin pending = session == null ? null
                : (PendingSocialLogin) session.getAttribute(MemberSession.PENDING_SOCIAL_LOGIN);
        if (pending == null) {
            return redirect((loginMember == null ? "/login" : "/me/profile") + query(SocialLoginFailure.EXPIRED));
        }
        boolean linking = pending.linkMemberId() != null;
        String startedFrom = linking ? "/me/profile" : "/login";
        if (pending.provider() != returned || !pending.request().getState().equals(state)
                || !returnClaim.claim(state)) {
            return redirect(startedFrom + query(SocialLoginFailure.EXPIRED));
        }
        session.removeAttribute(MemberSession.PENDING_SOCIAL_LOGIN);
        // 로그아웃하거나 다시 로그인하면 진행 중인 요청이 지워져 여기 오지 않는다. 그 처리가 빠져도 남에게 연결하지 않는다
        if (linking && (loginMember == null || pending.linkMemberId() != loginMember.id())) {
            return redirect(startedFrom + query(SocialLoginFailure.FAILED));
        }

        return switch (socialLoginService.complete(pending, code, state, error)) {
            case SocialCallbackResult.LoggedIn(MemberResponse member) -> {
                memberSession.login(member, request, response);
                yield redirect("/");
            }
            case SocialCallbackResult.NeedsNickname(PendingSocialSignUp waiting) -> {
                // 남이 미리 심어 둔 세션이면 그 ID로 기다리는 가입을 가로챌 수 있어 ID를 바꾼다
                request.changeSessionId();
                session.setAttribute(MemberSession.PENDING_SOCIAL_SIGN_UP, waiting);
                yield redirect("/signup/social");
            }
            case SocialCallbackResult.Linked() -> {
                request.changeSessionId();
                yield redirect("/me/profile?social=linked");
            }
            case SocialCallbackResult.Failed(SocialLoginFailure reason) -> redirect(startedFrom + query(reason));
        };
    }

    @PostMapping("/signup")
    MemberResponse signUp(@Valid @RequestBody SocialSignUpRequest body,
                          @AuthenticationPrincipal LoginMember loginMember,
                          HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        PendingSocialSignUp pending = session == null ? null
                : (PendingSocialSignUp) session.getAttribute(MemberSession.PENDING_SOCIAL_SIGN_UP);
        MemberResponse member = socialLoginService.signUp(pending, loginMember == null ? null : loginMember.id(),
                body.nickname());
        if (pending != null) {
            memberSession.login(member, request, response);
        }
        return member;
    }

    private static String query(SocialLoginFailure reason) {
        return "?social=" + reason.name().toLowerCase(Locale.ROOT);
    }

    // 상대 주소로 보낸다. 앞단 프록시의 주소를 몰라도 되고 요청의 Host가 섞이지 않는다
    private static ResponseEntity<Void> redirect(String path) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(path)).build();
    }
}
