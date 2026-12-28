package com.livestream.video;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

final class VideoObjectLock {
    // 같은 JVM에서는 파일 잠금 중복을 막고 두 앱은 공유 녹화 볼륨에서 같은 슬롯을 잠근다.
    private static final ReentrantLock[] LOCKS = Stream.generate(ReentrantLock::new)
            .limit(32).toArray(ReentrantLock[]::new);

    private VideoObjectLock() {}

    static boolean tryRun(Path root, long videoId, Runnable action) throws IOException {
        int slot = Math.floorMod(videoId, LOCKS.length);
        ReentrantLock local = LOCKS[slot];
        if (!local.tryLock()) return false;
        try {
            Path file = Files.createDirectories(root).resolve(".object-" + slot + ".lock");
            try (var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.tryLock()) {
                if (lock == null) return false;
                action.run();
                return true;
            }
        } finally {
            local.unlock();
        }
    }
}
