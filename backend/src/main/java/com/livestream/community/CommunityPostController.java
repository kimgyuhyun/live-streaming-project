package com.livestream.community;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class CommunityPostController {
    private final CommunityPostService service;

    CommunityPostController(CommunityPostService service) {
        this.service = service;
    }

    private PostActor actor(LoginMember member) {
        return member == null ? null : new PostActor(member.id(), member.role());
    }

    record Post(String body) {}
    record Edit(String body, Long version) {}

    @GetMapping("/channels/{channelId}/posts")
    PostPage list(@PathVariable long channelId, @RequestParam(required = false) String cursor, @AuthenticationPrincipal LoginMember member) {
        return service.list(channelId, cursor, actor(member));
    }

    @GetMapping("/posts/{id}")
    PostItem detail(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        return service.detail(id, actor(member));
    }

    @GetMapping("/me/following/posts")
    FollowingPosts following(@AuthenticationPrincipal LoginMember member) {
        return service.following(member.id());
    }

    @PostMapping("/studio/posts")
    @ResponseStatus(HttpStatus.CREATED)
    CreatedPost create(@RequestBody Post input, @AuthenticationPrincipal LoginMember member,
                       @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return service.create(actor(member), new CreatePost(input.body(), key));
    }

    @PatchMapping("/studio/posts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void edit(@PathVariable long id, @RequestBody Edit input, @AuthenticationPrincipal LoginMember member) {
        if (input.version() == null || input.version() < 1) throw new BusinessException(ErrorCode.INVALID_INPUT);
        service.edit(actor(member), new EditPost(id, input.body(), input.version()));
    }

    @DeleteMapping("/studio/posts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        service.delete(actor(member), id);
    }

    @PutMapping("/posts/{id}/like")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void like(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        service.like(member.id(), id);
    }

    @DeleteMapping("/posts/{id}/like")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlike(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        service.unlike(member.id(), id);
    }
}
