package com.livestream.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ChannelImageJpegTest {

    private static final String GPS = "GPS 37.5665,126.9780";
    private static final String TRAILER = "<?php trailing data ?>";

    // 첫 두 바이트(SOI) 뒤에 Exif 구간을 넣고 끝(EOI) 뒤에 글자를 붙인다
    private static byte[] withLocationAndTrailer(byte[] jpeg) {
        byte[] exif = ("Exif\0\0MM\0*\0\0\0\10\0\0\0\0\0\0" + GPS).getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write((exif.length + 2) >> 8);
        out.write(exif.length + 2);
        out.writeBytes(exif);
        out.write(jpeg, 2, jpeg.length - 2);
        out.writeBytes(TRAILER.getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    private static void assertInvalid(String name, byte[] body) {
        assertThatThrownBy(() -> ChannelImageJpeg.reencode(body, ChannelImageKind.PROFILE)).as(name)
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.IMAGE_INVALID));
    }

    @Nested
    @DisplayName("ChannelImageJpeg.reencode")
    class Reencode {

        @Test
        @DisplayName("should return a JPEG of the same size without the GPS position and the trailing data when the received JPEG has both")
        void dropsExtraData() throws Exception {
            byte[] received = withLocationAndTrailer(ChannelImageSamples.jpeg(320, 319));
            assertThat(new String(received, StandardCharsets.ISO_8859_1)).contains(GPS, TRAILER);

            byte[] stored = ChannelImageJpeg.reencode(received, ChannelImageKind.PROFILE);

            var image = ImageIO.read(new ByteArrayInputStream(stored));
            assertThat(new int[] {image.getWidth(), image.getHeight()}).containsExactly(320, 319);
            assertThat(new int[] {stored[0] & 0xFF, stored[1] & 0xFF}).containsExactly(0xFF, 0xD8);
            assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("Exif", GPS, TRAILER);
        }

        @Test
        @DisplayName("should reject with IMAGE_INVALID when the body is empty, text, PNG or a JPEG cut off after its size")
        void rejectsUnreadable() {
            byte[] jpeg = ChannelImageSamples.jpeg(320, 320);
            // SOF0은 표시 2바이트와 길이 17바이트다(색 3개)
            byte[] cutOff = Arrays.copyOf(jpeg, ChannelImageSamples.sizeSegment(jpeg) + 19);
            Map<String, byte[]> bodies = new LinkedHashMap<>();
            bodies.put("empty", new byte[0]);
            bodies.put("text", "hello".getBytes(StandardCharsets.UTF_8));
            bodies.put("png", ChannelImageSamples.png(320, 320));
            bodies.put("cut off", cutOff);

            bodies.forEach(ChannelImageJpegTest::assertInvalid);
        }

        // 65500×65500은 자바 배열 한도를 넘어 풀려고 하면 다른 예외가 난다. 20000×20000은 배열로 만들 수 있어
        // 먼저 풀면 메모리 부족(OutOfMemoryError)으로 실패한다. 둘 다 풀기 전에 거절해야 통과한다
        @Test
        @DisplayName("should reject without decoding when the JPEG declares 65500x65500 pixels")
        void rejectsHugeSize() {
            assertInvalid("65500", ChannelImageSamples.declaringSize(65500, 65500));
            assertInvalid("20000", ChannelImageSamples.declaringSize(20000, 20000));
        }

        @Test
        @DisplayName("should store a JPEG with 20 scans and reject one with 21 scans with IMAGE_INVALID")
        void limitsScans() throws Exception {
            byte[] stored = ChannelImageJpeg.reencode(ChannelImageSamples.withScans(320, 320, 20), ChannelImageKind.PROFILE);

            var image = ImageIO.read(new ByteArrayInputStream(stored));
            assertThat(new int[] {image.getWidth(), image.getHeight()}).containsExactly(320, 320);
            assertInvalid("21 scans", ChannelImageSamples.withScans(320, 320, 21));
        }

        // 푸는 데 몇 초가 걸리는 그림이다. 풀고 나서 거절하면 시간 안에 끝나지 않는다
        @Test
        @DisplayName("should reject without decoding when a small JPEG declares 20000 scans")
        void rejectsManyScans() {
            byte[] received = ChannelImageSamples.withScans(320, 320, 20_000);
            assertThat(received.length).isLessThan(1_048_576);

            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertInvalid("20000 scans", received));
        }
    }
}
