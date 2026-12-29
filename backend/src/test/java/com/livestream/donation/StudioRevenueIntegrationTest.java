package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class StudioRevenueIntegrationTest {

    private static final String EARNINGS = "/api/studio/earnings";
    private static final String DONATIONS = "/api/studio/donations";
    private static final String MONTHLY = "/api/studio/donations/monthly";
    private static final String SUMMARY = "/api/studio/broadcast/donation-summary";
    private static final String NOVEMBER = "2026-11-12 05:00:00";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private StudioTermsService studioTerms;
    @Autowired private DonationService donationService;

    @Nested
    @DisplayName("earnings")
    class Earnings {

        @Test
        @DisplayName("should return 600 earned points after receiving 100, 200 and 300 points")
        void returnsAccumulatedEarnings() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember donor = fundedDonor();
            long channel = channel(streamer);
            long otherChannel = channel(studioStreamer());
            donate(donor, channel, NOVEMBER, 100, "");
            donate(donor, channel, "2026-10-01 01:00:00", 200, "");
            donate(donor, channel, "2026-12-20 01:00:00", 300, "");
            donate(donor, otherChannel, NOVEMBER, 700, "");

            request(get(EARNINGS), streamer).andExpect(status().isOk())
                    .andExpect(content().json("{\"earnedPoints\":600}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return 600 when earn slots 0, 7 and 15 hold 100, 200 and 300")
        void sumsEarnSlots() throws Exception {
            LoginMember streamer = studioStreamer();
            seedEarnSlots(streamer, Map.of(0, 100L, 7, 200L, 15, 300L));

            request(get(EARNINGS), streamer).andExpect(status().isOk())
                    .andExpect(content().json("{\"earnedPoints\":600}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return zero when the streamer's earn account has sixteen empty slots")
        void returnsZeroForEmptySlots() throws Exception {
            LoginMember streamer = studioStreamer();
            seedEarnSlots(streamer, Map.of());

            request(get(EARNINGS), streamer).andExpect(status().isOk())
                    .andExpect(content().json("{\"earnedPoints\":0}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return zero before the first donation even when the streamer has hold points")
        void returnsZeroWhenOnlyHoldAccountExists() throws Exception {
            LoginMember streamer = studioStreamer();
            fundHold(streamer);

            request(get(EARNINGS), streamer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.earnedPoints").value(0));
        }
    }

    @Nested
    @DisplayName("donations")
    class Donations {

        @Test
        @DisplayName("should show three received donations in latest order with their dates, nicknames, amounts and messages")
        void returnsNovemberRowsWithAllFields() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember firstDonor = fundedDonor();
            LoginMember secondDonor = fundedDonor();
            long channel = channel(streamer);
            long latest = donate(firstDonor, channel, "2026-11-20 05:00:00", 300, "최신");
            long early = donate(secondDonor, channel, "2026-11-01 05:00:00", 100, "처음");
            long middle = donate(secondDonor, channel, NOVEMBER, 200, "");

            donations(streamer, 11, null).andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"items":[
                              {"id":%d,"donatedAt":"2026-11-20T05:00:00Z","donorNickname":"%s","amount":300,"message":"최신"},
                              {"id":%d,"donatedAt":"2026-11-12T05:00:00Z","donorNickname":"%s","amount":200,"message":null},
                              {"id":%d,"donatedAt":"2026-11-01T05:00:00Z","donorNickname":"%s","amount":100,"message":"처음"}
                            ],"hasMore":false}
                            """.formatted(latest, nickname(firstDonor), middle, nickname(secondDonor),
                            early, nickname(secondDonor)), JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should keep the donor nickname from the donation after a nickname change")
        void preservesNicknameSnapshot() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember donor = fundedDonor();
            String previous = nickname(donor);
            donate(donor, channel(streamer), NOVEMBER, 100, "응원해요");
            jdbc.update("UPDATE member SET nickname = ? WHERE id = ?", "new-" + previous.substring(0, 8), donor.id());

            donations(streamer, 11, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].donorNickname").value(previous));
        }

        @Test
        @DisplayName("should list only donations received by the authenticated streamer's channel")
        void excludesOtherChannelsAndSentDonations() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember donor = fundedDonor();
            long mine = channel(streamer);
            long other = channel(studioStreamer());
            long incoming = donate(donor, mine, NOVEMBER, 100, "받은 후원");
            donate(donor, other, NOVEMBER, 200, "다른 채널의 후원");
            fundHold(streamer);
            donate(streamer, other, NOVEMBER, 300, "보낸 후원");

            assertPage(streamer, 11, null, List.of(incoming), false);
        }

        @Test
        @DisplayName("should keep the second before Korean midnight in November and the next two seconds in December")
        void usesKoreanMonthBoundary() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember donor = fundedDonor();
            long channel = channel(streamer);
            long before = donate(donor, channel, "2026-11-30 14:59:59", 100, "");
            long midnight = donate(donor, channel, "2026-11-30 15:00:00", 100, "");
            long after = donate(donor, channel, "2026-11-30 15:00:01", 100, "");

            assertPage(streamer, 11, null, List.of(before), false);
            assertPage(streamer, 12, null, List.of(after, midnight), false);
        }

        @Test
        @DisplayName("should return all nineteen donations without another page")
        void returnsNineteen() throws Exception {
            LoginMember streamer = studioStreamer();
            assertPage(streamer, 11, null, sameTimeDonations(streamer, 19), false);
        }

        @Test
        @DisplayName("should return all twenty donations without another page")
        void returnsTwenty() throws Exception {
            LoginMember streamer = studioStreamer();
            assertPage(streamer, 11, null, sameTimeDonations(streamer, 20), false);
        }

        @Test
        @DisplayName("should page twenty-one same-time donations by their descending IDs")
        void breaksTiesAcrossPages() throws Exception {
            LoginMember streamer = studioStreamer();
            List<Long> expected = sameTimeDonations(streamer, 21);

            List<Long> firstPage = expected.subList(0, 20);
            assertPage(streamer, 11, null, firstPage, true);
            assertPage(streamer, 11, firstPage.getLast(), List.of(expected.getLast()), false);
        }

        @Test
        @DisplayName("should return an empty page when the cursor belongs to another channel")
        void rejectsAnotherChannelsCursor() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember donor = fundedDonor();
            donate(donor, channel(streamer), NOVEMBER, 100, "");
            long foreignCursor = donate(donor, channel(studioStreamer()), NOVEMBER, 100, "");

            assertPage(streamer, 11, foreignCursor, List.of(), false);
        }

        @Test
        @DisplayName("should reject an invalid month with bad request")
        void rejectsInvalidMonth() throws Exception {
            donations(studioStreamer(), 13, null).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }

    @Nested
    @DisplayName("monthlyDonations")
    class MonthlyDonations {

        @Test
        @DisplayName("should total the count and points of each month in latest order when only this channel received them")
        void totalsEachMonth() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember donor = fundedDonor();
            long channel = channel(streamer);
            donate(donor, channel, "2026-10-01 01:00:00", 100, "");
            donate(donor, channel, NOVEMBER, 200, "");
            donate(donor, channel, "2026-11-20 05:00:00", 300, "");
            donate(donor, channel(studioStreamer()), NOVEMBER, 700, "");

            monthly(streamer, 2026).andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"items":[
                              {"month":11,"count":2,"points":500},
                              {"month":10,"count":1,"points":100}
                            ],"hasMore":false}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should split donations at Korean midnight when the month or the year changes")
        void usesKoreanBoundaries() throws Exception {
            LoginMember streamer = studioStreamer();
            LoginMember donor = fundedDonor();
            long channel = channel(streamer);
            donate(donor, channel, "2025-12-31 14:59:59", 100, "");
            donate(donor, channel, "2025-12-31 15:00:00", 200, "");
            donate(donor, channel, "2026-11-30 14:59:59", 300, "");
            donate(donor, channel, "2026-11-30 15:00:00", 400, "");
            donate(donor, channel, "2026-12-31 14:59:59", 500, "");
            donate(donor, channel, "2026-12-31 15:00:00", 600, "");

            monthly(streamer, 2026).andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"items":[
                              {"month":12,"count":2,"points":900},
                              {"month":11,"count":1,"points":300},
                              {"month":1,"count":1,"points":200}
                            ],"hasMore":false}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should return an empty list when the year has no donations")
        void returnsEmptyYear() throws Exception {
            LoginMember streamer = studioStreamer();
            channel(streamer);

            monthly(streamer, 2026).andExpect(status().isOk())
                    .andExpect(content().json("{\"items\":[],\"hasMore\":false}", JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("should reject year zero with bad request")
        void rejectsInvalidYear() throws Exception {
            monthly(studioStreamer(), 0).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }

    @Nested
    @DisplayName("donationSummary")
    class DonationSummary {

        @Test
        @DisplayName("should return three donations and 600 points for the current broadcast")
        void totalsCurrentDonations() throws Exception {
            LoginMember streamer = studioStreamer();
            long channel = channel(streamer);
            LoginMember donor = fundedDonor();
            donationService.donate(donor.id(), channel, 100, "");
            donationService.donate(donor.id(), channel, 200, "");
            donationService.donate(donor.id(), channel, 300, "");

            assertSummary(streamer, 3, 600);
        }

        @Test
        @DisplayName("should exclude donations from a previous broadcast on the same channel")
        void excludesEarlierBroadcast() throws Exception {
            LoginMember streamer = studioStreamer();
            long channel = channel(streamer);
            LoginMember donor = fundedDonor();
            donationService.donate(donor.id(), channel, 900, "");
            endBroadcast(channel);
            jdbc.update("INSERT INTO broadcast (channel_id) VALUES (?)", channel);
            donationService.donate(donor.id(), channel, 100, "");

            assertSummary(streamer, 1, 100);
        }

        @Test
        @DisplayName("should exclude donations from another live channel")
        void excludesOtherChannel() throws Exception {
            LoginMember streamer = studioStreamer();
            long channel = channel(streamer);
            long otherChannel = channel(studioStreamer());
            LoginMember donor = fundedDonor();
            donationService.donate(donor.id(), channel, 200, "");
            donationService.donate(donor.id(), otherChannel, 700, "");

            assertSummary(streamer, 1, 200);
        }

        @Test
        @DisplayName("should return zero donations and zero points for a live broadcast before its first donation")
        void returnsZeroForEmptyLiveBroadcast() throws Exception {
            LoginMember streamer = studioStreamer();
            channel(streamer);

            assertSummary(streamer, 0, 0);
        }

        @Test
        @DisplayName("should return JSON null when the channel goes offline after receiving a donation")
        void returnsNullOffline() throws Exception {
            LoginMember streamer = studioStreamer();
            long channel = channel(streamer);
            donationService.donate(fundedDonor().id(), channel, 100, "");
            endBroadcast(channel);

            request(get(SUMMARY), streamer).andExpect(status().isOk())
                    .andExpect(content().contentType("application/json"))
                    .andExpect(content().string("null"));
        }

        @Test
        @DisplayName("should let an operator who has agreed to studio terms read the summary")
        void allowsOperators() throws Exception {
            LoginMember operator = member(Role.OPERATOR);
            studioTerms.agree(operator.id(), Set.of(StudioTerms.values()));
            channel(operator);

            request(get(SUMMARY), operator).andExpect(status().isOk());
        }

        private void assertSummary(LoginMember streamer, int count, int points) throws Exception {
            request(get(SUMMARY), streamer).andExpect(status().isOk())
                    .andExpect(content().json("{\"count\":%d,\"points\":%d}".formatted(count, points), JsonCompareMode.STRICT));
        }

        private void endBroadcast(long channel) {
            jdbc.update("UPDATE broadcast SET ended_at = SYSTIMESTAMP WHERE channel_id = ? AND ended_at IS NULL", channel);
        }
    }

    @Nested
    @DisplayName("StudioRevenueController")
    class Authorization {

        @Test
        @DisplayName("should forbid a signed-in member from reading either studio revenue endpoint")
        void forbidsMembers() throws Exception {
            assertForbidden(member(Role.MEMBER), "FORBIDDEN");
        }

        @Test
        @DisplayName("should let an operator who has agreed to studio terms read both studio revenue endpoints")
        void allowsOperators() throws Exception {
            LoginMember operator = member(Role.OPERATOR);
            studioTerms.agree(operator.id(), Set.of(StudioTerms.values()));
            channel(operator);

            request(get(EARNINGS), operator).andExpect(status().isOk());
            donations(operator, 11, null).andExpect(status().isOk());
        }

        @Test
        @DisplayName("should forbid a streamer who has not agreed to studio terms from reading either studio revenue endpoint")
        void requiresAgreedTerms() throws Exception {
            assertForbidden(member(Role.STREAMER), "STUDIO_TERMS_NOT_AGREED");
        }
    }

    private ResultActions request(MockHttpServletRequestBuilder request, LoginMember member) throws Exception {
        return mvc.perform(request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(member, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + member.role()))))));
    }

    private ResultActions donations(LoginMember streamer, int month, Long beforeId) throws Exception {
        MockHttpServletRequestBuilder request = get(DONATIONS).param("year", "2026").param("month", String.valueOf(month));
        if (beforeId != null) {
            request.param("beforeId", beforeId.toString());
        }
        return request(request, streamer);
    }

    private ResultActions monthly(LoginMember streamer, int year) throws Exception {
        return request(get(MONTHLY).param("year", String.valueOf(year)), streamer);
    }

    private void assertPage(LoginMember streamer, int month, Long beforeId, List<Long> ids, boolean hasMore)
            throws Exception {
        byte[] body = donations(streamer, month, beforeId).andExpect(status().isOk())
                .andExpect(jsonPath("$.hasMore").value(hasMore))
                .andReturn().getResponse().getContentAsByteArray();
        JsonNode items = json.readTree(body).path("items");
        assertThat(items.isArray()).isTrue();
        assertThat(StreamSupport.stream(items.spliterator(), false).map(item -> item.path("id").asLong()))
                .containsExactlyElementsOf(ids);
    }

    private void assertForbidden(LoginMember member, String code) throws Exception {
        request(get(EARNINGS), member).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
        donations(member, 11, null).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
        monthly(member, 2026).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
    }

    private LoginMember member(Role role) {
        String key = UUID.randomUUID().toString();
        String email = key + "@example.test";
        jdbc.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'test', ?, ?)",
                email, key.substring(0, 12), role.name());
        return new LoginMember(jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email), role);
    }

    private String nickname(LoginMember member) {
        return jdbc.queryForObject("SELECT nickname FROM member WHERE id = ?", String.class, member.id());
    }

    private LoginMember studioStreamer() {
        LoginMember streamer = member(Role.STREAMER);
        studioTerms.agree(streamer.id(), Set.of(StudioTerms.values()));
        return streamer;
    }

    private LoginMember fundedDonor() {
        LoginMember donor = member(Role.MEMBER);
        fundHold(donor);
        return donor;
    }

    private void fundHold(LoginMember member) {
        jdbc.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'HOLD', 10000)", member.id());
        jdbc.update("""
                INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)
                SELECT id, point_transfer_seq.NEXTVAL, 'CHARGE', 10000, 10000
                FROM point_account WHERE member_id = ? AND type = 'HOLD'
                """, member.id());
    }

    // 적립 계정(계정 행 0)과 슬롯 16개. 주어진 슬롯에만 잔액을 둔다
    private void seedEarnSlots(LoginMember streamer, Map<Integer, Long> balances) {
        jdbc.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'EARN', 0)", streamer.id());
        long account = jdbc.queryForObject("SELECT id FROM point_account WHERE member_id = ? AND type = 'EARN'",
                Long.class, streamer.id());
        for (int slot = 0; slot < 16; slot++) {
            jdbc.update("INSERT INTO point_account_slot (account_id, slot, balance) VALUES (?, ?, ?)",
                    account, slot, balances.getOrDefault(slot, 0L));
        }
    }

    private long channel(LoginMember streamer) {
        jdbc.update("INSERT INTO channel (member_id, name) VALUES (?, ?)", streamer.id(), nickname(streamer));
        long channel = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, streamer.id());
        jdbc.update("INSERT INTO broadcast (channel_id) VALUES (?)", channel);
        return channel;
    }

    private long donate(LoginMember donor, long channel, String time, long amount, String message) {
        long id = donationService.donate(donor.id(), channel, amount, message).donationId();
        jdbc.update("UPDATE donation SET created_at = TO_TIMESTAMP(?, 'YYYY-MM-DD HH24:MI:SS') WHERE id = ?", time, id);
        return id;
    }

    private List<Long> sameTimeDonations(LoginMember streamer, int count) {
        LoginMember donor = fundedDonor();
        long channel = channel(streamer);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(donate(donor, channel, NOVEMBER, 100, ""));
        }
        return ids.reversed();
    }
}
