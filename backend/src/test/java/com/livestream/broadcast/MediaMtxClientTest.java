package com.livestream.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.livestream.broadcast.MediaMtxClient.HlsSession;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

// 실제 MediaMTX를 부르지 않는다. MockRestServiceServer가 RestClient의 요청을 받아 정해 둔 응답을 준다
@ExtendWith(OutputCaptureExtension.class)
class MediaMtxClientTest {

    private static final String API = "http://mediamtx.test:9997";
    private static final String LIST = API + "/v3/rtmpconns/list";
    private static final String LIST_FIRST_PAGE = LIST + "?itemsPerPage=1000&page=0";
    private static final String INTERNAL_PASSWORD = "internal-Pw_123";
    // Basic 인증 값은 "사용자:비밀번호"의 Base64
    private static final String BASIC_AUTH = "Basic " + Base64.getEncoder()
            .encodeToString(("spring:" + INTERNAL_PASSWORD).getBytes(StandardCharsets.UTF_8));

    private MockRestServiceServer server;
    private MediaMtxClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new MediaMtxClient(builder, API, INTERNAL_PASSWORD);
    }

    // 1.21 응답 모양(스파이크 1절 E). 실제 응답에는 query에 키가 그대로 있다
    private static String connections(String... items) {
        return "{\"pageCount\":1,\"itemCount\":" + items.length + ",\"items\":[" + String.join(",", items) + "]}";
    }

    private static String connectionPage(int pageCount, String... items) {
        return "{\"itemCount\":101,\"pageCount\":" + pageCount + ",\"items\":[" + String.join(",", items) + "]}";
    }

    private static String connection(String id, String state, String path) {
        return "{\"id\":\"" + id + "\",\"created\":\"2026-11-21T00:00:00Z\",\"remoteAddr\":\"172.18.0.1:50000\","
                + "\"state\":\"" + state + "\",\"path\":\"" + path + "\",\"query\":\"key=secret\","
                + "\"bytesReceived\":1,\"bytesSent\":0}";
    }

    // 1.21 /v3/paths/list 모양(issue-11.md 1.21 확인 사항). available이 1.21에서 ready의 새 이름이다
    private static String path(String name, boolean available) {
        return "{\"name\":\"" + name + "\",\"confName\":\"all_others\",\"ready\":" + available + ","
                + "\"available\":" + available + ",\"online\":" + available + ","
                + "\"source\":{\"type\":\"rtmpConn\",\"id\":\"x\"},\"tracks\":[\"H264\"],\"readers\":[]}";
    }

    private static String pathPage(int pageCount, String... items) {
        return "{\"itemCount\":101,\"pageCount\":" + pageCount + ",\"items\":[" + String.join(",", items) + "]}";
    }

    // 1.21 /v3/hlssessions/list 모양(로컬 도커 실측, #39). 페이지 번호는 0부터, 세션이 없으면 pageCount 0
    private static String sessionPage(int pageCount, String... items) {
        return "{\"itemCount\":" + items.length + ",\"pageCount\":" + pageCount + ",\"items\":["
                + String.join(",", items) + "]}";
    }

    private static String session(String path, String remoteAddr) {
        return session("s", path, remoteAddr, 413L);
    }

    private static String session(String id, String path, String remoteAddr, long outboundBytes) {
        return "{\"id\":\"" + id + "\",\"created\":\"2026-11-27T22:05:39Z\",\"remoteAddr\":\"" + remoteAddr + "\","
                + "\"path\":\"" + path + "\",\"query\":\"\",\"user\":\"\",\"expiresAt\":null,"
                + "\"userAgent\":\"curl/8.14.1\",\"isCDN\":false,\"outboundBytes\":" + outboundBytes + "}";
    }

    @Nested
    @DisplayName("MediaMtxClient.findHlsSessions")
    class FindHlsSessions {

        private static final String SESSIONS = API + "/v3/hlssessions/list";

        @Test
        @DisplayName("should return the path and remote address of each session")
        void returnsPathAndRemoteAddress() {
            server.expect(requestTo(startsWith(SESSIONS))).andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(sessionPage(1, session("live/7", "172.18.0.9:41000"),
                            session("live/8", "172.18.0.9:41002")), MediaType.APPLICATION_JSON));

            assertThat(client.findHlsSessions()).containsExactly(
                    new HlsSession("s", "live/7", "172.18.0.9:41000", 413L, ""),
                    new HlsSession("s", "live/8", "172.18.0.9:41002", 413L, ""));
        }

        @Test
        @DisplayName("should return the query of each session when MediaMTX lists it")
        void returnsQuery() {
            String withQuery = session("live/7", "172.18.0.9:41000").replace("\"query\":\"\"", "\"query\":\"p=play&v=viewer\"");
            server.expect(requestTo(startsWith(SESSIONS)))
                    .andRespond(withSuccess(sessionPage(1, withQuery), MediaType.APPLICATION_JSON));

            assertThat(client.findHlsSessions()).extracting(HlsSession::query).containsExactly("p=play&v=viewer");
        }

        @Test
        @DisplayName("should ask for 1000 sessions per page")
        void asksForThousandSessionsPerPage() {
            server.expect(requestTo(SESSIONS + "?itemsPerPage=1000&page=0"))
                    .andRespond(withSuccess(sessionPage(1, session("live/7", "a:1")), MediaType.APPLICATION_JSON));

            assertThat(client.findHlsSessions()).hasSize(1);
        }

        @Test
        @DisplayName("should read every page when the session list has 3 pages")
        void readsEveryPage() {
            server.expect(requestTo(startsWith(SESSIONS))).andExpect(queryParam("page", "0"))
                    .andRespond(withSuccess(sessionPage(3, session("live/7", "a:1")), MediaType.APPLICATION_JSON));
            server.expect(requestTo(startsWith(SESSIONS))).andExpect(queryParam("page", "1"))
                    .andRespond(withSuccess(sessionPage(3, session("live/7", "a:2")), MediaType.APPLICATION_JSON));
            server.expect(requestTo(startsWith(SESSIONS))).andExpect(queryParam("page", "2"))
                    .andRespond(withSuccess(sessionPage(3, session("live/8", "a:3")), MediaType.APPLICATION_JSON));

            assertThat(client.findHlsSessions()).extracting(MediaMtxClient.HlsSession::remoteAddr)
                    .containsExactly("a:1", "a:2", "a:3");
        }

        @Test
        @DisplayName("should read session id and long outbound bytes from every session page")
        void readsSessionIdsAndLongByteTotals() {
            server.expect(requestTo(startsWith(SESSIONS))).andExpect(queryParam("page", "0"))
                    .andRespond(withSuccess(sessionPage(2, session("s1", "live/7", "a:1", 4_294_967_296L)),
                            MediaType.APPLICATION_JSON));
            server.expect(requestTo(startsWith(SESSIONS))).andExpect(queryParam("page", "1"))
                    .andRespond(withSuccess(sessionPage(2, session("s2", "live/8", "a:2", 0L)),
                            MediaType.APPLICATION_JSON));

            assertThat(client.findHlsSessions()).extracting(HlsSession::id, HlsSession::outboundBytes)
                    .containsExactly(tuple("s1", 4_294_967_296L), tuple("s2", 0L));
        }

        @Test
        @DisplayName("should return no sessions after a single request when the list reports 0 pages")
        void returnsNothingForZeroPages() {
            // 두 번째 요청이 오면 MockRestServiceServer가 예상하지 못한 요청으로 실패시킨다
            server.expect(requestTo(startsWith(SESSIONS))).andExpect(queryParam("page", "0"))
                    .andRespond(withSuccess(sessionPage(0), MediaType.APPLICATION_JSON));

            assertThat(client.findHlsSessions()).isEmpty();
        }

        @Test
        @DisplayName("should throw when the MediaMTX API responds with an error")
        void throwsOnApiError() {
            server.expect(requestTo(startsWith(SESSIONS))).andRespond(withServerError());

            assertThatThrownBy(() -> client.findHlsSessions()).isInstanceOf(HttpServerErrorException.class);
        }
    }

    @Nested
    @DisplayName("MediaMtxClient.findAvailablePaths")
    class FindAvailablePaths {

        private static final String PATHS = API + "/v3/paths/list";

        @Test
        @DisplayName("should return the names of the available paths")
        void returnsAvailablePaths() {
            server.expect(requestTo(startsWith(PATHS))).andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(connections(path("live/7", true), path("live/8", true)),
                            MediaType.APPLICATION_JSON));

            assertThat(client.findAvailablePaths()).containsExactly("live/7", "live/8");
        }

        @Test
        @DisplayName("should send the internal user and password as basic auth when listing paths")
        void sendsBasicAuthWhenListingPaths() {
            server.expect(requestTo(startsWith(PATHS))).andExpect(header(HttpHeaders.AUTHORIZATION, BASIC_AUTH))
                    .andRespond(withSuccess(connections(), MediaType.APPLICATION_JSON));

            client.findAvailablePaths();

            server.verify();
        }

        // 실제 1.21.4에 방송 101개를 띄우면 첫 응답은 itemCount 101, pageCount 2, items 100개다
        @Test
        @DisplayName("should return the paths of every page when the path list has 2 pages")
        void readsEveryPage() {
            server.expect(requestTo(startsWith(PATHS))).andExpect(queryParam("page", "0"))
                    .andRespond(withSuccess(pathPage(2, path("live/7", true)), MediaType.APPLICATION_JSON));
            server.expect(requestTo(startsWith(PATHS))).andExpect(queryParam("page", "1"))
                    .andRespond(withSuccess(pathPage(2, path("live/8", true)), MediaType.APPLICATION_JSON));

            assertThat(client.findAvailablePaths()).containsExactly("live/7", "live/8");
        }

        @Test
        @DisplayName("should throw instead of returning a partial list when the path list has more than 5 pages")
        void throwsWhenTooManyPages() {
            server.expect(ExpectedCount.times(5), requestTo(startsWith(PATHS)))
                    .andRespond(withSuccess(pathPage(6, path("live/7", true)), MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> client.findAvailablePaths()).isInstanceOf(RestClientException.class);
        }

        @Test
        @DisplayName("should throw instead of returning a partial list when a later page fails")
        void throwsWhenLaterPageFails() {
            server.expect(requestTo(startsWith(PATHS))).andExpect(queryParam("page", "0"))
                    .andRespond(withSuccess(pathPage(2, path("live/7", true)), MediaType.APPLICATION_JSON));
            server.expect(requestTo(startsWith(PATHS))).andExpect(queryParam("page", "1"))
                    .andRespond(withServerError());

            assertThatThrownBy(() -> client.findAvailablePaths()).isInstanceOf(HttpServerErrorException.class);
        }

        @Test
        @DisplayName("should leave out paths that are not available")
        void leavesOutUnavailablePaths() {
            server.expect(requestTo(startsWith(PATHS)))
                    .andRespond(withSuccess(connections(path("live/7", false), path("live/8", true)),
                            MediaType.APPLICATION_JSON));

            assertThat(client.findAvailablePaths()).containsExactly("live/8");
        }

        @Test
        @DisplayName("should throw when the MediaMTX API responds with an error")
        void throwsOnApiError() {
            server.expect(requestTo(startsWith(PATHS))).andRespond(withServerError());

            assertThatThrownBy(() -> client.findAvailablePaths()).isInstanceOf(HttpServerErrorException.class);
        }
    }

    @Nested
    @DisplayName("MediaMtxClient.isAvailable")
    class IsAvailable {

        private static final String PATH = API + "/v3/paths/get/live/7";

        @Test
        @DisplayName("should return true when the path is available")
        void returnsTrueWhenAvailable() {
            server.expect(requestTo(PATH)).andRespond(withSuccess(path("live/7", true), MediaType.APPLICATION_JSON));

            assertThat(client.isAvailable("live/7")).isTrue();
        }

        // 보는 사람만 남아 있으면 경로는 있지만 available이 false다
        @Test
        @DisplayName("should return false when the path exists but is not available")
        void returnsFalseWhenNotAvailable() {
            server.expect(requestTo(PATH)).andRespond(withSuccess(path("live/7", false), MediaType.APPLICATION_JSON));

            assertThat(client.isAvailable("live/7")).isFalse();
        }

        @Test
        @DisplayName("should return false when MediaMTX answers 404 path not found")
        void returnsFalseWhenPathIsMissing() {
            server.expect(requestTo(PATH)).andRespond(withResourceNotFound()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"status\":\"error\",\"error\":\"path not found\"}"));

            assertThat(client.isAvailable("live/7")).isFalse();
        }

        @Test
        @DisplayName("should throw instead of answering false when the MediaMTX API responds with an error")
        void throwsOnApiError() {
            server.expect(requestTo(PATH)).andRespond(withServerError());

            assertThatThrownBy(() -> client.isAvailable("live/7")).isInstanceOf(HttpServerErrorException.class);
        }
    }

    @Nested
    @DisplayName("MediaMtxClient.disconnect")
    class Disconnect {

        // 연결 목록 요청에 몇 번이든 페이지 번호대로 답한다(page가 없으면 0)
        private void serveConnectionPages(IntFunction<String> pages) {
            RestClient.Builder builder = RestClient.builder();
            server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
            client = new MediaMtxClient(builder, API, INTERNAL_PASSWORD);
            server.expect(ExpectedCount.manyTimes(), requestTo(startsWith(LIST))).andRespond(request -> {
                String page = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("page");
                return withSuccess(pages.apply(page == null ? 0 : Integer.parseInt(page)), MediaType.APPLICATION_JSON)
                        .createResponse(request);
            });
        }

        @Test
        @DisplayName("should kick the connection publishing to live and the channel id")
        void kicksPublisher() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(connections(
                            connection("other", "publish", "live/70"),
                            connection("target", "publish", "live/7")), MediaType.APPLICATION_JSON));
            server.expect(requestTo(API + "/v3/rtmpconns/kick/target")).andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess());

            client.disconnect(7);

            server.verify();
        }

        @Test
        @DisplayName("should send the internal user and password as basic auth when listing and kicking connections")
        void sendsBasicAuthWhenListingAndKicking() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andExpect(header(HttpHeaders.AUTHORIZATION, BASIC_AUTH))
                    .andRespond(withSuccess(connections(connection("target", "publish", "live/7")),
                            MediaType.APPLICATION_JSON));
            server.expect(requestTo(API + "/v3/rtmpconns/kick/target"))
                    .andExpect(header(HttpHeaders.AUTHORIZATION, BASIC_AUTH))
                    .andRespond(withSuccess());

            client.disconnect(7);

            server.verify();
        }

        // 실제 1.21.4에 연결 101개를 열면 첫 응답은 itemCount 101, pageCount 2이고 가장 늦게 붙은 연결은 둘째 페이지에 있다
        @Test
        @DisplayName("should kick the publisher when it is on the second page of the connection list")
        void kicksPublisherOnSecondPage() {
            serveConnectionPages(page -> page == 1
                    ? connectionPage(2, connection("target", "publish", "live/7"))
                    : connectionPage(2, connection("other", "publish", "live/8")));
            server.expect(requestTo(API + "/v3/rtmpconns/kick/target")).andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess());

            client.disconnect(7);

            server.verify();
        }

        // 첫 응답 뒤에 앞쪽 연결이 끊겨, 둘째 페이지에 있던 송출이 첫 페이지로 당겨진다
        @Test
        @DisplayName("should kick the publisher when it moves to the previous page while the list is being read")
        void kicksPublisherMovedToPreviousPage() {
            AtomicBoolean firstRead = new AtomicBoolean(true);
            serveConnectionPages(page -> {
                if (firstRead.getAndSet(false)) {
                    return connectionPage(2, connection("closing", "publish", "live/8"));
                }
                return page == 0 ? connectionPage(1, connection("target", "publish", "live/7")) : connectionPage(1);
            });
            server.expect(requestTo(API + "/v3/rtmpconns/kick/target")).andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess());

            client.disconnect(7);

            server.verify();
        }

        // 둘째 페이지에서 읽은 송출이 첫 페이지로 당겨져 한 번 더 보인다. 이미 끊은 연결을 또 끊으면 MediaMTX가 404를 준다
        @Test
        @DisplayName("should kick the publisher once when it appears on two pages")
        void kicksPublisherSeenTwiceOnce() {
            serveConnectionPages(page -> connectionPage(2, connection("target", "publish", "live/7")));
            server.expect(ExpectedCount.once(), requestTo(API + "/v3/rtmpconns/kick/target"))
                    .andRespond(withSuccess());

            client.disconnect(7);

            server.verify();
        }

        @Test
        @DisplayName("should throw when the connection list has more than 5 pages")
        void throwsWhenTooManyPages() {
            serveConnectionPages(page -> connectionPage(6, connection("other", "publish", "live/8")));

            assertThatThrownBy(() -> client.disconnect(7)).isInstanceOf(RestClientException.class);
        }

        @Test
        @DisplayName("should kick nothing when no connection publishes to that path")
        void kicksNothingWithoutPublisher() {
            // 같은 경로의 시청 연결(read)과 다른 경로의 송출은 끊지 않는다. 기대하지 않은 요청이 오면 실패한다
            server.expect(requestTo(LIST_FIRST_PAGE)).andExpect(method(HttpMethod.GET))
                    .andRespond(withSuccess(connections(
                            connection("reader", "read", "live/7"),
                            connection("other", "publish", "live/8")), MediaType.APPLICATION_JSON));

            client.disconnect(7);

            server.verify();
        }

        @Test
        @DisplayName("should throw when the MediaMTX API responds with an error")
        void throwsOnApiError() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withServerError());

            assertThatThrownBy(() -> client.disconnect(7)).isInstanceOf(HttpServerErrorException.class);
        }

        // 송출을 시작하기 전의 연결은 경로가 비어 있다
        @Test
        @DisplayName("should return only the ids of the connections that have not started publishing or reading")
        void returnsIdleConnectionIds() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withSuccess(connections(
                    connection("waiting", "idle", ""),
                    connection("reader", "read", "live/7"),
                    connection("other", "publish", "live/8")), MediaType.APPLICATION_JSON));

            assertThat(client.disconnect(7)).containsExactly("waiting");
        }

        @Test
        @DisplayName("should return the ids of the idle connections on every page")
        void returnsIdleConnectionIdsOfEveryPage() {
            serveConnectionPages(page -> connectionPage(3, connection("waiting-" + page, "idle", "")));

            assertThat(client.disconnect(7)).containsExactlyInAnyOrder("waiting-0", "waiting-1", "waiting-2");
        }

        // 목록을 읽은 뒤 송출이 스스로 끊기면 MediaMTX가 404를 준다
        @Test
        @DisplayName("should still return the ids of the idle connections when kicking the publisher fails")
        void returnsIdleConnectionIdsWhenKickFails() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withSuccess(connections(
                    connection("target", "publish", "live/7"),
                    connection("waiting", "idle", "")), MediaType.APPLICATION_JSON));
            server.expect(requestTo(API + "/v3/rtmpconns/kick/target")).andRespond(withResourceNotFound());

            assertThat(client.disconnect(7)).containsExactly("waiting");
            server.verify();
        }

        // 예외 메시지에는 응답 본문이 들어 있다
        @Test
        @DisplayName("should log the first disconnection with only the channel id and the exception type when kicking fails")
        void logsKickFailureWithoutMessage(CapturedOutput output) {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withSuccess(
                    connections(connection("target", "publish", "live/7")), MediaType.APPLICATION_JSON));
            server.expect(requestTo(API + "/v3/rtmpconns/kick/target")).andRespond(withServerError().body("key=secret"));

            client.disconnect(7);

            assertThat(output).contains("WARN", "재발급 직후 송출 연결을 끊지 못했다 channelId=7 cause=InternalServerError")
                    .doesNotContain("secret");
        }
    }

    @Nested
    @DisplayName("MediaMtxClient.disconnect among connections")
    class DisconnectAmongConnections {

        @Test
        @DisplayName("should kick the given connection when it now publishes to the channel")
        void kicksGivenConnection() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withSuccess(
                    connections(connection("waiting", "publish", "live/7")), MediaType.APPLICATION_JSON));
            server.expect(requestTo(API + "/v3/rtmpconns/kick/waiting")).andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess());

            client.disconnect(7, Set.of("waiting"));

            server.verify();
        }

        // 기대하지 않은 끊기 요청이 오면 실패한다
        @Test
        @DisplayName("should not kick a connection that is not among the given ids")
        void leavesConnectionOutsideGivenIds() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withSuccess(
                    connections(connection("new-key", "publish", "live/7")), MediaType.APPLICATION_JSON));

            client.disconnect(7, Set.of("waiting"));

            server.verify();
        }

        @Test
        @DisplayName("should not kick a given connection that publishes to another channel or is still idle")
        void leavesOtherChannelAndIdleConnections() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withSuccess(connections(
                    connection("other-channel", "publish", "live/8"),
                    connection("still-idle", "idle", "")), MediaType.APPLICATION_JSON));

            client.disconnect(7, Set.of("other-channel", "still-idle"));

            server.verify();
        }

        @Test
        @DisplayName("should throw when the MediaMTX API responds with an error")
        void throwsOnApiError() {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withServerError());

            assertThatThrownBy(() -> client.disconnect(7, Set.of("waiting")))
                    .isInstanceOf(HttpServerErrorException.class);
        }

        @Test
        @DisplayName("should log the recheck with only the channel id and the exception type when kicking fails")
        void logsKickFailureWithoutMessage(CapturedOutput output) {
            server.expect(requestTo(LIST_FIRST_PAGE)).andRespond(withSuccess(
                    connections(connection("waiting", "publish", "live/7")), MediaType.APPLICATION_JSON));
            server.expect(requestTo(API + "/v3/rtmpconns/kick/waiting")).andRespond(withServerError().body("key=secret"));

            client.disconnect(7, Set.of("waiting"));

            assertThat(output).contains("WARN", "두 번째 확인에서 송출 연결을 끊지 못했다 channelId=7 cause=InternalServerError")
                    .doesNotContain("secret");
        }
    }
}
