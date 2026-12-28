package com.livestream.video;

import com.livestream.member.LoginMember;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VideoController {
    private final VideoQueryService videos;

    VideoController(VideoQueryService videos) {
        this.videos = videos;
    }

    @GetMapping("/api/channels/{channelId}/videos")
    VideoPage channel(@PathVariable long channelId, @RequestParam(defaultValue = "0") int offset) {
        return videos.channel(channelId, offset);
    }

    @GetMapping("/api/videos/{videoId}")
    ResponseEntity<VideoDetail> detail(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(videos.detail(videoId, member == null ? null : member.id()));
    }
}
