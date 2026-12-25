package com.livestream.channel;

import com.livestream.member.LoginMember;
import java.io.InputStream;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ChannelImageController {

    private final ChannelImageService channelImageService;

    ChannelImageController(ChannelImageService channelImageService) {
        this.channelImageService = channelImageService;
    }

    @PutMapping("/api/studio/images/{kind}")
    ChannelResponse upload(@AuthenticationPrincipal LoginMember loginMember, @PathVariable String kind,
                           @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
                           InputStream body) {
        return channelImageService.upload(loginMember.id(), ChannelImageKind.of(kind), contentType, body);
    }

    @DeleteMapping("/api/studio/images/{kind}")
    ChannelResponse delete(@AuthenticationPrincipal LoginMember loginMember, @PathVariable String kind) {
        return channelImageService.delete(loginMember.id(), ChannelImageKind.of(kind));
    }
}
