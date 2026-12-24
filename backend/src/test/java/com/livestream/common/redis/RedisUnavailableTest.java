package com.livestream.common.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisLoadingException;
import java.sql.SQLTimeoutException;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

class RedisUnavailableTest {

    @Nested
    @DisplayName("matches")
    class Matches {

        @ParameterizedTest
        @MethodSource("com.livestream.common.redis.RedisUnavailableTest#unavailable")
        @DisplayName("should be true when Redis cannot be reached, does not answer, rejects while disconnected or is still loading")
        void unavailable(DataAccessException failure) {
            assertThat(RedisUnavailable.matches(failure)).isTrue();
        }

        @ParameterizedTest
        @MethodSource("com.livestream.common.redis.RedisUnavailableTest#others")
        @DisplayName("should be false when the command itself is wrong or the failure is not from Redis")
        void others(DataAccessException failure) {
            assertThat(RedisUnavailable.matches(failure)).isFalse();
        }
    }

    private static Stream<DataAccessException> unavailable() {
        return Stream.of(new RedisConnectionFailureException("offline"), new QueryTimeoutException("timed out"),
                new RedisSystemException("rejected", new RedisException("Currently not connected. Commands are rejected.")),
                new RedisSystemException("loading", new RedisLoadingException("LOADING")));
    }

    private static Stream<DataAccessException> others() {
        return Stream.of(new RedisSystemException("script", new RedisCommandExecutionException("ERR script")),
                new DuplicateKeyException("ORA-00001"),
                new QueryTimeoutException("ORA-01013", new SQLTimeoutException("ORA-01013")));
    }
}
