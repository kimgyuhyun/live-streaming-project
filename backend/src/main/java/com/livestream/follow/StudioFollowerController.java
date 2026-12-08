package com.livestream.follow;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.LoginMember;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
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
                                @RequestParam(required = false) String nickname,
                                @RequestHeader(name = "X-Studio-Member-Id", required = false) Long expectedMemberId) {
        // 다른 탭에서 세션을 바꿨으면 이전 회원의 브라우저 캐시에 이 목록을 돌려주지 않는다.
        if (expectedMemberId != null && expectedMemberId != member.id()) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return followService.followers(member.id(), offset, nickname);
    }
}
