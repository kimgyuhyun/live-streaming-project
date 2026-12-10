package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.StudioTerms;
import com.livestream.member.LoginMember;
import com.livestream.member.Role;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class StudioLiveAnalyticsControllerTest {

    private static final String PATH = "/api/studio/analytics/live";
    private static final String DAY = "2026-06-01";
    // 2026-06-01 00:00:00 in Korea, as stored in the UTC database.
    private static final LocalDateTime FROM = LocalDateTime.parse("2026-05-31T15:00:00");
    private static final LocalDateTime TO = LocalDateTime.parse("2026-06-01T15:00:00");

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BroadcastMapper mapper;
    @Autowired private ObjectMapper json;

    @Nested
    @DisplayName("liveAnalytics")
    class LiveAnalytics {

        @Test
        @DisplayName("should return 401 when no member is logged in")
        void rejectsAnonymous() throws Exception {
            mvc.perform(get(PATH).param("from", DAY).param("to", DAY)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("should return 403 for a regular member")
        void rejectsRegularMember() throws Exception {
            request(1L, Role.MEMBER, DAY, DAY).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("should return peak fifteen weighted average eight watch time 43200 and six chat participants when two completed broadcasts have metrics")
        void combinesCompletedMetrics() throws Exception {
            Streamer streamer = newStreamer(true);
            addTwoBroadcastsWithMetrics(streamer);

            assertMetrics(analyticsJson(streamer), 15L, 8L, 43200L, 6L);
        }

        @Test
        @DisplayName("should return each broadcast's own four metrics when two completed broadcasts have metrics")
        void returnsMetricsByBroadcast() throws Exception {
            Streamer streamer = newStreamer(true);
            List<Long> ids = addTwoBroadcastsWithMetrics(streamer);

            JsonNode rows = analyticsJson(streamer).path("broadcasts");
            assertThat(rows.size()).isEqualTo(2);
            assertThat(rows.get(0).path("broadcastId").asLong()).isEqualTo(ids.get(1));
            assertMetrics(rows.get(0), 6L, 4L, 7200L, 2L);
            assertThat(rows.get(1).path("broadcastId").asLong()).isEqualTo(ids.get(0));
            assertMetrics(rows.get(1), 15L, 10L, 36000L, 4L);
        }

        @Test
        @DisplayName("should aggregate each metric only from broadcasts with that value when saved metrics are partially missing")
        void totalsEvaluateMissingMetricsIndependently() throws Exception {
            Streamer streamer = newStreamer(true);
            long knownAverage = broadcast(streamer, FROM, FROM.plusHours(1));
            setMetrics(knownAverage, 15L, 10L, null);
            long knownChat = broadcast(streamer, FROM.plusHours(2), FROM.plusHours(2).plusMinutes(30));
            setMetrics(knownChat, 20L, null, 7L);
            long legacy = broadcast(streamer, FROM.plusHours(3), FROM.plusHours(4));

            JsonNode response = analyticsJson(streamer);
            assertMetrics(response, 20L, 10L, 36000L, 7L);
            JsonNode rows = response.path("broadcasts");
            assertThat(rows.get(0).path("broadcastId").asLong()).isEqualTo(legacy);
            assertMetrics(rows.get(0), null, null, null, null);
            assertThat(rows.get(1).path("broadcastId").asLong()).isEqualTo(knownChat);
            assertMetrics(rows.get(1), 20L, null, null, 7L);
            assertThat(rows.get(2).path("broadcastId").asLong()).isEqualTo(knownAverage);
            assertMetrics(rows.get(2), 15L, 10L, 36000L, null);
        }

        @Test
        @DisplayName("should return explicit nulls for all four metrics when broadcasts are legacy or still live")
        void returnsNullForLegacyAndOngoing() throws Exception {
            Streamer streamer = newStreamer(true);
            long legacy = broadcast(streamer, FROM, FROM.plusHours(1));
            long ongoing = broadcast(streamer, FROM.plusHours(2), null);
            setMetrics(ongoing, 25L, 20L, 7L);

            JsonNode response = analyticsJson(streamer);
            assertMetrics(response, null, null, null, null);
            JsonNode rows = response.path("broadcasts");
            assertThat(rows.get(0).path("broadcastId").asLong()).isEqualTo(ongoing);
            assertMetrics(rows.get(0), null, null, null, null);
            assertThat(rows.get(1).path("broadcastId").asLong()).isEqualTo(legacy);
            assertMetrics(rows.get(1), null, null, null, null);
        }

        @Test
        @DisplayName("should return zero watch time and a null weighted average when the only completed broadcast with metrics is zero seconds long")
        void handlesZeroDuration() throws Exception {
            Streamer streamer = newStreamer(true);
            long broadcastId = broadcast(streamer, FROM, FROM);
            setMetrics(broadcastId, 5L, 3L, 0L);

            JsonNode response = analyticsJson(streamer);
            assertMetrics(response, 5L, null, 0L, 0L);
            assertMetrics(response.path("broadcasts").get(0), 5L, 3L, 0L, 0L);
        }

        @Test
        @DisplayName("should exclude the other streamer's metrics when two streamers have completed broadcasts in the period")
        void excludesOtherChannelMetrics() throws Exception {
            Streamer own = newStreamer(true);
            Streamer other = newStreamer(true);
            long ownBroadcast = broadcast(own, FROM, FROM.plusHours(1));
            setMetrics(ownBroadcast, 15L, 10L, 4L);
            long otherBroadcast = broadcast(other, FROM, FROM.plusHours(2));
            setMetrics(otherBroadcast, 60L, 50L, 30L);

            JsonNode response = analyticsJson(own);
            assertMetrics(response, 15L, 10L, 36000L, 4L);
            JsonNode rows = response.path("broadcasts");
            assertThat(rows.size()).isEqualTo(1);
            assertThat(rows.get(0).path("broadcastId").asLong()).isEqualTo(ownBroadcast);
        }

        @Test
        @DisplayName("should return totals for two completed broadcasts and two donations")
        void aggregatesCompletedBroadcasts() throws Exception {
            Streamer streamer = newStreamer(true);
            donatedBroadcast(streamer);
            broadcast(streamer, FROM.plusHours(3), FROM.plusHours(3).plusMinutes(30));

            getDay(streamer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.broadcastCount").value(2))
                    .andExpect(jsonPath("$.totalSeconds").value(5400))
                    .andExpect(jsonPath("$.donationCount").value(2))
                    .andExpect(jsonPath("$.donationPoints").value(3000));
        }

        @Test
        @DisplayName("should return broadcast rows newest first with their own duration and donations")
        void returnsEachBroadcastAggregateInOrder() throws Exception {
            Streamer streamer = newStreamer(true);
            long first = donatedBroadcast(streamer);
            long second = broadcast(streamer, FROM.plusHours(3), FROM.plusHours(3).plusMinutes(30));

            getDay(streamer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.broadcasts.length()").value(2))
                    .andExpect(jsonPath("$.broadcasts[0].broadcastId").value(second))
                    .andExpect(jsonPath("$.broadcasts[0].durationSeconds").value(1800))
                    .andExpect(jsonPath("$.broadcasts[0].donationCount").value(0))
                    .andExpect(jsonPath("$.broadcasts[0].donationPoints").value(0))
                    .andExpect(jsonPath("$.broadcasts[1].broadcastId").value(first))
                    .andExpect(jsonPath("$.broadcasts[1].durationSeconds").value(3600))
                    .andExpect(jsonPath("$.broadcasts[1].donationCount").value(2))
                    .andExpect(jsonPath("$.broadcasts[1].donationPoints").value(3000))
                    .andExpect(jsonPath("$.broadcasts[1].startedAt").value("2026-05-31T16:00:00Z"))
                    .andExpect(jsonPath("$.broadcasts[1].endedAt").value("2026-05-31T17:00:00Z"));
        }

        @Test
        @DisplayName("should order broadcasts with the same start by descending id")
        void sortsTiedStartsById() throws Exception {
            Streamer streamer = newStreamer(true);
            long first = broadcast(streamer, FROM, FROM.plusHours(1));
            long second = broadcast(streamer, FROM, FROM.plusHours(2));

            getDay(streamer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.broadcasts[0].broadcastId").value(second))
                    .andExpect(jsonPath("$.broadcasts[1].broadcastId").value(first));
        }

        @Test
        @DisplayName("should count elapsed seconds and a null end for an ongoing broadcast")
        void usesCurrentTimeForOngoingBroadcast() {
            Streamer streamer = newStreamer(true);
            long id = broadcast(streamer, FROM, null);
            var now = Clock.fixed(Instant.parse("2026-05-31T15:01:09.900Z"), ZoneOffset.UTC);
            var service = new StudioLiveAnalyticsService(mapper, now);

            var response = service.liveAnalytics(streamer.memberId(), LiveAnalyticsPeriod.of(DAY, DAY));

            assertThat(response.totalSeconds()).isEqualTo(69);
            assertThat(response.broadcasts()).hasSize(1);
            var row = response.broadcasts().getFirst();
            assertThat(row.broadcastId()).isEqualTo(id);
            assertThat(row.durationSeconds()).isEqualTo(69);
            assertThat(json.valueToTree(row).path("endedAt").isNull()).isTrue();
        }

        @Test
        @DisplayName("should include a broadcast at the start boundary and the second after")
        void includesStartAndFollowingSecond() throws Exception {
            Streamer streamer = newStreamer(true);
            long atStart = broadcast(streamer, FROM, FROM.plusMinutes(1));
            long nextSecond = broadcast(streamer, FROM.plusSeconds(1), FROM.plusMinutes(2));

            getDay(streamer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.broadcasts.length()").value(2))
                    .andExpect(jsonPath("$.broadcasts[0].broadcastId").value(nextSecond))
                    .andExpect(jsonPath("$.broadcasts[1].broadcastId").value(atStart));
        }

        @Test
        @DisplayName("should exclude a broadcast that starts one second before the start boundary")
        void excludesEarlierStartEvenWhenEndIsInside() throws Exception {
            Streamer streamer = newStreamer(true);
            broadcast(streamer, FROM.minusSeconds(1), FROM.plusHours(1));

            getDay(streamer).andExpect(status().isOk()).andExpect(jsonPath("$.broadcasts").isEmpty());
        }

        @Test
        @DisplayName("should include a broadcast one second before the end boundary")
        void includesLastSecond() throws Exception {
            Streamer streamer = newStreamer(true);
            long id = broadcast(streamer, TO.minusSeconds(1), TO.plusMinutes(1));

            getDay(streamer).andExpect(status().isOk()).andExpect(jsonPath("$.broadcasts[0].broadcastId").value(id));
        }

        @Test
        @DisplayName("should exclude broadcasts at the end boundary and the second after")
        void excludesEndAndFollowingSecond() throws Exception {
            Streamer streamer = newStreamer(true);
            broadcast(streamer, TO, TO.plusMinutes(1));
            broadcast(streamer, TO.plusSeconds(1), TO.plusMinutes(2));

            getDay(streamer).andExpect(status().isOk()).andExpect(jsonPath("$.broadcasts").isEmpty());
        }

        @Test
        @DisplayName("should return an empty list and zero totals when no broadcasts start within the range")
        void returnsEmptyTotals() throws Exception {
            Streamer streamer = newStreamer(true);

            getDay(streamer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.broadcastCount").value(0))
                    .andExpect(jsonPath("$.totalSeconds").value(0))
                    .andExpect(jsonPath("$.donationCount").value(0))
                    .andExpect(jsonPath("$.donationPoints").value(0))
                    .andExpect(jsonPath("$.broadcasts").isArray())
                    .andExpect(jsonPath("$.broadcasts").isEmpty());
        }

        @Test
        @DisplayName("should allow same-day ranges and ranges of 89 and 90 inclusive days")
        void acceptsThroughNinetyInclusiveDays() throws Exception {
            Streamer streamer = newStreamer(true);

            for (String to : List.of("2026-01-01", "2026-03-30", "2026-03-31")) {
                request(streamer.memberId(), Role.STREAMER, "2026-01-01", to).andExpect(status().isOk());
            }
        }

        @Test
        @DisplayName("should reject a range of 91 inclusive days")
        void rejectsNinetyOneInclusiveDays() throws Exception {
            Streamer streamer = newStreamer(true);

            invalid(streamer, "2026-01-01", "2026-04-01");
        }

        @Test
        @DisplayName("should reject a start date one day after the end date")
        void rejectsReversedDates() throws Exception {
            Streamer streamer = newStreamer(true);

            invalid(streamer, "2026-06-02", "2026-06-01");
        }

        @Test
        @DisplayName("should reject missing or malformed dates on either side")
        void rejectsMissingOrInvalidDates() throws Exception {
            Streamer streamer = newStreamer(true);

            invalid(streamer, null, DAY);
            invalid(streamer, DAY, null);
            invalid(streamer, "2026-13-01", DAY);
            invalid(streamer, DAY, "2026-06-31");
            invalid(streamer, "2026-6-01", DAY);
            invalid(streamer, DAY, "");
        }

        @Test
        @DisplayName("should return 403 for a streamer who has not agreed to the studio terms")
        void rejectsMissingTerms() throws Exception {
            Streamer streamer = newStreamer(false);

            getDay(streamer).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("STUDIO_TERMS_NOT_AGREED"));
        }

        @Test
        @DisplayName("should only include the signed-in streamer's broadcasts and donations")
        void filtersOtherChannelsAndDonations() throws Exception {
            Streamer own = newStreamer(true);
            Streamer other = newStreamer(true);
            long ownBroadcast = broadcast(own, FROM, FROM.plusHours(1));
            long otherBroadcast = broadcast(other, FROM.plusSeconds(1), FROM.plusHours(4));
            donate(own, ownBroadcast, 1000, 0);
            donate(other, otherBroadcast, 9000, 0);

            getDay(own).andExpect(status().isOk())
                    .andExpect(jsonPath("$.broadcastCount").value(1))
                    .andExpect(jsonPath("$.totalSeconds").value(3600))
                    .andExpect(jsonPath("$.donationCount").value(1))
                    .andExpect(jsonPath("$.donationPoints").value(1000))
                    .andExpect(jsonPath("$.broadcasts.length()").value(1))
                    .andExpect(jsonPath("$.broadcasts[0].broadcastId").value(ownBroadcast))
                    .andExpect(jsonPath("$.broadcasts[0].donationPoints").value(1000));
        }
    }

    private record Streamer(long memberId, long channelId) {
    }

    private Streamer newStreamer(boolean agreed) {
        String nickname = UUID.randomUUID().toString().substring(0, 12);
        String email = nickname + "@example.test";
        jdbc.update("INSERT INTO member(email, password_hash, nickname, role) VALUES (?, 'fixture', ?, 'STREAMER')",
                email, nickname);
        long memberId = jdbc.queryForObject("SELECT id FROM member WHERE email = ?", Long.class, email);
        jdbc.update("INSERT INTO channel(member_id, name) VALUES (?, ?)", memberId, nickname);
        long channelId = jdbc.queryForObject("SELECT id FROM channel WHERE member_id = ?", Long.class, memberId);
        if (agreed) {
            for (StudioTerms term : StudioTerms.values()) {
                jdbc.update("INSERT INTO studio_terms_agreement(member_id, terms_code, terms_version) VALUES (?, ?, ?)",
                        memberId, term.name(), term.version());
            }
        }
        return new Streamer(memberId, channelId);
    }

    private long broadcast(Streamer streamer, LocalDateTime started, LocalDateTime ended) {
        jdbc.update("INSERT INTO broadcast(channel_id, started_at, ended_at) VALUES (?, ?, ?)",
                streamer.channelId(), Timestamp.valueOf(started), ended == null ? null : Timestamp.valueOf(ended));
        return jdbc.queryForObject("SELECT MAX(id) FROM broadcast WHERE channel_id = ?", Long.class,
                streamer.channelId());
    }

    private long donatedBroadcast(Streamer streamer) {
        long id = broadcast(streamer, FROM.plusHours(1), FROM.plusHours(2));
        donate(streamer, id, 1000, 0);
        donate(streamer, id, 2000, 1);
        return id;
    }

    private List<Long> addTwoBroadcastsWithMetrics(Streamer streamer) {
        long first = broadcast(streamer, FROM, FROM.plusHours(1));
        setMetrics(first, 15L, 10L, 4L);
        long second = broadcast(streamer, FROM.plusHours(2), FROM.plusHours(2).plusMinutes(30));
        setMetrics(second, 6L, 4L, 2L);
        return List.of(first, second);
    }

    private void setMetrics(long broadcastId, Long peak, Long average, Long participants) {
        jdbc.update("UPDATE broadcast SET peak_viewers = ?, average_viewers = ?, chat_participants = ? WHERE id = ?",
                peak, average, participants, broadcastId);
    }

    private JsonNode analyticsJson(Streamer streamer) throws Exception {
        return json.readTree(getDay(streamer).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void assertMetrics(JsonNode row, Long peak, Long average, Long watch, Long participants) {
        assertMetric(row, "peakViewers", peak);
        assertMetric(row, "averageViewers", average);
        assertMetric(row, "watchSeconds", watch);
        assertMetric(row, "chatParticipants", participants);
    }

    private void assertMetric(JsonNode row, String name, Long expected) {
        JsonNode metric = row.get(name);
        assertThat(metric).as(name).isNotNull();
        if (expected == null) {
            assertThat(metric.isNull()).as(name).isTrue();
        } else {
            assertThat(metric.isIntegralNumber()).as(name).isTrue();
            assertThat(metric.longValue()).as(name).isEqualTo(expected);
        }
    }

    private void donate(Streamer streamer, long broadcastId, long amount, int sequence) {
        jdbc.update("""
                INSERT INTO donation(transfer_id, donor_member_id, channel_id, broadcast_id, amount, donor_nickname)
                VALUES (?, ?, ?, ?, ?, 'fixture')
                """, -broadcastId * 2 - sequence, streamer.memberId(), streamer.channelId(), broadcastId, amount);
    }

    private ResultActions getDay(Streamer streamer) throws Exception {
        return request(streamer.memberId(), Role.STREAMER, DAY, DAY);
    }

    private void invalid(Streamer streamer, String from, String to) throws Exception {
        request(streamer.memberId(), Role.STREAMER, from, to).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private ResultActions request(long memberId, Role role, String from, String to) throws Exception {
        var token = UsernamePasswordAuthenticationToken.authenticated(new LoginMember(memberId, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
        MockHttpServletRequestBuilder request = get(PATH).with(authentication(token));
        if (from != null) {
            request.param("from", from);
        }
        if (to != null) {
            request.param("to", to);
        }
        return mvc.perform(request);
    }
}
