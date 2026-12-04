package com.livestream.broadcast;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class ThumbnailFiles {

    private static final Logger log = LoggerFactory.getLogger(ThumbnailFiles.class);

    private final Path directory;

    ThumbnailFiles() {
        this(Path.of("/thumbnails/live"));
    }

    ThumbnailFiles(Path directory) {
        this.directory = directory;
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
            Files.move(temporary, thumbnail(channelId), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException ex) {
            log.warn("썸네일 파일 교체 실패 channelId={} cause={}", channelId, ex.getClass().getSimpleName());
            return false;
        } finally {
            if (temporary != null) {
                deleteFile(temporary);
            }
        }
    }

    void delete(long channelId) {
        deleteFile(thumbnail(channelId));
    }

    void deleteOffline(Set<Long> liveChannelIds) {
        try (var files = Files.newDirectoryStream(directory, "*.jpg")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                LivePath.channelIdOf("live/" + name.substring(0, name.length() - ".jpg".length()))
                        .ifPresent(channelId -> {
                            if (!liveChannelIds.contains(channelId)) {
                                delete(channelId);
                            }
                        });
            }
        } catch (NoSuchFileException missing) {
            // Docker 밖에서 실행하는 동안에는 썸네일 볼륨이 없을 수 있다.
        } catch (IOException ex) {
            log.warn("썸네일 폴더 대조 실패 cause={}", ex.getClass().getSimpleName());
        }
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
}
