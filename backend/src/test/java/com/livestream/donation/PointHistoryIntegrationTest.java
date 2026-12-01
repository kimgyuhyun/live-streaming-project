package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PointHistoryIntegrationTest {

    private static final String API = "/api/me/points/";
    private static final String MID_NOVEMBER = "2026-11-12 05:00:00";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;

    @Nested
    @DisplayName("charges")
    class Charges {

        @Test
        @DisplayName("should return only November charges with amounts and resulting balances in latest order")
        void returnsNovemberCharges() throws Exception {
            LoginMember member = member(Role.MEMBER);
            long hold = account(member, "HOLD");
            ledger(hold, "CHARGE", "2026-10-06 01:00:00", 1000, 1000);
            long early = ledger(hold, "CHARGE", "2026-11-01 01:00:00", 2000, 3000);
            long middle = ledger(hold, "CHARGE", MID_NOVEMBER, 3000, 6000);
            long latest = ledger(hold, "CHARGE", "2026-11-20 01:00:00", 4000, 10000);

            JsonNode result = page("charges", member, 11, null);

            assertThat(ids(result)).containsExactly(latest, middle, early);
            assertThat(result.at("/items/0/chargedAt").asText()).isEqualTo("2026-11-20T01:00:00Z");
            assertThat(result.at("/items/0/amount").asLong()).isEqualTo(4000);
            assertThat(result.at("/items/0/balanceAfter").asLong()).isEqualTo(10000);
            assertThat(result.at("/items/1/balanceAfter").asLong()).isEqualTo(6000);
            assertThat(result.at("/items/2/balanceAfter").asLong()).isEqualTo(3000);
        }

        @Test
        @DisplayName("should return only the authenticated member's charges from mixed accounts")
        void separatesMembersAndLedgerKinds() throws Exception {
            LoginMember member = member(Role.STREAMER);
            long hold = account(member, "HOLD");
            long earn = account(member, "EARN");
            long other = account(member(Role.MEMBER), "HOLD");
            long ownCharge = ledger(hold, "CHARGE", MID_NOVEMBER, 3000, 3000);
            ledger(hold, "DONATE", MID_NOVEMBER, -100, 2900);
            ledger(earn, "RECEIVE", MID_NOVEMBER, 100, 100);
            ledger(other, "CHARGE", MID_NOVEMBER, 2000, 2000);

            assertThat(ids(page("charges", member, 11, null))).containsExactly(ownCharge);
        }

        @Test
        @DisplayName("should place the second before December at the end of November in Korea")
        void includesTheSecondBeforeKoreanMidnight() throws Exception {
            LoginMember member = member(Role.MEMBER);
            long hold = account(member, "HOLD");
            long november = ledger(hold, "CHARGE", "2026-11-30 14:59:59", 1000, 1000);
            ledger(hold, "CHARGE", "2026-11-30 15:00:00", 1000, 2000);

            assertThat(ids(page("charges", member, 11, null))).containsExactly(november);
        }

        @Test
        @DisplayName("should place Korean midnight and the next second only in December")
        void includesKoreanMidnightInDecember() throws Exception {
            LoginMember member = member(Role.MEMBER);
            long hold = account(member, "HOLD");
            ledger(hold, "CHARGE", "2026-11-30 14:59:59", 1000, 1000);
            long midnight = ledger(hold, "CHARGE", "2026-11-30 15:00:00", 1000, 2000);
            long after = ledger(hold, "CHARGE", "2026-11-30 15:00:01", 1000, 3000);

            assertThat(ids(page("charges", member, 12, null))).containsExactly(after, midnight);
            assertThat(ids(page("charges", member, 11, null))).doesNotContain(after, midnight);
        }

        @Test
        @DisplayName("should return no more pages when there are nineteen charges")
        void returnsOnePageForNineteen() throws Exception {
            assertCompletePage(19);
        }

        @Test
        @DisplayName("should return no more pages when there are exactly twenty charges")
        void returnsOnePageForTwenty() throws Exception {
            assertCompletePage(20);
        }

        private void assertCompletePage(int count) throws Exception {
            LoginMember member = member(Role.MEMBER);
            List<Long> expected = chargesNewestFirst(account(member, "HOLD"), count);

            JsonNode result = page("charges", member, 11, null);

            assertThat(ids(result)).containsExactlyElementsOf(expected);
            assertThat(result.path("hasMore").asBoolean(true)).isFalse();
        }

        @Test
        @DisplayName("should return twenty of twenty-one charges and the last charge on the next page")
        void returnsTwentyAndThenOne() throws Exception {
            LoginMember member = member(Role.MEMBER);
            List<Long> expected = chargesNewestFirst(account(member, "HOLD"), 21);

            assertTwoChargePages(member, expected, page("charges", member, 11, null));
        }

        @Test
        @DisplayName("should continue from the saved cursor after a new charge arrives above it")
        void keepsThePageBoundaryAfterNewCharge() throws Exception {
            LoginMember member = member(Role.MEMBER);
            long hold = account(member, "HOLD");
            List<Long> expected = chargesNewestFirst(hold, 21);

            JsonNode first = page("charges", member, 11, null);
            ledger(hold, "CHARGE", "2026-11-21 01:00:00", 1000, 22000);

            assertTwoChargePages(member, expected, first);
        }

        @Test
        @DisplayName("should page by timestamp and ID when insertion order differs from history order")
        void ordersPagesByTimestampThenId() throws Exception {
            LoginMember member = member(Role.MEMBER);
            long hold = account(member, "HOLD");
            List<Long> expected = chargesNewestFirst(hold, 20);
            expected.add(ledger(hold, "CHARGE", "2026-11-11 01:00:00", 1000, 21000));

            assertTwoChargePages(member, expected, page("charges", member, 11, null));
        }

        @Test
        @DisplayName("should ignore a cursor that belongs to another member")
        void doesNotUseAnotherMembersCursor() throws Exception {
            LoginMember member = member(Role.MEMBER);
            ledger(account(member, "HOLD"), "CHARGE", MID_NOVEMBER, 1000, 1000);
            long other = ledger(account(member(Role.MEMBER), "HOLD"), "CHARGE", MID_NOVEMBER, 3000, 3000);

            assertThat(ids(page("charges", member, 11, other))).isEmpty();
        }

        @Test
        @DisplayName("should return bad request for a month outside the calendar")
        void rejectsInvalidMonth() throws Exception {
            request("charges", member(Role.MEMBER), 13, null)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
    }

    @Nested
    @DisplayName("donations")
    class Donations {

        @Test
        @DisplayName("should return only sent donations with destination channels and messages for a streamer")
        void returnsOnlySentDonations() throws Exception {
            LoginMember member = member(Role.STREAMER);
            LoginMember other = member(Role.STREAMER);
            long mine = channel(member, "내 방송");
            long destination = channel(other, "다른 방송");
            donation(other, mine, MID_NOVEMBER, "받은 메시지");
            long sent = donation(member, destination, MID_NOVEMBER, "보낸 메시지");

            JsonNode result = page("donations", member, 11, null);

            assertThat(ids(result)).containsExactly(sent);
            assertThat(result.at("/items/0/donatedAt").asText()).isEqualTo("2026-11-12T05:00:00Z");
            assertThat(result.at("/items/0/amount").asLong()).isEqualTo(500);
            assertThat(result.at("/items/0/channelId").asLong()).isEqualTo(destination);
            assertThat(result.at("/items/0/channelName").asText()).isEqualTo("다른 방송");
            assertThat(result.at("/items/0/message").asText()).isEqualTo("보낸 메시지");
        }

        @Test
        @DisplayName("should return only the selected month and preserve an absent message")
        void filtersSentDonationsByMonth() throws Exception {
            LoginMember member = member(Role.MEMBER);
            long channel = channel(member(Role.STREAMER), "작은 방송");
            donation(member, channel, "2026-10-23 05:00:00", "지난달");
            long november = donation(member, channel, MID_NOVEMBER, null);

            JsonNode result = page("donations", member, 11, null);

            assertThat(ids(result)).containsExactly(november);
            assertThat(result.at("/items/0/message").isNull()).isTrue();
        }

        @Test
        @DisplayName("should resume after the last ID when twenty-one donations share the same timestamp")
        void breaksDonationTimestampTiesById() throws Exception {
            LoginMember member = member(Role.MEMBER);
            long channel = channel(member(Role.STREAMER), "작은 방송");
            List<Long> expected = new ArrayList<>();
            for (int i = 0; i < 21; i++) {
                expected.add(donation(member, channel, MID_NOVEMBER, null));
            }
            Collections.reverse(expected);

            JsonNode first = page("donations", member, 11, null);
            assertThat(ids(first)).containsExactlyElementsOf(expected.subList(0, 20));
            assertThat(first.path("hasMore").asBoolean()).isTrue();

            JsonNode last = page("donations", member, 11, ids(first).getLast());
            assertThat(ids(last)).containsExactly(expected.getLast());
            assertThat(last.path("hasMore").asBoolean(true)).isFalse();
        }

        @Test
        @DisplayName("should require a signed-in member to read donation history")
        void requiresAuthentication() throws Exception {
            request("donations", null, 11, null).andExpect(status().isUnauthorized());
            request("donations", member(Role.MEMBER), 11, null).andExpect(status().isOk());
        }
    }

    private void assertTwoChargePages(LoginMember member, List<Long> expected, JsonNode first) throws Exception {
        assertThat(ids(first)).containsExactlyElementsOf(expected.subList(0, 20));
        assertThat(first.path("hasMore").asBoolean()).isTrue();

        JsonNode last = page("charges", member, 11, ids(first).getLast());
        assertThat(ids(last)).containsExactly(expected.getLast());
        assertThat(last.path("hasMore").asBoolean(true)).isFalse();
    }

    private List<Long> chargesNewestFirst(long hold, int count) {
        List<Long> ids = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ids.add(ledger(hold, "CHARGE", MID_NOVEMBER, 1000, i * 1000L));
        }
        Collections.reverse(ids);
        return ids;
    }

    private ResultActions request(String history, LoginMember member, int month, Long beforeId) throws Exception {
        MockHttpServletRequestBuilder request = get(API + history).param("year", "2026")
                .param("month", Integer.toString(month));
        if (member != null) {
            request.with(authentication(UsernamePasswordAuthenticationToken.authenticated(member, null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + member.role())))));
        }
        if (beforeId != null) {
            request.param("beforeId", beforeId.toString());
        }
        return mvc.perform(request);
    }

    private JsonNode page(String history, LoginMember member, int month, Long beforeId) throws Exception {
        return json.readTree(request(history, member, month, beforeId).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private List<Long> ids(JsonNode page) {
        assertThat(page.path("items").isArray()).isTrue();
        return StreamSupport.stream(page.path("items").spliterator(), false)
                .map(item -> item.path("id").asLong()).toList();
    }

    private LoginMember member(Role role) {
        String key = UUID.randomUUID().toString();
        String email = key + "@example.test";
        jdbc.update("INSERT INTO member (email, password_hash, nickname, role) VALUES (?, 'test', ?, ?)",
                email, key.substring(0, 12), role.name());
        return new LoginMember(jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email), role);
    }

    private long account(LoginMember member, String type) {
        jdbc.update("INSERT INTO point_account (member_id, type) VALUES (?, ?)", member.id(), type);
        return jdbc.queryForObject("SELECT id FROM point_account WHERE member_id = ? AND type = ?",
                Long.class, member.id(), type);
    }

    private long ledger(long account, String kind, String at, long amount, long balance) {
        long transfer = jdbc.queryForObject("SELECT point_transfer_seq.NEXTVAL FROM dual", Long.class);
        jdbc.update("""
                INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after, created_at)
                VALUES (?, ?, ?, ?, ?, TO_TIMESTAMP(?, 'YYYY-MM-DD HH24:MI:SS'))""", account, transfer, kind, amount, balance, at);
        return jdbc.queryForObject("SELECT id FROM point_ledger WHERE transfer_id = ?", Long.class, transfer);
    }

    private long channel(LoginMember streamer, String name) {
        jdbc.update("INSERT INTO channel (member_id, name) VALUES (?, ?)", streamer.id(), name);
        long id = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, streamer.id());
        jdbc.update("INSERT INTO broadcast (channel_id) VALUES (?)", id);
        return id;
    }

    private long donation(LoginMember donor, long channel, String at, String message) {
        long transfer = jdbc.queryForObject("SELECT point_transfer_seq.NEXTVAL FROM dual", Long.class);
        jdbc.update("""
                INSERT INTO donation (transfer_id, donor_member_id, channel_id, broadcast_id, amount, message, donor_nickname, created_at)
                VALUES (?, ?, ?, (SELECT id FROM broadcast WHERE channel_id = ?), 500, ?, '시청자',
                        TO_TIMESTAMP(?, 'YYYY-MM-DD HH24:MI:SS'))""", transfer, donor.id(), channel, channel,
                new SqlParameterValue(Types.VARCHAR, message), at);
        return jdbc.queryForObject("SELECT id FROM donation WHERE transfer_id = ?", Long.class, transfer);
    }
}
