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

    static void run(Path root, long videoId, Runnable action) throws IOException {
        int slot = Math.floorMod(videoId, LOCKS.length);
        ReentrantLock local = LOCKS[slot];
        if (!local.tryLock()) throw new IOException("영상 저장소 작업 진행 중");
        try {
            Path file = Files.createDirectories(root).resolve(".object-" + slot + ".lock");
            try (var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 var lock = channel.tryLock()) {
                if (lock == null) throw new IOException("영상 저장소 작업 진행 중");
                action.run();
            }
        } finally {
            local.unlock();
        }
    }
}
