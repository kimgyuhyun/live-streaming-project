package com.livestream.broadcast;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.LongPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class ThumbnailFiles {

    private static final Logger log = LoggerFactory.getLogger(ThumbnailFiles.class);
    // FileChannel 잠금은 프로세스 사이에서 공유한다. 먼저 JVM 내 호출끼리 겹치지 않게 한다.
    private static final ReentrantLock LOCAL_LOCK = new ReentrantLock();

    private final Path directory;
    private final Path lockPath;

    ThumbnailFiles() {
        this(Path.of("/thumbnails/live"));
    }

    ThumbnailFiles(Path directory) {
        this(directory, directory.resolve(".thumbnail.lock"));
    }

    ThumbnailFiles(Path directory, Path lockPath) {
        this.directory = directory;
        this.lockPath = lockPath;
    }

    Optional<Instant> lastModified(long channelId) {
        try {
            return Optional.of(Files.getLastModifiedTime(thumbnail(channelId)).toInstant());
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        } catch (IOException ex) {
            log.warn("썸네일 수정 시각 조회 실패 channelId={} cause={}", channelId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    boolean replace(long channelId, FrameWriter writer) {
        return replace(channelId, writer, () -> true);
    }

    boolean replace(long channelId, FrameWriter writer, BooleanSupplier stillLive) {
        Path temporary = null;
        try {
            String prefix = "." + channelId + "-";
            // nginx worker도 공개된 파일을 읽을 수 있게 임시 파일에 읽기 권한을 준다.
            temporary = directory.getFileSystem().supportedFileAttributeViews().contains("posix")
                    ? Files.createTempFile(directory, prefix, ".tmp.jpg",
                            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-r--r--")))
                    : Files.createTempFile(directory, prefix, ".tmp.jpg");
            if (!writer.write(temporary) || Files.size(temporary) == 0) {
                return false;
            }
            Path completed = temporary;
            return updateFiles(() -> {
                if (!stillLive.getAsBoolean()) {
                    return false;
                }
                Files.move(completed, thumbnail(channelId), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return true;
            });
        } catch (IOException ex) {
            log.warn("썸네일 파일 교체 실패 channelId={} cause={}", channelId, ex.getClass().getSimpleName());
            return false;
        } finally {
            if (temporary != null) {
                deleteFile(temporary);
            }
        }
    }

    // 이 호출이 방송을 끝냈으면 true
    boolean end(long channelId, BooleanSupplier endBroadcast) {
        AtomicBoolean ended = new AtomicBoolean();
        if (!updateFiles(() -> {
            ended.set(endBroadcast.getAsBoolean());
            if (ended.get()) {
                deleteFile(thumbnail(channelId));
            }
            return true;
        })) {
            // 볼륨을 쓸 수 없어도 종료는 DB에 반영한다. 남은 파일은 다음 대조에서 정리한다.
            // 끝낸 뒤 잠금을 푸는 데 실패한 경우도 여기로 온다. 다시 부르면 0행이라 앞의 결과를 쓴다
            return ended.get() || endBroadcast.getAsBoolean();
        }
        return ended.get();
    }

    void deleteOffline(Set<Long> liveChannelIds, LongPredicate currentlyLive) {
        try (var files = Files.newDirectoryStream(directory, "*.jpg")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                LivePath.channelIdOf("live/" + name.substring(0, name.length() - ".jpg".length()))
                        .ifPresent(channelId -> {
                            if (!liveChannelIds.contains(channelId)) {
                                updateFiles(() -> {
                                    if (!currentlyLive.test(channelId)) {
                                        deleteFile(thumbnail(channelId));
                                    }
                                    return true;
                                });
                            }
                        });
            }
        } catch (NoSuchFileException missing) {
            // Docker 밖에서 실행하는 동안에는 썸네일 볼륨이 없을 수 있다.
        } catch (IOException ex) {
            log.warn("썸네일 폴더 대조 실패 cause={}", ex.getClass().getSimpleName());
        }
    }

    private boolean updateFiles(LockedUpdate update) {
        LOCAL_LOCK.lock();
        boolean updated = false;
        try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.lock()) {
            updated = update.apply();
        } catch (IOException ex) {
            log.warn("잠금 아래 썸네일 파일 처리 실패 cause={}", ex.getClass().getSimpleName());
        } finally {
            LOCAL_LOCK.unlock();
        }
        return updated;
    }

    private Path thumbnail(long channelId) {
        return directory.resolve(channelId + ".jpg");
    }

    private static void deleteFile(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            log.warn("썸네일 파일 삭제 실패 file={} cause={}", file.getFileName(), ex.getClass().getSimpleName());
        }
    }

    interface FrameWriter {
        boolean write(Path temporaryFile);
    }

    private interface LockedUpdate {
        boolean apply() throws IOException;
    }
}
