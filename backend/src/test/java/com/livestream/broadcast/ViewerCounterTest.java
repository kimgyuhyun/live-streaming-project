package com.livestream.broadcast;

import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.livestream.broadcast.MediaMtxClient.HlsSession;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.client.ResourceAccessException;

// MediaMTX·DB·Redis 없이 센 결과(판에 쓰는 값)만 본다. 잠금·판의 Redis 동작은 ViewerCountIntegrationTest가 본다
class ViewerCounterTest {

    private static final LocalDateTime STARTED_AT = LocalDateTime.of(2026, 11, 29, 10, 0);

    private MediaMtxClient mediaMtxClient;
    private BroadcastMapper broadcastMapper;
    private ViewerSnapshot viewerSnapshot;
    private ViewerCounter viewerCounter;

    @BeforeEach
    void setUp() {
        mediaMtxClient = mock(MediaMtxClient.class);
        broadcastMapper = mock(BroadcastMapper.class);
        viewerSnapshot = mock(ViewerSnapshot.class);
        viewerCounter = new ViewerCounter(mediaMtxClient, broadcastMapper, viewerSnapshot, 5);
        given(viewerSnapshot.tryLock(anyString())).willReturn(true);
    }

    private static HlsSession session(String path) {
        return session(path, "172.18.0.9:40000");
    }

    private static HlsSession session(String path, String remoteAddr) {
        return new HlsSession(UUID.randomUUID().toString(), path, remoteAddr, 1L, "");
    }

