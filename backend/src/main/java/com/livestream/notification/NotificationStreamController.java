package com.livestream.notification;

import com.livestream.member.LoginMember;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

// 알림함(NotificationController)과 나눈다. 아래 IOException 처리가 요청 본문을 읽다 난 오류까지 받지 않게 하려는 것이다
@RestController
class NotificationStreamController {
    private static final Logger log = LoggerFactory.getLogger(NotificationStreamController.class);
    private final NotificationStreams streams;

    NotificationStreamController(NotificationStreams streams) {
        this.streams = streams;
    }

    @GetMapping(path = "/api/me/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@AuthenticationPrincipal LoginMember member) {
        return streams.open(member.id());
    }

    // 탭을 닫은 상대에게 보내다 난 오류. 이미 떠나 줄 응답이 없다. 두면 탭이 닫힐 때마다 톰캣이 오류 로그를 남긴다.
    // 응답을 인자로 받아야 Spring이 빈 결과를 화면 이름으로 풀지 않는다
    @ExceptionHandler(IOException.class)
    void viewerLeft(IOException failure, HttpServletResponse response) {
        log.debug("알림 연결이 끊겼다 ({})", failure.getClass().getSimpleName());
    }
}
