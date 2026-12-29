package com.livestream.broadcast;

import com.livestream.chat.ChatService;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

// 방송 시작·종료(PRD channel C2). MediaMTX 훅과 1분 대조가 같은 처리 함수(start·end)를 쓰고, 둘 다 멱등이다
@Service
public class BroadcastService {

    private static final Logger log = LoggerFactory.getLogger(BroadcastService.class);
    private static final String CHAT_LIVE_KEY_PREFIX = "chat:live:";
    private static final String CHAT_LIVE_KEY_PATTERN = CHAT_LIVE_KEY_PREFIX + "*";

    // 라이브 값은 방송 ID다. 중복 시작은 두 번째 초기화를 하지 않는다.
    private static final RedisScript<Long> START_CHAT = RedisScript.of("""
            local current = redis.call('GET', KEYS[1])
            redis.call('SADD', 'chat:logs', ARGV[3] .. ':' .. ARGV[1])
            if current == ARGV[1] or (tonumber(current) or 0) > tonumber(ARGV[1]) then
                return 0
            end
            -- 이전 버전의 라이브 값은 'true'다. 이미 진행 중인 방송은 참여자를 유지한다.
            if current ~= 'true' or ARGV[2] == 'true' then
                redis.call('DEL', KEYS[2])
            end
            redis.call('SET', KEYS[1], ARGV[1])
            return 1
            """, Long.class);