    // 같은 IP에서 연 세션 count개. 탭마다 포트가 다르다
    private static List<HlsSession> sessionsFrom(String ip, String path, int count) {
        List<HlsSession> sessions = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            sessions.add(session(path, ip + ":" + (40000 + i)));
        }
        return sessions;
    }

    @SafeVarargs
    private static List<HlsSession> concat(List<HlsSession>... lists) {
        List<HlsSession> all = new ArrayList<>();
        for (List<HlsSession> list : lists) {
            all.addAll(list);
        }
        return all;
    }

    // 번호가 붙은 세션. 브라우저 번호는 세션마다 다르다
    private static HlsSession numbered(String id, long outboundBytes) {
        return new HlsSession(id, "live/1", "203.0.113.7:41000", outboundBytes, "v=" + number(id) + "&p=" + number("p" + id));
    }

    private static String number(String id) {
        return (id + "0".repeat(22)).substring(0, 22);
    }

    private void publishes(Boolean first, Boolean... next) {
        given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));
        given(viewerSnapshot.write(anyString(), anyList(), anyMap(), anyMap())).willReturn(first, next);
    }

    // 회차마다 방송 11에 넣은 브라우저 번호
    @SuppressWarnings("unchecked")
    private List<List<String>> addedViewers(int rounds) {
        ArgumentCaptor<Map<Long, List<WatchNumbers>>> numbers = ArgumentCaptor.forClass(Map.class);
        verify(viewerSnapshot, times(rounds)).addWatchNumbers(anyList(), numbers.capture());
        return numbers.getAllValues().stream()
                .map(byBroadcast -> byBroadcast.get(11L).stream().map(WatchNumbers::viewer).toList()).toList();
    }

    // 판에 쓴 값(방송ID → 수)
    @SuppressWarnings("unchecked")
    private Map<Long, Long> written() {
        ArgumentCaptor<Map<Long, Long>> captor = ArgumentCaptor.forClass(Map.class);
        verify(viewerSnapshot).write(anyString(), any(), captor.capture(), any());
        return captor.getValue();
    }

    private Map<Long, Long> aggregateFor(Map<String, Long> previousBytes, List<HlsSession> currentSessions) {
        given(viewerSnapshot.readSessionBytes()).willReturn(previousBytes);
        given(mediaMtxClient.findHlsSessions()).willReturn(currentSessions);
        given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

        viewerCounter.aggregate();

        return written();
    }

    private Map<Long, Long> aggregateWithSameIp(int growingSessions) {
        Map<String, Long> previousBytes = new HashMap<>();
        List<HlsSession> currentSessions = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String id = "idle-" + i;
            previousBytes.put(id, 1000L);
            currentSessions.add(new HlsSession(id, "live/1", "203.0.113.7:" + (41000 + i), 1000L, ""));
        }
        for (int i = 0; i < growingSessions; i++) {
            String id = "growing-" + i;
            previousBytes.put(id, 1000L);
            currentSessions.add(new HlsSession(id, "live/1", "203.0.113.7:" + (42000 + i), 1001L, ""));
        }
        return aggregateFor(previousBytes, currentSessions);
    }

    @Nested
    @DisplayName("ViewerCounter.aggregate")
    class Aggregate {

        @Test
        @DisplayName("should hand the live broadcasts with their start times to the snapshot together with the counts")
        void handsLiveBroadcastsWithStartTimes() {
            LiveBroadcast first = new LiveBroadcast(11, 1, LocalDateTime.of(2026, 11, 29, 9, 0));
            LiveBroadcast second = new LiveBroadcast(12, 2, LocalDateTime.of(2026, 11, 29, 9, 30));
            given(mediaMtxClient.findHlsSessions()).willReturn(List.of(session("live/1")));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(first, second));

            viewerCounter.aggregate();

            verify(viewerSnapshot).write(anyString(), eq(List.of(first, second)), eq(Map.of(11L, 1L, 12L, 0L)), any());
        }

        @Test
        @DisplayName("should write A=3 and B=1 without C when live channels A and B have 3 and 1 sessions and channel C without a live broadcast has 2")
        void countsLiveChannelsOnly() {
            // 채널 A=1, B=2는 방송 중(방송 11·12), C=3은 방송 중이 아니다
            given(mediaMtxClient.findHlsSessions()).willReturn(List.of(
                    session("live/1"), session("live/1"), session("live/1"),
                    session("live/2"),
                    session("live/3"), session("live/3")));
            given(broadcastMapper.findLiveBroadcasts())
                    .willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT), new LiveBroadcast(12, 2, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 3L, 12L, 1L));
        }

        @Test
        @DisplayName("should write 0 for live channel D when D has no session")
        void writesZeroForLiveChannelWithoutSessions() {
            given(mediaMtxClient.findHlsSessions()).willReturn(List.of());
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(14, 4, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(14L, 0L));
        }

        @Test
        @DisplayName("should leave out sessions whose path is not live and a channel id")
        void leavesOutOtherPaths() {
            // live/007은 live/7과 다른 경로다(LivePath). 720/1은 화질 경로 모양
            given(mediaMtxClient.findHlsSessions()).willReturn(List.of(
                    session("live/1"), session("live/001"), session("720/1"), session("live/1/x")));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 1L));
        }

        @Test
        @DisplayName("should not read the session list when another server holds the round lock")
        void skipsWhenLockIsHeld() {
            given(viewerSnapshot.tryLock(anyString())).willReturn(false);

            viewerCounter.aggregate();

            verifyNoInteractions(mediaMtxClient);
        }

        @Test
        @DisplayName("should not throw and not write a snapshot when the MediaMTX call fails")
        void skipsRoundWhenMediaMtxFails() {
            given(mediaMtxClient.findHlsSessions()).willThrow(new ResourceAccessException("connection refused"));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

            assertThatCode(() -> viewerCounter.aggregate()).doesNotThrowAnyException();
            verify(viewerSnapshot, never()).write(anyString(), any(), any(), any());
        }

        @Test
        @DisplayName("should count one viewer when a refresh leaves an unchanged session and creates a new one on the same IP")
        void refreshCountsOnlyNewSession() {
            Map<Long, Long> counts = aggregateFor(Map.of("s1", 1000L), List.of(
                    new HlsSession("s1", "live/1", "203.0.113.7:41000", 1000L, ""),
                    new HlsSession("s2", "live/1", "203.0.113.7:41001", 200L, "")));

            assertThat(counts).containsEntry(11L, 1L);
        }

        @Test
        @DisplayName("should count both a session that gains one byte and a first-seen session")
        void countsGrowingAndFirstSeen() {
            Map<Long, Long> counts = aggregateFor(Map.of("s1", 1000L), List.of(
                    new HlsSession("s1", "live/1", "203.0.113.7:41000", 1001L, ""),
                    new HlsSession("s2", "live/1", "203.0.113.7:41001", 0L, "")));

            assertThat(counts).containsEntry(11L, 2L);
        }

        @Test
        @DisplayName("should count zero when the only session has unchanged outbound bytes")
        void doesNotCountUnchanged() {
            HlsSession session = new HlsSession("s1", "live/1", "203.0.113.7:41000", 1000L, "");

            assertThat(aggregateFor(Map.of("s1", 1000L), List.of(session))).containsEntry(11L, 0L);
        }

        @Test
        @DisplayName("should count zero when an existing session has one fewer outbound byte than before")
        void doesNotCountDecreased() {
            HlsSession session = new HlsSession("s1", "live/1", "203.0.113.7:41000", 999L, "");

            assertThat(aggregateFor(Map.of("s1", 1000L), List.of(session))).containsEntry(11L, 0L);
        }

        @Test
        @DisplayName("should count four when four sessions gained bytes and three others from the same IP did not")
        void doesNotRaiseBelowCap() {
            assertThat(aggregateWithSameIp(4)).containsEntry(11L, 4L);
        }

        @Test
        @DisplayName("should count five when six sessions gained bytes and three others from the same IP did not")
        void filtersBeforeCapping() {
            assertThat(aggregateWithSameIp(6)).containsEntry(11L, 5L);
        }

        // ── 시청자수·재생수의 번호(#179) ─────────────────────────

        @Test
        @DisplayName("should add numbers from a session with one byte and not from one with zero bytes when both are seen for the first time")
        void skipsSessionsWithoutBytes() {
            publishes(true);
            given(mediaMtxClient.findHlsSessions()).willReturn(List.of(numbered("s1", 0L), numbered("s2", 1L)));

            viewerCounter.aggregate();

            assertThat(addedViewers(1)).containsExactly(List.of(number("s2")));
        }

        @Test
        @DisplayName("should add the same five sessions in session id order when seven numbered sessions share one IP and the list order changes")
        void picksTheSameFiveSessions() {
            publishes(true);
            given(mediaMtxClient.findHlsSessions())
                    .willReturn(List.of(numbered("s7", 1L), numbered("s3", 1L), numbered("s1", 1L), numbered("s6", 1L),
                            numbered("s2", 1L), numbered("s5", 1L), numbered("s4", 1L)))
                    .willReturn(List.of(numbered("s6", 2L), numbered("s7", 2L), numbered("s5", 2L), numbered("s4", 2L),
                            numbered("s3", 2L), numbered("s2", 2L), numbered("s1", 2L)));

            viewerCounter.aggregate();
            viewerCounter.aggregate();

            List<String> firstFive = List.of(number("s1"), number("s2"), number("s3"), number("s4"), number("s5"));
            assertThat(addedViewers(2)).containsExactly(firstFive, firstFive);
        }

        @Test
        @DisplayName("should add numbers only in the published round when an earlier round lost its lock")
        void addsOnlyAfterPublishing() {
            publishes(false, true);
            given(mediaMtxClient.findHlsSessions())
                    .willReturn(List.of(numbered("s1", 1L))).willReturn(List.of(numbered("s2", 1L)));

            viewerCounter.aggregate();
            viewerCounter.aggregate();

            assertThat(addedViewers(1)).containsExactly(List.of(number("s2")));
        }

        @Test
        @ExtendWith(OutputCaptureExtension.class)
        @DisplayName("should warn without addresses or numbers when the round could not be published")
        void warnsWhenNotPublished(CapturedOutput output) {
            publishes(false);
            given(mediaMtxClient.findHlsSessions()).willReturn(List.of(numbered("s1", 1L)));

            viewerCounter.aggregate();

            assertThat(output.getAll()).contains("WARN").contains("시청자 수 집계를 공개하지 못함 sessions=1 broadcasts=1")
                    .doesNotContain("203.0.113.7", number("s1"), number("ps1"));
        }

        // ── IP당 세션 한도(#40) ───────────────────────────────

        @Test
        @DisplayName("should write A=7 when channel A has 8 sessions from one IP and 2 sessions from two other IPs")
        void limitsSessionsOfOneIp() {
            given(mediaMtxClient.findHlsSessions()).willReturn(concat(
                    sessionsFrom("203.0.113.7", "live/1", 8),
                    sessionsFrom("203.0.113.8", "live/1", 1),
                    sessionsFrom("198.51.100.4", "live/1", 1)));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 7L));
        }

        @Test
        @DisplayName("should write A=5 and B=5 when one IP has 5 sessions on A and 5 on B")
        void limitsPerPath() {
            given(mediaMtxClient.findHlsSessions()).willReturn(concat(
                    sessionsFrom("203.0.113.7", "live/1", 5),
                    sessionsFrom("203.0.113.7", "live/2", 5)));
            given(broadcastMapper.findLiveBroadcasts())
                    .willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT), new LiveBroadcast(12, 2, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 5L, 12L, 5L));
        }

        @Test
        @DisplayName("should write A=5 and B=3 when one IP has 8 sessions on A and 3 on B")
        void overLimitOnOnePathDoesNotCutAnother() {
            given(mediaMtxClient.findHlsSessions()).willReturn(concat(
                    sessionsFrom("203.0.113.7", "live/1", 8),
                    sessionsFrom("203.0.113.7", "live/2", 3)));
            given(broadcastMapper.findLiveBroadcasts())
                    .willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT), new LiveBroadcast(12, 2, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 5L, 12L, 3L));
        }

        @Test
        @DisplayName("should write A=5 when one IP has exactly 5 sessions on channel A")
        void countsAllAtTheLimit() {
            given(mediaMtxClient.findHlsSessions()).willReturn(sessionsFrom("203.0.113.7", "live/1", 5));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 5L));
        }

        @Test
        @DisplayName("should write A=5 when one IP has 6 sessions on channel A")
        void cutsOneOverTheLimit() {
            given(mediaMtxClient.findHlsSessions()).willReturn(sessionsFrom("203.0.113.7", "live/1", 6));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 5L));
        }

        @Test
        @DisplayName("should count sessions from the same IP on different ports as one IP")
        void ignoresPort() {
            // 같은 주소에 포트만 다른 세션 6개 + 같은 포트 번호를 쓰는 다른 주소 1개
            given(mediaMtxClient.findHlsSessions()).willReturn(concat(
                    sessionsFrom("203.0.113.7", "live/1", 6),
                    List.of(session("live/1", "203.0.113.70:40000"))));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

            viewerCounter.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 6L));
        }

        @Test
        @DisplayName("should write A=2 when the limit is set to 2 and one IP has 3 sessions on channel A")
        void usesConfiguredLimit() {
            ViewerCounter limitedToTwo = new ViewerCounter(mediaMtxClient, broadcastMapper, viewerSnapshot, 2);
            given(mediaMtxClient.findHlsSessions()).willReturn(sessionsFrom("203.0.113.7", "live/1", 3));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(new LiveBroadcast(11, 1, STARTED_AT)));

            limitedToTwo.aggregate();

            assertThat(written()).isEqualTo(Map.of(11L, 2L));
        }
    }
}
