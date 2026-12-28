package com.livestream.video;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

@Service
class VideoViewService {
    private static final Logger log = LoggerFactory.getLogger(VideoViewService.class);
    private static final String COUNTS = "video:view:counts";
    private static final RedisScript<Long> RECORD = RedisScript.of("""
            if redis.call('SET', KEYS[1], '1', 'NX', 'EX', 86400) then
                return redis.call('HINCRBY', KEYS[2], ARGV[1], 1)
            end
            return 0
            """, Long.class);
    private static final RedisScript<List> DRAIN = RedisScript.of("""
            if not redis.call('SET', KEYS[1], '1', 'NX', 'EX', 60) then return {} end
            local counts = redis.call('HGETALL', KEYS[2])
            redis.call('DEL', KEYS[2])
            return counts
            """, List.class);

    private final VideoMapper mapper;
    private final StringRedisTemplate redis;
    private final Clock clock;

    VideoViewService(VideoMapper mapper, StringRedisTemplate redis, Clock clock) {
        this.mapper = mapper;
        this.redis = redis;
        this.clock = clock;
    }

    void record(long videoId, Long memberId, String browserId) {
        long owner = mapper.watchableOwner(videoId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.VIDEO_NOT_FOUND));
        if (memberId != null && owner == memberId) return;
        String person = memberId == null ? "b" + browserId : "m" + memberId;
        String key = "video:view:" + videoId + ":" + digest(videoId + ":" + person);
        try {
            redis.execute(RECORD, List.of(key, COUNTS), Long.toString(videoId));
        } catch (DataAccessException failure) {
            // 조회수 기록 실패는 재생을 막지 않는다.
            log.warn("조회수 기록 실패 cause={}", failure.getClass().getSimpleName());
        }
    }

    private static String digest(String value) {
        try {
            var bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    void flush() {
        long minute = clock.instant().getEpochSecond() / 60;
        List<?> counts = redis.execute(DRAIN, List.of("video:view:flush:" + minute, COUNTS));
        for (int i = 0; i < counts.size(); i += 2) {
            long id = Long.parseLong((String) counts.get(i));
            long delta = Long.parseLong((String) counts.get(i + 1));
            try {
                mapper.addViews(id, delta);
            } catch (DataAccessException failure) {
                // 꺼낸 묶음은 재적용하지 않는다. 한 영상의 오류가 다른 영상의 집계를 막지 않게 한다.
                log.warn("조회수 반영 실패 id={} cause={}", id, failure.getClass().getSimpleName());
            }
        }
    }
}
