package com.livestream.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.UniqueSuffix;
import com.livestream.member.LoginRequest;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import jakarta.servlet.http.Cookie;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.transaction.annotation.EnableTransactionManagement;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CategoryFollowIntegrationTest {
    private static final String ORIGIN = "http://localhost:8000";
    private static final String PATH = "/api/categories/{id}/follow";
    private static final String LIST = "/api/me/following/categories";

    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired FollowService channels;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired WebApplicationContext parent;

    private record Account(long id, Cookie cookie) {}

    private Account account() throws Exception {
        String email = "c" + UniqueSuffix.next() + "@example.com";
        String password = "abcd1234";
        long id = members.signUp(new SignUpRequest(email, password, "관심" + UniqueSuffix.next())).id();
        Cookie cookie = mvc.perform(post("/api/auth/login").header("Origin", ORIGIN)
                        .with(request -> {
                            request.setRemoteAddr("10.77." + (id / 256 % 256) + "." + (id % 256));
                            return request;
                        })
                        .contentType("application/json").content(json.writeValueAsBytes(new LoginRequest(email, password))))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("SESSION");
        return new Account(id, cookie);
    }

    private int register(MockMvc app, Account account) throws Exception {
        return app.perform(put(PATH, 1).header("Origin", ORIGIN).cookie(account.cookie()))
                .andReturn().getResponse().getStatus();
    }

    private JsonNode items(Account account) throws Exception {
        return json.readTree(mvc.perform(get(LIST).cookie(account.cookie())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray()).required("items");
    }

    private List<OffsetDateTime> times(Account account) {
        return jdbc.query("SELECT created_at FROM category_follow WHERE member_id = ? AND category_id = 1",
                (rs, row) -> rs.getObject(1, OffsetDateTime.class), account.id());
    }

    @EnableWebMvc
    @EnableTransactionManagement
    static class SecondApp implements WebMvcConfigurer {
        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
            resolvers.add(new AuthenticationPrincipalArgumentResolver());
        }
    }

    @Nested
    class Follow {
        @Test
        @DisplayName("should keep one original row and return three 204s when two apps follow together then repeat")
        void concurrent() throws Exception {
            Account member = account();
            Account other = account();
            // 별도 MVC 컨텍스트에 같은 앱의 컨트롤러와 서비스를 띄우고 세션과 Oracle은 공유한다.
            try (var context = new AnnotationConfigWebApplicationContext();
                 var pool = Executors.newFixedThreadPool(2)) {
                context.setParent(parent);
                context.setServletContext(parent.getServletContext());
                context.register(SecondApp.class, CategoryFollowController.class, CategoryFollowService.class);
                context.refresh();
                MockMvc second = MockMvcBuilders.webAppContextSetup(context)
                        .addFilters(parent.getBean(SessionRepositoryFilter.class), parent.getBean(FilterChainProxy.class))
                        .build();
                var start = new CyclicBarrier(2);
                var results = List.of(mvc, second).stream().map(app -> pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return register(app, member);
                })).toList();
                for (var result : results) {
                    assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(204);
                }
                var first = times(member);
                assertThat(first).hasSize(1);
                assertThat(register(mvc, member)).isEqualTo(204);
                assertThat(times(member)).isEqualTo(first);
                assertThat(items(other).size()).isZero();
                jdbc.update("DELETE FROM category_follow WHERE member_id = ?", member.id());
            }
        }

        @Test
        @DisplayName("should enforce both references and required time when invalid rows are inserted")
        void constraints() throws Exception {
            Account account = account();
            assertThat(register(mvc, account)).isEqualTo(204);
            long member = account.id();
            String sql = "INSERT INTO category_follow(member_id, category_id, created_at) VALUES (?, ?, SYSTIMESTAMP)";
            assertThatThrownBy(() -> jdbc.update(sql, -1, 1))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("FK_CATEGORY_FOLLOW_MEMBER");
            assertThatThrownBy(() -> jdbc.update(sql, member, -1))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("FK_CATEGORY_FOLLOW_CATEGORY");
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO category_follow(member_id, category_id, created_at) VALUES (?, 2, NULL)", member))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ORA-01400");
        }

        @Test
        @DisplayName("should reject all three requests when signed out")
        void anonymous() throws Exception {
            mvc.perform(put(PATH, 1).header("Origin", ORIGIN)).andExpect(status().isUnauthorized());
            mvc.perform(delete(PATH, 1).header("Origin", ORIGIN)).andExpect(status().isUnauthorized());
            mvc.perform(get(LIST)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("should return the dedicated 404 when following or cancelling a missing category")
        void missing() throws Exception {
            Cookie cookie = account().cookie();
            for (var request : List.of(put(PATH, 0), delete(PATH, 0))) {
                mvc.perform(request.cookie(cookie).header("Origin", ORIGIN))
                        .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FOLLOW_CATEGORY_NOT_FOUND"));
            }
        }
    }

    @Nested
    class Unfollow {
        @Test
        @DisplayName("should return 204 twice and renew only my timestamp when unfollowing twice then following again")
        void renew() throws Exception {
            Account member = account();
            Account other = account();
            assertThat(register(mvc, member)).isEqualTo(204);
            assertThat(register(mvc, other)).isEqualTo(204);
            var original = times(other);
            assertThat(original).hasSize(1);
            jdbc.update("UPDATE category_follow SET created_at = SYSTIMESTAMP - INTERVAL '1' DAY WHERE member_id = ?", member.id());
            var old = times(member).getFirst();
            for (int i = 0; i < 2; i++) {
                mvc.perform(delete(PATH, 1).header("Origin", ORIGIN).cookie(member.cookie()))
                        .andExpect(status().isNoContent());
                assertThat(times(member)).isEmpty();
                assertThat(times(other)).isEqualTo(original);
            }
            assertThat(register(mvc, member)).isEqualTo(204);
            assertThat(times(member)).singleElement().satisfies(time -> assertThat(time).isAfter(old));
        }

        @Test
        @DisplayName("should keep follower count chat eligibility notifications and public fields unchanged when following and cancelling")
        void independent() throws Exception {
            Account owner = account();
            Account member = account();
            jdbc.update("INSERT INTO channel (member_id, name, category_id) VALUES (?, ?, 1)", owner.id(), "채널" + UniqueSuffix.next());
            long channel = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, owner.id());
            jdbc.update("INSERT INTO broadcast (channel_id, started_at) VALUES (?, SYSTIMESTAMP)", channel);
            try {
                assertThat(register(mvc, member)).isEqualTo(204);
                assertThat(channels.isFollowing(member.id(), channel)).isFalse();
                assertThat(count(channel)).isZero();
                mvc.perform(get("/api/categories").cookie(member.cookie()))
                        .andExpect(status().isOk()).andExpect(jsonPath("$[0].length()").value(2))
                        .andExpect(jsonPath("$[0].id").value(1)).andExpect(jsonPath("$[0].name").isString());
                JsonNode rows = json.readTree(mvc.perform(get("/api/broadcasts/categories").cookie(member.cookie()))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
                assertThat(rows).isNotEmpty();
                for (JsonNode row : rows) {
                    assertThat(row.fieldNames()).toIterable().containsOnlyOnce("categoryId", "name", "liveCount")
                            .isSubsetOf("categoryId", "name", "liveCount", "viewerCount");
                }
                channels.follow(member.id(), channel);
                var before = channels.status(member.id(), channel);
                assertThat(before.notifying()).isTrue();
                mvc.perform(delete(PATH, 1).header("Origin", ORIGIN).cookie(member.cookie())).andExpect(status().isNoContent());
                assertThat(channels.isFollowing(member.id(), channel)).isTrue();
                assertThat(count(channel)).isOne();
                assertThat(channels.status(member.id(), channel)).isEqualTo(before);
            } finally {
                jdbc.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE channel_id = ?", channel);
            }
        }

        private int count(long channel) {
            return jdbc.queryForObject("SELECT follower_count FROM channel WHERE id = ?", Integer.class, channel);
        }
    }

    @Nested
    class Following {
        @Test
        @DisplayName("should list all 52 by newest then descending id when times tie and categories lack broadcasts")
        void order() throws Exception {
            Account member = account();
            assertThat(items(member).size()).isZero();
            jdbc.update("""
                    INSERT INTO category_follow(member_id, category_id, created_at)
                    SELECT ?, id, CASE WHEN id = 1 THEN SYSTIMESTAMP ELSE SYSTIMESTAMP - INTERVAL '1' DAY END
                    FROM category
                    """, member.id());
            JsonNode rows = items(member);
            assertThat(rows.size()).isEqualTo(52);
            assertThat(rows.get(0).required("name").asText()).isEqualTo("리그 오브 레전드");
            assertThat(rows.get(0).required("id").asLong()).isOne();
            assertThat(OffsetDateTime.parse(rows.get(0).required("followedAt").asText()))
                    .isEqualTo(times(member).getFirst());
            for (int i = 1; i < 52; i++) {
                assertThat(rows.get(i).required("id").asLong()).isEqualTo(53 - i);
            }
        }
    }
}
