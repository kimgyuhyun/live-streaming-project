package com.livestream.notification;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.livestream.member.LoginMember;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/me/notifications")
class NotificationController {
    private final NotificationService service;
    private final NotificationStreams streams;

    NotificationController(NotificationService service, NotificationStreams streams) {
        this.service = service;
        this.streams = streams;
    }

    @GetMapping
    NotificationPage list(@AuthenticationPrincipal LoginMember member, @RequestParam(required = false) Long before) {
        return service.list(member.id(), before);
    }

    @GetMapping("/unread")
    UnreadResponse unread(@AuthenticationPrincipal LoginMember member) {
        return service.unread(member.id());
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@AuthenticationPrincipal LoginMember member) {
        return streams.open(member.id());
    }

    record ReadRequest(@NotEmpty @JsonDeserialize(contentUsing = BroadcastId.class)
                       List<@NotNull @Positive Long> broadcastIds) {
    }

    static class BroadcastId extends JsonDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return (Long) context.handleUnexpectedToken(Long.class, parser);
            }
            return parser.getLongValue();
        }
    }

    @PutMapping("/read")
    ReadResponse markRead(@AuthenticationPrincipal LoginMember member, @Valid @RequestBody ReadRequest request) {
        return service.markRead(member.id(), request.broadcastIds());
    }
}
