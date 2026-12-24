package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;

import com.livestream.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 처리하지 못한 예외는 서블릿 컨테이너가 /error로 다시 보내고, 그 경로가 막혀 있으면 401이 된다.
// MockMvc는 /error로 다시 보내지 않으므로 실제 포트를 열어 비로그인으로 부른다
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class BroadcastSearchUnavailableTest {

    private static final long SNAPSHOT = 990_001;
    private static final String RANK_KEY = "viewers:" + SNAPSHOT + ":rank";
    private static final String COUNT_KEY = "viewers:" + SNAPSHOT + ":count";
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 23, 10, 0);
    private static final String SEARCH = "/api/search/broadcasts?q=rank";
    private static final String EXPLORE = "/api/broadcasts/explore?sort=LATEST";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private StringRedisTemplate redis;

    @MockitoSpyBean
    private ViewerSnapshot viewerSnapshot;

    @MockitoBean
    private BroadcastMapper mapper;

    @BeforeEach
    void publishSnapshot() {
        redis.opsForZSet().add(RANK_KEY, ViewerSnapshot.rankMember(1, START), 3);
        redis.opsForHash().put(COUNT_KEY, "1", "3");
        willReturn(Optional.of(SNAPSHOT)).given(viewerSnapshot).currentSnapshot();
    }

    private void expectUnavailable(String path) {
        ResponseEntity<Map> response = http.getForEntity(path, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).containsEntry("code", "VIEWER_COUNT_UNAVAILABLE");
    }

    @Nested
    @DisplayName("GET /api/search/broadcasts, GET /api/broadcasts/explore")
    class Unavailable {

        @ParameterizedTest
        @ValueSource(strings = {SEARCH, EXPLORE})
        @DisplayName("should answer 503 with code VIEWER_COUNT_UNAVAILABLE to a guest when the snapshot expires between choosing it and reading its counts")
        void snapshotExpiresWhileReading(String path) {
            // 판을 고른 다음 DB 후보를 읽는 사이에 판의 두 키가 사라진다
            given(mapper.findLiveSearchCandidates(any())).willAnswer(call -> expireSnapshot());
            given(mapper.findLiveExploreCandidates(any())).willAnswer(call -> expireSnapshot());

            expectUnavailable(path);
        }

        @ParameterizedTest
        @ValueSource(strings = {SEARCH, EXPLORE})
        @DisplayName("should answer 503 with code VIEWER_COUNT_UNAVAILABLE to a guest when Redis cannot connect")
        void redisCannotConnect(String path) {
            willThrow(new RedisConnectionFailureException("offline")).given(viewerSnapshot).currentSnapshot();

            expectUnavailable(path);
        }

        @ParameterizedTest
        @ValueSource(strings = {SEARCH, EXPLORE})
        @DisplayName("should answer 503 with code VIEWER_COUNT_UNAVAILABLE to a guest when Redis times out")
        void redisTimesOut(String path) {
            willThrow(new QueryTimeoutException("timed out")).given(viewerSnapshot).currentSnapshot();

            expectUnavailable(path);
        }

        @Test
        @DisplayName("should answer 500 instead of 401 to a guest when the server fails with an unexpected error")
        void unexpectedError() {
            given(mapper.findLiveSearchCandidates(any())).willThrow(new IllegalStateException("unexpected"));

            assertThat(http.getForEntity(SEARCH, Map.class).getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        }

        @Test
        @DisplayName("should answer 503 with code SERVICE_UNAVAILABLE to a guest when Redis fails where no service handles it")
        void redisFailsWithoutHandler() {
            willThrow(new RedisConnectionFailureException("offline")).given(viewerSnapshot).currentSnapshot();

            ResponseEntity<Map> response = http.getForEntity("/api/broadcasts", Map.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody()).containsEntry("code", "SERVICE_UNAVAILABLE");
        }

        private List<BroadcastSearchCandidate> expireSnapshot() {
            redis.delete(List.of(RANK_KEY, COUNT_KEY));
            return List.of(new BroadcastSearchCandidate(1L, START));
        }
    }
}
