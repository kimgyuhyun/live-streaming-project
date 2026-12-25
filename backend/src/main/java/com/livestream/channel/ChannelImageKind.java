package com.livestream.channel;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;

// 채널에 올리는 이미지의 종류와 저장하는 크기(확정 사양 3절 "채널 이미지")
enum ChannelImageKind {

    PROFILE(320, 320),
    PREVIEW(1280, 720),
    BANNER(1200, 300);

    // 가장 작은 크기는 저장하는 크기의 4분의 1이다(프로필 80×80, 미리보기 320×180, 배너 300×75)
    private static final int MIN_DIVISOR = 4;

    private final int width;
    private final int height;

    ChannelImageKind(int width, int height) {
        this.width = width;
        this.height = height;
    }

    static ChannelImageKind of(String pathValue) {
        return switch (pathValue) {
            case "profile" -> PROFILE;
            case "preview" -> PREVIEW;
            case "banner" -> BANNER;
            default -> throw new BusinessException(ErrorCode.INVALID_INPUT);
        };
    }

    // 화면이 반올림해 자른 크기라 세로가 비율과 1픽셀까지 다른 것은 받는다
    boolean accepts(int imageWidth, int imageHeight) {
        return imageWidth >= width / MIN_DIVISOR && imageWidth <= width
                && imageHeight >= height / MIN_DIVISOR && imageHeight <= height
                && Math.abs(imageHeight * width - imageWidth * height) <= width;
    }
}
