package com.livestream.notification;

import org.springframework.data.redis.core.StringRedisTemplate;

class NotificationPurger {
    NotificationPurger(NotificationMapper mapper, StringRedisTemplate redis) {}

    void run() { throw new UnsupportedOperationException("not implemented"); }
}
