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

    @PutMapping("/api/categories/{id}/follow")
    ResponseEntity<Void> follow(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @DeleteMapping("/api/categories/{id}/follow")
    ResponseEntity<Void> unfollow(@PathVariable long id, @AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }

    @GetMapping("/api/me/following/categories")
    FollowingCategories following(@AuthenticationPrincipal LoginMember member) {
        throw new UnsupportedOperationException("not implemented");
    }
}
