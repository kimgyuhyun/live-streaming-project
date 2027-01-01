package com.livestream.broadcast;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

// 동시 시청자 수 한 회차 집계(PRD viewer V1). 새 세션과 바이트가 증가한 세션을 세어 진행 중 방송별로 판에 쓴다.
@Component
class ViewerCounter {

    private static final Logger log = LoggerFactory.getLogger(ViewerCounter.class);
    private static final Duration PUBLISH_RESERVE = Duration.ofMillis(250);

    private final MediaMtxClient mediaMtxClient;
    private final BroadcastMapper broadcastMapper;
    private final ViewerSnapshot viewerSnapshot;
    private final int maxSessionsPerIp;

    ViewerCounter(MediaMtxClient mediaMtxClient, BroadcastMapper broadcastMapper, ViewerSnapshot viewerSnapshot,
                  @Value("${app.viewer.max-sessions-per-ip}") int maxSessionsPerIp) {
        this.mediaMtxClient = mediaMtxClient;
        this.broadcastMapper = broadcastMapper;
        this.viewerSnapshot = viewerSnapshot;
        this.maxSessionsPerIp = maxSessionsPerIp;
    }

    // 잠금을 못 잡으면(다른 서버가 이번 회차를 센다) 아무것도 하지 않는다.
    // MediaMTX 호출이 실패하면 마지막 성공 회차의 판과 바이트를 유지한다.
    // 세션 주소(remoteAddr)는 남기지 않는다. 예외 메시지도 남기지 않는다(MediaMTX 응답 조각이 섞일 수 있다)
    void aggregate() {
        String ownerToken = UUID.randomUUID().toString();
        if (!viewerSnapshot.tryLock(ownerToken)) {
            return;
        }
        long startedAt = System.nanoTime();
        List<MediaMtxClient.HlsSession> sessions;
        try {
            sessions = mediaMtxClient.findHlsSessions();
        } catch (RestClientException e) {
            log.warn("시청자 수 집계 실패 cause={} elapsedMs={}", e.getClass().getSimpleName(), elapsedMs(startedAt));
            return;
        }
        Map<String, Long> previousBytes = viewerSnapshot.readSessionBytes();
        Map<String, Long> sessionBytes = new HashMap<>();
        List<MediaMtxClient.HlsSession> activeSessions = new ArrayList<>();
        for (MediaMtxClient.HlsSession session : sessions) {
            String id = session.id();
            long outboundBytes = session.outboundBytes();
            sessionBytes.put(id, outboundBytes);
            Long previous = previousBytes.get(id);
            if (previous == null || outboundBytes > previous) {
                activeSessions.add(session);
            }
        }
        Map<Long, Long> sessionsByChannel = countByChannel(activeSessions);
        List<LiveBroadcast> live = broadcastMapper.findLiveBroadcasts();
        Map<Long, Long> countsByBroadcast = new HashMap<>();
        for (LiveBroadcast broadcast : live) {
            countsByBroadcast.put(broadcast.id(), sessionsByChannel.getOrDefault(broadcast.channelId(), 0L));
        }
        // 선택 지표가 느려도 기존 시청자 판을 공개할 시간을 남긴다.
        long elapsed = elapsedMs(startedAt);
        boolean canReadPaths = elapsed + MediaMtxClient.PATH_STATS_TIMEOUT.toMillis() + PUBLISH_RESERVE.toMillis()
                < ViewerSnapshot.LOCK_TTL.toMillis();
        Map<Long, ViewerSnapshot.PathSample> pathSamples = canReadPaths ? readPathSamples() : Map.of();
        boolean published = pathSamples.isEmpty()
                ? viewerSnapshot.write(ownerToken, live, countsByBroadcast, sessionBytes)
                : viewerSnapshot.write(ownerToken, live, countsByBroadcast, sessionBytes, pathSamples);
        if (published) {
            addWatchNumbers(live, activeSessions);
            log.info("시청자 수 집계 sessions={} broadcasts={} elapsedMs={}", sessions.size(), live.size(),
                    elapsedMs(startedAt));
        } else {
            log.warn("시청자 수 집계를 공개하지 못함 sessions={} broadcasts={} elapsedMs={}", sessions.size(), live.size(),
                    elapsedMs(startedAt));
        }
    }

