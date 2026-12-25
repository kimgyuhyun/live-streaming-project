package com.livestream.channel;

// 채널에 올리는 이미지의 종류와 저장하는 크기(확정 사양 3절 "채널 이미지")
enum ChannelImageKind {

    PROFILE(320, 320),
    BANNER(1200, 300);

    private final int width;
    private final int height;

    ChannelImageKind(int width, int height) {
        this.width = width;
        this.height = height;
    }

    static ChannelImageKind of(String pathValue) {
        throw new UnsupportedOperationException("not implemented");
    }

    boolean accepts(int imageWidth, int imageHeight) {
        throw new UnsupportedOperationException("not implemented");
    }
}
