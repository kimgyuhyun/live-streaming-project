package com.livestream.video;

import com.livestream.member.LoginMember;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/videos/{videoId}/comments")
class VideoCommentController {
    private final VideoCommentService service;

    VideoCommentController(VideoCommentService service) {
        this.service = service;
    }

    record Post(String body, Long parentId) {}
    record Edit(String body, Long version) {}

    @GetMapping
    ResponseEntity<CommentPage> list(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                                     @RequestParam(required = false) Long parentId,
                                     @RequestParam(required = false) String cursor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                service.list(videoId, member == null ? null : member.id(), new CommentQuery(parentId, cursor)));
    }

    @GetMapping("/{commentId}")
    ResponseEntity<VisibleComment> get(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                                       @PathVariable long commentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                service.get(videoId, member == null ? null : member.id(), commentId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CreatedComment create(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                          @RequestBody Post post) {
        return service.create(videoId, member.id(), new CreateComment(post.body(), post.parentId(), key));
    }

    @PatchMapping("/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
              @PathVariable long commentId, @RequestBody Edit edit) {
        service.edit(videoId, member.id(), new EditComment(commentId, edit.body(), edit.version() == null ? 0 : edit.version()));
    }

    @DeleteMapping("/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long videoId, @AuthenticationPrincipal LoginMember member,
                @PathVariable long commentId) {
        service.delete(videoId, member.id(), commentId);
    }
}
