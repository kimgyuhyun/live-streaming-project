package com.livestream.channel;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.stereotype.Service;

// 내 채널의 이미지를 올리고 지운다(#177, PRD channel C6)
@Service
class ChannelImageService {

    private static final int MAX_BYTES = 1_048_576;

    private final ChannelMapper channelMapper;
    private final ChannelService channelService;
    private final ChannelImageRateLimiter rateLimiter;
    private final ChannelImageFiles files;

    ChannelImageService(ChannelMapper channelMapper, ChannelService channelService, ChannelImageRateLimiter rateLimiter,
                        ChannelImageFiles files) {
        this.channelMapper = channelMapper;
        this.channelService = channelService;
        this.rateLimiter = rateLimiter;
        this.files = files;
    }

    // 본문을 읽기 전에 센다. 형식이 틀린 요청도 센 것으로 남는다.
    // 파일을 먼저 저장하고 이름을 바꾼다. 이름을 못 바꾸면 새 파일만 남고 정리 작업이 지운다
    ChannelResponse upload(long memberId, ChannelImageKind kind, String contentType, InputStream body) {
        long channelId = channelIdOf(memberId);
        rateLimiter.check(channelId);
        if (!isJpeg(contentType)) {
            throw new BusinessException(ErrorCode.IMAGE_INVALID);
        }
        String name = files.save(ChannelImageJpeg.reencode(read(body), kind));
        updateImage(channelId, kind, name);
        return channelService.findMine(memberId);
    }

    // 파일은 정리 작업이 지운다. 이미 비어 있어도 같은 응답
    ChannelResponse delete(long memberId, ChannelImageKind kind) {
        updateImage(channelIdOf(memberId), kind, null);
        return channelService.findMine(memberId);
    }

    private long channelIdOf(long memberId) {
        return channelMapper.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CHANNEL_NOT_FOUND))
                .getId();
    }

    private void updateImage(long channelId, ChannelImageKind kind, String name) {
        switch (kind) {
            case PROFILE -> channelMapper.updateProfileImage(channelId, name);
            case PREVIEW -> throw new UnsupportedOperationException("not implemented");
            case BANNER -> channelMapper.updateBannerImage(channelId, name);
        }
    }

    private static boolean isJpeg(String contentType) {
        return contentType != null && contentType.split(";", 2)[0].strip().equalsIgnoreCase("image/jpeg");
    }

    private static byte[] read(InputStream body) {
        byte[] received;
        try {
            received = body.readNBytes(MAX_BYTES + 1);
        } catch (IOException disconnected) {
            throw new BusinessException(ErrorCode.IMAGE_INVALID);
        }
        if (received.length > MAX_BYTES) {
            throw new BusinessException(ErrorCode.IMAGE_TOO_LARGE);
        }
        return received;
    }
}
