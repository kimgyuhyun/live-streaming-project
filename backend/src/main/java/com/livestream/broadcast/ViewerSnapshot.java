package com.livestream.broadcast;

import com.livestream.channel.ViewerCountReader;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.redis.connection.StringRedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

// 시청자 수 집계의 Redis 키 묶음(#39, PRD viewer V1·V2). 키 이름을 이 클래스 한 곳에 둔다.
//   viewers:lock         이번 회차 소유자 토큰(SET NX, 2초 만료). 토큰이 일치할 때만 판을 공개한다
//   viewers:seq          판 번호(INCR). 서버 시계가 어긋나도 번호가 겹치지 않는다
//   viewers:{판}:count   방송ID → 시청자 수. 2분 뒤 만료
//   viewers:{판}:rank    공개 순위 집합(#41) — 값 {역순 시작 시각}:{방송ID}, 점수 시청자 수. 2분 뒤 만료
//   viewers:{판}:rank:pending   소유권 확인 전에 쓰는 임시 순위 집합. 2분 뒤 만료
//   viewers:bytes        직전 성공 회차의 세션ID → 누적 전송 바이트. 2분 뒤 만료
//   viewers:bytes:{판}   새로 모은 바이트를 RENAME하기 위한 임시 해시. 2분 뒤 만료
//   broadcast:stats:{방송ID}   마지막으로 공개된 방송 지표. 회차마다 24시간 만료를 다시 건다
//                        counted 필드가 있으면 시청자수·재생수를 세는 데 한 번 이상 성공했다
//   broadcast:viewers:{방송ID}·broadcast:plays:{방송ID}   브라우저 번호·재생 번호의 HyperLogLog(PRD viewer V9).
//                        회차마다 24시간 만료를 다시 걸고, 방송을 끝낸 서버가 지운다
//   viewers:current      지금 판 번호. 만료를 걸지 않는다 — 판이 만료되면 가리키는 판이 없어 0이 된다
@Component
class ViewerSnapshot implements ViewerCountReader {

    static final String LOCK_KEY = "viewers:lock";
    static final String CURRENT_KEY = "viewers:current";
    static final Duration LOCK_TTL = Duration.ofSeconds(2);
    static final Duration SNAPSHOT_TTL = Duration.ofMinutes(2);

    private static final Duration NUMBERS_TTL = Duration.ofHours(24);
    private static final String COUNTED_FIELD = "counted";
    private static final String SEQ_KEY = "viewers:seq";
    private static final String SESSION_BYTES_KEY = "viewers:bytes";

    // 잠금 소유권 확인, 바이트와 판 공개, 방송별 통계 갱신을 한 번에 한다.
    private static final RedisScript<Long> PUBLISH = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then
                return 0
            end
            if redis.call('EXISTS', KEYS[6]) == 1 then
                redis.call('RENAME', KEYS[6], KEYS[3])
            else
                redis.call('DEL', KEYS[3])
            end
            if redis.call('EXISTS', KEYS[4]) == 1 then
                redis.call('RENAME', KEYS[4], KEYS[5])
            end
            local statsTtlSeconds = 24 * 60 * 60
            for keyIndex = 7, #KEYS do
                local key = KEYS[keyIndex]
                local arg = 3 + (keyIndex - 7) * 5
                local viewers = tonumber(ARGV[arg])
                local peak = tonumber(redis.call('HGET', key, 'peak')) or 0
                redis.call('HSET', key, 'peak', math.max(peak, viewers))
                redis.call('HINCRBY', key, 'sum', viewers)
                redis.call('HINCRBY', key, 'samples', 1)

