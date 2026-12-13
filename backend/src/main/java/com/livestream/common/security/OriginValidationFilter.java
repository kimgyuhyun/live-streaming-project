package com.livestream.common.security;

import com.livestream.common.error.ErrorCode;
import com.livestream.common.error.ErrorResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

// 상태를 바꾸는 요청은 Origin(없으면 Referer)이 허용 목록에 있을 때만 통과시킨다.
// 브라우저는 상태 변경 요청에 Origin을 붙이므로, 출처를 알 수 없는 요청은 통과시킬 근거가 없다.
class OriginValidationFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    // MediaMTX가 도커 내부망으로 부르는 경로. 브라우저 요청이 아니라 Origin·Referer가 없다. nginx가 넘기지 않는다(PRD channel)
    private static final RequestMatcher INTERNAL = PathPatternRequestMatcher.withDefaults().matcher("/internal/**");
    // PortOne 서버가 발송하며, 컨트롤러에서 본문과 서명 헤더를 검증한다.
    private static final RequestMatcher PORTONE_WEBHOOK = PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.POST, "/api/webhooks/portone");

    private final List<String> allowedOrigins;

    OriginValidationFilter(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return INTERNAL.matches(request) || PORTONE_WEBHOOK.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String source = sourceOf(request);
        if (SAFE_METHODS.contains(request.getMethod()) || (source != null && allowedOrigins.contains(source))) {
            filterChain.doFilter(request, response);
            return;
        }
        ErrorResponseWriter.write(response, ErrorCode.FORBIDDEN_ORIGIN);
    }

    // Origin이 있으면 그대로, 없으면 Referer에서 "scheme://host[:port]"만 떼어 낸다
    private static String sourceOf(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null) {
            return origin;
        }
        String referer = request.getHeader("Referer");
        if (referer == null) {
            return null;
        }
        try {
            URI uri = URI.create(referer);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
