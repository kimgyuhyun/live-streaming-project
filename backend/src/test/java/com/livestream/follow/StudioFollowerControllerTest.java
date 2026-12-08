package com.livestream.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.StudioTerms;
import com.livestream.channel.StudioTermsService;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class StudioFollowerControllerTest {

    private static final String PATH = "/api/studio/followers";
    private static final LocalDateTime FOLLOWED = LocalDateTime.of(2026, 5, 10, 1, 0);

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired StudioTermsService studioTermsService;

    @Nested
    @DisplayName("followers")
    class Followers {

        @Test
        @DisplayName("should return the default page in newest follow order with offset timestamps")
        void newestFirstByDefault() throws Exception {
            Streamer streamer = streamer(true);
            Member oldest = follower(streamer, "첫번째", FOLLOWED);
            Member newest = follower(streamer, "세번째", FOLLOWED.plusDays(2));
            Member middle = follower(streamer, "두번째", FOLLOWED.plusDays(1));

            ResultActions result = list(streamer, null, null).andExpect(status().isOk())
                    .andExpect(nicknames(List.of(newest.nickname(), middle.nickname(), oldest.nickname())));
            JsonNode items = body(result).get("items");
            assertThat(OffsetDateTime.parse(items.get(0).get("followedAt").asText()))
                    .isEqualTo(OffsetDateTime.parse("2026-05-12T01:00:00Z"));
            assertThat(OffsetDateTime.parse(items.get(1).get("followedAt").asText()))
                    .isEqualTo(OffsetDateTime.parse("2026-05-11T01:00:00Z"));
            assertThat(OffsetDateTime.parse(items.get(2).get("followedAt").asText()))
                    .isEqualTo(OffsetDateTime.parse("2026-05-10T01:00:00Z"));
        }

        @Test
        @DisplayName("should sort equal follow times by descending member id")
        void tieBreaksByMemberId() throws Exception {
            Streamer streamer = streamer(true);
            Member smaller = member("가나", Role.MEMBER);
            Member larger = member("다라", Role.MEMBER);
            assertThat(larger.id()).isGreaterThan(smaller.id());
            insertFollow(streamer, larger, FOLLOWED);
            insertFollow(streamer, smaller, FOLLOWED);

            list(streamer, null, null).andExpect(status().isOk())
                    .andExpect(nicknames(List.of(larger.nickname(), smaller.nickname())));
        }

        @Test
        @DisplayName("should return twenty followers and indicate a next page for twenty-one followers")
        void hasNextPage() throws Exception {
            Streamer streamer = streamer(true);
            List<String> newest = followers(streamer, 21);

            list(streamer, 0, null).andExpect(status().isOk())
                    .andExpect(nicknames(newest.subList(0, 20)))
                    .andExpect(jsonPath("$.hasMore").value(true));
        }

        @Test
        @DisplayName("should return the last follower without repeating the first page")
        void returnsNextPageWithoutOverlap() throws Exception {
            Streamer streamer = streamer(true);
            List<String> newest = followers(streamer, 21);

            list(streamer, 0, null).andExpect(status().isOk())
                    .andExpect(nicknames(newest.subList(0, 20)));
            list(streamer, 20, null).andExpect(status().isOk())
                    .andExpect(nicknames(List.of(newest.getLast())))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

        @Test
        @DisplayName("should return twenty followers and no next page for exactly twenty followers")
        void exactlyOnePage() throws Exception {
            Streamer streamer = streamer(true);
            List<String> newest = followers(streamer, 20);

            list(streamer, 0, null).andExpect(status().isOk())
                    .andExpect(nicknames(newest))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

        @Test
        @DisplayName("should return nineteen followers and no next page for nineteen followers")
        void oneBelowPageSize() throws Exception {
            Streamer streamer = streamer(true);
            List<String> newest = followers(streamer, 19);

            list(streamer, 0, null).andExpect(status().isOk())
                    .andExpect(nicknames(newest))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

        @Test
        @DisplayName("should reject a negative offset as invalid input")
        void rejectsNegativeOffset() throws Exception {
            list(streamer(true), -1, null).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }

        @Test
        @DisplayName("should return an empty page at the largest valid offset")
        void acceptsMaximumOffset() throws Exception {
            Streamer streamer = streamer(true);
            follower(streamer, "뒤쪽", FOLLOWED);

            expectEmpty(list(streamer, Integer.MAX_VALUE, null));
        }

        @Test
        @DisplayName("should find Korean nickname substrings and retain newest follow order")
        void filtersByKoreanSubstring() throws Exception {
            Streamer streamer = streamer(true);
            Member first = follower(streamer, "솔로랭크", FOLLOWED);
            Member second = follower(streamer, "랭커", FOLLOWED.plusDays(1));
            follower(streamer, "Rank1", FOLLOWED.plusDays(2));

            list(streamer, 0, "랭").andExpect(status().isOk())
                    .andExpect(nicknames(List.of(second.nickname(), first.nickname())));
        }

        @Test
        @DisplayName("should match nickname substrings regardless of case")
        void filtersRegardlessOfCase() throws Exception {
            Streamer streamer = streamer(true);
            Member matching = follower(streamer, "Rank1", FOLLOWED);
            follower(streamer, "Rocket", FOLLOWED.plusDays(1));

            list(streamer, 0, "rank").andExpect(status().isOk())
                    .andExpect(nicknames(List.of(matching.nickname())));
        }

        @Test
        @DisplayName("should filter before paginating and calculate whether more matches exist")
        void paginatesMatchingFollowers() throws Exception {
            Streamer streamer = streamer(true);
            List<String> matches = new ArrayList<>();
            for (int i = 0; i < 21; i++) {
                matches.add(follower(streamer, "랭크", FOLLOWED.minusDays(i)).nickname());
            }
            follower(streamer, "제외", FOLLOWED.plusDays(1));

            list(streamer, 0, "랭").andExpect(status().isOk())
                    .andExpect(nicknames(matches.subList(0, 20)))
                    .andExpect(jsonPath("$.hasMore").value(true));
            list(streamer, 20, "랭").andExpect(status().isOk())
                    .andExpect(nicknames(List.of(matches.getLast())))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

        @Test
        @DisplayName("should accept an eleven-character nickname query")
        void acceptsElevenCharacterQuery() throws Exception {
            expectEmpty(list(streamer(true), 0, "가나다라마바사아자차카"));
        }

        @Test
        @DisplayName("should accept a twelve-character nickname query")
        void acceptsTwelveCharacterQuery() throws Exception {
            expectEmpty(list(streamer(true), 0, "가나다라마바사아자차카타"));
        }

        @Test
        @DisplayName("should reject a thirteen-character nickname query as invalid input")
        void rejectsThirteenCharacterQuery() throws Exception {
            list(streamer(true), 0, "가나다라마바사아자차카타파").andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }

        @Test
        @DisplayName("should return all followers when the nickname query is empty")
        void listsAllWhenSearchIsEmpty() throws Exception {
            Streamer streamer = streamer(true);
            Member earlier = follower(streamer, "하늘", FOLLOWED);
            Member later = follower(streamer, "땅", FOLLOWED.plusDays(1));

            list(streamer, 0, "").andExpect(status().isOk())
                    .andExpect(nicknames(List.of(later.nickname(), earlier.nickname())))
                    .andExpect(jsonPath("$.hasMore").value(false));
        }

        @Test
        @DisplayName("should return an empty page when the channel has no followers")
        void listsEmptyChannel() throws Exception {
            expectEmpty(list(streamer(true), 0, null));
        }

        @Test
        @DisplayName("should return the current nickname when a follower changes it")
        void returnsChangedNickname() throws Exception {
            Streamer streamer = streamer(true);
            Member before = follower(streamer, "이전", FOLLOWED);
            String after = "현재" + unique();
            jdbc.update("UPDATE member SET nickname = ? WHERE id = ?", after, before.id());

            list(streamer, 0, null).andExpect(status().isOk())
                    .andExpect(nicknames(List.of(after)));
        }

        @Test
        @DisplayName("should expose only nickname and follow time for each follower")
        void excludesPrivateFields() throws Exception {
            Streamer streamer = streamer(true);
            follower(streamer, "공개", FOLLOWED);

            JsonNode item = body(list(streamer, 0, null).andExpect(status().isOk())).get("items").get(0);
            assertThat(item.fieldNames()).toIterable().containsExactlyInAnyOrder("nickname", "followedAt");
        }

        @Test
        @DisplayName("should return unauthorized when no member is logged in")
        void rejectsAnonymous() throws Exception {
            mvc.perform(get(PATH)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }

        @Test
        @DisplayName("should return forbidden for a regular member")
        void rejectsRegularMember() throws Exception {
            Member member = member("일반", Role.MEMBER);

            mvc.perform(request(member.id(), Role.MEMBER)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        @Test
        @DisplayName("should require studio terms agreement for a streamer")
        void requiresStudioTerms() throws Exception {
            Streamer streamer = streamer(false);
            list(streamer, 0, null).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("STUDIO_TERMS_NOT_AGREED"));

            agree(streamer.memberId());
            expectEmpty(list(streamer, 0, null));
        }

        @Test
        @DisplayName("should exclude followers belonging to another channel")
        void listsOnlyOwnFollowers() throws Exception {
            Streamer own = streamer(true);
            Streamer other = streamer(true);
            Member ownFollower = follower(own, "내채널", FOLLOWED);
            follower(other, "다른채널", FOLLOWED.plusDays(1));

            mvc.perform(request(own.memberId(), Role.STREAMER).param("channelId", String.valueOf(other.channelId())))
                    .andExpect(status().isOk())
                    .andExpect(nicknames(List.of(ownFollower.nickname())));
        }

        @Test
        @DisplayName("should return channel not found when the streamer has no channel")
        void requiresOwnChannel() throws Exception {
            Member member = member("스트리머", Role.STREAMER);
            agree(member.id());

            mvc.perform(request(member.id(), Role.STREAMER)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("CHANNEL_NOT_FOUND"));
        }

        @Test
        @DisplayName("should reject a mismatching expected member before lookup and accept a matching expected member")
        void verifiesExpectedMember() throws Exception {
            String header = "X-Studio-Member-Id";
            Streamer current = streamer(true);
            Member currentFollower = follower(current, "새계정", FOLLOWED);
            Member previous = member("이전계정", Role.STREAMER);
            agree(previous.id());

            mvc.perform(request(current.memberId(), Role.STREAMER).header(header, previous.id()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                    .andExpect(jsonPath("$.items").doesNotExist());
            mvc.perform(request(previous.id(), Role.STREAMER).header(header, current.memberId()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            mvc.perform(request(current.memberId(), Role.STREAMER).header(header, current.memberId()))
                    .andExpect(status().isOk())
                    .andExpect(nicknames(List.of(currentFollower.nickname())));
        }
    }

    private record Streamer(long memberId, long channelId) {
    }

    private record Member(long id, String nickname) {
    }

    private Streamer streamer(boolean agreed) {
        Member member = member("스튜디오", Role.STREAMER);
        jdbc.update("INSERT INTO channel(member_id, name) VALUES (?, ?)", member.id(), member.nickname());
        long channelId = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, member.id());
        if (agreed) {
            agree(member.id());
        }
        return new Streamer(member.id(), channelId);
    }

    private void agree(long memberId) {
        studioTermsService.agree(memberId, EnumSet.allOf(StudioTerms.class));
    }

    private Member member(String prefix, Role role) {
        String nickname = prefix + unique();
        String email = UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO member(email, password_hash, nickname, role) VALUES (?, 'fixture', ?, ?)",
                email, nickname, role.name());
        long id = jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
        return new Member(id, nickname);
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 6);
    }

    private Member follower(Streamer streamer, String prefix, LocalDateTime followedAt) {
        Member member = member(prefix, Role.MEMBER);
        insertFollow(streamer, member, followedAt);
        return member;
    }

    private void insertFollow(Streamer streamer, Member member, LocalDateTime followedAt) {
        jdbc.update("INSERT INTO follow(member_id, channel_id, created_at) VALUES (?, ?, ?)",
                member.id(), streamer.channelId(), Timestamp.valueOf(followedAt));
    }

    private List<String> followers(Streamer streamer, int count) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            names.add(follower(streamer, "팔로워", FOLLOWED.minusDays(i)).nickname());
        }
        return names;
    }

    private ResultActions list(Streamer streamer, Integer offset, String nickname) throws Exception {
        MockHttpServletRequestBuilder request = request(streamer.memberId(), Role.STREAMER);
        if (offset != null) {
            request.param("offset", offset.toString());
        }
        if (nickname != null) {
            request.param("nickname", nickname);
        }
        return mvc.perform(request);
    }

    private static MockHttpServletRequestBuilder request(long memberId, Role role) {
        var token = UsernamePasswordAuthenticationToken.authenticated(new LoginMember(memberId, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
        return get(PATH).with(authentication(token));
    }

    private static void expectEmpty(ResultActions result) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(content().json("""
                        {"items":[],"hasMore":false}
                        """, JsonCompareMode.STRICT));
    }

    private static ResultMatcher nicknames(List<String> expected) {
        return jsonPath("$.items[*].nickname").value(contains(expected.toArray(String[]::new)));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }
}
