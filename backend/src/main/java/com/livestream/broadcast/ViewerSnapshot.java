package com.livestream.broadcast;

import com.livestream.channel.ViewerCountReader;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

// 시청자 수 집계의 Redis 키 묶음(#39, PRD viewer V1·V2). 키 이름을 이 클래스 한 곳에 둔다.
//   viewers:lock         이번 회차 소유자 토큰(SET NX, 2초 만료). 토큰이 일치할 때만 판을 공개한다
//   viewers:seq          판 번호(INCR). 서버 시계가 어긋나도 번호가 겹치지 않는다
//   viewers:{판}:count   방송ID → 시청자 수. 2분 뒤 만료
//   viewers:{판}:rank    공개 순위 집합(#41) — 값 {역순 시작 시각}:{방송ID}, 점수 시청자 수. 2분 뒤 만료
//   viewers:{판}:rank:pending   소유권 확인 전에 쓰는 임시 순위 집합. 2분 뒤 만료
//   viewers:bytes        직전 성공 회차의 세션ID → 누적 전송 바이트. 2분 뒤 만료
//   viewers:bytes:{판}   새로 모은 바이트를 RENAME하기 위한 임시 해시. 2분 뒤 만료
//   viewers:current      지금 판 번호. 만료를 걸지 않는다 — 판이 만료되면 가리키는 판이 없어 0이 된다
@Component
class ViewerSnapshot implements ViewerCountReader {

    static final String LOCK_KEY = "viewers:lock";
    static final String CURRENT_KEY = "viewers:current";
    static final Duration LOCK_TTL = Duration.ofSeconds(2);
    static final Duration SNAPSHOT_TTL = Duration.ofMinutes(2);

    private static final String SEQ_KEY = "viewers:seq";
    private static final String SESSION_BYTES_KEY = "viewers:bytes";

    // 잠금 소유권 확인과 바이트·판 공개를 한 번에 한다.
    private static final RedisScript<Long> PUBLISH = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then
                return 0
            end
            if #KEYS == 6 then
                redis.call('RENAME', KEYS[6], KEYS[3])
            else
                redis.call('DEL', KEYS[3])
            end
            if redis.call('EXISTS', KEYS[4]) == 1 then
                redis.call('RENAME', KEYS[4], KEYS[5])
            end
            redis.call('SET', KEYS[2], ARGV[2])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    ViewerSnapshot(StringRedisTemplate redis) {
        this.redis = redis;
    }

