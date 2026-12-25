package com.livestream.channel;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

// 받은 JPEG를 풀어 다시 그린다. 촬영 위치 같은 부가 정보와 뒤에 덧붙은 데이터는 남지 않는다(PRD channel C6)
final class ChannelImageJpeg {

    private static final float QUALITY = 0.85f;
    // 화면이 보내는 JPEG는 1번, 나눠 담는 일반 JPEG도 10번 안팎이다(PRD channel C7)
    private static final int MAX_SCANS = 20;

    private ChannelImageJpeg() {
    }

    static byte[] reencode(byte[] received, ChannelImageKind kind) {
        return write(read(received, kind));
    }

    // 적힌 크기를 먼저 본다. 작은 파일도 아주 큰 그림이라고 적을 수 있어, 풀고 나서 재면 메모리를 다 쓴다
    private static BufferedImage read(byte[] received, ChannelImageKind kind) {
        if (hasTooManyScans(received)) {
            throw new BusinessException(ErrorCode.IMAGE_INVALID);
        }
        ImageReader reader = ImageIO.getImageReadersByFormatName("jpeg").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(received))) {
            reader.setInput(input, true, true);
            if (!kind.accepts(reader.getWidth(0), reader.getHeight(0))) {
                throw new BusinessException(ErrorCode.IMAGE_INVALID);
            }
            return reader.read(0);
        } catch (BusinessException invalidSize) {
            throw invalidSize;
        } catch (IOException | RuntimeException unreadable) {
            // 깨진 파일은 IOException 말고 IllegalArgumentException 같은 예외로도 온다
            throw new BusinessException(ErrorCode.IMAGE_INVALID);
        } finally {
            reader.dispose();
        }
    }

    // ImageIO는 스캔 수만큼 그림을 되풀이해 푼다. 스캔은 12바이트로도 만들 수 있어 작은 파일이 CPU를 수십 초 쓸 수 있다.
    // 스캔은 FF DA로 시작한다. 그림 데이터 안의 FF 뒤에는 00이 붙어 이 두 바이트가 나오지 않는다
    private static boolean hasTooManyScans(byte[] received) {
        int scans = 0;
        for (int i = 0; i < received.length - 1; i++) {
            if ((received[i] & 0xFF) == 0xFF && (received[i + 1] & 0xFF) == 0xDA) {
                scans++;
            }
        }
        return scans > MAX_SCANS;
    }

    private static byte[] write(BufferedImage image) {
        BufferedImage redrawn = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = redrawn.createGraphics();
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();

        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var output = new MemoryCacheImageOutputStream(jpeg)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.setOutput(output);
            writer.write(null, new IIOImage(redrawn, null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return jpeg.toByteArray();
    }
}
