package com.livestream.video;

import com.livestream.broadcast.BroadcastService;
import com.livestream.broadcast.MediaMtxClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class RecordingService {
    private static final Logger log = LoggerFactory.getLogger(RecordingService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    // 같은 JVM에서 같은 파일을 두 번 잠그지 않는다. 앱 사이에서는 recordings 볼륨의 잠금을 공유한다.
    private static final ReentrantLock[] PATH_LOCKS = Stream.generate(ReentrantLock::new)
            .limit(32).toArray(ReentrantLock[]::new);
    private final MediaMtxClient media;
    private final VideoStore store;
    private final VideoMapper mapper;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Path root;

    RecordingService(MediaMtxClient media, VideoStore store, VideoMapper mapper, TransactionTemplate tx,
                     Clock clock, VideoConfiguration.Settings settings) {
        this.media = media;
        this.store = store;
        this.mapper = mapper;
        this.tx = tx;
        this.clock = clock;
        this.root = settings.recordings();
    }

    @EventListener
    void onStart(BroadcastService.Started event) {
        started(event.broadcastId());
    }

    @EventListener
    void onEnd(BroadcastService.Ended event) {
        ended(event.broadcastId());
    }

    void started(long broadcastId) {
        if (!store.configured()) return;
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String key = "videos/" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) + ".mp4";
        try {
            tx.executeWithoutResult(status -> {
                if (mapper.begin(broadcastId, key, clock.instant()) == 1) {
                    mapper.copyTags(broadcastId);
                }
            });
        } catch (DuplicateKeyException alreadyRecording) {
            return;
        }
        mapper.recording(broadcastId).ifPresent(row -> startIfLive(row.channelId(), broadcastId));
    }

    void ended(long broadcastId) {
        if (!store.configured()) return;
        var row = mapper.recording(broadcastId).orElse(null);
        if (row == null || row.endedAt() == null) return;
        tx.executeWithoutResult(status -> {
            if (mapper.finish(broadcastId) == 1) {
                mapper.clearTags(broadcastId);
                mapper.copyTags(broadcastId);
            }
        });
        stopIfOwned(row.channelId(), broadcastId);
    }

    private void startIfLive(long channelId, long broadcastId) {
        withPathLock(channelId, () -> mapper.recording(broadcastId)
                .filter(row -> row.endedAt() == null && row.recordingStoppedAt() == null)
                .ifPresent(row -> media.startRecording(channelId, broadcastId)));
    }

    private void stopIfOwned(long channelId, long broadcastId) {
        String path = media.recordingPaths().get(channelId);
        if (path != null && path.startsWith("/recordings/" + broadcastId + "/")) {
            withPathLock(channelId, () -> {
                // MediaMTX는 채널 경로만으로 삭제한다. 잠금을 기다리는 동안 교체된 경로는 남긴다.
                if (path.equals(media.recordingPaths().get(channelId))) media.stopRecording(channelId);
            });
        }
    }

    private void withPathLock(long channelId, Runnable update) {
        int slot = Math.floorMod(channelId, PATH_LOCKS.length);
        ReentrantLock local = PATH_LOCKS[slot];
        local.lock();
        try {
            Path file = Files.createDirectories(root).resolve(".path-" + slot + ".lock");
            try (var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.lock()) {
                update.run();
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } finally {
            local.unlock();
        }
    }

    // 이벤트 유실·MediaMTX 재기동으로 생긴 차이는 10초마다 방송별로 복구한다.
    void reconcile() {
        if (!store.configured()) return;
        var pending = mapper.pendingRecordings();
        Map<Long,String> paths = media.recordingPaths();
        for (var row : pending) {
            try {
                reconcile(row, paths.get(row.channelId()));
            } catch (RuntimeException | IOException failure) {
                log.warn("녹화 대조 실패 broadcastId={} cause={}", row.broadcastId(), failure.getClass().getSimpleName());
            }
        }
        // 종료 상태는 이미 커밋되고 MediaMTX 호출만 실패한 경우에도 끈다.
        paths.forEach((channel, path) -> {
            if (!path.matches("/recordings/[1-9][0-9]{0,17}/.*")) return;
            long broadcastId = Long.parseLong(path.split("/")[2]);
            if (mapper.recording(broadcastId).isEmpty()) stopIfOwned(channel, broadcastId);
        });
    }

    private void reconcile(VideoMapper.Recording row, String path) throws IOException {
        long id = row.broadcastId();
        if (row.endedAt() != null) {
            ended(id);
        } else if (row.recordingStartedAt() == null) {
            started(id);
        } else if (row.recordingStoppedAt() != null) {
            if (path != null) stopIfOwned(row.channelId(), id);
        } else if (!clock.instant().isBefore(row.recordingStartedAt().plusSeconds(ReplayProcessor.MAX_SECONDS))
                || reachedLimit(root.resolve(Long.toString(id)))) {
            mapper.stopped(id, clock.instant());
            stopIfOwned(row.channelId(), id);
        } else if (path == null || !path.startsWith("/recordings/" + id + "/")) {
            startIfLive(row.channelId(), id);
        }
    }

    private boolean reachedLimit(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return false;
        try (var files = Files.walk(folder)) {
            long bytes = 0;
            for (var file : files.filter(Files::isRegularFile).toList()) {
                bytes += Files.size(file);
                if (bytes >= ReplayProcessor.MAX_BYTES) return true;
            }
            return false;
        }
    }
}
