package com.livestream.follow;

import com.livestream.member.LoginMember;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CategoryFollowController {

    private final CategoryFollowService service;

    CategoryFollowController(CategoryFollowService service) {
        this.service = service;
    }

    @PutMapping("/api/categories/{id}/follow")
    ResponseEntity<Void> follow(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        service.follow(member.id(), id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/api/categories/{id}/follow")
    ResponseEntity<Void> unfollow(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        service.unfollow(member.id(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/me/following/categories")
    FollowingCategories following(@AuthenticationPrincipal LoginMember member) {
        return service.following(member.id());
    }
}