    // 회차를 마친 뒤에도 잠금 만료 시각까지 다른 서버의 집계를 막는다.
    boolean tryLock(String ownerToken) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_KEY, ownerToken, LOCK_TTL));
    }

    Map<String, Long> readSessionBytes() {
        Map<String, Long> sessionBytes = new HashMap<>();
        redis.<String, String>opsForHash().entries(SESSION_BYTES_KEY)
                .forEach((id, bytes) -> sessionBytes.put(id, Long.parseLong(bytes)));
        return sessionBytes;
    }

    // 새 판에 방송별 수와 순위를 쓴 다음 기준 바이트와 viewers:current를 함께 바꾼다.
    // 진행 중 방송은 0명이어도 순위에 넣는다(counts에 없으면 0).
    // 진행 중 방송이 없으면 Redis는 빈 해시·집합을 만들지 않는다. 그래도 current는 새 판으로 바꿔 이전 판이 남아 보이지 않게 한다
    boolean write(String ownerToken, List<LiveBroadcast> live, Map<Long, Long> countsByBroadcastId,
                  Map<String, Long> sessionBytes) {
        long snapshot = redis.opsForValue().increment(SEQ_KEY);
        String rankKey = rankKey(snapshot);
        String tempRankKey = rankKey + ":pending";
        if (!live.isEmpty()) {
            Map<String, String> fields = new HashMap<>();
            Set<TypedTuple<String>> ranks = new HashSet<>();
            for (LiveBroadcast broadcast : live) {
                long count = countsByBroadcastId.getOrDefault(broadcast.id(), 0L);
                fields.put(String.valueOf(broadcast.id()), String.valueOf(count));
                ranks.add(TypedTuple.of(rankMember(broadcast), (double) count));
            }
            String countKey = countKey(String.valueOf(snapshot));
            redis.opsForHash().putAll(countKey, fields);
            redis.expire(countKey, SNAPSHOT_TTL);
            redis.opsForZSet().add(tempRankKey, ranks);
            redis.expire(tempRankKey, SNAPSHOT_TTL);
        }
        List<String> keys = List.of(LOCK_KEY, CURRENT_KEY, SESSION_BYTES_KEY, tempRankKey, rankKey);
        if (!sessionBytes.isEmpty()) {
            String tempBytesKey = SESSION_BYTES_KEY + ":" + snapshot;
            Map<String, String> fields = new HashMap<>();
            sessionBytes.forEach((id, bytes) -> fields.put(id, bytes.toString()));
            redis.opsForHash().putAll(tempBytesKey, fields);
            redis.expire(tempBytesKey, SNAPSHOT_TTL);
            keys = List.of(LOCK_KEY, CURRENT_KEY, SESSION_BYTES_KEY, tempRankKey, rankKey, tempBytesKey);
        }
        return Long.valueOf(1L).equals(redis.execute(PUBLISH, keys, ownerToken, String.valueOf(snapshot)));
    }

    record PathSample(Integer width, Integer height, long inboundBytes, long sampledAt) {
    }

    boolean write(String ownerToken, List<LiveBroadcast> live, Map<Long, Long> countsByBroadcastId,
                  Map<String, Long> sessionBytes, Map<Long, PathSample> pathSamples) {
        throw new UnsupportedOperationException("not implemented");
    }

    // viewers:current 값. 가리키는 판이 만료됐어도 번호는 돌려준다(살아 있는지는 isAlive)
    Optional<Long> currentSnapshot() {
        return Optional.ofNullable(redis.opsForValue().get(CURRENT_KEY)).map(Long::parseLong);
    }

    // 판의 순위가 남아 있나. 판은 2분 뒤 만료되므로 false = 만료됐거나 집계가 2분 넘게 멈춤(또는 진행 중 방송 없음)
    boolean isAlive(long snapshot) {
        return Boolean.TRUE.equals(redis.hasKey(rankKey(snapshot)));
    }

    // 시청자 수 많은 순으로 offset부터 count개. 같은 수면 값의 사전 역순 = 먼저 시작한 방송이 앞(rankMember)
    List<RankedBroadcast> rank(long snapshot, int offset, int count) {
        return redis.opsForZSet().reverseRangeWithScores(rankKey(snapshot), offset, offset + count - 1L).stream()
                .map(tuple -> new RankedBroadcast(broadcastIdOf(tuple.getValue()), tuple.getScore().longValue()))
                .toList();
    }

    @Override
    public long viewerCount(long broadcastId) {
        String snapshot = redis.opsForValue().get(CURRENT_KEY);
        if (snapshot == null) {
            return 0;
        }
        Object count = redis.opsForHash().get(countKey(snapshot), String.valueOf(broadcastId));
        return count == null ? 0 : Long.parseLong((String) count);
    }

    // {역순 시작 시각}:{방송ID}. 역순 시작 시각 = Long.MAX_VALUE − 시작 시각(epoch ms), 19자리 0채움 — 먼저 시작할수록 값이 크다.
    // 시작 시각은 DB 값(시간대 없음)을 UTC로 읽는다. 순서만 쓰므로 어느 시간대든 같다
    private static String rankMember(LiveBroadcast broadcast) {
        long startedAtMillis = broadcast.startedAt().toInstant(ZoneOffset.UTC).toEpochMilli();
        return String.format("%019d:%d", Long.MAX_VALUE - startedAtMillis, broadcast.id());
    }

    private static long broadcastIdOf(String rankMember) {
        return Long.parseLong(rankMember.substring(rankMember.lastIndexOf(':') + 1));
    }

    private static String rankKey(long snapshot) {
        return "viewers:" + snapshot + ":rank";
    }

    private static String countKey(String snapshot) {
        return "viewers:" + snapshot + ":count";
    }
}
