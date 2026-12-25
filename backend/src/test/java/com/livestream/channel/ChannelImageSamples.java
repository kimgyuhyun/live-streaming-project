package com.livestream.channel;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import javax.imageio.ImageIO;

// 채널 이미지 테스트가 보내는 그림
final class ChannelImageSamples {

    private ChannelImageSamples() {
    }

    static byte[] jpeg(int width, int height) {
        return image(width, height, "jpeg");
    }

    static byte[] png(int width, int height) {
        return image(width, height, "png");
    }

    private static byte[] image(int width, int height, String format) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        graphics.setColor(Color.ORANGE);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, format, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    // 크기를 적는 SOF0 구간(FF C0, 길이 2바이트, 정밀도 1바이트, 세로 2바이트, 가로 2바이트)의 위치
    static int sizeSegment(byte[] jpeg) {
        for (int i = 0; i < jpeg.length - 1; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == 0xC0) {
                return i;
            }
        }
        throw new IllegalArgumentException("SOF0이 없다");
    }

    // 그림은 그대로 두고 적힌 크기만 바꾼다
    static byte[] declaringSize(int width, int height) {
        byte[] jpeg = jpeg(320, 320);
        int at = sizeSegment(jpeg);
        jpeg[at + 5] = (byte) (height >> 8);
        jpeg[at + 6] = (byte) height;
        jpeg[at + 7] = (byte) (width >> 8);
        jpeg[at + 8] = (byte) width;
        return jpeg;
    }

    // 회색 그림 하나를 scans번에 나눠 담은 프로그레시브 JPEG. 첫 번째 뒤의 스캔은 12바이트이고 그림을 바꾸지 않는다
    static byte[] withScans(int width, int height, int scans) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        int[] quantization = new int[65];
        Arrays.fill(quantization, 1, 65, 1);
        segment(out, 0xDB, quantization);
        segment(out, 0xC2, 8, height >> 8, height, width >> 8, width, 3, 1, 0x11, 0, 2, 0x11, 0, 3, 0x11, 0);
        // 1비트 부호 하나짜리 허프만 표 두 개. DC는 "앞 칸과 같다", AC는 "여기서부터 끝까지 0"
        segment(out, 0xC4, 0x00, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x00);
        segment(out, 0xC4, 0x10, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xE0);
        segment(out, 0xDA, 3, 1, 0, 2, 0, 3, 0, 0, 0, 0);
        int blocks = Math.ceilDiv(width, 8) * Math.ceilDiv(height, 8) * 3;
        out.writeBytes(new byte[Math.ceilDiv(blocks, 8)]);
        for (int i = 1; i < scans; i++) {
            segment(out, 0xDA, 1, 1 + i % 3, 0, 1, 63, 0);
            out.writeBytes(new byte[] {0, 1});
        }
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return out.toByteArray();
    }

    private static void segment(ByteArrayOutputStream out, int marker, int... data) {
        out.write(0xFF);
        out.write(marker);
        out.write((data.length + 2) >> 8);
        out.write(data.length + 2);
        for (int value : data) {
            out.write(value);
        }
    }
}
