package com.livestream.common.redis;

import com.livestream.common.error.ErrorCode;
import com.livestream.common.error.ErrorResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

// Redis에 닿지 못해 처리하지 못한 요청에 500 대신 503을 준다.
// 세션은 컨트롤러보다 앞에서 읽으므로 @RestControllerAdvice가 받지 못한다. 세션 필터보다 앞에 두어 둘 다 받는다
@Component
@Order(SessionRepositoryFilter.DEFAULT_ORDER - 1)
class RedisUnavailableFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RedisUnavailableFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (DataAccessException | ServletException failure) {
            // 컨트롤러에서 난 예외는 DispatcherServlet이 ServletException으로 감싼다
            Throwable cause = failure instanceof ServletException ? failure.getCause() : failure;
            if (response.isCommitted()
                    || !(cause instanceof DataAccessException dataAccess && RedisUnavailable.matches(dataAccess))) {
                throw failure;
            }
            log.error("Redis unavailable", cause);
            // 아직 보내지 않은 본문을 버린다. 응답을 다 쓴 뒤 세션을 저장하다 실패할 수도 있다
            response.reset();
            ErrorResponseWriter.write(response, ErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
