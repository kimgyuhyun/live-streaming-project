package com.livestream.video;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

// ffmpeg는 외부 참조를 무시할 수 있다. dref의 모든 항목이 같은 파일을 가리키는지 먼저 확인한다.
final class Mp4References {
    private final HttpClient client;
    private final URI uri;
    private static final int BLOCK_SIZE = 16384;
    // 0.5초 조각으로 나눈 30분 영상의 구조를 확인하는 요청이 약 3,600번이라 여유를 둔 값이다. 잘게 나눈 파일이 저장 작업을 오래 붙잡지 못하게 한다.
    private static final int MAX_REQUESTS = 5000;
    private long length;
    private long start;
    private byte[] block = new byte[0];
    private int remaining = 512;
    private int requests;

    Mp4References(HttpClient client, String url) {
        this.client = client;
        this.uri = URI.create(url);
    }

    void check(long length) {
        this.length = length;
        if (length < 16 || !type(read(0, 8).position(4)).equals("ftyp")) throw invalid();
        scan(0, length, 0);
    }

    private void scan(long offset, long end, int depth) {
        while (offset < end) {
            if (end - offset < 8 || (depth > 0 && --remaining < 0)) throw invalid();
            var header = read(offset, 8);
            long size = Integer.toUnsignedLong(header.getInt());
            String name = type(header);
            int prefix = 8;
            if (size == 1) {
                if (end - offset < 16) throw invalid();
                size = read(offset + 8, 8).getLong();
                prefix = 16;
            } else if (size == 0) size = end - offset;
            if (size < prefix || size > end - offset) throw invalid();
            long payload = offset + prefix;
            if (name.equals("dref")) {
                if (size - prefix != 20) throw invalid();
                var data = read(payload, 20);
                if (data.getInt() != 0 || data.getInt() != 1 || data.getInt() != 12
                        || !type(data).equals("url ") || data.getInt() != 1) throw invalid();
            } else if (Set.of("moov", "trak", "mdia", "minf", "dinf").contains(name)) {
                if (depth >= 5) throw invalid();
                scan(payload, offset + size, depth + 1);
            }
            offset += size;
        }
    }

    private String type(ByteBuffer header) {
        byte[] name = new byte[4];
        header.get(name);
        return new String(name, StandardCharsets.US_ASCII);
    }

    private ByteBuffer read(long offset, int size) {
        if (offset < start || offset + size > start + block.length) {
            start = offset;
            block = fetch(offset, (int) Math.min(BLOCK_SIZE, length - offset));
        }
        return ByteBuffer.wrap(block, (int) (offset - start), size).slice();
    }

    private byte[] fetch(long offset, int size) {
        if (++requests > MAX_REQUESTS) throw invalid();
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Range", "bytes=" + offset + "-" + (offset + size - 1)).build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 206 || response.body().length != size) {
                throw new IllegalStateException("영상 일부 읽기 실패");
            }
            return response.body();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("영상 일부 읽기 중단");
        } catch (IOException failure) {
            throw new IllegalStateException("영상 일부 읽기 실패");
        }
    }

    private Mp4Inspection.Rejected invalid() {
        return new Mp4Inspection.Rejected("INVALID_FORMAT");
    }
}
