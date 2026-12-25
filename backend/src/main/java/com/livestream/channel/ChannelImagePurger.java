package com.livestream.channel;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 아무 채널도 쓰지 않는 이미지 파일을 지운다(#177, PRD channel C6). 서버 2대가 각자 돌려도 잠금을 잡은 한 대만 지운다
@Component
class ChannelImagePurger {

    static final String LOCK_KEY = "channel:image:purge:lock";
    // 1시간 주기보다 짧게. 풀지 않는다 — 다 지운 뒤 풀면 다른 서버가 같은 시간대에 또 돈다
    private static final Duration LOCK_TTL = Duration.ofMinutes(50);
    // 저장은 했지만 아직 채널에 적지 않은 파일을 지우지 않게 만든 지 1시간이 지난 것만 본다
    private static final Duration MIN_AGE = Duration.ofHours(1);

    private final ChannelMapper channelMapper;
    private final ChannelImageFiles files;
    private final StringRedisTemplate redis;

    ChannelImagePurger(ChannelMapper channelMapper, ChannelImageFiles files, StringRedisTemplate redis) {
        this.channelMapper = channelMapper;
        this.files = files;
        this.redis = redis;
    }

    // 잠금을 못 잡으면 empty, 잡았으면 지운 파일 수. 파일 목록을 먼저 읽고 쓰는 이름을 나중에 읽는다.
    // DB를 읽지 못하면 예외가 나가 아무것도 지우지 않는다
    OptionalInt purge() {
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_KEY, "1", LOCK_TTL))) {
            return OptionalInt.empty();
        }
        List<String> old = files.findCreatedBefore(Instant.now().minus(MIN_AGE));
        Set<String> used = new HashSet<>(channelMapper.findImageNames());
        List<String> unused = old.stream()
                .filter(fileName -> !used.contains(fileName.replaceFirst("\\.jpg$", "")))
                .toList();
        unused.forEach(files::delete);
        return OptionalInt.of(unused.size());
    }
}
