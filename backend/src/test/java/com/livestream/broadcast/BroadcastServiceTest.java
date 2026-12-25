package com.livestream.broadcast;

import static org.mockito.Mockito.times;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

class BroadcastServiceTest {

    private BroadcastMapper broadcastMapper;
    private MediaMtxClient mediaMtxClient;
    private BroadcastService service;

    @BeforeEach
    void setUp() {
        broadcastMapper = mock(BroadcastMapper.class);
        mediaMtxClient = mock(MediaMtxClient.class);
        service = new BroadcastService(broadcastMapper, mediaMtxClient);
    }

    private static LiveBroadcast live(long channelId, long broadcastId) {
        return new LiveBroadcast(broadcastId, channelId, LocalDateTime.of(2026, 12, 1, 0, 0));
    }

    @Nested
    @DisplayName("BroadcastService.onAvailable")
    class OnAvailable {

        @Test
        @DisplayName("should start a live broadcast for the channel when live and the channel id becomes available")
        void startsBroadcast() {
            service.onAvailable("live/7");

            verify(broadcastMapper).insertLive(7L);
        }

        // 두 번째 INSERT는 uk_broadcast_live_channel 위반이다. 이미 진행 중이라는 뜻이라 그대로 둔다
        @Test
        @DisplayName("should keep the existing live broadcast when the channel is already live")
        void keepsExistingBroadcast() {
            willThrow(new DuplicateKeyException("uk_broadcast_live_channel")).given(broadcastMapper).insertLive(7L);

            assertThatCode(() -> service.onAvailable("live/7")).doesNotThrowAnyException();
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"720/7", "live/abc", "live/007", "live/7/x", ""})
        @DisplayName("should change nothing when the path is not live followed by a channel id")
        void ignoresOtherPaths(String path) {
            service.onAvailable(path);

            verifyNoInteractions(broadcastMapper);
        }
    }

    @Nested
    @DisplayName("BroadcastService.onUnavailable")
    class OnUnavailable {

        @Test
        @DisplayName("should end the live broadcast of the channel when live and the channel id becomes unavailable")
        void endsBroadcast() {
            given(broadcastMapper.findLiveIdByChannelId(7L)).willReturn(Optional.of(71L));
            service.onUnavailable("live/7");

            verify(broadcastMapper).endLive(71L, new BroadcastMapper.EndMetrics(null, null, null, null, null, null, null));
        }

        // 재연결한 뒤 이전 연결의 종료 알림이 늦게 온 경우다. 알림은 끝났다고 하지만 MediaMTX는 새 송출을 받고 있다
        @Test
        @DisplayName("should keep the broadcast live when MediaMTX still has the path available")
        void keepsReconnectedBroadcast() {
            given(broadcastMapper.findLiveIdByChannelId(7L)).willReturn(Optional.of(72L));
            given(mediaMtxClient.isAvailable("live/7")).willReturn(true);

            service.onUnavailable("live/7");

            verify(broadcastMapper, never()).endLive(anyLong(), any());
        }

        // 확인하는 사이에 다시 시작한 방송까지 끝내지 않도록, 확인 전에 읽은 방송만 끝낸다
        @Test
        @DisplayName("should end only the broadcast read before the check when the next one starts during the check")
        void endsOnlyBroadcastReadBeforeCheck() {
            AtomicLong liveId = new AtomicLong(71L);
            given(broadcastMapper.findLiveIdByChannelId(7L)).willAnswer(invocation -> Optional.of(liveId.get()));
            given(mediaMtxClient.isAvailable("live/7")).willAnswer(invocation -> {
                liveId.set(72L);
                return false;
            });

            service.onUnavailable("live/7");

            verify(mediaMtxClient).isAvailable("live/7");
            verify(broadcastMapper).endLive(71L, new BroadcastMapper.EndMetrics(null, null, null, null, null, null, null));
            verify(broadcastMapper, never()).endLive(eq(72L), any());
        }

        // MediaMTX를 내리면 종료 알림은 오지만 API는 이미 닫혀 있다
        @Test
        @DisplayName("should end the broadcast when MediaMTX does not answer the check")
        void endsWhenCheckFails() {
            given(broadcastMapper.findLiveIdByChannelId(7L)).willReturn(Optional.of(71L));
            given(mediaMtxClient.isAvailable("live/7")).willThrow(new ResourceAccessException("connection refused"));

            service.onUnavailable("live/7");

            verify(broadcastMapper).endLive(71L, new BroadcastMapper.EndMetrics(null, null, null, null, null, null, null));
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = {"720/7", "live/abc", "live/007", "live/7/x", ""})
        @DisplayName("should change nothing when the path is not live followed by a channel id")
        void ignoresOtherPaths(String path) {
            service.onUnavailable(path);

            verifyNoInteractions(broadcastMapper);
        }
    }

    // 훅과 대조, 서버 2대가 같은 방송을 함께 끝내면 UPDATE가 1행인 쪽은 하나뿐이다
    @Nested
    @DisplayName("BroadcastService.end follow-up")
    class EndFollowUp {

        private StringRedisTemplate redis;
        private ViewerSnapshot viewerSnapshot;
        private final List<String> scripts = new ArrayList<>();

        @BeforeEach
        void setUpRedis() {
            redis = mock(StringRedisTemplate.class);
            viewerSnapshot = mock(ViewerSnapshot.class);
            given(viewerSnapshot.readViewerTotals(71L)).willReturn(new ViewerSnapshot.ViewerTotals(null, null, null, null, null, null));
            given(redis.execute(any(RedisScript.class), anyList(), any())).willAnswer(invocation -> {
                scripts.add(invocation.<RedisScript<?>>getArgument(0).getScriptAsString());
                return 3L;
            });
            service = new BroadcastService(broadcastMapper, mediaMtxClient, redis, null, viewerSnapshot);
            given(broadcastMapper.findLiveIdByChannelId(7L)).willReturn(Optional.of(71L));
        }

        @Test
        @DisplayName("should close the chat when this call ended the broadcast")
        void closesChatWhenEnded() {
            given(broadcastMapper.endLive(eq(71L), any())).willReturn(1);

            service.onUnavailable("live/7");

            assertThat(scripts).filteredOn(script -> script.contains("'DEL'")).hasSize(1);
        }

        @Test
        @DisplayName("should delete the number keys only from the call that ended the broadcast when two calls end it")
        void deletesNumbersOnce() {
            given(broadcastMapper.endLive(eq(71L), any())).willReturn(0, 1);

            service.onUnavailable("live/7");
            verify(viewerSnapshot, never()).deleteWatchNumbers(anyLong());
            service.onUnavailable("live/7");

            verify(broadcastMapper, times(2)).endLive(eq(71L), any());
            verify(viewerSnapshot, times(1)).deleteWatchNumbers(71L);
        }

        @Test
        @DisplayName("should not close the chat when another call already ended the broadcast")
        void leavesChatWhenAlreadyEnded() {
            given(broadcastMapper.endLive(eq(71L), any())).willReturn(0);

            service.onUnavailable("live/7");

            verify(broadcastMapper).endLive(eq(71L), any());
            assertThat(scripts).filteredOn(script -> script.contains("'DEL'")).isEmpty();
        }
    }

    @Nested
    @DisplayName("BroadcastService.reconcile")
    class Reconcile {

        @Test
        @DisplayName("should start broadcasts for channels available in MediaMTX but not live in the database")
        void startsMissingBroadcasts() {
            given(mediaMtxClient.findAvailablePaths()).willReturn(List.of("live/7"));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of());

            service.reconcile();

            verify(broadcastMapper).insertLive(7L);
        }

        @Test
        @DisplayName("should end broadcasts live in the database but not available in MediaMTX")
        void endsStaleBroadcasts() {
            given(mediaMtxClient.findAvailablePaths()).willReturn(List.of());
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(live(8L, 81L)));

            service.reconcile();

            verify(broadcastMapper).endLive(81L, new BroadcastMapper.EndMetrics(null, null, null, null, null, null, null));
        }

        @Test
        @DisplayName("should leave channels that are both available and live untouched")
        void leavesMatchingChannels() {
            given(mediaMtxClient.findAvailablePaths()).willReturn(List.of("live/7"));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(live(7L, 71L)));

            service.reconcile();

            verify(broadcastMapper, never()).insertLive(anyLong());
            verify(broadcastMapper, never()).endLive(anyLong(), any());
        }

        @Test
        @DisplayName("should ignore available paths that are not live followed by a channel id")
        void ignoresOtherPaths() {
            given(mediaMtxClient.findAvailablePaths()).willReturn(List.of("720/7", "live/007", "live/abc"));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of());

            service.reconcile();

            verify(broadcastMapper, never()).insertLive(anyLong());
        }

        // 다른 서버의 대조나 훅이 먼저 넣었으면 그 채널의 INSERT는 유니크 위반이다. 그래도 이 회차의 나머지 채널은 맞춘다
        @Test
        @DisplayName("should keep reconciling the remaining channels when starting one available channel hits an already live broadcast")
        void keepsReconcilingAfterDuplicate() {
            given(mediaMtxClient.findAvailablePaths()).willReturn(List.of("live/7", "live/8"));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of());
            willThrow(new DuplicateKeyException("uk_broadcast_live_channel")).given(broadcastMapper).insertLive(7L);

            service.reconcile();

            verify(broadcastMapper).insertLive(8L);
        }

        @Test
        @DisplayName("should keep a broadcast live when it is missing from the list but still available right before ending")
        void keepsBroadcastStillAvailable() {
            given(mediaMtxClient.findAvailablePaths()).willReturn(List.of());
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(live(8L, 81L)));
            given(mediaMtxClient.isAvailable("live/8")).willReturn(true);

            service.reconcile();

            verify(broadcastMapper, never()).endLive(anyLong(), any());
        }

        @Test
        @DisplayName("should not end a broadcast when checking it right before ending fails")
        void keepsBroadcastWhenLastCheckFails() {
            given(mediaMtxClient.findAvailablePaths()).willReturn(List.of());
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(live(8L, 81L)));
            given(mediaMtxClient.isAvailable("live/8"))
                    .willThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));

            assertThatThrownBy(() -> service.reconcile()).isInstanceOf(HttpServerErrorException.class);

            verify(broadcastMapper, never()).endLive(anyLong(), any());
        }

        // 응답하지 않는 MediaMTX를 "송출이 하나도 없다"로 읽으면 진행 중 방송을 모두 끝내 버린다
        @Test
        @DisplayName("should change nothing when the MediaMTX API fails")
        void changesNothingWhenApiFails() {
            given(mediaMtxClient.findAvailablePaths())
                    .willThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));
            given(broadcastMapper.findLiveBroadcasts()).willReturn(List.of(live(8L, 81L)));

            catchThrowable(() -> service.reconcile());

            verify(broadcastMapper, never()).endLive(anyLong(), any());
        }
    }
}
