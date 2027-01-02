package com.livestream.video;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;

@Component
class ReplayProcessor {
    static final int MAX_SECONDS = 1800;
    static final long MAX_BYTES = 1500000000L;
    private static final Logger log = LoggerFactory.getLogger(ReplayProcessor.class);
    private final VideoMapper mapper;
    private final VideoStore store;
    private final VideoQuotaService quota;
    private final VideoConfiguration.Settings settings;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ChatArchive archive;

    ReplayProcessor(VideoMapper mapper, VideoStore store, VideoConfiguration.Settings settings,
                    TransactionTemplate tx, Clock clock, VideoQuotaService quota, ChatArchive archive) {
        this.archive = archive;
        this.quota = quota;
        this.mapper = mapper;
        this.store = store;
        this.settings = settings;
        this.tx = tx;
        this.clock = clock;
    }

    void process(Claim claim) {
        var job = mapper.job(claim).orElse(null);
        if (job == null) return;
        try {
            save(claim, job);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private void save(Claim claim, VideoMapper.Job job) throws IOException {
        Path folder = settings.recordings().resolve(Long.toString(job.broadcastId()));
        Path out = folder.resolve("out");
        Path file = out.resolve("final.mp4");
        List<Path> sources = sources(folder, out);
        if (!Files.exists(file) && sources.isEmpty()) {
            mapper.fail(claim, "NO_RECORDING", null);
            return;
        }
        Path longest = null;
        double length = 0;
        for (Path source : sources) {
            double seconds;
            try {
                seconds = duration(source);
            } catch (InvalidRecording invalid) {
                log.warn("재생 길이를 읽을 수 없는 녹화 조각 제외 broadcastId={}", job.broadcastId());
                continue;
            }
            if (longest == null || seconds > length) {
                longest = source;
                length = seconds;
            }
        }
        boolean clipped = sources.size() > 1 || length > MAX_SECONDS;
        if (!Files.exists(file)) {
            if (longest == null) throw new IOException("사용 가능한 녹화 조각 없음");
            // 도중에 죽은 이전 작업자의 파일을 지우는 동안 다른 앱이 선점해 새 파일을 쓰지 못하게 한다.
            if (!Boolean.TRUE.equals(tx.execute(status -> {
                if (mapper.lockOwned(claim) == null) return false;
                try {
                    Files.createDirectories(out);
                    try (var parts = Files.newDirectoryStream(out, "*.part")) {
                        for (Path left : parts) deletePart(left, job.broadcastId());
                    }
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
                return true;
            }))) return;
            Path part = out.resolve(claim.token() + ".part");
            try {
                clipped |= remux(longest, part);

                // 선점 확인과 이름 변경 사이에 다른 앱이 선점하지 못하게 한다.
                if (!Boolean.TRUE.equals(tx.execute(status -> {
                    if (mapper.lockOwned(claim) == null) return false;
                    try {
                        Files.move(part, file, StandardCopyOption.ATOMIC_MOVE);
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                    return true;
                }))) return;
            } finally {
                deletePart(part, job.broadcastId());
            }
        }
        double seconds = duration(file);
        long bytes = Files.size(file);
        if (seconds > MAX_SECONDS || bytes > MAX_BYTES) throw new IOException("다시보기 상한 초과");
        if (seconds < 60) {
            if (Boolean.TRUE.equals(tx.execute(status -> {
                if (mapper.lockOwned(claim) == null) return false;
                archive.delete(claim.videoId());
                mapper.clearTags(job.broadcastId());
                return mapper.deleteShort(claim) == 1;
            }))) FileSystemUtils.deleteRecursively(folder);
            return;
        }
        if (job.recordedFrom() == null) {
            if (longest == null) throw new IOException("녹화 시작 시각 누락");
            String[] time = longest.getFileName().toString().split("[-.]");
            Instant recorded = Instant.ofEpochSecond(Long.parseLong(time[0]), Long.parseLong(time[1]) * 1000)
                    .truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            if (mapper.stamp(claim, recorded, clipped ? 1 : 0) != 1) return;
        }
        for (Path source : sources) Files.deleteIfExists(source);

        String image = thumbnail(file, job.objectName(), seconds);
        if (image != null && mapper.saveImage(claim, image) != 1) return;
        if (!quota.reserveReplay(claim, bytes)) return;
        boolean acquired = VideoObjectLock.tryRun(settings.recordings(), job.id(), () -> {
            if (mapper.job(claim).isPresent()) store.put(job.objectName(), file);
        });
        if (!acquired) {
            mapper.waitForSpace(claim, clock.instant().plusSeconds(10));
            return;
        }
        if (mapper.job(claim).isEmpty()) return;
        if (store.size(job.objectName()) != bytes) throw new IllegalStateException("저장 길이 불일치");
        boolean partial = clipped || Duration.between(job.startedAt(), job.endedAt()).toMillis() - seconds * 1000 > 20000;
        var result = new VideoMapper.Ready((int) seconds, bytes, image, partial ? 1 : 0);
        Instant now = clock.instant();
        Instant cutoff = StudioVideoService.cutoff(now);
        if (mapper.ready(claim, result, now, cutoff) == 1) {
            FileSystemUtils.deleteRecursively(folder);
            mapper.releaseSource(job.id());
        } else {
            mapper.failExpiredClaim(claim, cutoff);
        }
    }

    private void deletePart(Path part, long broadcastId) {
        try {
            Files.deleteIfExists(part);
        } catch (IOException failure) {
            // 남은 파일은 다음 다시 담기 직전이나 폴더를 지울 때 다시 지운다.
            log.warn("다시 담기 임시 파일 삭제 실패 broadcastId={} cause={}", broadcastId,
                    failure.getClass().getSimpleName());
        }
    }

    private List<Path> sources(Path folder, Path out) throws IOException {
        if (!Files.isDirectory(folder)) return List.of();
        try (var paths = Files.walk(folder)) {
            return paths.filter(path -> !path.startsWith(out) && path.toString().endsWith(".mp4"))
                    .filter(Files::isRegularFile).sorted().toList();
        }
    }

    private boolean remux(Path input, Path output) throws IOException {
        // -fs는 마지막 패킷과 목차만큼 초과할 수 있어 결과 크기로 여유를 다시 잡는다.
        long limit = MAX_BYTES;
        double end = MAX_SECONDS;
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5);
        for (int i = 0; i < 3; i++) {
            run(Math.max(1, TimeUnit.NANOSECONDS.toSeconds(deadline - System.nanoTime())),
                    "ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", input.toString(),
                    "-c", "copy", "-movflags", "+faststart", "-t", Double.toString(end),
                    "-fs", Long.toString(limit), "-f", "mp4", output.toString());
            long bytes = Files.size(output);
            double seconds = duration(output);
            if (bytes <= MAX_BYTES && seconds <= MAX_SECONDS) return i > 0 || Files.size(input) >= MAX_BYTES;
            if (bytes > MAX_BYTES) limit -= bytes - MAX_BYTES + 1048576;
            if (seconds > MAX_SECONDS) end -= seconds - MAX_SECONDS + 0.1;
        }
        throw new IOException("다시 담기 한도 초과");
    }

    private String thumbnail(Path file, String key, double seconds) {
        String name = key.substring("videos/".length(), key.length() - 4) + ".jpg";
        try {
            Path destination = Files.createDirectories(settings.images()).resolve(name);
            run(30, "ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-ss", Double.toString(seconds / 10),
                    "-threads", "1", "-i", file.toString(), "-frames:v", "1", "-vf", "scale=640:-1",
                    destination.toString());
            return Files.isRegularFile(destination) ? name : null;
        } catch (IOException failure) {
            log.warn("다시보기 대표 이미지 생성 실패. 기본 그림 사용");
            return null;
        }
    }

    private double duration(Path input) throws IOException {
        String value = run(30, "ffprobe", "-v", "error", "-show_entries", "format=duration:error=code",
                "-of", "default=nw=1:nk=1", input.toString());
        if (value.trim().equals("N/A")) throw new InvalidRecording();
        return Double.parseDouble(value.trim());
    }

    private static class InvalidRecording extends IOException {}

    private String run(long timeoutSeconds, String... command) throws IOException {
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("미디어 처리 시간 초과");
            }
            int status = process.exitValue();
            if (status != 0 && status != 1) throw new IOException("미디어 처리 중단: " + status);
            String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (status == 0) return output;
            // ffprobe가 AVERROR_INVALIDDATA를 보고한 경우만 손상된 원본으로 본다.
            if (command[0].equals("ffprobe") && output.trim().equals("-1094995529")) throw new InvalidRecording();
            throw new IOException("미디어 처리 실패");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("미디어 처리 중단");
        } finally {
            process.destroyForcibly();
        }
    }
}
