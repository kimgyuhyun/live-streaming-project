package com.livestream.community;

import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/posts/{postId}/comments")
class CommunityCommentController {
    CommunityCommentController(CommunityCommentService service) {}

    record Post(String body, Long parentId) {}
    record Edit(String body, Long version) {}

    @GetMapping
    ResponseEntity<CommentPage> list(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                                     @RequestParam(required = false) Long parentId,
                                     @RequestParam(required = false) String cursor) {
        throw new UnsupportedOperationException("not implemented");
    }

    @GetMapping("/{commentId}")
    ResponseEntity<VisibleComment> get(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                                       @PathVariable long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CreatedComment create(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                          @RequestHeader(value = "Idempotency-Key", required = false) String key,
                          @RequestBody Post input) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PatchMapping("/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
              @PathVariable long commentId, @RequestBody Edit input) {
        throw new UnsupportedOperationException("not implemented");
    }

    @DeleteMapping("/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long postId, @AuthenticationPrincipal LoginMember member,
                @PathVariable long commentId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
