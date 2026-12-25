package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.web.client.HttpServerErrorException;

@SpringJUnitConfig(ThumbnailLifecycleTest.Config.class)
class ThumbnailLifecycleTest {

    @TempDir
    static Path directory;

    @Autowired
    private BroadcastService service;
    @Autowired
    private BroadcastMapper mapper;
    @Autowired
    private MediaMtxClient mediaMtxClient;
    @Autowired
    private ViewerSnapshot viewerSnapshot;

    @BeforeEach
    void resetState() {
        reset(mapper, mediaMtxClient, viewerSnapshot);
    }

    @Nested
    @DisplayName("onUnavailable")
    class OnUnavailable {

        @Test
        @DisplayName("should delete the channel thumbnail when the MediaMTX unavailable hook ends a broadcast")
        void deletesThumbnailOnHook() throws Exception {
            when(mapper.findLiveIdByChannelId(21L)).thenReturn(Optional.of(1021L));
            when(viewerSnapshot.readViewerTotals(1021L)).thenReturn(new ViewerSnapshot.ViewerTotals(null, null, null, null, null, null));
            when(mapper.endLive(1021L, new BroadcastMapper.EndMetrics(null, null, null, null, null, null, null))).thenReturn(1);
            Path thumbnail = Files.writeString(directory.resolve("21.jpg"), "previous JPEG");
            var mvc = standaloneSetup(new BroadcastHookController(service)).build();

            mvc.perform(post("/internal/mediamtx/unavailable").param("path", "live/21")).andExpect(status().isNoContent());

            assertThat(thumbnail).doesNotExist();
        }
    }

    @Nested
    @DisplayName("reconcile")
    class Reconcile {

        @Test
        @DisplayName("should preserve a live thumbnail when reconciliation pauses after reading live channel ids and a new broadcast publishes its thumbnail before the scan resumes")
        void preservesThumbnailPublishedAfterSnapshot() throws Exception {
            AtomicBoolean live = new AtomicBoolean();
            CountDownLatch tookSnapshot = new CountDownLatch(1);
            CountDownLatch resumeReconcile = new CountDownLatch(1);
            when(mediaMtxClient.findAvailablePaths()).thenReturn(List.of());
            when(mapper.findLiveChannelIds()).thenAnswer(invocation -> {
                List<Long> snapshot = live.get() ? List.of(25L) : List.of();
                assertThat(snapshot).isEmpty();
                tookSnapshot.countDown();
                assertThat(resumeReconcile.await(5, TimeUnit.SECONDS)).isTrue();
                return snapshot;
            });
            doAnswer(invocation -> { live.set(true); return null; }).when(mapper).insertLive(25L);
            when(mapper.findLiveIdByChannelId(25L)).thenAnswer(invocation -> live.get() ? Optional.of(1025L) : Optional.empty());
            Path published = directory.resolve("25.jpg");

            try (var executor = Executors.newSingleThreadExecutor()) {
                var finished = executor.submit(service::reconcile);
                try {
                    assertThat(tookSnapshot.await(5, TimeUnit.SECONDS)).isTrue();
                    assertThat(published).doesNotExist();
                    service.onAvailable("live/25");
                    assertThat(live).isTrue();
                    Files.writeString(published, "new broadcast JPEG");
                    assertThat(published).hasContent("new broadcast JPEG");
                } finally {
                    resumeReconcile.countDown();
                }
                finished.get(5, TimeUnit.SECONDS);
            }
            assertThat(published).hasContent("new broadcast JPEG");
        }

        @Test
        @DisplayName("should delete only the offline channel thumbnail after reconciling live channels")
        void keepsOnlyLiveFiles() throws Exception {
            Path live = Files.writeString(directory.resolve("22.jpg"), "live JPEG");
            Path offline = Files.writeString(directory.resolve("23.jpg"), "offline JPEG");
            when(mediaMtxClient.findAvailablePaths()).thenReturn(List.of("live/22"));
            when(mapper.findLiveBroadcasts()).thenReturn(
                    List.of(new LiveBroadcast(1022L, 22L, LocalDateTime.of(2026, 12, 1, 0, 0))));
            when(mapper.findLiveChannelIds()).thenReturn(List.of(22L));

            service.reconcile();

            assertThat(live).hasContent("live JPEG");
            assertThat(offline).doesNotExist();
        }

        @Test
        @DisplayName("should keep thumbnail files when the MediaMTX availability request fails")
        void keepsFilesWhenAvailabilityCannotBeChecked() throws Exception {
            Path thumbnail = Files.writeString(directory.resolve("24.jpg"), "existing JPEG");
            when(mediaMtxClient.findAvailablePaths())
                    .thenThrow(new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE))
                    .thenReturn(List.of());
            when(mapper.findLiveChannelIds()).thenReturn(List.of());

            assertThatThrownBy(service::reconcile).isInstanceOfSatisfying(HttpServerErrorException.class,
                    error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
            assertThat(thumbnail).hasContent("existing JPEG");

            service.reconcile();

            assertThat(thumbnail).doesNotExist();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(BroadcastService.class)
    static class Config {

        @Bean
        BroadcastMapper broadcastMapper() {
            return mock(BroadcastMapper.class);
        }

        @Bean
        MediaMtxClient mediaMtxClient() {
            return mock(MediaMtxClient.class);
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
        }

        @Bean
        ViewerSnapshot viewerSnapshot() {
            return mock(ViewerSnapshot.class);
        }

        @Bean
        ThumbnailFiles thumbnailFiles() {
            return new ThumbnailFiles(Objects.requireNonNull(directory));
        }
    }
}
