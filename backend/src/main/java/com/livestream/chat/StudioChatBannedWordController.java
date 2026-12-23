package com.livestream.chat;

import com.livestream.member.LoginMember;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

// 스튜디오 > 방송 관리 > 설정의 금칙어(#171). 채널은 로그인한 회원의 것이고 요청에서 받지 않는다
@RestController
@RequestMapping("/api/studio/chat-banned-words")
class StudioChatBannedWordController {

    private final ChatBannedWordService bannedWordService;

    StudioChatBannedWordController(ChatBannedWordService bannedWordService) {
        this.bannedWordService = bannedWordService;
    }

    @GetMapping
    List<BannedWord> list(@AuthenticationPrincipal LoginMember member) {
        return bannedWordService.list(member.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    BannedWord register(@AuthenticationPrincipal LoginMember member,
                        @Valid @RequestBody RegisterBannedWordRequest request) {
        return bannedWordService.register(member.id(), request.word());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal LoginMember member, @PathVariable long id) {
        bannedWordService.delete(member.id(), id);
    }
}
