package com.livestream.broadcast;

import com.livestream.channel.PublisherDisconnector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

// MediaMTX API(1.21, 내부 :9997). 호스트 포트로 열지 않는다 — 연결 목록의 query에 키가 그대로 있다(PRD channel).
// 모든 요청에 내부 비밀번호를 Basic 인증으로 싣는다. MediaMTX가 그 값을 키 확인 엔드포인트(action: api)로 물어본다(#26)
@Component
public class MediaMtxClient implements PublisherDisconnector {

    private static final Logger log = LoggerFactory.getLogger(MediaMtxClient.class);

    static final Duration PATH_STATS_TIMEOUT = Duration.ofMillis(500);
    // 경로 1,000개까지는 호출 한 번이다. 전체 상한은 5페이지 — 대조는 10초(호출당 2초), 집계는 2.5초(호출당 0.5초).
    // 넘으면 일부만 돌려주지 않고 API 오류와 같은 예외를 던진다
    private static final int PATHS_PER_PAGE = 1000;
    private static final int MAX_PATH_PAGES = 5;
    // 연결 1,000개까지는 호출 한 번이다. 상한 5페이지면 첫 페이지를 두 번 읽어 6번, 재발급이 최대 12초(호출당 2초) 기다린다
    private static final int CONNECTIONS_PER_PAGE = 1000;
    private static final int MAX_CONNECTION_PAGES = 5;

    // 세션 1,000개까지는 호출 한 번이다. 페이지 수 상한은 두지 않는다(PRD viewer V1: 마지막 페이지까지 읽는다)
    private static final int SESSIONS_PER_PAGE = 1000;

    private final RestClient restClient;
    private final RestClient pathStatsClient;