    private static final RedisScript<Long> END_CHAT = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1], KEYS[2])
            end
            return 0
            """, Long.class);

    // 채널의 채팅방은 재사용된다. 방송 ID 확인과 참여자 수 조회를 묶어 재방송의 참여자를 섞지 않는다.
    private static final RedisScript<Long> READ_CHAT_PARTICIPANTS = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('SCARD', KEYS[2])
            end
            return nil
            """, Long.class);

    private final BroadcastMapper broadcastMapper;
    private final MediaMtxClient mediaMtxClient;
    private final StringRedisTemplate redis;
    private final ThumbnailFiles thumbnailFiles;
    private final ViewerSnapshot viewerSnapshot;
    private ApplicationEventPublisher events;

    public record Started(long broadcastId) {}
    public record Ended(long broadcastId) {}

    @Autowired
    void setEvents(ApplicationEventPublisher events) {
        this.events = events;
    }

    // 녹화 실패는 동영상 회차가 복구한다. 방송과 채팅의 상태 변경은 그대로 둔다.
    private void publish(Object event) {
        if (events == null) {
            return;
        }
        try {
            events.publishEvent(event);
        } catch (RuntimeException e) {
            log.warn("녹화 이벤트 처리 실패 event={} cause={}", event, e.getClass().getSimpleName());
        }
    }

    @Autowired
    BroadcastService(BroadcastMapper broadcastMapper, MediaMtxClient mediaMtxClient, StringRedisTemplate redis,
                     ThumbnailFiles thumbnailFiles, ViewerSnapshot viewerSnapshot) {
        this.broadcastMapper = broadcastMapper;
        this.mediaMtxClient = mediaMtxClient;
        this.redis = redis;
        this.thumbnailFiles = thumbnailFiles;
        this.viewerSnapshot = viewerSnapshot;
    }

    BroadcastService(BroadcastMapper broadcastMapper, MediaMtxClient mediaMtxClient, StringRedisTemplate redis,
                     ThumbnailFiles thumbnailFiles) {
        this(broadcastMapper, mediaMtxClient, redis, thumbnailFiles, redis == null ? null : new ViewerSnapshot(redis));
    }

    BroadcastService(BroadcastMapper broadcastMapper, MediaMtxClient mediaMtxClient, StringRedisTemplate redis) {
        this(broadcastMapper, mediaMtxClient, redis, null);
    }

    BroadcastService(BroadcastMapper broadcastMapper, MediaMtxClient mediaMtxClient) {
        this(broadcastMapper, mediaMtxClient, null);
    }

    // runOnAvailable. live/{채널ID}가 아니면(720/7 등) 아무것도 하지 않는다
    public void onAvailable(String path) {
        LivePath.channelIdOf(path).ifPresent(this::start);
    }

    // runOnUnavailable. 재연결한 뒤에 이전 연결의 알림이 늦게 올 수 있어, 지금 송출 중이면 끝내지 않는다.
    // 방송 ID를 먼저 읽는다. 확인한 뒤에 읽으면 그사이 시작한 방송을 끝낼 수 있다
    public void onUnavailable(String path) {
        LivePath.channelIdOf(path).ifPresent(channelId -> {
            var liveId = broadcastMapper.findLiveIdByChannelId(channelId);
            if (liveId.isEmpty()) {
                closeChatIfOffline(channelId);
            } else if (!isStillAvailable(path)) {
                end(channelId, liveId.get());
            }
        });
    }

    // 확인하지 못하면 알림을 믿고 끝낸다. MediaMTX를 내릴 때는 API가 먼저 닫히고 종료 알림이 온다.
    // 이때 끝내지 않으면 MediaMTX가 다시 뜰 때까지 대조도 실패해 방송 중으로 남는다. 잘못 끝낸 방송은 1분 대조가 다시 시작한다
    private boolean isStillAvailable(String path) {
        try {
            return mediaMtxClient.isAvailable(path);
        } catch (RestClientException e) {
            log.warn("종료 알림의 송출 확인 실패 path={} cause={}", path, e.getClass().getSimpleName());
            return false;
        }
    }

    // 알림을 놓쳐도 1분 안에 맞춘다. MediaMTX API 오류는 그대로 던진다 —
    // 응답이 없는 것을 "송출이 하나도 없다"로 읽으면 진행 중 방송을 모두 끝내 버린다.
    // DB를 먼저 읽는다. 송출 목록을 먼저 읽으면 그 직후 시작한 방송이 "DB에만 있는 방송"으로 보여 끝나 버린다.
    // DB를 읽은 뒤 시작한 방송은 목록에만 있어 start를 부르지만 uk_broadcast_live_channel이 막는다
    public void reconcile() {
        List<LiveBroadcast> live = broadcastMapper.findLiveBroadcasts();
        Set<Long> liveChannelIds = live.stream().map(LiveBroadcast::channelId).collect(Collectors.toSet());
        Set<Long> available = new HashSet<>();
        for (String path : mediaMtxClient.findAvailablePaths()) {
            LivePath.channelIdOf(path).ifPresent(available::add);
        }
        for (long channelId : available) {
            if (!liveChannelIds.contains(channelId)) {
                start(channelId);
            }
        }
        for (LiveBroadcast broadcast : live) {
            if (!available.contains(broadcast.channelId())
                    && !mediaMtxClient.isAvailable("live/" + broadcast.channelId())) {
                end(broadcast.channelId(), broadcast.id());
            }
        }
        if (thumbnailFiles != null) {
            thumbnailFiles.deleteOffline(new HashSet<>(broadcastMapper.findLiveChannelIds()),
                    channelId -> broadcastMapper.findLiveIdByChannelId(channelId).isPresent());
        }
        reconcileChatLiveKeys();
    }

    // 먼저 조회하지 않고 넣는다. 이미 진행 중이면 uk_broadcast_live_channel 위반 — 서버 2대가 동시에 와도 하나만 남는다
    private void start(long channelId) {
        boolean started = false;
        try {
            broadcastMapper.insertLive(channelId);
            started = true;
        } catch (DuplicateKeyException alreadyLive) {
            // 같은 알림이 두 번 왔거나, 훅과 대조가 겹쳤다
        }
        if (redis != null) {
            var broadcastId = broadcastMapper.findLiveIdByChannelId(channelId);
            if (broadcastId.isPresent()) {
                openChat(channelId, broadcastId.get(), started);
                if (started) {
                    publish(new Started(broadcastId.get()));
                }
            }
        }
    }

    // 채널이 아니라 방송 ID로 끝낸다. 그사이 같은 채널이 다시 시작한 방송은 건드리지 않는다.
    // 훅과 대조가 함께 불러도 실제로 끝낸(UPDATE 1행) 쪽만 썸네일을 지우고 채팅을 닫는다.
    // 그쪽이 채팅을 닫기 전에 죽으면 1분 대조가 남은 키를 지운다
    private void end(long channelId, long broadcastId) {
        ViewerSnapshot.ViewerTotals totals = viewerSnapshot == null
                ? new ViewerSnapshot.ViewerTotals(null, null, null, null, null, null) : viewerSnapshot.readViewerTotals(broadcastId);
        Long chatParticipants = readChatParticipants(channelId, broadcastId);
        var metrics = new BroadcastMapper.EndMetrics(totals.peakViewers(), totals.averageViewers(), chatParticipants,
                totals.viewerSum(), totals.viewerSamples(), totals.viewers(), totals.plays());
        BooleanSupplier endLive = () -> broadcastMapper.endLive(broadcastId, metrics) == 1;
        boolean ended = thumbnailFiles == null ? endLive.getAsBoolean() : thumbnailFiles.end(channelId, endLive);
        if (!ended) {
            return;
        }
        try {
            deleteWatchNumbers(broadcastId);
            if (chatParticipants == null) {
                closeChatIfOffline(channelId);
            } else {
                closeChat(channelId, Long.toString(broadcastId));
            }
        } finally {
            publish(new Ended(broadcastId));
        }
    }

    // 값은 이미 broadcast에 남았다. 지우지 못한 키는 24시간 만료가 지우므로 채팅 닫기를 이어서 한다
    private void deleteWatchNumbers(long broadcastId) {
        if (viewerSnapshot == null) {
            return;
        }
        try {
            viewerSnapshot.deleteWatchNumbers(broadcastId);
        } catch (DataAccessException e) {
            log.warn("시청자 번호 삭제 실패 broadcastId={} cause={}", broadcastId, e.getClass().getSimpleName());
        }
    }

    private Long readChatParticipants(long channelId, long broadcastId) {
        return redis == null ? null : redis.execute(READ_CHAT_PARTICIPANTS,
                List.of(CHAT_LIVE_KEY_PREFIX + channelId, ChatService.participantsKey(channelId)),
                Long.toString(broadcastId));
    }

    private void openChat(long channelId, long broadcastId, boolean started) {
        redis.execute(START_CHAT, List.of(CHAT_LIVE_KEY_PREFIX + channelId, ChatService.participantsKey(channelId)),
                String.valueOf(broadcastId), String.valueOf(started), String.valueOf(channelId));
    }

    private void closeChat(long channelId, String generation) {
        redis.execute(END_CHAT, List.of(CHAT_LIVE_KEY_PREFIX + channelId, ChatService.participantsKey(channelId)),
                generation);
    }

    private void closeChatIfOffline(long channelId) {
        if (redis == null) {
            return;
        }
        // 이전 세대를 읽은 뒤 DB에서도 확인한다. 그사이에 새 세대가 열리면 END_CHAT의 비교가 보호한다.
        String generation = redis.opsForValue().get(CHAT_LIVE_KEY_PREFIX + channelId);
        if (generation != null && broadcastMapper.findLiveIdByChannelId(channelId).isEmpty()) {
            closeChat(channelId, generation);
        }
    }

    private void reconcileChatLiveKeys() {
        if (redis == null) {
            return;
        }
        Set<String> liveKeys = new HashSet<>();
        for (LiveBroadcast broadcast : broadcastMapper.findLiveBroadcasts()) {
            liveKeys.add(CHAT_LIVE_KEY_PREFIX + broadcast.channelId());
            openChat(broadcast.channelId(), broadcast.id(), false);
        }
        Set<String> existingKeys = redis.keys(CHAT_LIVE_KEY_PATTERN);
        if (existingKeys != null) {
            for (String key : existingKeys) {
                if (!liveKeys.contains(key)) {
                    long channelId = Long.parseLong(key.substring(CHAT_LIVE_KEY_PREFIX.length()));
                    String generation = redis.opsForValue().get(key);
                    if (generation != null && broadcastMapper.findLiveIdByChannelId(channelId).isEmpty()) {
                        closeChat(channelId, generation);
                    }
                }
            }
        }
    }
}
