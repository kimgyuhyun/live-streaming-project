package com.livestream.community;

import com.livestream.member.LoginMember;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/posts/{postId}/comments")
class CommunityCommentController {
    private final CommunityCommentService service;

    CommunityCommentController(CommunityCommentService service) {
        this.service = service;
    }

    record Post(String body, Long parentId) {}
    record Edit(String body, Long version) {}

    @GetMapping
    ResponseEntity<CommentPage> list(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                                     @RequestParam(required = false) Long parentId,
                                     @RequestParam(required = false) String cursor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                service.list(postId, member == null ? null : member.id(), new CommentQuery(parentId, cursor)));
    }

    @GetMapping("/{commentId}")
    ResponseEntity<VisibleComment> get(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                                       @PathVariable long commentId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                service.get(postId, member == null ? null : member.id(), commentId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CreatedComment create(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                          @RequestBody Post input) {
        return service.create(postId, member.id(), new CreateComment(input.body(), input.parentId(), key));
    }

    @PatchMapping("/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
              @PathVariable long commentId, @RequestBody Edit input) {
        service.edit(postId, member.id(),
                new EditComment(commentId, input.body(), input.version() == null ? 0 : input.version()));
    }

    @DeleteMapping("/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                @PathVariable long commentId) {
        service.delete(postId, member.id(), commentId);
    }
}
