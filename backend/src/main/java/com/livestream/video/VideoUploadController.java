package com.livestream.video;

import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/studio/videos")
class VideoUploadController {
    private final VideoUploadService uploads;

    VideoUploadController(VideoUploadService uploads) {
        this.uploads = uploads;
    }

    @PostMapping("/uploads")
    @ResponseStatus(HttpStatus.CREATED)
    UploadTicket start(@AuthenticationPrincipal LoginMember member, @RequestBody UploadRequest request) {
        return uploads.start(member.id(), request);
    }

    @PostMapping("/{id}/complete")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void complete(@AuthenticationPrincipal LoginMember member, @PathVariable long id) {
        uploads.complete(member.id(), id);
    }
}
