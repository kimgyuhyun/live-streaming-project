package com.livestream.chat;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.io.IOException;

// nickname과 memberId 중 하나만 온다. duration은 RestrictionDuration의 이름이다.
// enum으로 바로 받으면 Jackson이 숫자 0을 첫 값으로 받아들여, 문자열로 받고 서비스가 확인한다
public record RestrictMemberRequest(String nickname,
                                    @JsonDeserialize(using = IntegerOnly.class) Long memberId,
                                    String duration, String reason) {

    // Jackson은 31.9를 31로 읽어 다른 회원이 막힐 수 있다. 정수가 아니면 거절한다
    static class IntegerOnly extends JsonDeserializer<Long> {

        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return (Long) context.handleUnexpectedToken(Long.class, parser);
            }
            return parser.getLongValue();
        }
    }
}
