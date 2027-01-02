package com.livestream.video;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
class Mp4Inspection {
    static final class Rejected extends RuntimeException {
        Rejected(String reason) {
            super(reason);
        }
    }

    // ffprobe -show_error의 AVERROR_INVALIDDATA. 전송 실패는 저장 작업에서 재시도한다.
    private static final int INVALID_DATA = -1094995529;
    // ffmpeg가 MP4의 표지(covr)로 읽는 코덱
    private static final Set<String> COVER_CODECS = Set.of("mjpeg", "png", "bmp");
    private final ObjectMapper json;
    private final Path images;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    Mp4Inspection(ObjectMapper json, VideoConfiguration.Settings settings) {
        this.json = json;
        this.images = settings.images();
    }

    double duration(String url, long size) {
        new Mp4References(client, url).check(size);
        var command = new ArrayList<>(List.of("ffprobe", "-v", "error", "-show_error", "-show_entries",
                "format=duration:format_tags=major_brand:stream=codec_type,codec_name:stream_disposition=attached_pic",
                "-of", "json"));
        command.addAll(input(url));
        JsonNode metadata;
        try {
            metadata = json.readTree(run(command));
        } catch (IOException failure) {
            throw new IllegalStateException("영상 정보 확인 실패");
        }
        JsonNode format = metadata.path("format");
        String brand = format.path("tags").path("major_brand").asText();
        if (!brand.matches("iso[m2-9]|mp4[12]|avc1|M4V ")) throw new Rejected("INVALID_FORMAT");
        boolean video = false;
        for (var stream : metadata.path("streams")) {
            String codec = stream.path("codec_name").asText();
            // 표지 그림도 video로 나온다. 챕터로 가리킨 영상 트랙에도 attached_pic이 붙어 그림 코덱인지 함께 본다
            if (stream.path("disposition").path("attached_pic").asInt() == 1 && COVER_CODECS.contains(codec)) continue;
            switch (stream.path("codec_type").asText()) {
                case "video" -> {
                    if (!codec.equals("h264")) throw new Rejected("INVALID_FORMAT");
                    video = true;
                }
                case "audio" -> {
                    if (!codec.equals("aac")) throw new Rejected("INVALID_FORMAT");
                }
                default -> { } // 타임코드·자막·챕터는 재생할 영상과 소리에 영향을 주지 않는다
            }
        }
        if (!video) throw new Rejected("INVALID_FORMAT");
        double seconds = format.path("duration").asDouble();
        if (!Double.isFinite(seconds) || seconds <= 0) throw new Rejected("UNREADABLE");
        if (seconds > ReplayProcessor.MAX_SECONDS) throw new Rejected("TOO_LARGE");
        return seconds;
    }

    String thumbnail(String url, String key, double seconds) {
        String name = key.substring("videos/".length(), key.length() - 4) + ".jpg";
        try {
            Path target = Files.createDirectories(images).resolve(name);
            var command = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-loglevel", "error", "-y",
                    "-ss", Double.toString(seconds / 10), "-threads", "1"));
            command.addAll(input(url));
            command.addAll(List.of("-frames:v", "1", "-vf", "scale=640:-1", target.toString()));
            run(command);
            return Files.isRegularFile(target) ? name : null;
        } catch (IOException | Rejected failure) {
            return null;
        }
    }

    private List<String> input(String url) {
        return List.of("-protocol_whitelist", "http,https,tcp,tls", "-f", "mov",
                "-enable_drefs", "0", "-use_absolute_path", "0", "-rw_timeout", "10000000",
                "-max_streams", "16", "-i", url);
    }

    private byte[] run(List<String> command) throws IOException {
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(30, TimeUnit.SECONDS)) throw new IOException("영상 확인 시간 초과");
            byte[] output = process.getInputStream().readAllBytes();
            if (process.exitValue() == 0) return output;
            if (command.getFirst().equals("ffprobe")
                    && json.readTree(output).path("error").path("code").asInt() == INVALID_DATA) {
                throw new Rejected("UNREADABLE");
            }
            throw new IOException("영상 읽기 실패");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("영상 확인 중단");
        } finally {
            process.destroyForcibly();
        }
    }
}
