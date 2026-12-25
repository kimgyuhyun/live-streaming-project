package com.livestream.member;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.springframework.mock.env.MockEnvironment;

// 토큰 주소와 서명 키 주소를 여는 가짜 회사 서버. 세 회사가 한 서버를 쓰고 경로로 나뉜다.
// 인가 코드마다 무엇을 답할지 미리 정해 둔다
final class FakeSocialCompany {

    static final String CLIENT_ID = "test-client-id";
    static final String CLIENT_SECRET = "test-client-secret-value";
    static final String REDIRECT_BASE_URL = "https://live.example";
    static final String ACCESS_TOKEN = "fake-access-token-value";
    // 앱의 응답 제한(3초)의 두 배. 제한이 없으면 5초 안에 답하지 못한다
    private static final long SILENCE_MILLIS = 6_000;
    private static final RSAKey KEY = newKey("known");
    private static final RSAKey UNLISTED_KEY = newKey("known");
    private static final RSAKey UNKNOWN_KEY = newKey("unknown");

    static final FakeSocialCompany INSTANCE = new FakeSocialCompany();

    private final HttpServer server;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final List<String> tokenRequestBodies = new CopyOnWriteArrayList<>();
    private volatile boolean keysSilent;

    // hold가 있으면 풀 때까지 답하지 않는다
    private record Reply(int status, String body, boolean silent, CountDownLatch hold) {
    }

    private FakeSocialCompany() {
        try {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "fake-social-company");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/token", this::answerToken);
        server.createContext("/keys", this::answerKeys);
        server.start();
    }

    private static RSAKey newKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private String url(String path) {
        return "http://localhost:" + server.getAddress().getPort() + path;
    }

    String issuer(SocialProvider provider) {
        return url("/" + provider.path());
    }

    SocialClients clients(SocialProvider... enabled) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("app.social.redirect-base-url", REDIRECT_BASE_URL);
        Map<SocialProvider, SocialClients.Addresses> addresses = new EnumMap<>(SocialProvider.class);
        for (SocialProvider provider : SocialProvider.values()) {
            addresses.put(provider, new SocialClients.Addresses(issuer(provider), issuer(provider) + "/authorize",
                    url("/token/" + provider.path()), url("/keys/" + provider.path())));
        }
        for (SocialProvider provider : enabled) {
            environment.setProperty("app.social." + provider.path() + ".client-id", CLIENT_ID);
            environment.setProperty("app.social." + provider.path() + ".client-secret", CLIENT_SECRET);
        }
        return new SocialClients(environment, addresses);
    }

    // 올바른 ID 토큰의 내용. 테스트가 하나만 틀리게 바꾼다
    private JWTClaimsSet.Builder claims(SocialProvider provider, String subject, String nonce) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(issuer(provider)).subject(subject).audience(CLIENT_ID)
                .claim("nonce", nonce).issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(600)));
    }

    // 회사 로그인을 마친 것으로 치고 인가 코드를 준다
    String approve(SocialProvider provider, String subject, String nonce) {
        return approve(provider, subject, nonce, claims -> { });
    }

    String approve(SocialProvider provider, String subject, String nonce, Consumer<JWTClaimsSet.Builder> change) {
        JWTClaimsSet.Builder claims = claims(provider, subject, nonce);
        change.accept(claims);
        return replyWithToken(sign(claims.build(), KEY, JWSAlgorithm.RS256));
    }

    String approveWithWrongSignature(SocialProvider provider, String subject, String nonce) {
        return replyWithToken(sign(claims(provider, subject, nonce).build(), UNLISTED_KEY, JWSAlgorithm.RS256));
    }

    String approveWithRs512(SocialProvider provider, String subject, String nonce) {
        return replyWithToken(sign(claims(provider, subject, nonce).build(), KEY, JWSAlgorithm.RS512));
    }

    // 목록에 없는 키 번호로 서명해, 앱이 서명 키를 이미 읽어 두었어도 다시 묻게 한다
    String approveWithUnknownKey(SocialProvider provider, String subject, String nonce) {
        return replyWithToken(sign(claims(provider, subject, nonce).build(), UNKNOWN_KEY, JWSAlgorithm.RS256));
    }

    String approveButNeverAnswer() {
        return reply(new Reply(200, "{}", true, null));
    }

    // release를 부를 때까지 토큰 주소가 답하지 않는다. 앱의 응답 제한(3초) 안에 풀어야 한다
    String approveHeld(SocialProvider provider, String subject, String nonce) {
        String idToken = sign(claims(provider, subject, nonce).build(), KEY, JWSAlgorithm.RS256);
        return reply(new Reply(200, tokenBody(idToken), false, new CountDownLatch(1)));
    }

    void release(String code) {
        replies.get(code).hold().countDown();
    }

    void silenceKeys(boolean silent) {
        keysSilent = silent;
    }

    List<String> tokenRequestBodiesOf(String code) {
        return tokenRequestBodies.stream().filter(body -> body.contains("code=" + code)).toList();
    }

    private String replyWithToken(String idToken) {
        return reply(new Reply(200, tokenBody(idToken), false, null));
    }

    private static String tokenBody(String idToken) {
        return """
                {"access_token":"%s","token_type":"bearer","expires_in":3600,"id_token":"%s"}"""
                .formatted(ACCESS_TOKEN, idToken);
    }

    private String reply(Reply reply) {
        String code = "code-" + UUID.randomUUID();
        replies.put(code, reply);
        return code;
    }

    private static String sign(JWTClaimsSet claims, RSAKey key, JWSAlgorithm algorithm) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private void answerToken(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        tokenRequestBodies.add(body);
        Reply reply = new ArrayList<>(replies.entrySet()).stream()
                .filter(entry -> body.contains("code=" + entry.getKey())).map(Map.Entry::getValue).findFirst()
                .orElse(new Reply(400, "{\"error\":\"invalid_grant\"}", false, null));
        if (reply.silent()) {
            staySilent();
        }
        if (reply.hold() != null) {
            waitFor(reply.hold());
        }
        send(exchange, reply.status(), reply.body());
    }

    private void answerKeys(HttpExchange exchange) throws IOException {
        if (keysSilent) {
            staySilent();
        }
        send(exchange, 200, new JWKSet(KEY).toString());
    }

    private static void waitFor(CountDownLatch hold) {
        try {
            hold.await(SILENCE_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void staySilent() {
        try {
            Thread.sleep(SILENCE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        try (exchange) {
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
