package com.livestream.member;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.util.UriComponentsBuilder;

// 브라우저 하나. 받은 세션 쿠키를 다음 요청에 싣고, 마지막으로 시작한 요청의 state와 nonce를 기억한다
final class SocialLoginBrowser {

    static final String ORIGIN = "http://localhost:8000";
    private static final String SESSION_COOKIE = "SESSION";

    private final MockMvc mockMvc;
    private final ObjectMapper objectMapper;
    private Cookie session;
    private Map<String, String> startedParams;

    SocialLoginBrowser(MockMvc mockMvc, ObjectMapper objectMapper) {
        this.mockMvc = mockMvc;
        this.objectMapper = objectMapper;
    }

    // 같은 쿠키로 보내지만 응답을 버리는 요청. 회사 화면에서 다시 누르면 브라우저는 먼저 보낸 요청의 쿠키를 받지 못한다
    SocialLoginBrowser abandonedRequest() {
        SocialLoginBrowser copy = new SocialLoginBrowser(mockMvc, objectMapper);
        copy.session = session;
        copy.startedParams = startedParams;
        return copy;
    }

    MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        if (session != null) {
            request.cookie(session);
        }
        MockHttpServletResponse response = mockMvc.perform(request).andReturn().getResponse();
        Cookie received = response.getCookie(SESSION_COOKIE);
        if (received != null) {
            session = received;
        }
        return response;
    }

    static MockHttpServletRequestBuilder startRequest(SocialProvider provider) {
        return post("/api/auth/social/" + provider.name().toLowerCase() + "/start").header(HttpHeaders.ORIGIN, ORIGIN);
    }

    MockHttpServletResponse start(SocialProvider provider) throws Exception {
        MockHttpServletResponse response = send(startRequest(provider));
        if (response.getStatus() != 200) {
            throw new AssertionError("start: " + response.getStatus() + " " + response.getContentAsString());
        }
        startedParams = paramsOf(urlIn(response));
        return response;
    }

    // password가 null이면 본문 없이 보낸다
    MockHttpServletResponse startLink(SocialProvider provider, String password) throws Exception {
        MockHttpServletResponse response = send(socialRequest(provider.name().toLowerCase() + "/start", password));
        if (response.getStatus() == 200) {
            startedParams = paramsOf(urlIn(response));
        }
        return response;
    }

    MockHttpServletResponse unlink(SocialProvider provider, String password) throws Exception {
        return send(socialRequest(provider.name().toLowerCase() + "/unlink", password));
    }

    MockHttpServletRequestBuilder socialRequest(String path, String password) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/me/social/" + path).header(HttpHeaders.ORIGIN, ORIGIN)
                .with(from(randomIp()));
        return password == null ? request : request.contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("currentPassword", password)));
    }

    // 연결을 시작해 돌아오기까지 한 번에
    String goThroughLink(FakeSocialCompany company, SocialProvider provider, String subject, String password)
            throws Exception {
        MockHttpServletResponse response = startLink(provider, password);
        if (response.getStatus() != 200) {
            throw new AssertionError("link start: " + response.getStatus() + " " + response.getContentAsString());
        }
        return comeBack(provider, company.approve(provider, subject, nonce()));
    }

    void logOut() throws Exception {
        MockHttpServletResponse response = send(post("/api/auth/logout").header(HttpHeaders.ORIGIN, ORIGIN));
        if (response.getStatus() != 204) {
            throw new AssertionError("logout: " + response.getStatus());
        }
    }

    // 시도 제한이 IP로도 세므로 요청마다 다른 주소를 쓴다
    private static String randomIp() {
        return "10.1." + ThreadLocalRandom.current().nextInt(256) + "." + ThreadLocalRandom.current().nextInt(1, 255);
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    String urlIn(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString()).get("url").asText();
    }

    static Map<String, String> paramsOf(String url) {
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().toSingleValueMap().entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,
                        entry -> java.net.URLDecoder.decode(entry.getValue(), StandardCharsets.UTF_8)));
    }

    String state() {
        return startedParams.get("state");
    }

    String nonce() {
        return startedParams.get("nonce");
    }

    // null인 값은 주소에 넣지 않는다. 옮겨 가는 주소를 돌려준다
    String comeBack(SocialProvider provider, String state, String code, String error) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/auth/social/" + provider.name().toLowerCase() + "/callback");
        if (state != null) {
            request.param("state", state);
        }
        if (code != null) {
            request.param("code", code);
        }
        if (error != null) {
            request.param("error", error);
        }
        MockHttpServletResponse response = send(request);
        if (response.getStatus() != 302) {
            throw new AssertionError("callback: " + response.getStatus() + " " + response.getContentAsString());
        }
        return response.getHeader(HttpHeaders.LOCATION);
    }

    String comeBack(SocialProvider provider, String code) throws Exception {
        return comeBack(provider, state(), code, null);
    }

    // 시작부터 돌아오기까지 한 번에
    String goThrough(FakeSocialCompany company, SocialProvider provider, String subject) throws Exception {
        start(provider);
        return comeBack(provider, company.approve(provider, subject, nonce()));
    }

    MockHttpServletResponse signUp(String nickname) throws Exception {
        return send(post("/api/auth/social/signup").header(HttpHeaders.ORIGIN, ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("nickname", nickname))));
    }

    MockHttpServletResponse logInByEmail(String email, String password) throws Exception {
        return send(post("/api/auth/login").header(HttpHeaders.ORIGIN, ORIGIN)
                .with(from(randomIp()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new LoginRequest(email, password))));
    }

    MockHttpServletResponse me() throws Exception {
        return send(get("/api/members/me"));
    }

    // 로그인한 회원의 id
    long memberId() throws Exception {
        MockHttpServletResponse response = me();
        if (response.getStatus() != 200) {
            throw new AssertionError("me: " + response.getStatus());
        }
        return objectMapper.readTree(response.getContentAsString()).get("id").asLong();
    }

    String sessionId() {
        return new String(Base64.getDecoder().decode(session.getValue()), StandardCharsets.UTF_8);
    }
}
