package com.livestream.video;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;

@Service
class VideoCleanup {
    private static final Logger log = LoggerFactory.getLogger(VideoCleanup.class);
    private final VideoMapper mapper;
    private final VideoStore store;
    private final VideoConfiguration.Settings settings;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ChatArchive archive;
    private final VideoCommentMapper comments;

    VideoCleanup(VideoMapper mapper, VideoStore store, VideoConfiguration.Settings settings,
                 TransactionTemplate tx, Clock clock, ChatArchive archive, VideoCommentMapper comments) {
        this.comments = comments;
        this.archive = archive;
        this.mapper = mapper;
        this.store = store;
        this.settings = settings;
        this.tx = tx;
        this.clock = clock;
    }

    void delete(Claim claim, VideoMapper.Removal row) {
        try {
            removeFiles(row);
            tx.executeWithoutResult(status -> {
                if (mapper.lockDeleting(claim) == null) return;
                archive.delete(claim.videoId());
                mapper.deleteHistory(claim.videoId());
                mapper.clearVideoTags(claim.videoId());
                comments.detachRecent(claim.videoId(), comments.now());
                comments.deleteRequests(claim.videoId());
                comments.deleteReplies(claim.videoId());
                comments.deleteRoots(claim.videoId());
                mapper.remove(claim);
            });
        } catch (RuntimeException | IOException failure) {
            log.warn("영상 삭제 실패 id={} cause={}", claim.videoId(), failure.getClass().getSimpleName());
            long delay = Math.min(600, 60L << Math.min(4, row.attempts() - 1));
            mapper.postponeDeletion(claim, clock.instant().plusSeconds(delay));
        }
    }

    private void removeFiles(VideoMapper.Removal row) throws IOException {
        if (!VideoObjectLock.tryRun(settings.recordings(), row.id(), () -> {
            store.delete(row.objectName());
            if (row.copyName() != null) store.delete(row.copyName());
        })) {
            throw new IOException("영상 저장소 작업 진행 중");
        }
        if (row.imageName() != null) Files.deleteIfExists(settings.images().resolve(row.imageName()));
        if (row.broadcastId() != null) {
            FileSystemUtils.deleteRecursively(settings.recordings().resolve(row.broadcastId().toString()));
        }
    }

    void sweep(Instant now) {
        try {
            var folders = children(settings.recordings());
            var objects = store.list();
            var images = children(settings.images());
            Instant cutoff = StudioVideoService.cutoff(now);
            mapper.failExpired(cutoff);
            var expired = mapper.expiredFiles(cutoff, now);
            var retained = mapper.retainedFiles();
            purgeOrphans(folders, objects, images, retained, now.minusSeconds(7200));
            for (var row : retained) {
                if (row.readyId() != null) mapper.releaseSource(row.readyId());
            }
            for (var row : expired) {
                try {
                    removeFiles(row);
                    archive.delete(row.id());
                    mapper.releaseExpired(row.id());
                } catch (RuntimeException | IOException failure) {
                    log.warn("만료 영상 정리 실패 id={} cause={}", row.id(), failure.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException | IOException failure) {
            log.warn("영상 정리 회차 실패 cause={}", failure.getClass().getSimpleName());
        }
    }

    private List<Path> children(Path root) throws IOException {
        if (Files.notExists(root)) return List.of();
        try (var paths = Files.list(root)) {
            return paths.toList();
        }
    }

    private void purgeOrphans(List<Path> folders, Map<String, Instant> objects, List<Path> images,
                              List<VideoMapper.RetainedFile> rows, Instant cutoff) throws IOException {
        var recordings = new HashSet<String>();
        var keys = new HashSet<String>();
        var names = new HashSet<String>();
        for (var row : rows) {
            if (row.broadcastId() != null) recordings.add(row.broadcastId().toString());
            keys.add(row.objectName());
            if (row.copyName() != null) keys.add(row.copyName());
            if (row.imageName() != null) names.add(row.imageName());
        }
        for (Path folder : folders) {
            String name = folder.getFileName().toString();
            if (name.matches("[1-9][0-9]*") && !recordings.contains(name)) FileSystemUtils.deleteRecursively(folder);
        }
        for (var object : objects.entrySet()) {
            if (!keys.contains(object.getKey()) && !object.getValue().isAfter(cutoff)) store.delete(object.getKey());
        }
        for (Path image : images) {
            String name = image.getFileName().toString();
            if (name.matches("[a-zA-Z0-9_-]{22}\\.jpg") && !names.contains(name)
                    && !Files.getLastModifiedTime(image).toInstant().isAfter(cutoff)) Files.deleteIfExists(image);
        }
    }
}
