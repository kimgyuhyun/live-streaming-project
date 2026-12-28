package com.livestream.video;

import com.livestream.member.LoginMember;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VideoController {
    private final VideoQueryService videos;
    private final VideoViewService views;

    VideoController(VideoQueryService videos, VideoViewService views) {
        this.views = views;
        this.videos = videos;
    }

    record ViewRequest(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{22}") String browserId) {}

    @PostMapping("/api/videos/{videoId}/views")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void record(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                @Valid @RequestBody ViewRequest request) {
        views.record(videoId, member == null ? null : member.id(), request.browserId());
    }

    @GetMapping("/api/videos")
    VideoPage all(@RequestParam(required = false) Long categoryId,
                  @RequestParam(defaultValue = "latest") VideoSort sort,
                  @RequestParam(defaultValue = "0") int offset) {
        return videos.all(new VideoFilter(categoryId, sort, offset));
    }

    @GetMapping("/api/me/following/videos")
    VideoPage following(@AuthenticationPrincipal LoginMember member, @RequestParam(defaultValue = "0") int offset) {
        return videos.following(member.id(), offset);
    }

    @GetMapping("/api/channels/{channelId}/videos")
    VideoPage channel(@PathVariable long channelId, @RequestParam(defaultValue = "latest") VideoSort sort,
                      @RequestParam(defaultValue = "0") int offset) {
        return videos.channel(channelId, sort, offset);
    }

    @GetMapping("/api/videos/{videoId}")
    ResponseEntity<VideoDetail> detail(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(videos.detail(videoId, member == null ? null : member.id()));
    }
}