                local inboundBytes = tonumber(ARGV[arg + 1])
                if inboundBytes then
                    local sampledAt = tonumber(ARGV[arg + 2])
                    local previous = redis.call('HMGET', key, 'inboundBytes', 'sampledAt')
                    local previousBytes = tonumber(previous[1])
                    local previousTime = tonumber(previous[2])
                    if previousBytes and previousTime and sampledAt > previousTime
                            and inboundBytes >= previousBytes then
                        local bitrate = math.floor((inboundBytes - previousBytes) * 8 / (sampledAt - previousTime))
                        redis.call('HSET', key, 'bitrateKbps', bitrate)
                    else
                        redis.call('HDEL', key, 'bitrateKbps')
                    end
                    redis.call('HSET', key, 'inboundBytes', ARGV[arg + 1], 'sampledAt', ARGV[arg + 2])
                    if ARGV[arg + 3] ~= '' then
                        redis.call('HSET', key, 'width', ARGV[arg + 3], 'height', ARGV[arg + 4])
                    else
                        redis.call('HDEL', key, 'width', 'height')
                    end
                end
                redis.call('EXPIRE', key, statsTtlSeconds)
            end
            redis.call('SET', KEYS[2], ARGV[2])
            return 1
            """, Long.class);

    private static final RedisScript<List> READ_STATS = RedisScript.of("""
            local stats = redis.call('HMGET', KEYS[2], 'width', 'height', 'bitrateKbps', 'peak', 'sum', 'samples')
            local snapshot = redis.call('GET', KEYS[1])
            stats[7] = false
            if snapshot then
                stats[7] = redis.call('HGET', 'viewers:' .. snapshot .. ':count', ARGV[1])
            end
            return stats
            """, List.class);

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
        return write(ownerToken, live, countsByBroadcastId, sessionBytes, Map.of());
    }

    boolean write(String ownerToken, List<LiveBroadcast> live, Map<Long, Long> countsByBroadcastId,
                  Map<String, Long> sessionBytes, Map<Long, PathSample> pathSamples) {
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
        String tempBytesKey = SESSION_BYTES_KEY + ":" + snapshot;
        if (!sessionBytes.isEmpty()) {
            Map<String, String> fields = new HashMap<>();
            sessionBytes.forEach((id, bytes) -> fields.put(id, bytes.toString()));
            redis.opsForHash().putAll(tempBytesKey, fields);
            redis.expire(tempBytesKey, SNAPSHOT_TTL);
        }
        List<String> keys = new ArrayList<>(List.of(LOCK_KEY, CURRENT_KEY, SESSION_BYTES_KEY, tempRankKey,
                rankKey, tempBytesKey));
        List<String> args = new ArrayList<>(List.of(ownerToken, String.valueOf(snapshot)));
        for (LiveBroadcast broadcast : live) {
            keys.add(statsKey(broadcast.id()));
            args.add(countsByBroadcastId.getOrDefault(broadcast.id(), 0L).toString());
            PathSample path = pathSamples.get(broadcast.channelId());
            if (path == null) {
                args.addAll(List.of("", "", "", ""));
            } else {
                args.add(String.valueOf(path.inboundBytes()));
                args.add(String.valueOf(path.sampledAt()));
                args.add(path.width() == null ? "" : path.width().toString());
                args.add(path.height() == null ? "" : path.height().toString());
            }
        }
        return Long.valueOf(1L).equals(redis.execute(PUBLISH, keys, args.toArray()));
    }

    record PathSample(Integer width, Integer height, long inboundBytes, long sampledAt) {
    }

    record Stats(Integer width, Integer height, Long bitrateKbps, Long viewers, Long peakViewers, Long averageViewers) {
    }

    record ViewerTotals(Long peakViewers, Long averageViewers, Long viewerSum, Long viewerSamples,
                        Long viewers, Long plays) {
    }

    ViewerTotals readViewerTotals(long broadcastId) {
        List<String> values = redis.<String, String>opsForHash().multiGet(
                statsKey(broadcastId), List.of("peak", "sum", "samples", COUNTED_FIELD));
        // 세는 데 성공한 적이 없으면 0명이 아니라 모르는 것이다
        boolean counted = values.get(3) != null;
        return new ViewerTotals(longValue(values.get(0)), average(values.get(1), values.get(2)),
                longValue(values.get(1)), longValue(values.get(2)),
                counted ? redis.opsForHyperLogLog().size(viewersKey(broadcastId)) : null,
                counted ? redis.opsForHyperLogLog().size(playsKey(broadcastId)) : null);
    }

    // 판을 공개한 뒤에 부른다. 같은 번호를 다시 넣어도 개수는 같아서, 실패한 회차의 시청자는 다음 회차에서 잡힌다.
    // counted는 마지막에 남긴다. 번호가 하나도 없는 방송은 HyperLogLog 키가 생기지 않는다
    void addWatchNumbers(List<LiveBroadcast> live, Map<Long, List<WatchNumbers>> numbersByBroadcastId) {
        redis.executePipelined((RedisCallback<Object>) connection -> {
            StringRedisConnection commands = (StringRedisConnection) connection;
            for (LiveBroadcast broadcast : live) {
                String viewersKey = viewersKey(broadcast.id());
                String playsKey = playsKey(broadcast.id());
                List<WatchNumbers> numbers = numbersByBroadcastId.getOrDefault(broadcast.id(), List.of());
                if (!numbers.isEmpty()) {
                    commands.pfAdd(viewersKey, numbers.stream().map(WatchNumbers::viewer).toArray(String[]::new));
                    commands.pfAdd(playsKey, numbers.stream().map(WatchNumbers::play).toArray(String[]::new));
                }
                commands.expire(viewersKey, NUMBERS_TTL.toSeconds());
                commands.expire(playsKey, NUMBERS_TTL.toSeconds());
            }
            for (LiveBroadcast broadcast : live) {
                commands.hSet(statsKey(broadcast.id()), COUNTED_FIELD, "1");
            }
            return null;
        });
        }

    void deleteWatchNumbers(long broadcastId) {
        redis.delete(List.of(viewersKey(broadcastId), playsKey(broadcastId)));
    }

    Stats readStats(LiveBroadcast broadcast) {
        List<?> values = redis.execute(READ_STATS, List.of(CURRENT_KEY, statsKey(broadcast.id())),
                String.valueOf(broadcast.id()));
        String samples = (String) values.get(5);
        Long viewers = longValue((String) values.get(6));
        return new Stats(integer((String) values.get(0)), integer((String) values.get(1)),
                longValue((String) values.get(2)), viewers == null && samples != null ? Long.valueOf(0) : viewers,
                longValue((String) values.get(3)), average((String) values.get(4), samples));
    }

    private static Long average(String sum, String samples) {
        return samples == null ? null : Math.round(Long.parseLong(sum) / (double) Long.parseLong(samples));
    }

    private static Integer integer(String value) {
        return value == null ? null : Integer.valueOf(value);
    }

    private static Long longValue(String value) {
        return value == null ? null : Long.valueOf(value);
    }

    private static String statsKey(long broadcastId) {
        return "broadcast:stats:" + broadcastId;
    }

    private static String viewersKey(long broadcastId) {
        return "broadcast:viewers:" + broadcastId;
    }

    private static String playsKey(long broadcastId) {
        return "broadcast:plays:" + broadcastId;
    }

    // viewers:current 값. 가리키는 판이 만료됐어도 번호는 돌려준다(살아 있는지는 isAlive)
    Optional<Long> currentSnapshot() {
        return Optional.ofNullable(redis.opsForValue().get(CURRENT_KEY)).map(Long::parseLong);
    }

    // 판의 순위가 남아 있나. 판은 2분 뒤 만료되므로 false = 만료됐거나 집계가 2분 넘게 멈춤(또는 진행 중 방송 없음)
    boolean isAlive(long snapshot) {
        return Boolean.TRUE.equals(redis.hasKey(rankKey(snapshot)));
    }

    boolean isSearchSnapshotAlive(long snapshot) {
        boolean hasRank = isAlive(snapshot);
        boolean hasCounts = Boolean.TRUE.equals(redis.hasKey(countKey(String.valueOf(snapshot))));
        if (hasRank != hasCounts) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        return hasRank;
    }

    Map<Long, Long> readSearchCounts(long snapshot, List<Long> broadcastIds) {
        List<String> fields = broadcastIds.stream().map(String::valueOf).toList();
        List<String> counts = redis.<String, String>opsForHash().multiGet(countKey(String.valueOf(snapshot)), fields);
        if (!isSearchSnapshotAlive(snapshot)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        Map<Long, Long> byId = new HashMap<>();
        for (int index = 0; index < broadcastIds.size(); index++) {
            String count = counts.get(index);
            if (count != null) {
                byId.put(broadcastIds.get(index), Long.valueOf(count));
            }
        }
        return byId;
    }

    // 시청자 수 많은 순으로 offset부터 count개. 같은 수면 값의 사전 역순 = 먼저 시작한 방송이 앞(rankMember)
    List<RankedBroadcast> rank(long snapshot, int offset, int count) {
        return redis.opsForZSet().reverseRangeWithScores(rankKey(snapshot), offset, offset + count - 1L).stream()
                .map(tuple -> new RankedBroadcast(broadcastIdOf(tuple.getValue()), tuple.getScore().longValue()))
                .toList();
    }

    @Override
    public long viewerCount(long broadcastId) {
        Long count = currentViewerCount(broadcastId);
        return count == null ? 0 : count;
    }

    private Long currentViewerCount(long broadcastId) {
        String snapshot = redis.opsForValue().get(CURRENT_KEY);
        return snapshot == null ? null
                : longValue(redis.<String, String>opsForHash().get(countKey(snapshot), String.valueOf(broadcastId)));
    }

    // {역순 시작 시각}:{방송ID}. 역순 시작 시각 = Long.MAX_VALUE − 시작 시각(epoch ms), 19자리 0채움 — 먼저 시작할수록 값이 크다.
    // 시작 시각은 DB 값(시간대 없음)을 UTC로 읽는다. 순서만 쓰므로 어느 시간대든 같다
    private static String rankMember(LiveBroadcast broadcast) {
        return rankMember(broadcast.id(), broadcast.startedAt());
    }

    static String rankMember(long broadcastId, LocalDateTime startedAt) {
        long startedAtMillis = startedAt.toInstant(ZoneOffset.UTC).toEpochMilli();
        return String.format("%019d:%d", Long.MAX_VALUE - startedAtMillis, broadcastId);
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