    MediaMtxClient(RestClient.Builder builder, @Value("${app.mediamtx.api-url}") String apiUrl,
                   @Value("${app.mediamtx.api-password:}") String apiPassword) {
        this.restClient = builder.baseUrl(apiUrl)
                .defaultHeaders(headers -> headers.setBasicAuth(MediaMtxApiAuthService.INTERNAL_USER, apiPassword))
                .build();

        var pathRequestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(PATH_STATS_TIMEOUT).build());
        pathRequestFactory.setReadTimeout(PATH_STATS_TIMEOUT);
        this.pathStatsClient = restClient.mutate().requestFactory(pathRequestFactory).build();
    }

    // live/{채널ID}로 송출 중인 RTMP 연결을 끊는다(스파이크 1절 E·F). 없으면 아무것도 하지 않는다.
    // 목록을 읽지 못하면 RestClientException을 그대로 던진다 — 재발급 쪽(StreamKeyService)이 받는다.
    // 키 확인이 끝났어도 영상 정보가 오기 전의 연결은 idle이고 경로가 비어 있다. ID는 송출을 시작한 뒤에도 같다
    @Override
    public Set<String> disconnect(long channelId) {
        List<RtmpConnection> connections = rtmpConnections();
        kickPublishers("재발급 직후", channelId, connections);
        return connections.stream()
                .filter(connection -> "idle".equals(connection.state()))
                .map(RtmpConnection::id)
                .collect(Collectors.toSet());
    }

    @Override
    public void disconnect(long channelId, Set<String> connectionIds) {
        kickPublishers("두 번째 확인에서", channelId, rtmpConnections().stream()
                .filter(connection -> connectionIds.contains(connection.id()))
                .toList());
    }

    // 끊기가 실패해도 던지지 않는다 — 던지면 재발급 쪽이 idle 연결을 받지 못해 두 번째 확인이 빠진다.
    // 예외 메시지는 남기지 않는다. 이유는 StreamKeyService.disconnectPublisher와 같다
    private void kickPublishers(String when, long channelId, List<RtmpConnection> connections) {
        String path = "live/" + channelId;
        Set<String> publisherIds = new LinkedHashSet<>();
        for (RtmpConnection connection : connections) {
            if ("publish".equals(connection.state()) && path.equals(connection.path())) {
                publisherIds.add(connection.id());
            }
        }
        for (String id : publisherIds) {
            try {
                restClient.post().uri("/v3/rtmpconns/kick/{id}", id).retrieve().toBodilessEntity();
            } catch (RestClientException e) {
                log.warn("{} 송출 연결을 끊지 못했다 channelId={} cause={}", when, channelId, e.getClass().getSimpleName());
            }
        }
    }

    // 뒤 페이지부터 읽는다. 목록은 연결된 순서라 읽는 사이 앞쪽 연결이 끊기면 뒤쪽 연결이 앞 페이지로 당겨진다.
    // 앞에서부터 읽으면 이미 읽은 페이지로 당겨진 연결이 빠진다. 뒤에서부터 읽으면 같은 연결이 두 번 나올 수는 있다
    private List<RtmpConnection> rtmpConnections() {
        RtmpConnections first = rtmpConnectionPage(0);
        if (first.pageCount() > MAX_CONNECTION_PAGES) {
            throw new RestClientException("MediaMTX 연결 목록이 " + MAX_CONNECTION_PAGES + "페이지를 넘는다");
        }
        if (first.pageCount() <= 1) {
            return first.items();
        }
        List<RtmpConnection> connections = new ArrayList<>();
        for (int page = first.pageCount() - 1; page >= 0; page--) {
            connections.addAll(rtmpConnectionPage(page).items());
        }
        return connections;
    }

    private RtmpConnections rtmpConnectionPage(int page) {
        return restClient.get()
                .uri("/v3/rtmpconns/list?itemsPerPage={size}&page={page}", CONNECTIONS_PER_PAGE, page)
                .retrieve().body(RtmpConnections.class);
    }

    // 지금 읽을 수 있는(available) 경로 이름. 1.21에서 ready의 새 이름이 available이다.
    // 모든 페이지를 읽는다. 한 페이지라도 실패하면 던진다 — 일부만 돌려주면 대조가 나머지 방송을 끝내 버린다
    List<String> findAvailablePaths() {
        return availablePaths(restClient).stream().map(PathItem::name).toList();
    }

    // 이 경로가 지금 송출 중인가. 목록을 페이지로 나눠 읽는 사이 경로가 늘거나 줄면 하나가 빠질 수 있어 종료 직전에 다시 본다.
    // 404(그런 경로 없음)만 "아니다"로 읽고, 그 밖의 오류는 그대로 던진다
    boolean isAvailable(String path) {
        try {
            return restClient.get().uri("/v3/paths/get/" + path).retrieve().body(PathItem.class).available();
        } catch (HttpClientErrorException.NotFound missing) {
            return false;
        }
    }

    List<PathItem> findPathStats() {
        return availablePaths(pathStatsClient);
    }

    private static List<PathItem> availablePaths(RestClient client) {
        List<PathItem> available = new ArrayList<>();
        int page = 0;
        Paths current;
        do {
            if (page == MAX_PATH_PAGES) {
                throw new RestClientException("MediaMTX 경로 목록이 " + MAX_PATH_PAGES + "페이지를 넘는다");
            }
            current = client.get().uri("/v3/paths/list?itemsPerPage={size}&page={page}", PATHS_PER_PAGE, page)
                    .retrieve().body(Paths.class);
            current.items().stream().filter(PathItem::available).forEach(available::add);
            page++;
        } while (page < current.pageCount());
        return available;
    }

    // 시청 세션 전부(#39). ?page=0부터 응답의 pageCount 직전 페이지까지 읽는다(MediaMTX 페이지 번호는 0부터).
    // API 오류는 RestClientException 그대로 던진다
    List<HlsSession> findHlsSessions() {
        List<HlsSession> sessions = new ArrayList<>();
        int page = 0;
        HlsSessions current;
        do {
            current = restClient.get().uri("/v3/hlssessions/list?itemsPerPage={size}&page={page}", SESSIONS_PER_PAGE, page)
                    .retrieve().body(HlsSessions.class);
            sessions.addAll(current.items());
            page++;
        } while (page < current.pageCount());
        return sessions;
    }

    public void startRecording(long channelId, long broadcastId) {
        String path = "live/" + channelId;
        var body = new RecordingConfig(true, "/recordings/" + broadcastId + "/%path/%s-%f");
        try {
            restClient.post().uri("/v3/config/paths/add/" + path).body(body).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.BadRequest exists) {
            restClient.patch().uri("/v3/config/paths/patch/" + path).body(body).retrieve().toBodilessEntity();
        }
    }

    public void stopRecording(long channelId) {
        try {
            restClient.delete().uri("/v3/config/paths/delete/live/" + channelId).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.NotFound stopped) {
            // 다른 앱이 이미 껐다.
        }
    }

    public Map<Long, String> recordingPaths() {
        Map<Long, String> paths = new HashMap<>();
        for (int page = 0; page < MAX_PATH_PAGES; page++) {
            var current = restClient.get().uri("/v3/config/paths/list?itemsPerPage={size}&page={page}",
                    PATHS_PER_PAGE, page).retrieve().body(RecordingPaths.class);
            for (var entry : current.items()) {
                if (entry.record() && entry.recordPath() != null) {
                    LivePath.channelIdOf(entry.name()).ifPresent(id -> paths.put(id, entry.recordPath()));
                }
            }
            if (page + 1 >= current.pageCount()) {
                return paths;
            }
        }
        throw new RestClientException("녹화 경로 목록 상한 초과");
    }

    record RecordingConfig(boolean record, String recordPath) {}
    record RecordingPath(String name, boolean record, String recordPath) {}
    record RecordingPaths(int pageCount, List<RecordingPath> items) {}

    // 필요한 필드만 읽는다. query(키가 들어 있다)는 받지 않는다
    record RtmpConnections(int pageCount, List<RtmpConnection> items) {
    }

    record RtmpConnection(String id, String state, String path) {
    }

    record Paths(int pageCount, List<PathItem> items) {
    }

    record PathItem(String name, boolean available, Long inboundBytes, List<PathTrack> tracks2) {
        CodecProps resolution() {
            if (tracks2 != null) {
                for (PathTrack track : tracks2) {
                    CodecProps props = track.codecProps();
                    if (props != null && props.width() != null && props.height() != null) {
                        return props;
                    }
                }
            }
            return new CodecProps(null, null);
        }
    }

    record PathTrack(CodecProps codecProps) {
    }

    record CodecProps(Integer width, Integer height) {
    }

    // 주소는 회차 집계에서 IP별 한도를 적용하는 데 사용하며 저장·로그하지 않는다.
    // query에는 시청자가 넣은 값이 그대로 있다. WatchNumbers로만 읽고 로그하지 않는다(#179)
    record HlsSessions(int pageCount, List<HlsSession> items) {
    }

    record HlsSession(String id, String path, String remoteAddr, long outboundBytes, String query) {
    }
}
