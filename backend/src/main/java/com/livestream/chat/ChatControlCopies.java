package com.livestream.chat;

import java.util.function.Supplier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class ChatControlCopies {

    public record Copy(String key, String changingKey) {

        public static Copy access(long channelId, long memberId) {
            throw new UnsupportedOperationException("not implemented");
        }
    }

    public ChatControlCopies(StringRedisTemplate redis, TransactionTemplate transactionTemplate) {
    }

    public <T> T change(Copy copy, Supplier<T> databaseChange) {
        throw new UnsupportedOperationException("not implemented");
    }
}
