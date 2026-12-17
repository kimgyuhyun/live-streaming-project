package com.livestream.channel;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class ChannelSearchControllerTest {
    private static final String PATH = "/api/search/channels";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SqlSessionTemplate sqlSession;

    @Nested
    @DisplayName("searchChannels")
    class SearchChannels {
        @Test
        @DisplayName("should find an offline channel by name and exclude a title-only match")
        void searchesNameOnly() throws Exception {
            int offline = channel("MyRank", "다른 제목", 17);
            live(channel("게임방", "Rank", 30));

            mvc.perform(get(PATH).param("q", "  rank  "))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items", hasSize(1)))
                    .andExpect(jsonPath("$.items[0].channelId").value(offline))
                    .andExpect(jsonPath("$.items[0].name").value("MyRank"))
                    .andExpect(jsonPath("$.items[0].followerCount").value(17))
                    .andExpect(jsonPath("$.items[0].live").value(false))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

        @Test
        @DisplayName("should match Hangul and wildcard characters literally")
        void matchesLiteralText() throws Exception {
            int hangul = channel("가나다방", "제목", 0);
            int wildcard = channel("가%_방", "제목", 0);
            live(wildcard);

            search("나다", 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].channelId", contains(hangul)));
            search("%_", 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].channelId", contains(wildcard)))
                    .andExpect(jsonPath("$.items[0].live").value(true));
        }

        @Test
        @DisplayName("should accept query lengths two three twenty-nine and thirty")
        void acceptsBoundaryLengths() throws Exception {
            for (int length : List.of(2, 3, 29, 30)) {
                search("  " + "x".repeat(length) + "  ", 0).andExpect(status().isOk());
            }
        }

        @Test
        @DisplayName("should split ordered results at twenty and flag only when another row exists")
        void splitsSortedPages() throws Exception {
            List<Integer> ids = new ArrayList<>();
            for (int index = 0; index < 19; index++) {
                ids.add(channel("페이지검사" + index, "제목", 1));
            }
            search("페이지검사", 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items", hasSize(19)))
                    .andExpect(jsonPath("$.hasMore").value(false));
            ids.add(channel("페이지검사19", "제목", 1));
            // JdbcTemplate writes leave the MyBatis session cache intact within this test transaction.
            sqlSession.clearCache();
            search("페이지검사", 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items", hasSize(20)))
                    .andExpect(jsonPath("$.hasMore").value(false));
            int mostFollowed = channel("페이지검사20", "제목", 2);
            sqlSession.clearCache();
            List<Integer> firstPage = new ArrayList<>();
            firstPage.add(mostFollowed);
            firstPage.addAll(ids.subList(0, 19));

            search("페이지검사", 0).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].channelId").value(firstPage))
                    .andExpect(jsonPath("$.hasMore").value(true));
            search("페이지검사", 1).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].channelId").value(ids))
                    .andExpect(jsonPath("$.hasMore").value(false));
            search("페이지검사", 20).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[*].channelId", contains(ids.get(19))))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

        @Test
        @DisplayName("should reject missing and invalid queries and a negative offset")
        void rejectsInvalidInput() throws Exception {
            invalid(mvc.perform(get(PATH)));
            for (String query : List.of("", "   ", " a ", "x".repeat(31))) {
                invalid(search(query, 0));
            }
            invalid(search("rank", -1));
        }

        @Test
        @DisplayName("should reject a one-character query padded with a nonbreaking space")
        void rejectsQueryPaddedWithNonbreakingSpace() throws Exception {
            invalid(search("나\u00a0", 0));
        }
    }

    private ResultActions search(String q, int offset) throws Exception {
        return mvc.perform(get(PATH).param("q", q).param("offset", Integer.toString(offset)));
    }

    private void invalid(ResultActions response) throws Exception {
        response.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private int channel(String name, String title, int followerCount) {
        String key = UUID.randomUUID().toString().substring(0, 12);
        String email = key + "@example.test";
        jdbc.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'fixture', ?, 'STREAMER')",
                email, key);
        int memberId = jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Integer.class, email);
        jdbc.update("INSERT INTO channel (member_id, name, title, follower_count) VALUES (?, ?, ?, ?)",
                memberId, name, title, followerCount);
        return jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Integer.class, memberId);
    }

    private void live(int channelId) {
        jdbc.update("INSERT INTO broadcast (channel_id) VALUES (?)", channelId);
    }
}
