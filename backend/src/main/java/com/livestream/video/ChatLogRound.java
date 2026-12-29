package com.livestream.video;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.stereotype.Component;

@Component
class ChatLogRound {
    private static final Logger log = LoggerFactory.getLogger(ChatLogRound.class);
    private static final String LOCK = "chat:logs:lock";
    private static final String LOGS = "chat:logs";
    private static final long MAX_STREAM = 8L * 1024 * 1024;
    private static final long MAX_TOTAL = 40L * 1024 * 1024;
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            if redis.call('GET',KEYS[1]) == ARGV[1] then return redis.call('DEL',KEYS[1]) end
            return 0
            """, Long.class);
    private static final RedisScript<Long> MEMORY = RedisScript.of("""
            if redis.call('GET',KEYS[1]) ~= ARGV[1] then return 0 end
            local bytes = redis.call('MEMORY','USAGE',KEYS[2]) or 0
            if bytes == 0 then return 0 end
            if ARGV[2] == 'trim' then
                local length = redis.call('XLEN',KEYS[2])
                redis.call('XTRIM',KEYS[2],'MAXLEN',math.floor(length / 2))
                bytes = redis.call('MEMORY','USAGE',KEYS[2]) or 0
            end
            return bytes
            """, Long.class);
    private static final RedisScript<Long> LOST = RedisScript.of("""
            if redis.call('GET',KEYS[1]) ~= ARGV[1] or redis.call('EXISTS',KEYS[2]) == 0 then return 0 end
            local info = redis.call('XINFO','STREAM',KEYS[2])
            local added = 0
            for i=1,#info,2 do
                if info[i]=='entries-added' then added=info[i+1] end
            end
            local lost = added - redis.call('XLEN',KEYS[2]) - (redis.call('HGET',KEYS[3],'removed') or 0)
            if lost <= tonumber(redis.call('HGET',KEYS[3],'warned') or 0) then return 0 end
            redis.call('HSET',KEYS[3],'warned',lost)
            return lost
            """, Long.class);
    private static final RedisScript<Long> TRIM = RedisScript.of("""
            if redis.call('GET',KEYS[1]) ~= ARGV[1] then return 0 end
            if ARGV[2] == 'closed' and redis.call('GET',KEYS[4]) ~= ARGV[3] then
                -- 마지막 번호를 읽은 뒤 방송이 닫혔다면 그 사이에 들어온 글은 다음 회차가 맡는다.
                local newer = redis.call('XRANGE',KEYS[2],'(' .. ARGV[5],'+','COUNT',1)
                if #newer > 0 then return 0 end
                redis.call('DEL',KEYS[2],KEYS[3])
                return redis.call('SREM',KEYS[5],ARGV[4])
            end
            local oldest = redis.call('XREVRANGE',KEYS[2],ARGV[5],'-','COUNT',100)
            if #oldest < 100 then return 0 end
            local removed = redis.call('XTRIM',KEYS[2],'MINID',oldest[100][1])
            return redis.call('HINCRBY',KEYS[3],'removed',removed)
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ChatReplayMapper mapper;
    private final ChatArchive archive;

    ChatLogRound(StringRedisTemplate redis, ChatReplayMapper mapper, ChatArchive archive) {
        this.redis = redis;
        this.mapper = mapper;
        this.archive = archive;
    }

    void move() {
        String owner = UUID.randomUUID().toString();
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK, owner, Duration.ofSeconds(60)))) return;
            var logs = redis.opsForSet().members(LOGS).stream().map(Stream::new).toList();
            limitMemory(logs, owner);
            for (Stream stream : logs) {
                try {
                    long lost = redis.execute(LOST, List.of(LOCK, stream.key, stream.stats), owner);
                    if (lost > 0) log.warn("채팅 기록 유실 broadcastId={} count={}", stream.broadcast, lost);
                    process(stream, owner);
                } catch (RuntimeException failure) {
                    log.warn("채팅 저장 실패 broadcastId={} cause={}", stream.broadcast, failure.getClass().getSimpleName());
                }
            }
        } finally {
            redis.execute(RELEASE, List.of(LOCK), owner);
        }
    }

    private void limitMemory(List<Stream> streams, String owner) {
        long total = 0;
        for (Stream stream : streams) {
            stream.bytes = memory(stream, owner, "read");
            while (stream.bytes > MAX_STREAM) stream.bytes = memory(stream, owner, "trim");
            total += stream.bytes;
        }
        while (total > MAX_TOTAL) {
            Stream largest = streams.stream().max(Comparator.comparingLong(s -> s.bytes)).orElseThrow();
            total -= largest.bytes;
            largest.bytes = memory(largest, owner, "trim");
            total += largest.bytes;
        }
    }

    private long memory(Stream stream, String owner, String mode) {
        return redis.execute(MEMORY, List.of(LOCK, stream.key), owner, mode);
    }

    private void process(Stream stream, String owner) {
        var last = redis.opsForStream().reverseRange(stream.key, Range.unbounded(), Limit.limit().count(1));
        String end = last.isEmpty() ? "0-0" : last.getFirst().getId().getValue();
        var target = mapper.target(stream.broadcast).orElse(null);
        if (target == null) return;
        if (target.videoId() != null) save(stream.key, end, target);
        redis.execute(TRIM, List.of(LOCK, stream.key, stream.stats, stream.live, LOGS), owner,
                target.endedAt() == null ? "open" : "closed", Long.toString(stream.broadcast), stream.entry, end);
    }

    private void save(String key, String end, ChatReplayMapper.Target target) {
        var cursor = mapper.last(target.videoId());
        String start = cursor.map(c -> c.sentMs() + "-" + c.seq()).orElse("0-0");
        long cutoff = target.stoppedAt() == null ? Long.MAX_VALUE : target.stoppedAt().plusSeconds(10).toEpochMilli();
        while (true) {
            var rows = redis.opsForStream().range(key, Range.of(Range.Bound.exclusive(start), Range.Bound.inclusive(end)),
                    Limit.limit().count(500));
            if (rows.isEmpty()) return;
            var batch = new ArrayList<StoredChat>();
            for (MapRecord<String, Object, Object> row : rows) {
                var fields = row.getValue();
                long sent = row.getId().getTimestamp();
                if (sent > cutoff) break;
                if ("CHAT".equals(fields.get("type"))) {
                    batch.add(new StoredChat(sent, row.getId().getSequence(), Long.parseLong(fields.get("memberId").toString()),
                            fields.get("nickname").toString(), fields.get("text").toString(), "STREAMER".equals(fields.get("badge"))));
                }
            }
            if (!batch.isEmpty()) archive.save(target.videoId(), batch);
            if (rows.size() < 500 || rows.getLast().getId().getTimestamp() > cutoff) return;
            start = rows.getLast().getId().getValue();
        }
    }

    private static class Stream {
        final String entry;
        final long broadcast;
        final String live;
        final String key;
        final String stats;
        long bytes;

        Stream(String entry) {
            this.entry = entry;
            String[] ids = entry.split(":");
            broadcast = Long.parseLong(ids[1]);
            live = "chat:live:" + ids[0];
            key = "chat:log:" + broadcast;
            stats = "chat:log:stats:" + broadcast;
        }
    }
}
