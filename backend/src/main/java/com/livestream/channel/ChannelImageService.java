package com.livestream.channel;

import java.io.InputStream;
import org.springframework.stereotype.Service;

@Service
class ChannelImageService {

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

    ChannelResponse upload(long memberId, ChannelImageKind kind, String contentType, InputStream body) {
        throw new UnsupportedOperationException("not implemented");
    }

    ChannelResponse delete(long memberId, ChannelImageKind kind) {
        throw new UnsupportedOperationException("not implemented");
    }
}