    // 동시 시청자 수는 이미 공개했다. 통계가 실패해도 다음 회차가 같은 번호를 다시 넣으므로 로그만 남긴다.
    // 예외 메시지는 남기지 않는다(번호가 섞일 수 있다)
    private void addWatchNumbers(List<LiveBroadcast> live, List<MediaMtxClient.HlsSession> activeSessions) {
        try {
            viewerSnapshot.addWatchNumbers(live, watchNumbersByBroadcast(live, activeSessions));
        } catch (DataAccessException e) {
            log.warn("시청자 번호 집계 실패 cause={}", e.getClass().getSimpleName());
        }
    }

    // 방송ID → 셀 번호(PRD viewer V9). 영상을 받았고 번호가 맞는 세션만 남긴 다음 같은 채널·같은 IP에서 maxSessionsPerIp개까지 고른다.
    // 세션 id 순으로 골라 회차마다 다른 세션이 뽑히지 않게 한다
    private Map<Long, List<WatchNumbers>> watchNumbersByBroadcast(List<LiveBroadcast> live,
                                                                  List<MediaMtxClient.HlsSession> activeSessions) {
        Map<Long, Map<String, List<WatchNumbers>>> numbersByChannelAndIp = new HashMap<>();
        activeSessions.stream().filter(session -> session.outboundBytes() > 0)
                .sorted(Comparator.comparing(MediaMtxClient.HlsSession::id))
                .forEach(session -> {
                    Optional<WatchNumbers> numbers = WatchNumbers.from(session.query());
                    if (numbers.isPresent()) {
                        LivePath.channelIdOf(session.path()).ifPresent(channelId -> numbersByChannelAndIp
                                .computeIfAbsent(channelId, id -> new HashMap<>())
                                .computeIfAbsent(ipOf(session.remoteAddr()), ip -> new ArrayList<>())
                                .add(numbers.get()));
                    }
                });
        Map<Long, List<WatchNumbers>> numbersByBroadcast = new HashMap<>();
        for (LiveBroadcast broadcast : live) {
            numbersByBroadcast.put(broadcast.id(),
                    numbersByChannelAndIp.getOrDefault(broadcast.channelId(), Map.of()).values().stream()
                            .flatMap(numbers -> numbers.stream().limit(maxSessionsPerIp)).toList());
        }
        return numbersByBroadcast;
    }

    private Map<Long, ViewerSnapshot.PathSample> readPathSamples() {
        try {
            List<MediaMtxClient.PathItem> paths = mediaMtxClient.findPathStats();
            long sampledAt = System.currentTimeMillis();
            Map<Long, ViewerSnapshot.PathSample> samples = new HashMap<>();
            for (MediaMtxClient.PathItem path : paths) {
                if (path.inboundBytes() == null) {
                    continue;
                }
                LivePath.channelIdOf(path.name()).ifPresent(channelId -> {
                    MediaMtxClient.CodecProps resolution = path.resolution();
                    samples.put(channelId, new ViewerSnapshot.PathSample(resolution.width(), resolution.height(),
                            path.inboundBytes(), sampledAt));
                });
            }
            return samples;
        } catch (RestClientException e) {
            log.warn("송출 지표 집계 실패 cause={}", e.getClass().getSimpleName());
            return Map.of();
        }
    }

    // 채널ID → 센 세션 수. 같은 채널에서 같은 IP의 세션은 maxSessionsPerIp개까지만 센다(#40)
    // IP는 이 메서드 안의 지역 맵에서만 쓰고 버린다 — 판·로그로 나가는 것은 채널별 수뿐이다
    private Map<Long, Long> countByChannel(List<MediaMtxClient.HlsSession> sessions) {
        Map<Long, Map<String, Long>> sessionsByChannelAndIp = new HashMap<>();
        for (MediaMtxClient.HlsSession session : sessions) {
            LivePath.channelIdOf(session.path()).ifPresent(channelId -> sessionsByChannelAndIp
                    .computeIfAbsent(channelId, id -> new HashMap<>())
                    .merge(ipOf(session.remoteAddr()), 1L, Long::sum));
        }
        Map<Long, Long> counts = new HashMap<>();
        sessionsByChannelAndIp.forEach((channelId, sessionsByIp) -> counts.put(channelId,
                sessionsByIp.values().stream().mapToLong(count -> Math.min(count, maxSessionsPerIp)).sum()));
        return counts;
    }

    // remoteAddr는 "주소:포트"(IPv6는 "[주소]:포트"). 탭마다 포트가 달라 포트를 떼야 같은 IP로 묶인다
    private static String ipOf(String remoteAddr) {
        return remoteAddr.substring(0, remoteAddr.lastIndexOf(':'));
    }

    private static long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000;
    }
}
