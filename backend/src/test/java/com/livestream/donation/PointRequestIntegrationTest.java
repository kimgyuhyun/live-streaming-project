package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.LiveStreamingApplication;
import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import com.livestream.common.error.RetryLaterException;
import com.livestream.member.LoginMember;
import com.livestream.member.LoginRequest;
import com.livestream.member.MemberService;
import com.livestream.member.Role;
import com.livestream.member.SignUpRequest;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.oracle.OracleContainer;

// 같은 충전·후원 요청 판별(#74, PRD donation D2). 진짜 Oracle·Redis와 보안·세션 필터를 모두 거친다.
// 테스트 트랜잭션이 없다 — 선점·본 처리·실패 저장이 각자 커밋해야 판별이 재현된다(defect-repro).
// 회원·채널·키는 매번 새로 만들어 테스트끼리 겹치지 않는다
@SpringBootTest(properties = "APP_FREE_CHARGE_ENABLED=true")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PointRequestIntegrationTest {

    private static final String ALLOWED_ORIGIN = "http://localhost:8000";
    private static final String PASSWORD = "abcd1234";
    private static final String SESSION_COOKIE = "SESSION";
    private static final String KEY_HEADER = "Idempotency-Key";
    private static final String CHARGE_PATH = "/api/me/points/charges";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MemberService memberService;

    @Autowired
    private DonationService donationService;

    @Autowired
    private PointRequestGuard pointRequestGuard;

    @Autowired
    private PointRequestPurger pointRequestPurger;

    @Autowired
    private ChannelMapper channelMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private PointController pointController;

    @Autowired
    private OracleContainer oracle;

    @Autowired
    @Qualifier("redisContainer")
    private GenericContainer<?> redisContainer;

    private static String unique() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    // 로그인 시도는 IP별로도 센다. 테스트끼리 같은 Redis를 쓰므로 요청마다 다른 IP로 보낸다
    private static RequestPostProcessor randomIp() {
        String ip = "10." + ThreadLocalRandom.current().nextInt(256) + "." + ThreadLocalRandom.current().nextInt(256)
                + "." + ThreadLocalRandom.current().nextInt(1, 255);
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private static String donatePath(long channelId) {
        return "/api/channels/" + channelId + "/donations";
    }

    private record Member(long id, Cookie session) {
    }

    private record LiveChannel(long id, long streamerId) {
    }

    // 가입만 한 회원(서비스·SQL로만 쓰는 테스트용)
    private long signUp() {
        return memberService.signUp(new SignUpRequest("r" + unique() + "@example.com", PASSWORD, "요청" + unique())).id();
    }

    private Member newMember() throws Exception {
        String email = "r" + unique() + "@example.com";
        long id = memberService.signUp(new SignUpRequest(email, PASSWORD, "요청" + unique())).id();
        Cookie session = mockMvc.perform(post("/api/auth/login")
                        .with(randomIp())
                        .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(SESSION_COOKIE);
        return new Member(id, session);
    }

    // 방송 중인 채널. 방송은 MediaMTX 훅과 같은 경로로 시작한다
    private LiveChannel newLiveChannel() throws Exception {
        long streamerId = signUp();
        Channel channel = new Channel(streamerId, "채널" + unique(), "");
        channelMapper.insert(channel);
        mockMvc.perform(post("/internal/mediamtx/available").param("path", "live/" + channel.getId()))
                .andExpect(status().isNoContent());
        return new LiveChannel(channel.getId(), streamerId);
    }

    // 보유 포인트를 amount로 만들고 원장 CHARGE 한 줄을 함께 쓴다(원장 합이 처음부터 보유와 같게)
    private void seedHold(long memberId, long amount) {
        jdbcTemplate.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'HOLD', ?)", memberId, amount);
        jdbcTemplate.update("""
                INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)
                SELECT id, point_transfer_seq.NEXTVAL, 'CHARGE', ?, ? FROM point_account
                WHERE member_id = ? AND type = 'HOLD'""", amount, amount, memberId);
    }

    // key가 null이면 헤더를 싣지 않는다
    private ResultActions charge(Member member, String key, long amount) throws Exception {
        var request = post(CHARGE_PATH)
                .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                .cookie(member.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":" + amount + "}");
        if (key != null) {
            request.header(KEY_HEADER, key);
        }
        return mockMvc.perform(request);
    }

    private ResultActions donate(Member member, String key, long channelId, long amount, String message)
            throws Exception {
        var request = post(donatePath(channelId))
                .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                .cookie(member.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("amount", amount, "message", message)));
        if (key != null) {
            request.header(KEY_HEADER, key);
        }
        return mockMvc.perform(request);
    }

    private long balanceOf(long memberId, String type) {
        return jdbcTemplate.queryForObject(
                """
                SELECT NVL(SUM(a.balance + NVL((SELECT SUM(s.balance) FROM point_account_slot s
                                                WHERE s.account_id = a.id), 0)), 0)
                FROM point_account a WHERE a.member_id = ? AND a.type = ?""",
                Long.class, memberId, type);
    }

    private long ledgerSumOf(long memberId, String type) {
        return jdbcTemplate.queryForObject("""
                SELECT NVL(SUM(l.amount), 0) FROM point_ledger l
                JOIN point_account a ON a.id = l.account_id
                WHERE a.member_id = ? AND a.type = ?""", Long.class, memberId, type);
    }

    private long ledgerLinesOf(long memberId, String kind) {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM point_ledger l
                JOIN point_account a ON a.id = l.account_id
                WHERE a.member_id = ? AND l.kind = ?""", Long.class, memberId, kind);
    }

    private long donationsBy(long memberId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM donation WHERE donor_member_id = ?", Long.class, memberId);
    }

    private long requestRecordsOf(long memberId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM point_request WHERE member_id = ?", Long.class, memberId);
    }

    // 보유·원장 줄·요청 기록·후원을 한 번에 본다("아무것도 바뀌지 않았다"를 직접 단언)
    private List<Long> stateOf(long memberId) {
        return List.of(balanceOf(memberId, "HOLD"), ledgerLinesOf(memberId, "CHARGE"), ledgerLinesOf(memberId, "DONATE"),
                requestRecordsOf(memberId), donationsBy(memberId));
    }

    // 처리하던 서버가 커밋하지 못하고 멈춘 기록. leaseSeconds가 음수면 이미 만료됐다
    private void seedProcessing(long memberId, String key, String fingerprint, int leaseSeconds) {
        jdbcTemplate.update("""
                INSERT INTO point_request (member_id, request_key, kind, fingerprint, status, lease_until)
                VALUES (?, ?, 'CHARGE', ?, 'PROCESSING', SYSTIMESTAMP + NUMTODSINTERVAL(?, 'SECOND'))""",
                memberId, key, fingerprint, leaseSeconds);
    }

    private static String chargeFingerprint(long amount) {
        return RequestFingerprint.of(CHARGE_PATH, new ChargeRequest(amount).canonical());
    }

    @Nested
    @DisplayName("PointRequestIntegration")
    class Http {

        @Test
        @DisplayName("should return the same 201 and body when a member charges 1,000 again with the same key and body")
        void replaysCharge() throws Exception {
            Member member = newMember();
            String key = newKey();
            String first = charge(member, key, 1_000).andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();

            MvcResult again = charge(member, key, 1_000).andReturn();

            assertThat(List.of(again.getResponse().getStatus(), again.getResponse().getContentAsString()))
                    .containsExactly(201, first);
        }

        @Test
        @DisplayName("should leave one CHARGE ledger line when a member charges 1,000 twice with the same key and body")
        void chargesOnce() throws Exception {
            Member member = newMember();
            String key = newKey();
            charge(member, key, 1_000).andExpect(status().isCreated());

            charge(member, key, 1_000);

            assertThat(ledgerLinesOf(member.id(), "CHARGE")).isEqualTo(1);
        }

        @Test
        @DisplayName("should return the same 201 and body and leave one DONATE ledger line when a member donates 300 twice with the same key and body")
        void replaysDonation() throws Exception {
            Member member = newMember();
            seedHold(member.id(), 1_000);
            LiveChannel channel = newLiveChannel();
            String key = newKey();
            String first = donate(member, key, channel.id(), 300, "화이팅").andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();

            MvcResult again = donate(member, key, channel.id(), 300, "화이팅").andReturn();

            assertThat(List.of(again.getResponse().getStatus(), again.getResponse().getContentAsString(),
                    ledgerLinesOf(member.id(), "DONATE")))
                    .containsExactly(201, first, 1L);
        }

        // 회원이 다르면 같은 키라도 따로 센다(키 단독이 아니라 회원과 함께 유일, 표준 6절)
        @Test
        @DisplayName("should process both charges when members A and B charge with the same key string")
        void separatesMembers() throws Exception {
            Member a = newMember();
            Member b = newMember();
            String key = newKey();
            charge(a, key, 1_000).andExpect(status().isCreated());

            charge(b, key, 1_000).andExpect(status().isCreated());

            assertThat(List.of(balanceOf(a.id(), "HOLD"), balanceOf(b.id(), "HOLD"))).containsExactly(1_000L, 1_000L);
        }

        @Test
        @DisplayName("should replay the first 201 when a member donates again with the same key and a message that differs only by surrounding spaces")
        void replaysNormalizedMessage() throws Exception {
            Member member = newMember();
            seedHold(member.id(), 1_000);
            LiveChannel channel = newLiveChannel();
            String key = newKey();
            String first = donate(member, key, channel.id(), 300, "화이팅").andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();

            MvcResult again = donate(member, key, channel.id(), 300, "  화이팅\n").andReturn();

            assertThat(List.of(again.getResponse().getStatus(), again.getResponse().getContentAsString()))
                    .containsExactly(201, first);
        }

        @Test
        @DisplayName("should return 409 POINT_REQUEST_IN_PROGRESS with Retry-After 1 when the same key arrives while the first request is still processing")
        void rejectsWhileProcessing() throws Exception {
            Member member = newMember();
            String key = newKey();
            seedProcessing(member.id(), key, chargeFingerprint(1_000), 30);

            charge(member, key, 1_000)
                    .andExpect(status().isConflict())
                    .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"))
                    .andExpect(jsonPath("$.code").value("POINT_REQUEST_IN_PROGRESS"));
        }

        @Test
        @DisplayName("should write one CHARGE ledger line when the same key arrives after the lease of a PROCESSING record has expired")
        void takesOverExpiredLedger() throws Exception {
            Member member = newMember();
            String key = newKey();
            seedProcessing(member.id(), key, chargeFingerprint(1_000), -1);

            charge(member, key, 1_000);

            assertThat(ledgerLinesOf(member.id(), "CHARGE")).isEqualTo(1);
        }

        @Test
        @DisplayName("should mark the record DONE with status 201 when the same key arrives after the lease of a PROCESSING record has expired")
        void takesOverExpiredRecord() throws Exception {
            Member member = newMember();
            String key = newKey();
            seedProcessing(member.id(), key, chargeFingerprint(1_000), -1);

            charge(member, key, 1_000);

            assertThat(jdbcTemplate.queryForMap(
                    "SELECT status, response_status FROM point_request WHERE member_id = ? AND request_key = ?",
                    member.id(), key))
                    .containsEntry("STATUS", "DONE")
                    .hasEntrySatisfying("RESPONSE_STATUS", value -> assertThat(((Number) value).intValue()).isEqualTo(201));
        }

        @Test
        @DisplayName("should return 400 POINT_REQUEST_KEY_REQUIRED and keep the balance, ledger and request records when a member charges without a key")
        void rejectsChargeWithoutKey() throws Exception {
            Member member = newMember();
            seedHold(member.id(), 5_000);
            List<Long> before = stateOf(member.id());

            charge(member, null, 1_000)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POINT_REQUEST_KEY_REQUIRED"));
            assertThat(stateOf(member.id())).isEqualTo(before);
        }

        @Test
        @DisplayName("should return 400 POINT_REQUEST_KEY_REQUIRED and keep the balance, ledger and request records when a member charges with a key that is not a UUID")
        void rejectsChargeWithBadKey() throws Exception {
            Member member = newMember();
            seedHold(member.id(), 5_000);
            List<Long> before = stateOf(member.id());

            charge(member, "not-a-uuid", 1_000)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POINT_REQUEST_KEY_REQUIRED"));
            assertThat(stateOf(member.id())).isEqualTo(before);
        }

        @Test
        @DisplayName("should return 400 POINT_REQUEST_KEY_REQUIRED and create no donation when a member donates without a key")
        void rejectsDonationWithoutKey() throws Exception {
            Member member = newMember();
            seedHold(member.id(), 1_000);
            LiveChannel channel = newLiveChannel();
            List<Long> before = stateOf(member.id());

            donate(member, null, channel.id(), 300, "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POINT_REQUEST_KEY_REQUIRED"));
            assertThat(stateOf(member.id())).isEqualTo(before);
        }

        @Test
        @DisplayName("should return 400 POINT_REQUEST_KEY_REQUIRED and create no donation when a member donates with a key that is not a UUID")
        void rejectsDonationWithBadKey() throws Exception {
            Member member = newMember();
            seedHold(member.id(), 1_000);
            LiveChannel channel = newLiveChannel();
            List<Long> before = stateOf(member.id());

            donate(member, "1-1-1-1-1", channel.id(), 300, "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POINT_REQUEST_KEY_REQUIRED"));
            assertThat(stateOf(member.id())).isEqualTo(before);
        }

        @Test
        @DisplayName("should return 422 POINT_REQUEST_KEY_REUSED when a member charges 2,000 with the key of a successful 1,000 charge")
        void rejectsReusedChargeKey() throws Exception {
            Member member = newMember();
            String key = newKey();
            charge(member, key, 1_000).andExpect(status().isCreated());

            charge(member, key, 2_000)
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("POINT_REQUEST_KEY_REUSED"));
        }

        @Test
        @DisplayName("should keep the balance at 1,000 when a member charges 2,000 with the key of a successful 1,000 charge")
        void keepsBalanceOnReusedKey() throws Exception {
            Member member = newMember();
            String key = newKey();
            charge(member, key, 1_000).andExpect(status().isCreated());

            charge(member, key, 2_000);

            assertThat(balanceOf(member.id(), "HOLD")).isEqualTo(1_000);
        }

        @Test
        @DisplayName("should return 422 POINT_REQUEST_KEY_REUSED when a member donates to another channel with the key of an earlier donation")
        void rejectsReusedDonationKey() throws Exception {
            Member member = newMember();
            seedHold(member.id(), 1_000);
            LiveChannel first = newLiveChannel();
            LiveChannel second = newLiveChannel();
            String key = newKey();
            donate(member, key, first.id(), 300, "").andExpect(status().isCreated());

            donate(member, key, second.id(), 300, "")
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("POINT_REQUEST_KEY_REUSED"));
        }

        @Test
        @DisplayName("should replay 409 POINT_INSUFFICIENT when a member retries a donation that failed for insufficient points with the same key after charging")
        void replaysInsufficient() throws Exception {
            Member member = newMember();
            LiveChannel channel = newLiveChannel();
            String key = newKey();
            donate(member, key, channel.id(), 300, "").andExpect(status().isConflict());
            charge(member, newKey(), 1_000).andExpect(status().isCreated());

            donate(member, key, channel.id(), 300, "")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POINT_INSUFFICIENT"));
        }

        @Test
        @DisplayName("should create no donation and keep the charged balance when a member retries a donation that failed for insufficient points with the same key after charging")
        void noDonationOnReplayedFailure() throws Exception {
            Member member = newMember();
            LiveChannel channel = newLiveChannel();
            String key = newKey();
            donate(member, key, channel.id(), 300, "").andExpect(status().isConflict());
            charge(member, newKey(), 1_000).andExpect(status().isCreated());

            donate(member, key, channel.id(), 300, "");

            assertThat(List.of(donationsBy(member.id()), balanceOf(member.id(), "HOLD"))).containsExactly(0L, 1_000L);
        }
    }

    // 사양 재현 기준 3·4. 서비스 수준에서 스레드로 보낸다(HTTP 서버를 따로 띄우지 않는다 — 컨텍스트가 갈린다)
    @Nested
    @DisplayName("PointRequestGuard.handle — point rate limit")
    class RateLimit {

        private static final long CHARGE_AMOUNT = 1_000;
        private static final long DONATION_AMOUNT = 100;
        private static final String RATE_CODE = "POINT_RATE_LIMITED";
        private static final String RATE_MESSAGE = "잠시 후 다시 시도해 주세요";
        private static final RedisScript<Long> SEED_WINDOW = RedisScript.of("""
                local time = redis.call('TIME')
                local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
                local first = now - tonumber(ARGV[1])
                redis.call('ZADD', KEYS[1], first, 'first')
                for i = 2, 30 do
                    redis.call('ZADD', KEYS[1], first + 50000, 'request-' .. i)
                end
                return redis.call('ZCARD', KEYS[1])
                """, Long.class);

        private String rateKey(long memberId) {
            return "point:rate:" + memberId;
        }

        private void seedWindow(long memberId, long oldestAgeMillis) {
            assertThat(redis.execute(SEED_WINDOW, List.of(rateKey(memberId)), Long.toString(oldestAgeMillis)))
                    .isEqualTo(30L);
        }

        private void fillWithChargesAndDonations(Member member, long channelId) throws Exception {
            for (int i = 0; i < 20; i++) {
                charge(member, newKey(), CHARGE_AMOUNT).andExpect(status().isCreated());
            }
            for (int i = 0; i < 10; i++) {
                donate(member, newKey(), channelId, DONATION_AMOUNT, "").andExpect(status().isCreated());
            }
        }

        private ConfigurableApplicationContext secondServer() {
            return new SpringApplicationBuilder(LiveStreamingApplication.class)
                    .run("--server.port=0",
                            "--spring.datasource.url=" + oracle.getJdbcUrl(),
                            "--spring.datasource.username=" + oracle.getUsername(),
                            "--spring.datasource.password=" + oracle.getPassword(),
                            "--spring.data.redis.host=" + redisContainer.getHost(),
                            "--spring.data.redis.port=" + redisContainer.getMappedPort(6379),
                            "--spring.data.redis.timeout=2s",
                            "--app.charge.free-enabled=true",
                            "--app.scheduling.enabled=false",
                            "--app.operator.email=",
                            "--app.operator.password=");
        }

        @Test
        @DisplayName("should replay the first success when its key is retried after thirty other point requests fill the window")
        void replaysSuccessAtLimit() throws Exception {
            Member member = newMember();
            String key = newKey();
            var first = charge(member, key, CHARGE_AMOUNT).andExpect(status().isCreated()).andReturn().getResponse();
            redis.delete(rateKey(member.id()));
            seedWindow(member.id(), 50_000);

            var replay = charge(member, key, CHARGE_AMOUNT).andReturn().getResponse();

            assertThat(List.of(replay.getStatus(), replay.getContentAsString()))
                    .containsExactly(first.getStatus(), first.getContentAsString());
        }

        @Test
        @DisplayName("should allow another member to charge when one member is rate limited")
        void grantsOtherMember() throws Exception {
            Member limited = newMember();
            Member other = newMember();
            seedWindow(limited.id(), 50_000);
            charge(limited, newKey(), CHARGE_AMOUNT).andExpect(status().isTooManyRequests());

            charge(other, newKey(), CHARGE_AMOUNT).andExpect(status().isCreated());
        }

        @Test
        @ExtendWith(OutputCaptureExtension.class)
        @DisplayName("should allow a charge and log a warning when Redis does not respond")
        void allowsChargeDuringRedisOutage(CapturedOutput logs) {
            LoginMember member = new LoginMember(signUp(), Role.MEMBER);
            try (var server = secondServer()) {
                var chargeController = server.getBean(PointController.class);
                var docker = DockerClientFactory.instance().client();
                String container = redisContainer.getContainerId();
                docker.pauseContainerCmd(container).exec();
                try {
                    var response = chargeController.charge(newKey(), new ChargeRequest(CHARGE_AMOUNT), member);
                    assertThat(response.getStatusCode().value()).isEqualTo(201);
                } finally {
                    docker.unpauseContainerCmd(container).exec();
                }
            }

            assertThat(balanceOf(member.id(), "HOLD")).isEqualTo(CHARGE_AMOUNT);
            assertThat(logs.getAll()).containsPattern("WARN[^\r\n]*point rate limiter could not reach Redis");
        }

        @Test
        @DisplayName("should reject the thirty-first request with POINT_RATE_LIMITED when twenty charges and ten donations have succeeded")
        void limitsChargeAfterMixedRequests() throws Exception {
            Member member = newMember();
            LiveChannel channel = newLiveChannel();
            fillWithChargesAndDonations(member, channel.id());

            charge(member, newKey(), CHARGE_AMOUNT).andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value(RATE_CODE))
                    .andExpect(jsonPath("$.message").value(RATE_MESSAGE));
        }

        @Test
        @DisplayName("should reject the thirty-first donation when twenty charges and ten donations have succeeded")
        void limitsDonationAfterMixedRequests() throws Exception {
            Member member = newMember();
            LiveChannel channel = newLiveChannel();
            fillWithChargesAndDonations(member, channel.id());

            donate(member, newKey(), channel.id(), DONATION_AMOUNT, "")
                    .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value(RATE_CODE));
        }

        @Test
        @DisplayName("should leave the balance and ledger unchanged when the thirty-first charge is rejected")
        void leavesLedgerUnchanged() throws Exception {
            Member member = newMember();
            for (int i = 0; i < 30; i++) {
                charge(member, newKey(), CHARGE_AMOUNT).andExpect(status().isCreated());
            }

            charge(member, newKey(), CHARGE_AMOUNT);

            assertThat(List.of(balanceOf(member.id(), "HOLD"), ledgerSumOf(member.id(), "HOLD"),
                    ledgerLinesOf(member.id(), "CHARGE"))).containsExactly(30_000L, 30_000L, 30L);
        }

        @Test
        @DisplayName("should reject a new charge when the oldest of thirty requests is still within sixty seconds")
        void rejectsWithinWindow() throws Exception {
            Member member = newMember();
            seedWindow(member.id(), 57_000);

            charge(member, newKey(), CHARGE_AMOUNT).andExpect(status().isTooManyRequests());
        }

        @Test
        @DisplayName("should allow a charge at sixty point one seconds when the thirtieth request arrived at fifty seconds")
        void allowsAfterFirstAgesOut() throws Exception {
            Member member = newMember();
            seedWindow(member.id(), 60_100);
            String key = newKey();

            charge(member, key, CHARGE_AMOUNT).andExpect(status().isCreated());

            var requests = redis.opsForZSet().range(rateKey(member.id()), 0, -1);
            assertThat(requests).hasSize(30).contains(key).doesNotContain("first");
        }

        @Test
        @DisplayName("should replay the first rate-limit response when its key is retried after the window clears")
        void replaysRateLimitWhenWindowClears() throws Exception {
            Member member = newMember();
            seedWindow(member.id(), 50_000);
            String blockedKey = newKey();
            var first = charge(member, blockedKey, CHARGE_AMOUNT).andExpect(status().isTooManyRequests())
                    .andReturn().getResponse();
            redis.delete(rateKey(member.id()));

            var replay = charge(member, blockedKey, CHARGE_AMOUNT).andReturn().getResponse();

            assertThat(List.of(replay.getStatus(), replay.getContentAsString()))
                    .containsExactly(first.getStatus(), first.getContentAsString());
            charge(member, newKey(), CHARGE_AMOUNT).andExpect(status().isCreated());
        }

        @Test
        @DisplayName("should count a taken-over request once when its key is still in a full window")
        void countsTakeoverOnce() throws Exception {
            Member member = newMember();
            String key = newKey();
            seedProcessing(member.id(), key, chargeFingerprint(CHARGE_AMOUNT), -1);
            seedWindow(member.id(), 50_000);
            var requests = redis.opsForZSet();
            Double alreadyCountedAt = requests.score(rateKey(member.id()), "request-30");
            requests.remove(rateKey(member.id()), "request-30");
            requests.add(rateKey(member.id()), key, alreadyCountedAt);

            charge(member, key, CHARGE_AMOUNT).andExpect(status().isCreated());

            assertThat(requests.score(rateKey(member.id()), key)).isEqualTo(alreadyCountedAt);
            charge(member, newKey(), CHARGE_AMOUNT).andExpect(status().isTooManyRequests());
        }

        @Test
        @DisplayName("should allow exactly thirty of forty concurrent charges from the same member across two servers")
        void limitsAcrossServers() throws Exception {
            int attempts = 40;
            LoginMember member = new LoginMember(signUp(), Role.MEMBER);
            seedHold(member.id(), CHARGE_AMOUNT);
            CountDownLatch ready = new CountDownLatch(attempts);
            CountDownLatch start = new CountDownLatch(1);

            var results = new ArrayList<Integer>();
            try (var server = secondServer(); var pool = Executors.newFixedThreadPool(attempts)) {
                PointController secondController = server.getBean(PointController.class);
                var calls = new ArrayList<Future<Integer>>();
                for (int i = 0; i < attempts; i++) {
                    PointController target = i % 2 == 0 ? pointController : secondController;
                    calls.add(pool.submit(() -> {
                        String key = newKey();
                        ready.countDown();
                        assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                        var response = target.charge(key, new ChargeRequest(CHARGE_AMOUNT), member);
                        return response.getStatusCode().value();
                    }));
                }
                boolean allReady = ready.await(5, TimeUnit.SECONDS);
                start.countDown();
                assertThat(allReady).isTrue();
                for (var call : calls) {
                    results.add(call.get(30, TimeUnit.SECONDS));
                }
            }

            long accepted = results.stream().filter(status -> status == 201).count();
            long rejected = results.stream().filter(status -> status == 429).count();
            long balance = balanceOf(member.id(), "HOLD");
            long chargeLines = ledgerLinesOf(member.id(), "CHARGE") - 1;
            System.out.printf("RATE_RACE attempts=%d accepted=%d rejected=%d chargeLines=%d balance=%d%n",
                    attempts, accepted, rejected, chargeLines, balance);
            assertThat(List.of(accepted, rejected, chargeLines, balance)).containsExactly(30L, 10L, 30L, 31_000L);
        }

        @Test
        @DisplayName("should set a seventy-second expiry when it records a new request")
        void expiresInactiveWindow() throws Exception {
            Member member = newMember();

            charge(member, newKey(), CHARGE_AMOUNT).andExpect(status().isCreated());

            assertThat(redis.getExpire(rateKey(member.id()), TimeUnit.MILLISECONDS)).isBetween(69_000L, 70_000L);
        }
    }

    @Nested
    @DisplayName("PointRequestRace")
    class Race {

        private record RaceResult(long donorId, long streamerId, Map<String, Integer> outcomes, Set<String> bodies,
                                  int workRuns) {
        }

        private PointRequestCommand donationCommand(long donorId, long channelId, String key, long amount) {
            String fingerprint = RequestFingerprint.of(donatePath(channelId), new DonationRequest(amount, "").canonical());
            return new PointRequestCommand(donorId, key, PointRequestKind.DONATION, fingerprint);
        }

        // 보유 5,000인 회원이 같은 키로 100 후원 100건을 동시에. 응답은 "상태 코드" 또는 오류 코드·예외 이름으로 센다
        private RaceResult raceSameKey() throws Exception {
            long donorId = signUp();
            seedHold(donorId, 5_000);
            LiveChannel channel = newLiveChannel();
            PointRequestCommand command = donationCommand(donorId, channel.id(), newKey(), 100);
            AtomicInteger workRuns = new AtomicInteger();
            Set<String> bodies = ConcurrentHashMap.newKeySet();
            Map<String, Integer> outcomes = new ConcurrentHashMap<>();
            int threads = 100;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            long started = System.nanoTime();
            try {
                for (int i = 0; i < threads; i++) {
                    pool.submit(() -> {
                        ready.countDown();
                        try {
                            start.await();
                            StoredResponse response = pointRequestGuard.handle(command, () -> {
                                workRuns.incrementAndGet();
                                return donationService.donate(donorId, channel.id(), 100, "");
                            });
                            outcomes.merge(String.valueOf(response.status()), 1, Integer::sum);
                            if (response.status() == 201) {
                                bodies.add(response.body());
                            }
                        } catch (BusinessException e) {
                            outcomes.merge(e.getCode().name(), 1, Integer::sum);
                        } catch (Exception e) {
                            outcomes.merge(e.getClass().getSimpleName(), 1, Integer::sum);
                        } finally {
                            done.countDown();
                        }
                    });
                }
                if (!ready.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("준비되지 않은 스레드가 있다");
                }
                start.countDown();
                if (!done.await(120, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("끝나지 않은 스레드가 있다");
                }
            } finally {
                pool.shutdownNow();
            }
            long elapsedMs = (System.nanoTime() - started) / 1_000_000;
            System.out.printf("[defect-repro] same-key race outcomes=%s distinct201Bodies=%d workRuns=%d"
                            + " donateLines=%d donations=%d hold=%d holdLedgerSum=%d earn=%d earnLedgerSum=%d elapsedMs=%d%n",
                    outcomes, bodies.size(), workRuns.get(), ledgerLinesOf(donorId, "DONATE"), donationsBy(donorId),
                    balanceOf(donorId, "HOLD"), ledgerSumOf(donorId, "HOLD"), balanceOf(channel.streamerId(), "EARN"),
                    ledgerSumOf(channel.streamerId(), "EARN"), elapsedMs);
            return new RaceResult(donorId, channel.streamerId(), outcomes, bodies, workRuns.get());
        }

        @Test
        @DisplayName("should write exactly one DONATE ledger line when a hundred donations with the same key arrive at the same time")
        void raceWritesOneLine() throws Exception {
            RaceResult result = raceSameKey();

            assertThat(ledgerLinesOf(result.donorId(), "DONATE")).isEqualTo(1);
        }

        // 첫 201과 재생 201은 같은 본문이다. 본문이 하나뿐이면 201은 "첫 응답 1 + 재생"이다
        @Test
        @DisplayName("should answer one 201 and only POINT_REQUEST_IN_PROGRESS or a replayed 201 for the rest, adding up to 100, when a hundred donations with the same key arrive at the same time")
        void raceAnswers() throws Exception {
            RaceResult result = raceSameKey();

            assertThat(result.outcomes().keySet()).isSubsetOf("201", ErrorCode.POINT_REQUEST_IN_PROGRESS.name());
            assertThat(result.outcomes().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(100);
            assertThat(result.bodies()).hasSize(1);
        }

        @Test
        @DisplayName("should keep the hold and earned balances equal to their ledger sums when a hundred donations with the same key arrive at the same time")
        void raceKeepsLedger() throws Exception {
            RaceResult result = raceSameKey();

            assertThat(List.of(balanceOf(result.donorId(), "HOLD"), balanceOf(result.streamerId(), "EARN")))
                    .containsExactly(ledgerSumOf(result.donorId(), "HOLD"), ledgerSumOf(result.streamerId(), "EARN"));
        }

        private record TimeoutResult(long donorId, StoredResponse first, StoredResponse resend) {
        }

        // 서버는 본 처리를 2초 늦게 끝내고, 클라이언트는 1초 기다리다 끊고 같은 키로 다시 보낸다.
        // 다시 보낸 것이 "처리 중"이면 화면처럼 Retry-After(1초)만큼 기다렸다 같은 키로 다시
        private TimeoutResult resendAfterTimeout() throws Exception {
            long donorId = signUp();
            seedHold(donorId, 5_000);
            LiveChannel channel = newLiveChannel();
            PointRequestCommand command = donationCommand(donorId, channel.id(), newKey(), 300);
            Supplier<Object> slowWork = () -> {
                try {
                    Thread.sleep(2_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return donationService.donate(donorId, channel.id(), 300, "");
            };
            ExecutorService server = Executors.newSingleThreadExecutor();
            try {
                Future<StoredResponse> firstCall = server.submit(() -> pointRequestGuard.handle(command, slowWork));
                try {
                    firstCall.get(1, TimeUnit.SECONDS);
                } catch (TimeoutException clientGaveUp) {
                    // 클라이언트는 여기서 끊는다. 서버는 계속 처리한다
                }
                StoredResponse resend = null;
                List<String> attempts = new ArrayList<>();
                for (int attempt = 0; attempt < 10 && resend == null; attempt++) {
                    try {
                        resend = pointRequestGuard.handle(command,
                                () -> donationService.donate(donorId, channel.id(), 300, ""));
                        attempts.add(String.valueOf(resend.status()));
                    } catch (RetryLaterException inProgress) {
                        attempts.add(inProgress.getCode().name());
                        Thread.sleep(inProgress.getRetryAfterSeconds() * 1_000);
                    }
                }
                StoredResponse first = firstCall.get(10, TimeUnit.SECONDS);
                System.out.printf("[defect-repro] timeout resend first=%s resendAttempts=%s resend=%s donateLines=%d donations=%d%n",
                        first, attempts, resend, ledgerLinesOf(donorId, "DONATE"), donationsBy(donorId));
                return new TimeoutResult(donorId, first, resend);
            } finally {
                server.shutdownNow();
            }
        }

        @Test
        @DisplayName("should write one DONATE ledger line when the client gives up after 1 second on a donation the server delays by 2 seconds and resends the same key")
        void timeoutWritesOneLine() throws Exception {
            TimeoutResult result = resendAfterTimeout();

            assertThat(ledgerLinesOf(result.donorId(), "DONATE")).isEqualTo(1);
        }

        @Test
        @DisplayName("should give the resend the first result when the client gives up after 1 second on a donation the server delays by 2 seconds")
        void timeoutReplaysFirst() throws Exception {
            TimeoutResult result = resendAfterTimeout();

            assertThat(result.resend()).isEqualTo(result.first());
        }

        private record StalledResult(long donorId, StoredResponse original, StoredResponse takeover) {
        }

        // 원래 요청이 돈을 움직이기 전에 멈춘 사이 만료가 지나 같은 키의 재전송이 넘겨받아 끝낸다. 그 뒤 원래 요청이 깨어난다.
        // 30초를 기다리지 않으려고 멈춘 동안 lease_until을 과거로 돌린다
        private StalledResult originalWakesAfterTakeover() throws Exception {
            long donorId = signUp();
            seedHold(donorId, 5_000);
            LiveChannel channel = newLiveChannel();
            PointRequestCommand command = donationCommand(donorId, channel.id(), newKey(), 300);
            CountDownLatch originalStalled = new CountDownLatch(1);
            CountDownLatch wakeOriginal = new CountDownLatch(1);
            ExecutorService server = Executors.newSingleThreadExecutor();
            try {
                Future<StoredResponse> original = server.submit(() -> pointRequestGuard.handle(command, () -> {
                    originalStalled.countDown();
                    try {
                        wakeOriginal.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                    return donationService.donate(donorId, channel.id(), 300, "");
                }));
                if (!originalStalled.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("원래 요청이 본 처리에 닿지 않았다");
                }
                jdbcTemplate.update("""
                        UPDATE point_request SET lease_until = CAST(SYSTIMESTAMP AS TIMESTAMP) - INTERVAL '1' SECOND
                        WHERE member_id = ? AND request_key = ?""", donorId, command.requestKey());
                StoredResponse takeover = pointRequestGuard.handle(command,
                        () -> donationService.donate(donorId, channel.id(), 300, ""));
                wakeOriginal.countDown();
                return new StalledResult(donorId, original.get(10, TimeUnit.SECONDS), takeover);
            } finally {
                wakeOriginal.countDown();
                server.shutdownNow();
            }
        }

        @Test
        @DisplayName("should write one DONATE ledger line when a stalled original request wakes up after a resend took over its expired lease and finished")
        void stalledOriginalWritesOneLine() throws Exception {
            StalledResult result = originalWakesAfterTakeover();

            assertThat(ledgerLinesOf(result.donorId(), "DONATE")).isEqualTo(1);
        }

        @Test
        @DisplayName("should give the stalled original request the takeover result when it wakes up after a resend took over its expired lease and finished")
        void stalledOriginalReplaysTakeover() throws Exception {
            StalledResult result = originalWakesAfterTakeover();

            assertThat(result.original()).isEqualTo(result.takeover());
        }
    }

    @Nested
    @DisplayName("PointRequestPurger")
    class Purger {

        // 앞선 테스트가 남긴 잠금을 지운다(풀지 않는 잠금이라 남아 있다)
        @BeforeEach
        void releaseLock() {
            redis.delete(PointRequestPurger.LOCK_KEY);
        }

        // ageMinutes 전에 만든 DONE 기록 count개
        private void seedRecords(long memberId, int count, int ageMinutes) {
            jdbcTemplate.update("""
                    INSERT INTO point_request (member_id, request_key, kind, fingerprint, status, lease_until,
                                               response_status, response_body, created_at)
                    SELECT ?, LOWER(RAWTOHEX(SYS_GUID())), 'CHARGE', RPAD('a', 64, 'a'), 'DONE', SYSTIMESTAMP, 201, '{}',
                           SYSTIMESTAMP - NUMTODSINTERVAL(?, 'MINUTE')
                    FROM dual CONNECT BY LEVEL <= ?""", memberId, ageMinutes, count);
        }

        @Test
        @DisplayName("should delete a request record created 24 hours and 1 minute ago when the purge runs")
        void deletesOld() {
            long memberId = signUp();
            seedRecords(memberId, 1, 24 * 60 + 1);

            pointRequestPurger.purge();

            assertThat(requestRecordsOf(memberId)).isZero();
        }

        @Test
        @DisplayName("should keep a request record created 23 hours ago when the purge runs")
        void keepsRecent() {
            long memberId = signUp();
            seedRecords(memberId, 1, 23 * 60);

            pointRequestPurger.purge();

            assertThat(requestRecordsOf(memberId)).isEqualTo(1);
        }

        @Test
        @DisplayName("should delete all 1,001 old records when the purge runs")
        void deletesAcrossBatches() {
            long memberId = signUp();
            seedRecords(memberId, 1_001, 24 * 60 + 1);

            pointRequestPurger.purge();

            assertThat(requestRecordsOf(memberId)).isZero();
        }

        @Test
        @DisplayName("should let only one of two purges that run at the same time delete")
        void onlyOneServerPurges() throws Exception {
            long memberId = signUp();
            seedRecords(memberId, 10, 24 * 60 + 1);
            ExecutorService servers = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                List<Future<OptionalLong>> runs = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    runs.add(servers.submit(() -> {
                        start.await();
                        return pointRequestPurger.purge();
                    }));
                }
                start.countDown();
                List<Boolean> purged = new ArrayList<>();
                for (Future<OptionalLong> run : runs) {
                    purged.add(run.get(30, TimeUnit.SECONDS).isPresent());
                }

                assertThat(purged).containsExactlyInAnyOrder(true, false);
            } finally {
                servers.shutdownNow();
            }
        }
    }
}
