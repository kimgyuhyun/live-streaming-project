package com.livestream.follow;

import com.livestream.member.LoginMember;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class StudioFollowerController {

    private final FollowService followService;

    StudioFollowerController(FollowService followService) {
        this.followService = followService;
    }

    @GetMapping("/api/studio/followers")
    FollowersResponse followers(@AuthenticationPrincipal LoginMember member,
                                @RequestParam(defaultValue = "0") int offset,
                                @RequestParam(required = false) String nickname) {
        return followService.followers(member.id(), offset, nickname);
    }
}
