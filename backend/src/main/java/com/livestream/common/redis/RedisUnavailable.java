package com.livestream.common.redis;

import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisLoadingException;
import java.sql.SQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

// Redis에 닿지 못했는지 가른다. Redis 장애를 통과시키거나 503으로 바꾸는 곳은 모두 이 판정을 쓴다
public final class RedisUnavailable {

    private RedisUnavailable() {
    }

    // 연결이 끊긴 동안 거절된 명령(RedisConfig)은 RedisSystemException으로 온다.
    // 명령 자체의 오류(Lua 등)도 같은 예외지만 장애가 아니라 버그이므로 뺀다. 재시작한 Redis가 데이터를 읽는 중이면 장애다
    public static boolean matches(DataAccessException failure) {
        if (failure instanceof RedisSystemException) {
            Throwable cause = failure.getCause();
            return !(cause instanceof RedisCommandExecutionException) || cause instanceof RedisLoadingException;
        }
        // DB의 시간 초과도 같은 예외로 온다
        return failure instanceof RedisConnectionFailureException
                || failure instanceof QueryTimeoutException && !(failure.getCause() instanceof SQLException);
    }
}
