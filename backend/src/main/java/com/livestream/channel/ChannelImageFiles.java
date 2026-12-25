package com.livestream.channel;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

// 채널 이미지 파일(PRD channel C6). 두 서버와 nginx가 같은 볼륨을 본다. 폴더는 만들지 않는다(Docker 밖에서는 저장할 수 없다)
@Component
class ChannelImageFiles {

    private static final Logger log = LoggerFactory.getLogger(ChannelImageFiles.class);
    private static final int NAME_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path directory;

    @Autowired
    ChannelImageFiles() {
        this(Path.of("/channel-images"));
    }

    ChannelImageFiles(Path directory) {
        this.directory = directory;
    }

    // 새 이름으로 저장하고 그 이름을 돌려준다. 다 쓴 파일만 공개 이름으로 옮겨 nginx가 쓰다 만 파일을 내주지 않는다
    String save(byte[] jpeg) {
        String name = newName();
        Path temporary = null;
        try {
            // nginx worker도 읽을 수 있게 임시 파일에 읽기 권한을 준다
            temporary = directory.getFileSystem().supportedFileAttributeViews().contains("posix")
                    ? Files.createTempFile(directory, ".", ".tmp",
                            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-r--r--")))
                    : Files.createTempFile(directory, ".", ".tmp");
            Files.write(temporary, jpeg);
            Files.move(temporary, directory.resolve(name + ".jpg"), StandardCopyOption.ATOMIC_MOVE);
            return name;
        } catch (IOException ex) {
            log.warn("채널 이미지 저장 실패 cause={}", ex.getClass().getSimpleName());
            if (temporary != null) {
                delete(temporary.getFileName().toString());
            }
            throw new BusinessException(ErrorCode.IMAGE_STORE_UNAVAILABLE);
        }
    }

    // 쓰다 남은 임시 파일도 나온다. 폴더가 없으면 빈 목록
    List<String> findCreatedBefore(Instant cutoff) {
        List<String> found = new ArrayList<>();
        try (var files = Files.newDirectoryStream(directory, Files::isRegularFile)) {
            for (Path file : files) {
                if (createdBefore(file, cutoff)) {
                    found.add(file.getFileName().toString());
                }
            }
        } catch (NoSuchFileException missing) {
            // Docker 밖에서 실행하는 동안에는 볼륨이 없다
            return List.of();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return found;
    }

    void delete(String fileName) {
        try {
            Files.deleteIfExists(directory.resolve(fileName));
        } catch (IOException ex) {
            log.warn("채널 이미지 삭제 실패 cause={}", ex.getClass().getSimpleName());
        }
    }

    // 목록을 읽는 사이 임시 파일이 옮겨져 사라질 수 있다. 방금 있던 파일이라 지울 대상이 아니다
    private static boolean createdBefore(Path file, Instant cutoff) throws IOException {
        try {
            return Files.getLastModifiedTime(file).toInstant().isBefore(cutoff);
        } catch (NoSuchFileException moved) {
            return false;
        }
    }

    private static String newName() {
        byte[] bytes = new byte[NAME_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
