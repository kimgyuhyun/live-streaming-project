package com.livestream.chat;

import com.livestream.member.LoginMember;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

// 스튜디오 > 시청자 관리 > 활동 제한(#169). 채널은 로그인한 회원의 것이고 요청에서 받지 않는다
@RestController
@RequestMapping("/api/studio/chat-restrictions")
class StudioChatRestrictionController {

    @GetMapping
    ChatRestrictionsResponse list(@AuthenticationPrincipal LoginMember member,
                                  @RequestParam(defaultValue = "0") int offset,
                                  @RequestParam(required = false) String nickname,
                                  @RequestHeader(name = "X-Studio-Member-Id", required = false) Long expectedMemberId) {
        throw new UnsupportedOperationException("not implemented");
    }

    @PostMapping
    ChatRestrictionItem restrict(@AuthenticationPrincipal LoginMember member,
                                 @RequestBody RestrictMemberRequest request) {
        throw new UnsupportedOperationException("not implemented");
    }

    @DeleteMapping("/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(@AuthenticationPrincipal LoginMember member, @PathVariable long memberId) {
        throw new UnsupportedOperationException("not implemented");
    }
}
