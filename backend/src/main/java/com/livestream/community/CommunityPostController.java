package com.livestream.community;

import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class CommunityPostController {
    record Post(String body) {}
    record Edit(String body, Long version) {}

    @GetMapping("/channels/{channelId}/posts")
    PostPage list(@PathVariable long channelId, @RequestParam(required = false) String cursor, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @GetMapping("/posts/{id}")
    PostItem detail(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @GetMapping("/me/following/posts")
    FollowingPosts following(@AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping("/studio/posts")
    @ResponseStatus(HttpStatus.CREATED)
    CreatedPost create(@RequestBody Post input, @AuthenticationPrincipal LoginMember member,
                       @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PatchMapping("/studio/posts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(@PathVariable long id, @RequestBody Edit input, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @DeleteMapping("/studio/posts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PutMapping("/posts/{id}/like")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void like(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @DeleteMapping("/posts/{id}/like")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlike(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }
}
