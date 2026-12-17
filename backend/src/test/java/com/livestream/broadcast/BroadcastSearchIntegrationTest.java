package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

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

    @Nested
    @DisplayName("searchBroadcasts")
    class SearchBroadcasts {
        @Test
        @DisplayName("should serve anonymous broadcast search with a trimmed valid query when the first request omits the cursor")
        void servesAnonymousSearch() throws Exception {
            long id = broadcast("CaseSearchFixture", "진행 중", false);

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
            long match = broadcast("기본 제목 후보", null, false);
            broadcast("설정한 제목 후보", "다른 제목", false);

            assertThat(mapper.findLiveSearchCandidates("의 방송")).extracting(BroadcastSearchCandidate::broadcastId)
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
