package com.livestream.video;

import com.livestream.member.LoginMember;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/videos/{videoId}/comments")
class VideoCommentController {
    VideoCommentController(VideoCommentService service) {}

    record Post(String body, Long parentId) {}
    record Edit(String body, Long version) {}

    @GetMapping
    ResponseEntity<CommentPage> list(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                                     @RequestParam(required = false) Long parentId,
                                     @RequestParam(required = false) String cursor) {
        throw new UnsupportedOperationException("not implemented");
    }

    @GetMapping("/{commentId}")
    ResponseEntity<VisibleComment> get(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                                       @PathVariable long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping
    CreatedComment create(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                          @RequestBody Post post) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PatchMapping("/{commentId}")
    void edit(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
              @PathVariable long commentId, @RequestBody Edit edit) {
        throw new UnsupportedOperationException("not implemented");
    }

    @DeleteMapping("/{commentId}")
    void delete(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                @PathVariable long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
