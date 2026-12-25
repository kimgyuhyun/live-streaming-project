package com.livestream.member;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 로그아웃은 SecurityConfig의 로그아웃 필터가 처리한다
@RestController
@RequestMapping("/api/auth")
class AuthController {

    private final MemberService memberService;
    private final MemberSession memberSession;

    AuthController(MemberService memberService, MemberSession memberSession) {
        this.memberService = memberService;
        this.memberSession = memberSession;
    }

    @PostMapping("/login")
    MemberResponse login(@Valid @RequestBody LoginRequest request,
                         HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        // 실제 사용자 IP. nginx가 넘긴 X-Forwarded-For를 Tomcat이 옮겨 둔다(forward-headers-strategy: native)
        MemberResponse member = memberService.login(request, httpRequest.getRemoteAddr());
        memberSession.login(member, httpRequest, httpResponse);
        return member;
    }
}
