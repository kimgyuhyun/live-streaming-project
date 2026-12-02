package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.common.error.BusinessException;
import com.livestream.member.LoginRequest;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

// 진짜 Oracle·Redis 컨테이너와 보안 필터·Spring Session 필터를 모두 거친다. 회원·채널은 매번 새로 만든다.
// 동시성 테스트는 테스트 트랜잭션 없이 스레드마다 서비스를 불러 각자 커밋하게 한다(defect-repro).
// 연결 풀은 테스트 설정(config/application.yml)에서 스레드 수보다 크게 둔다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DonationIntegrationTest {

    private static final String ALLOWED_ORIGIN = "http://localhost:8000";
    private static final String PASSWORD = "abcd1234";
    private static final String SESSION_COOKIE = "SESSION";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MemberService memberService;

    @Autowired
    private DonationService donationService;

    @Autowired
    private ChannelMapper channelMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static String unique() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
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

    private record Member(long id, String nickname, Cookie session) {
    }

    private record LiveChannel(long id, Member streamer) {
    }

    // 가입만 한 회원(서비스를 직접 부르는 동시성 테스트용). 한 테스트가 수십 명을 만들므로
    // 6자리 난수 대신 UUID로 이메일·닉네임(최대 12자)이 겹치지 않게 한다
    private long signUp() {
        String key = UUID.randomUUID().toString().replace("-", "");
        return memberService.signUp(new SignUpRequest("d" + key + "@example.com", PASSWORD, "후원" + key.substring(0, 10)))
                .id();
    }

    // 새로 가입하고 로그인한 회원
    private Member newMember() throws Exception {
        String email = "d" + unique() + "@example.com";
        String nickname = "후원" + unique();
        long id = memberService.signUp(new SignUpRequest(email, PASSWORD, nickname)).id();
        Cookie session = mockMvc.perform(post("/api/auth/login")
                        .with(randomIp())
                        .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(SESSION_COOKIE);
        return new Member(id, nickname, session);
    }

    // 채널을 가진 스트리머. 방송은 MediaMTX 훅과 같은 경로로 시작한다
    private LiveChannel newChannel(boolean live) throws Exception {
        Member streamer = newMember();
        Channel channel = new Channel(streamer.id(), "채널" + unique(), "");
        channelMapper.insert(channel);
        if (live) {
            startBroadcast(channel.getId());
        }
        return new LiveChannel(channel.getId(), streamer);
    }

    private void startBroadcast(long channelId) throws Exception {
        mockMvc.perform(post("/internal/mediamtx/available").param("path", "live/" + channelId))
                .andExpect(status().isNoContent());
    }

    private void endBroadcast(long channelId) throws Exception {
        mockMvc.perform(post("/internal/mediamtx/unavailable").param("path", "live/" + channelId))
                .andExpect(status().isNoContent());
    }

    private long liveBroadcastIdOf(long channelId) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM broadcast WHERE channel_id = ? AND ended_at IS NULL", Long.class, channelId);
    }

    // 보유 포인트를 amount로 만들고 원장 CHARGE 한 줄을 함께 쓴다(원장 합이 처음부터 보유와 같게).
    // 충전 단위(1,000)보다 작은 잔액(200·300)이 필요해서 SQL로 넣는다
    private void seedHold(long memberId, long amount) {
        jdbcTemplate.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'HOLD', ?)", memberId, amount);
        jdbcTemplate.update("""
                INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)
                SELECT id, point_transfer_seq.NEXTVAL, 'CHARGE', ?, ? FROM point_account
                WHERE member_id = ? AND type = 'HOLD'""", amount, amount, memberId);
    }

    private ResultActions donate(Cookie session, long channelId, String body) throws Exception {
        return mockMvc.perform(post("/api/channels/" + channelId + "/donations")
                .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                .cookie(session)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions donate(Cookie session, long channelId, long amount, String message) throws Exception {
        return donate(session, channelId,
                objectMapper.writeValueAsString(Map.of("amount", amount, "message", message)));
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

    // 그 회원 적립 슬롯의 (번호, 잔액), 번호 순
    private List<List<Long>> earnSlotsOf(long memberId) {
        return jdbcTemplate.query("""
                SELECT s.slot, s.balance FROM point_account_slot s
                JOIN point_account a ON a.id = s.account_id
                WHERE a.member_id = ? AND a.type = 'EARN'
                ORDER BY s.slot""", (rs, i) -> List.of(rs.getLong(1), rs.getLong(2)), memberId);
    }

    private long earnSlotSumOf(long memberId) {
        return earnSlotsOf(memberId).stream().mapToLong(slot -> slot.get(1)).sum();
    }

    // 서로 다른 회원 n명(각 보유 100)이 같은 채널에 100씩 동시에 후원한다
    private Map<String, Integer> manyDonorsAtOnce(LiveChannel channel, int count) throws InterruptedException {
        List<Long> donors = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            long donorId = signUp();
            seedHold(donorId, 100);
            donors.add(donorId);
        }
        return runAtOnce(count, i -> donationService.donate(donors.get(i), channel.id(), 100, ""));
    }

    private long ledgerLinesOf(long memberId) {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM point_ledger l
                JOIN point_account a ON a.id = l.account_id
                WHERE a.member_id = ?""", Long.class, memberId);
    }

    private long donationsBy(long memberId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM donation WHERE donor_member_id = ?", Long.class, memberId);
    }

    // 보유·적립·원장 줄·donation 줄을 한 번에 본다("아무것도 바뀌지 않았다"를 직접 단언)
    private List<Long> stateOf(long donorId, long streamerId) {
        return List.of(balanceOf(donorId, "HOLD"), balanceOf(streamerId, "EARN"), ledgerLinesOf(donorId),
                ledgerLinesOf(streamerId), donationsBy(donorId));
    }

    // 결과 기록용. 성공은 "success", 실패는 오류 코드 또는 예외 이름으로 센다
    private Map<String, Integer> runAtOnce(int threads, IntConsumer task) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        Map<String, Integer> outcomes = new ConcurrentHashMap<>();
        try {
            for (int i = 0; i < threads; i++) {
                int index = i;
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        task.accept(index);
                        outcomes.merge("success", 1, Integer::sum);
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
        return outcomes;
    }

    // 사양 재현 기준 1: 보유 5,000인 회원이 100 후원 100건을 동시에. 기록할 수치를 함께 남긴다
    private Map<String, Integer> raceHundredDonations(long donorId, LiveChannel channel) throws InterruptedException {
        seedHold(donorId, 5_000);
        long started = System.nanoTime();
        Map<String, Integer> outcomes = runAtOnce(100, i -> donationService.donate(donorId, channel.id(), 100, ""));
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        long streamerId = channel.streamer().id();
        System.out.printf("[defect-repro] donation race outcomes=%s hold=%d holdLedgerSum=%d earn=%d earnLedgerSum=%d"
                        + " donorLedgerLines=%d donations=%d elapsedMs=%d%n",
                outcomes, balanceOf(donorId, "HOLD"), ledgerSumOf(donorId, "HOLD"), balanceOf(streamerId, "EARN"),
                ledgerSumOf(streamerId, "EARN"), ledgerLinesOf(donorId), donationsBy(donorId), elapsedMs);
        return outcomes;
    }

    @Nested
    @DisplayName("DonationIntegration")
    class Donations {

        @Test
        @DisplayName("should return 201 with balance 700 when a member with 1,000 donates 300 to a live channel")
        void returnsCreated() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "화이팅")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.amount").value(300))
                    .andExpect(jsonPath("$.balance").value(700))
                    .andExpect(jsonPath("$.donationId").isNumber());
        }

        @Test
        @DisplayName("should leave the donor with 700 and the streamer with 300 earned when a member with 1,000 donates 300 to a live channel")
        void movesPoints() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "화이팅").andExpect(status().isCreated());

            assertThat(List.of(balanceOf(donor.id(), "HOLD"), balanceOf(channel.streamer().id(), "EARN")))
                    .containsExactly(700L, 300L);
        }

        @Test
        @DisplayName("should write DONATE -300 and RECEIVE +300 ledger lines with the same transfer id when a member with 1,000 donates 300")
        void writesLedger() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "화이팅").andExpect(status().isCreated());

            List<Map<String, Object>> lines = jdbcTemplate.queryForList("""
                    SELECT a.member_id, a.type, l.kind, l.amount, l.balance_after, l.transfer_id FROM point_ledger l
                    JOIN point_account a ON a.id = l.account_id
                    WHERE a.member_id IN (?, ?) AND l.kind IN ('DONATE', 'RECEIVE')
                    ORDER BY l.kind""", donor.id(), channel.streamer().id());
            assertThat(lines).extracting(line -> List.of(((Number) line.get("MEMBER_ID")).longValue(), line.get("TYPE"),
                            line.get("KIND"), ((Number) line.get("AMOUNT")).longValue(),
                            ((Number) line.get("BALANCE_AFTER")).longValue(), ((Number) line.get("TRANSFER_ID")).longValue()))
                    .containsExactly(
                            List.of(donor.id(), "HOLD", "DONATE", -300L, 700L,
                                    ((Number) lines.get(0).get("TRANSFER_ID")).longValue()),
                            List.of(channel.streamer().id(), "EARN", "RECEIVE", 300L, 300L,
                                    ((Number) lines.get(0).get("TRANSFER_ID")).longValue()));
        }

        @Test
        @DisplayName("should record the donor nickname, the message and the current broadcast id when a member donates 300 with 화이팅")
        void recordsDonation() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "화이팅").andExpect(status().isCreated());

            Map<String, Object> row = jdbcTemplate.queryForMap("""
                    SELECT d.donor_nickname, d.message, d.broadcast_id, d.channel_id, d.amount,
                           CASE WHEN d.transfer_id = l.transfer_id THEN 1 ELSE 0 END AS same_transfer
                    FROM donation d
                    JOIN point_ledger l ON l.transfer_id = d.transfer_id AND l.kind = 'DONATE'
                    WHERE d.donor_member_id = ?""", donor.id());
            assertThat(List.of(row.get("DONOR_NICKNAME"), row.get("MESSAGE"), ((Number) row.get("BROADCAST_ID")).longValue(),
                    ((Number) row.get("CHANNEL_ID")).longValue(), ((Number) row.get("AMOUNT")).longValue(),
                    ((Number) row.get("SAME_TRANSFER")).intValue()))
                    .containsExactly(donor.nickname(), "화이팅", liveBroadcastIdOf(channel.id()), channel.id(), 300L, 1);
        }

        @Test
        @DisplayName("should store 안 녕 when a member donates with a message that has a line break between the words and spaces around them")
        void storesNormalizedMessage() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "  안\n녕  ").andExpect(status().isCreated());

            assertThat(jdbcTemplate.queryForObject(
                    "SELECT message FROM donation WHERE donor_member_id = ?", String.class, donor.id()))
                    .isEqualTo("안 녕");
        }

        @Test
        @DisplayName("should return 201 when a member donates 100")
        void acceptsMinimum() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 100, "")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.balance").value(900));
        }

        @Test
        @DisplayName("should return 201 when a member donates with an empty message")
        void acceptsEmptyMessage() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), "{\"amount\":300,\"message\":\"\"}")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.balance").value(700));
        }

        @Test
        @DisplayName("should return 201 when the message has exactly 100 visible characters")
        void acceptsHundredCharacters() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "가".repeat(100))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.balance").value(700));
        }

        @Test
        @DisplayName("should return 201 and leave the hold balance at 0 when a member with 300 donates 300")
        void spendsWholeBalance() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 300);

            donate(donor.session(), channel.id(), 300, "")
                    .andExpect(status().isCreated())
                    .andExpect(content().json("{\"amount\":300,\"balance\":0}", JsonCompareMode.LENIENT));
        }

        @Test
        @DisplayName("should succeed exactly 50 times and reject the other 50 with POINT_INSUFFICIENT when a member with 5,000 sends a hundred 100 donations at the same time")
        void raceSucceedsFiftyTimes() throws Exception {
            LiveChannel channel = newChannel(true);
            long donorId = signUp();

            Map<String, Integer> outcomes = raceHundredDonations(donorId, channel);

            assertThat(outcomes).isEqualTo(Map.of("success", 50, "POINT_INSUFFICIENT", 50));
        }

        @Test
        @DisplayName("should end with hold 0, earned 5,000 and ledger sums equal to both balances when a member with 5,000 sends a hundred 100 donations at the same time")
        void raceKeepsLedger() throws Exception {
            LiveChannel channel = newChannel(true);
            long donorId = signUp();
            long streamerId = channel.streamer().id();

            raceHundredDonations(donorId, channel);

            assertThat(List.of(balanceOf(donorId, "HOLD"), ledgerSumOf(donorId, "HOLD"),
                    balanceOf(streamerId, "EARN"), ledgerSumOf(streamerId, "EARN")))
                    .containsExactly(0L, 0L, 5_000L, 5_000L);
        }

        @Test
        @DisplayName("should accept all 50 donations with earned 5,000 and no deadlock when 50 different members each donate 100 to the same channel at the same time")
        void manyDonorsOneChannel() throws Exception {
            // 적립 계정이 아직 없는 채널. 첫 MERGE도 동시에 겪는다
            LiveChannel channel = newChannel(true);
            List<Long> donors = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                long donorId = signUp();
                seedHold(donorId, 100);
                donors.add(donorId);
            }

            Map<String, Integer> outcomes = runAtOnce(50,
                    i -> donationService.donate(donors.get(i), channel.id(), 100, ""));

            assertThat(List.of(outcomes, balanceOf(channel.streamer().id(), "EARN")))
                    .containsExactly(Map.of("success", 50), 5_000L);
        }

        @Test
        @DisplayName("should leave the streamer's earn slots summing to 300 when a member donates 300 to a live channel")
        void addsToEarnSlots() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "").andExpect(status().isCreated());

            assertThat(earnSlotSumOf(channel.streamer().id())).isEqualTo(300L);
        }

        @Test
        @DisplayName("should write the RECEIVE ledger line with balance after 500 when the streamer already earned 200 and a member donates 300")
        void receiveBalanceAfterIsSlotSum() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);
            donate(donor.session(), channel.id(), 200, "").andExpect(status().isCreated());

            donate(donor.session(), channel.id(), 300, "").andExpect(status().isCreated());

            assertThat(jdbcTemplate.queryForObject("""
                    SELECT l.balance_after FROM point_ledger l JOIN point_account a ON a.id = l.account_id
                    WHERE a.member_id = ? AND l.kind = 'RECEIVE' AND l.amount = 300""",
                    Long.class, channel.streamer().id())).isEqualTo(500L);
        }

        @Test
        @DisplayName("should spread donations over more than one earn slot when 50 different members each donate 100 to the same channel at the same time")
        void spreadsOverSlots() throws Exception {
            LiveChannel channel = newChannel(true);

            manyDonorsAtOnce(channel, 50);

            assertThat(earnSlotsOf(channel.streamer().id()))
                    .filteredOn(slot -> slot.get(1) > 0).hasSizeGreaterThan(1);
        }

        @Test
        @DisplayName("should keep the earn slot sum equal to the RECEIVE ledger sum when 50 different members each donate 100 to the same channel at the same time")
        void slotSumMatchesLedger() throws Exception {
            LiveChannel channel = newChannel(true);
            long streamerId = channel.streamer().id();

            manyDonorsAtOnce(channel, 50);

            assertThat(List.of(earnSlotSumOf(streamerId), ledgerSumOf(streamerId, "EARN")))
                    .containsExactly(5_000L, 5_000L);
        }

        @Test
        @DisplayName("should create exactly sixteen earn slots when two members make the streamer's first donations at the same time")
        void createsSixteenSlotsOnce() throws Exception {
            LiveChannel channel = newChannel(true);

            manyDonorsAtOnce(channel, 2);

            assertThat(earnSlotsOf(channel.streamer().id())).extracting(slot -> slot.get(0))
                    .containsExactly(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L, 15L);
        }

        @Test
        @DisplayName("should leave every earn slot unchanged when a member with 200 donates 300")
        void keepsSlotsOnInsufficient() throws Exception {
            LiveChannel channel = newChannel(true);
            Member first = newMember();
            seedHold(first.id(), 1_000);
            donate(first.session(), channel.id(), 300, "").andExpect(status().isCreated());
            List<List<Long>> before = earnSlotsOf(channel.streamer().id());
            Member donor = newMember();
            seedHold(donor.id(), 200);

            donate(donor.session(), channel.id(), 300, "").andExpect(status().isConflict());

            assertThat(earnSlotsOf(channel.streamer().id())).hasSize(16).isEqualTo(before);
        }

        @Test
        @DisplayName("should return 409 DONATION_NOT_LIVE when a member donates right after the broadcast end hook")
        void rejectsRightAfterEnd() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);
            endBroadcast(channel.id());

            donate(donor.session(), channel.id(), 300, "")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DONATION_NOT_LIVE"));
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT and change nothing when a member donates 50")
        void rejectsFifty() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 50, "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

            assertThat(stateOf(donor.id(), channel.streamer().id())).containsExactly(1_000L, 0L, 1L, 0L, 0L);
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT and change nothing when a member donates 150")
        void rejectsHundredFifty() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 150, "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

            assertThat(stateOf(donor.id(), channel.streamer().id())).containsExactly(1_000L, 0L, 1L, 0L, 0L);
        }

        @Test
        @DisplayName("should return 400 INVALID_INPUT and change nothing when the message has 101 visible characters")
        void rejectsLongMessage() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "가".repeat(101))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

            assertThat(stateOf(donor.id(), channel.streamer().id())).containsExactly(1_000L, 0L, 1L, 0L, 0L);
        }

        @Test
        @DisplayName("should return 409 POINT_INSUFFICIENT and keep hold, earned and ledger when a member with 200 donates 300")
        void rejectsInsufficient() throws Exception {
            LiveChannel channel = newChannel(true);
            Member donor = newMember();
            seedHold(donor.id(), 200);

            donate(donor.session(), channel.id(), 300, "")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("POINT_INSUFFICIENT"));

            assertThat(stateOf(donor.id(), channel.streamer().id())).containsExactly(200L, 0L, 1L, 0L, 0L);
        }

        @Test
        @DisplayName("should return 409 DONATION_NOT_LIVE when a member donates to an offline channel")
        void rejectsOffline() throws Exception {
            LiveChannel channel = newChannel(false);
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), channel.id(), 300, "")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DONATION_NOT_LIVE"));
        }

        @Test
        @DisplayName("should return 400 DONATION_OWN_CHANNEL when a streamer donates to their own channel")
        void rejectsOwnChannel() throws Exception {
            LiveChannel channel = newChannel(true);
            seedHold(channel.streamer().id(), 1_000);

            donate(channel.streamer().session(), channel.id(), 300, "")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("DONATION_OWN_CHANNEL"));
        }

        @Test
        @DisplayName("should return 404 CHANNEL_NOT_FOUND when a member donates to a channel that does not exist")
        void rejectsMissingChannel() throws Exception {
            Member donor = newMember();
            seedHold(donor.id(), 1_000);

            donate(donor.session(), 999_999_999L, 300, "")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("CHANNEL_NOT_FOUND"));
        }

        @Test
        @DisplayName("should return 401 when a visitor who is not logged in donates")
        void rejectsAnonymous() throws Exception {
            LiveChannel channel = newChannel(true);

            mockMvc.perform(post("/api/channels/" + channel.id() + "/donations")
                            .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":300,\"message\":\"\"}"))
                    .andExpect(status().isUnauthorized());
        }
    }
}
