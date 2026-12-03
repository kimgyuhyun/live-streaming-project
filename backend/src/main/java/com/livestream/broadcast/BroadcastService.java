package com.livestream.broadcast;

import com.livestream.chat.ChatService;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

// 방송 시작·종료(PRD channel C2). MediaMTX 훅과 1분 대조가 같은 처리 함수(start·end)를 쓰고, 둘 다 멱등이다
@Service
public class BroadcastService {

    private static final String CHAT_LIVE_KEY_PREFIX = "chat:live:";
    private static final String CHAT_LIVE_KEY_PATTERN = CHAT_LIVE_KEY_PREFIX + "*";

    private static final RedisScript<Long> START_CHAT = RedisScript.of("""
            if ARGV[1] == 'true' then
                redis.call('DEL', KEYS[2])
            end
            redis.call('SET', KEYS[1], 'true')
            return 1
            """, Long.class);

    private final BroadcastMapper broadcastMapper;
    private final MediaMtxClient mediaMtxClient;
    private final StringRedisTemplate redis;

    @Autowired
    BroadcastService(BroadcastMapper broadcastMapper, MediaMtxClient mediaMtxClient, StringRedisTemplate redis) {
        this.broadcastMapper = broadcastMapper;
        this.mediaMtxClient = mediaMtxClient;
        this.redis = redis;
    }

    BroadcastService(BroadcastMapper broadcastMapper, MediaMtxClient mediaMtxClient) {
        this(broadcastMapper, mediaMtxClient, null);
    }

    // runOnAvailable. live/{채널ID}가 아니면(720/7 등) 아무것도 하지 않는다
    public void onAvailable(String path) {
        LivePath.channelIdOf(path).ifPresent(this::start);
    }

    // runOnUnavailable
    public void onUnavailable(String path) {
        LivePath.channelIdOf(path).ifPresent(this::end);
    }

    // 알림을 놓쳐도 1분 안에 맞춘다. MediaMTX API 오류는 그대로 던진다 —
    // 응답이 없는 것을 "송출이 하나도 없다"로 읽으면 진행 중 방송을 모두 끝내 버린다
    public void reconcile() {
        Set<Long> available = new HashSet<>();
        for (String path : mediaMtxClient.findAvailablePaths()) {
            LivePath.channelIdOf(path).ifPresent(available::add);
        }
        List<Long> live = broadcastMapper.findLiveChannelIds();
        for (long channelId : available) {
            if (!live.contains(channelId)) {
                start(channelId);
            }
        }
        for (long channelId : live) {
            if (!available.contains(channelId)) {
                end(channelId);
            }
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
            redis.execute(START_CHAT, List.of(CHAT_LIVE_KEY_PREFIX + channelId, ChatService.participantsKey(channelId)),
                    String.valueOf(started));
        }
    }

    private void end(long channelId) {
        broadcastMapper.endLive(channelId);
        if (redis != null) {
            redis.delete(List.of(CHAT_LIVE_KEY_PREFIX + channelId, ChatService.participantsKey(channelId)));
        }
    }

    private void reconcileChatLiveKeys() {
        if (redis == null) {
            return;
        }
        Set<String> liveKeys = new HashSet<>();
        for (long channelId : broadcastMapper.findLiveChannelIds()) {
            liveKeys.add(CHAT_LIVE_KEY_PREFIX + channelId);
            redis.opsForValue().set(CHAT_LIVE_KEY_PREFIX + channelId, "true");
        }
        Set<String> existingKeys = redis.keys(CHAT_LIVE_KEY_PATTERN);
        if (existingKeys != null) {
            for (String key : existingKeys) {
                if (!liveKeys.contains(key)) {
                    long channelId = Long.parseLong(key.substring(CHAT_LIVE_KEY_PREFIX.length()));
                    redis.delete(List.of(key, ChatService.participantsKey(channelId)));
                }
            }
        }
    }
}
