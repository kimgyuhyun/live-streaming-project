package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.member.LoginMember;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/watch-history")
class WatchHistoryController {
    private final WatchHistoryService service;

    WatchHistoryController(WatchHistoryService service) {
        this.service = service;
    }

    record Position(@NotNull @PositiveOrZero Integer positionSeconds) {}

    @GetMapping
    HistoryPage list(@AuthenticationPrincipal LoginMember member, @RequestParam(defaultValue = "0") int offset,
                     @RequestHeader(name = "X-Member-Id", required = false) Long expectedMemberId) {
        checkMember(member, expectedMemberId);
        return service.list(member.id(), offset);
    }

    @PutMapping("/{videoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(@AuthenticationPrincipal LoginMember member, @PathVariable long videoId,
              @RequestHeader(name = "X-Member-Id", required = false) Long expectedMemberId,
              @Valid @RequestBody Position position) {
        checkMember(member, expectedMemberId);
        service.save(member.id(), videoId, position.positionSeconds());
    }

    @DeleteMapping("/{videoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal LoginMember member, @PathVariable long videoId,
                @RequestHeader(name = "X-Member-Id", required = false) Long expectedMemberId) {
        checkMember(member, expectedMemberId);
        service.remove(member.id(), videoId);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clear(@AuthenticationPrincipal LoginMember member,
               @RequestHeader(name = "X-Member-Id", required = false) Long expectedMemberId) {
        checkMember(member, expectedMemberId);
        service.clear(member.id());
    }

    private void checkMember(LoginMember member, Long expectedMemberId) {
        // 다른 탭에서 계정을 바꿨으면 이전 화면의 요청으로 새 회원의 기록을 읽거나 바꾸지 않는다.
        if (expectedMemberId != null && expectedMemberId != member.id()) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }
}
