package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.ChannelService;
import com.livestream.channel.UpdateTitleRequest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class BroadcastSearchIntegrationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BroadcastMapper mapper;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ChannelService channels;

    @Autowired
    private TransactionTemplate transactions;

    @Nested
    @DisplayName("searchBroadcasts")
    class SearchBroadcasts {
        @Test
        @DisplayName("should serve anonymous broadcast search with a trimmed valid query when the first request omits the cursor")
        void servesAnonymousSearch() throws Exception {
            long id = broadcast("CaseSearchFixture", "진행 중", false);

            String previous = redis.opsForValue().getAndDelete(ViewerSnapshot.CURRENT_KEY);
            try {
                mvc.perform(get("/api/search/broadcasts").param("q", "  CAseSEARCHFixture  "))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.snapshot").value(nullValue()))
                        .andExpect(jsonPath("$.items[0].broadcastId").value(id))
                        .andExpect(jsonPath("$.items[0].title").value("진행 중"))
                        .andExpect(jsonPath("$.items[0].viewerCount").doesNotExist())
                        .andExpect(jsonPath("$.hasMore").value(false))
                        .andExpect(jsonPath("$.nextCursor").value(nullValue()));
                mvc.perform(get("/api/search/broadcasts").param("q", "a"))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
            } finally {
                if (previous != null) {
                    redis.opsForValue().set(ViewerSnapshot.CURRENT_KEY, previous);
                }
            }
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"   ", "1234567890123456789012345678901"})
        @DisplayName("should return HTTP 400 and INVALID_INPUT for a missing, blank, or thirty one character query")
        void rejectsInvalidQueries(String query) throws Exception {
            MockHttpServletRequestBuilder request = get("/api/search/broadcasts");
            if (query != null) {
                request.param("q", query);
            }

            mvc.perform(request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }

        @Test
        @Transactional(propagation = Propagation.NOT_SUPPORTED)
        @DisplayName("should omit the live broadcast when a latch pauses the search after candidate selection, the streamer commits a title that no longer matches, and detail lookup resumes")
        void omitsBroadcastWithRenamedTitle() throws Exception {
            String query = UUID.randomUUID().toString().substring(0, 12);
            long id = transactions.execute(status -> broadcast("방송 채널", "게임 " + query, false));
            long memberId = jdbc.queryForObject("""
                    SELECT c.member_id FROM channel c JOIN broadcast b ON b.channel_id = c.id WHERE b.id = ?
                    """, Long.class, id);
            try (var executor = Executors.newSingleThreadExecutor()) {
                CountDownLatch candidatesRead = new CountDownLatch(1);
                CountDownLatch titleCommitted = new CountDownLatch(1);
                BroadcastMapper pausedMapper = mock(BroadcastMapper.class, delegatesTo(mapper));
                doAnswer(call -> {
                    List<BroadcastSearchCandidate> candidates = mapper.findLiveSearchCandidates(query);
                    assertThat(candidates).extracting(BroadcastSearchCandidate::broadcastId).containsExactly(id);
                    candidatesRead.countDown();
                    assertThat(titleCommitted.await(10, TimeUnit.SECONDS)).as("title committed before detail lookup").isTrue();
                    return candidates;
                }).when(pausedMapper).findLiveSearchCandidates(query);
                var search = new BroadcastSearchService(mock(ViewerSnapshot.class), pausedMapper);
                var result = executor.submit(() -> search.searchBroadcasts(query, null));

                try {
                    assertThat(candidatesRead.await(10, TimeUnit.SECONDS)).as("candidate lookup completed").isTrue();
                    transactions.executeWithoutResult(status -> channels.updateTitle(memberId, new UpdateTitleRequest("음악")));
                    assertThat(jdbc.queryForObject("SELECT title FROM channel WHERE member_id = ?", String.class, memberId))
                            .isEqualTo("음악");
                } finally {
                    titleCommitted.countDown();
                }

                assertThat(result.get(10, TimeUnit.SECONDS).items()).isEmpty();
            } finally {
                transactions.executeWithoutResult(status -> {
                    jdbc.update("DELETE FROM broadcast WHERE id = ?", id);
                    jdbc.update("DELETE FROM channel WHERE member_id = ?", memberId);
                    jdbc.update("DELETE FROM member WHERE id = ?", memberId);
                });
            }
        }
    }

    @Nested
    @DisplayName("findLiveSearchCandidates")
    class FindLiveSearchCandidates {
        @Test
        @DisplayName("should return each active title or channel match once when the query differs in case and ended rows also match")
        void searchesActiveCandidates() {
            long title = broadcast("제목 방송 채널", "MixedNeedle Title", false);
            long name = broadcast("MixedNeedle Channel", "다른 제목", false);
            long both = broadcast("MixedNeedle Both", "MixedNeedle", false);
            broadcast("MixedNeedle Ended", "MixedNeedle", true);

            assertThat(mapper.findLiveSearchCandidates("mixedNEEDLE")).extracting(BroadcastSearchCandidate::broadcastId)
                    .containsExactlyInAnyOrder(title, name, both);
        }

        @Test
        @DisplayName("should match the default broadcast title when the channel has no configured title")
        void matchesDefaultTitle() {
            String channelName = "기본 " + UUID.randomUUID().toString().substring(0, 8);
            long match = broadcast(channelName, null, false);
            broadcast("설정 " + channelName, "다른 제목", false);

            assertThat(mapper.findLiveSearchCandidates(channelName + "의 방송")).extracting(BroadcastSearchCandidate::broadcastId)
                    .containsExactly(match);
        }

        @Test
        @DisplayName("should treat percent and underscore as literal characters when the query contains SQL wildcard characters")
        void matchesLiteralWildcards() {
            long match = broadcast("문자 %_ 후보", "제목", false);
            broadcast("문자 12 후보", "다른 제목", false);

            assertThat(mapper.findLiveSearchCandidates("%_")).extracting(BroadcastSearchCandidate::broadcastId)
                    .containsExactly(match);
        }
    }

    private long broadcast(String name, String title, boolean ended) {
        String key = UUID.randomUUID().toString().substring(0, 12);
        String email = key + "@example.test";
        jdbc.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'fixture', ?, 'STREAMER')",
                email, key);
        Long member = jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
        jdbc.update("INSERT INTO channel (member_id, name, title) VALUES (?, ?, ?)", member, name, title);
        Long channel = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, member);
        jdbc.update("INSERT INTO broadcast (channel_id) VALUES (?)", channel);
        if (ended) {
            jdbc.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE channel_id = ?", channel);
        }
        return jdbc.queryForObject("SELECT id FROM broadcast WHERE channel_id = ?", Long.class, channel);
    }
}
