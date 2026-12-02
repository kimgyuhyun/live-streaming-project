package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

// 원장 대조(#80). 어긋남은 방어 코드를 믿지 않고 SQL로 계정 잔액을 직접 바꿔 만들고, 경보는 로그를 잡아 확인한다.
// DB를 다른 테스트와 같이 쓰므로(일부러 어긋나게 둔 계정이 있을 수 있다) ERROR는 이 테스트가 만든 계정 ID로 판정한다.
// 테스트 트랜잭션이 없다 — 동시 후원이 각자 커밋해야 진행 중 후원과 대조가 겹친다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class PointLedgerReconcilerIntegrationTest {

    private static final Pattern MISMATCH = Pattern.compile(
            "\\sERROR\\s.*POINT_LEDGER_MISMATCH accountId=(\\d+) balance=(-?\\d+) ledgerSum=(-?\\d+)");
    private static final Pattern SUMMARY = Pattern.compile(
            "\\sINFO\\s.*원장 대조 scope=(recent|all) accounts=(\\d+) mismatches=(\\d+) pendingRequests=(\\d+)");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MemberService memberService;

    @Autowired
    private PointService pointService;

    @Autowired
    private DonationService donationService;

    @Autowired
    private ChannelMapper channelMapper;

    @Autowired
    private PointLedgerReconciler reconciler;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    private static String unique() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
    }

    // 앞선 테스트가 남긴 잠금을 지운다(풀지 않는 잠금이라 남아 있다)
    @BeforeEach
    void clearLocks() {
        redis.delete(List.of(PointLedgerReconciler.RECENT_LOCK_KEY, PointLedgerReconciler.ALL_LOCK_KEY));
    }

    private long signUp() {
        return memberService.signUp(new SignUpRequest("l" + unique() + "@example.com", "abcd1234", "원장" + unique())).id();
    }

    // 방송 중인 채널. 방송은 MediaMTX 훅과 같은 경로로 시작한다. 반환: {채널ID, 스트리머ID}
    private long[] newLiveChannel() throws Exception {
        long streamerId = signUp();
        Channel channel = new Channel(streamerId, "채널" + unique(), "");
        channelMapper.insert(channel);
        mockMvc.perform(post("/internal/mediamtx/available").param("path", "live/" + channel.getId()))
                .andExpect(status().isNoContent());
        return new long[] {channel.getId(), streamerId};
    }

    private long accountIdOf(long memberId, String type) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM point_account WHERE member_id = ? AND type = ?", Long.class, memberId, type);
    }

    private long balanceOf(long accountId) {
        return jdbcTemplate.queryForObject("SELECT balance FROM point_account WHERE id = ?", Long.class, accountId);
    }

    // 계정 하나와 원장 한 줄(amount)을 minutesAgo 전에 쓴 것처럼 만든다. 잔액 = 원장 합으로 시작한다. 반환: 계정 ID
    private long seedAccount(String type, long amount, long minutesAgo) {
        long memberId = signUp();
        jdbcTemplate.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, ?, ?)",
                memberId, type, amount);
        long accountId = accountIdOf(memberId, type);
        jdbcTemplate.update("""
                INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after, created_at)
                VALUES (?, point_transfer_seq.NEXTVAL, ?, ?, ?, SYSTIMESTAMP - NUMTODSINTERVAL(?, 'MINUTE'))""",
                accountId, "HOLD".equals(type) ? "CHARGE" : "RECEIVE", amount, amount, minutesAgo);
        return accountId;
    }

    // 적립 계정(계정 행 0)과 슬롯 16개(주어진 슬롯에만 잔액), 1분 전에 쓴 RECEIVE 원장 줄들. 반환: 계정 ID
    private long seedEarnWithSlots(Map<Integer, Long> slotBalances, long... ledgerAmounts) {
        long memberId = signUp();
        jdbcTemplate.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'EARN', 0)", memberId);
        long accountId = accountIdOf(memberId, "EARN");
        for (int slot = 0; slot < 16; slot++) {
            jdbcTemplate.update("INSERT INTO point_account_slot (account_id, slot, balance) VALUES (?, ?, ?)",
                    accountId, slot, slotBalances.getOrDefault(slot, 0L));
        }
        for (long amount : ledgerAmounts) {
            jdbcTemplate.update("""
                    INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after, created_at)
                    VALUES (?, point_transfer_seq.NEXTVAL, 'RECEIVE', ?, ?, SYSTIMESTAMP - INTERVAL '1' MINUTE)""",
                    accountId, amount, amount);
        }
        return accountId;
    }

    // 원장을 거치지 않고 잔액만 바꾼다(누가 SQL로 한쪽만 고친 상황)
    private void shiftBalance(long accountId, long delta) {
        jdbcTemplate.update("UPDATE point_account SET balance = balance + ? WHERE id = ?", delta, accountId);
    }

    private static Set<Long> mismatchedIds(CapturedOutput output) {
        Set<Long> ids = new HashSet<>();
        Matcher matcher = MISMATCH.matcher(output.getOut());
        while (matcher.find()) {
            ids.add(Long.parseLong(matcher.group(1)));
        }
        return ids;
    }

    // 이 계정의 ERROR 줄. 없으면 empty
    private static Optional<String> mismatchLineOf(CapturedOutput output, long accountId) {
        Matcher matcher = MISMATCH.matcher(output.getOut());
        while (matcher.find()) {
            if (Long.parseLong(matcher.group(1)) == accountId) {
                return Optional.of(matcher.group());
            }
        }
        return Optional.empty();
    }

    // 마지막 INFO 요약 줄의 값. group 2 accounts, 3 mismatches, 4 pendingRequests
    private static MatchResult lastSummary(CapturedOutput output) {
        Matcher matcher = SUMMARY.matcher(output.getOut());
        MatchResult last = null;
        while (matcher.find()) {
            last = matcher.toMatchResult();
        }
        if (last == null) {
            throw new AssertionError("원장 대조 INFO 줄이 없다");
        }
        return last;
    }

    @Nested
    @DisplayName("reconcileRecent")
    class ReconcileRecent {

        @Test
        @DisplayName("should log no POINT_LEDGER_MISMATCH for accounts that charged and donated when the hourly reconciliation runs")
        void noAlertForNormalFlow(CapturedOutput output) throws Exception {
            long[] channel = newLiveChannel();
            long donorId = signUp();
            pointService.charge(donorId, 1_000);
            donationService.donate(donorId, channel[0], 300, "화이팅");
            List<Long> accounts = List.of(accountIdOf(donorId, "HOLD"), accountIdOf(channel[1], "EARN"));

            reconciler.reconcileRecent();

            assertThat(mismatchedIds(output)).doesNotContainAnyElementsOf(accounts);
        }

        @Test
        @DisplayName("should log the number of checked accounts at INFO when the hourly reconciliation runs")
        void logsCheckedAccounts(CapturedOutput output) {
            long memberId = signUp();
            pointService.charge(memberId, 1_000);
            long expected = jdbcTemplate.queryForObject("""
                    SELECT COUNT(DISTINCT account_id) FROM point_ledger
                    WHERE created_at >= CAST(SYSTIMESTAMP AS TIMESTAMP) - INTERVAL '70' MINUTE""", Long.class);

            reconciler.reconcileRecent();

            assertThat(Long.parseLong(lastSummary(output).group(2))).isEqualTo(expected);
        }

        @Test
        @DisplayName("should log the remaining request record count at INFO when the hourly reconciliation runs")
        void logsPendingRequests(CapturedOutput output) {
            long memberId = signUp();
            jdbcTemplate.update("""
                    INSERT INTO point_request (member_id, request_key, kind, fingerprint, status, lease_until,
                                               response_status, response_body)
                    VALUES (?, LOWER(RAWTOHEX(SYS_GUID())), 'CHARGE', RPAD('a', 64, 'a'), 'DONE', SYSTIMESTAMP, 201, '{}')""",
                    memberId);
            long expected = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM point_request", Long.class);

            reconciler.reconcileRecent();

            assertThat(Long.parseLong(lastSummary(output).group(4))).isEqualTo(expected);
        }

        @Test
        @DisplayName("should catch a diverged account whose last ledger line was written 69 minutes ago")
        void catchesAt69Minutes(CapturedOutput output) {
            long accountId = seedAccount("HOLD", 1_000, 69);
            shiftBalance(accountId, 100);

            reconciler.reconcileRecent();

            assertThat(mismatchedIds(output)).contains(accountId);
        }

        @Test
        @DisplayName("should skip a diverged account whose last ledger line was written 71 minutes ago")
        void skipsAt71Minutes(CapturedOutput output) {
            long accountId = seedAccount("HOLD", 1_000, 71);
            shiftBalance(accountId, 100);

            reconciler.reconcileRecent();

            assertThat(mismatchedIds(output)).doesNotContain(accountId);
        }

        @Test
        @DisplayName("should skip a diverged account that moved only 3 days ago")
        void skipsThreeDaysOld(CapturedOutput output) {
            long accountId = seedAccount("HOLD", 1_000, 3 * 24 * 60);
            shiftBalance(accountId, 100);

            reconciler.reconcileRecent();

            assertThat(mismatchedIds(output)).doesNotContain(accountId);
        }

        @Test
        @DisplayName("should log no POINT_LEDGER_MISMATCH for the donors and the streamer while 100 donations to one channel are in flight")
        void noFalseAlarmDuringDonations(CapturedOutput output) throws Exception {
            long[] channel = newLiveChannel();
            List<Long> donors = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                long donorId = signUp();
                pointService.charge(donorId, 1_000);
                donors.add(donorId);
            }
            ExecutorService pool = Executors.newFixedThreadPool(101);
            CountDownLatch start = new CountDownLatch(1);
            AtomicBoolean donating = new AtomicBoolean(true);
            try {
                List<Future<?>> donations = new ArrayList<>();
                for (long donorId : donors) {
                    donations.add(pool.submit(() -> {
                        start.await();
                        return donationService.donate(donorId, channel[0], 100, "");
                    }));
                }
                // 후원이 도는 동안 잠금을 지우며 대조를 되풀이한다
                Future<Integer> rounds = pool.submit(() -> {
                    start.await();
                    int count = 0;
                    do {
                        redis.delete(PointLedgerReconciler.RECENT_LOCK_KEY);
                        reconciler.reconcileRecent();
                        count++;
                    } while (donating.get());
                    return count;
                });
                start.countDown();
                for (Future<?> donation : donations) {
                    donation.get(120, TimeUnit.SECONDS);
                }
                donating.set(false);
                if (rounds.get(60, TimeUnit.SECONDS) < 1) {
                    throw new IllegalStateException("후원 중에 대조가 돌지 않았다");
                }
            } finally {
                pool.shutdownNow();
            }
            List<Long> accounts = new ArrayList<>();
            for (long donorId : donors) {
                accounts.add(accountIdOf(donorId, "HOLD"));
            }
            accounts.add(accountIdOf(channel[1], "EARN"));

            assertThat(mismatchedIds(output)).doesNotContainAnyElementsOf(accounts);
        }

        @Test
        @DisplayName("should let only one of two hourly reconciliations that start at the same time run")
        void onlyOneServerRunsRecent() throws Exception {
            assertThat(raceTwo(reconciler::reconcileRecent)).containsExactlyInAnyOrder(true, false);
        }

        @Test
        @DisplayName("should log POINT_LEDGER_MISMATCH at ERROR with the account ID and a balance 100 above the ledger sum when a recently moved HOLD balance is raised by 100 with SQL")
        void alertsRaisedHold(CapturedOutput output) {
            long memberId = signUp();
            pointService.charge(memberId, 1_000);
            long accountId = accountIdOf(memberId, "HOLD");
            shiftBalance(accountId, 100);

            reconciler.reconcileRecent();

            assertThat(mismatchLineOf(output, accountId))
                    .hasValueSatisfying(line -> assertThat(line).endsWith(
                            "POINT_LEDGER_MISMATCH accountId=" + accountId + " balance=1100 ledgerSum=1000"));
        }

        @Test
        @DisplayName("should keep the raised balance when it logs a mismatch")
        void keepsRaisedBalance() {
            long memberId = signUp();
            pointService.charge(memberId, 1_000);
            long accountId = accountIdOf(memberId, "HOLD");
            shiftBalance(accountId, 100);

            reconciler.reconcileRecent();

            assertThat(balanceOf(accountId)).isEqualTo(1_100);
        }

        // 공유 DB에 다른 테스트가 어긋나게 둔 계정이 있을 수 있어, 계정 하나를 어긋나게 만들기 전후 회차의 차이로 본다
        @Test
        @DisplayName("should log mismatches=1 at INFO when one checked account diverges")
        void countsOneMismatch(CapturedOutput output) {
            long accountId = seedAccount("HOLD", 1_000, 1);
            reconciler.reconcileRecent();
            long before = Long.parseLong(lastSummary(output).group(3));
            shiftBalance(accountId, 100);
            redis.delete(PointLedgerReconciler.RECENT_LOCK_KEY);

            reconciler.reconcileRecent();

            assertThat(Long.parseLong(lastSummary(output).group(3)) - before).isEqualTo(1);
        }

        @Test
        @DisplayName("should log POINT_LEDGER_MISMATCH for an EARN account when one of its earn slots is raised by 100 with SQL")
        void alertsRaisedEarnSlot(CapturedOutput output) {
            long accountId = seedEarnWithSlots(Map.of(3, 500L), 500);
            jdbcTemplate.update("UPDATE point_account_slot SET balance = balance + 100 WHERE account_id = ? AND slot = 3",
                    accountId);

            reconciler.reconcileRecent();

            assertThat(mismatchLineOf(output, accountId))
                    .hasValueSatisfying(line -> assertThat(line).endsWith(
                            "POINT_LEDGER_MISMATCH accountId=" + accountId + " balance=600 ledgerSum=500"));
        }

        @Test
        @DisplayName("should log POINT_LEDGER_MISMATCH for an EARN account whose balance is lowered by 100 with SQL")
        void alertsLoweredEarn(CapturedOutput output) {
            long accountId = seedAccount("EARN", 500, 1);
            shiftBalance(accountId, -100);

            reconciler.reconcileRecent();

            assertThat(mismatchLineOf(output, accountId))
                    .hasValueSatisfying(line -> assertThat(line).endsWith(
                            "POINT_LEDGER_MISMATCH accountId=" + accountId + " balance=400 ledgerSum=500"));
        }
    }

    @Nested
    @DisplayName("reconcileAll")
    class ReconcileAll {

        @Test
        @DisplayName("should log POINT_LEDGER_MISMATCH for a diverged account that moved only 3 days ago")
        void catchesThreeDaysOld(CapturedOutput output) {
            long accountId = seedAccount("HOLD", 1_000, 3 * 24 * 60);
            shiftBalance(accountId, 100);

            reconciler.reconcileAll();

            assertThat(mismatchedIds(output)).contains(accountId);
        }

        @Test
        @DisplayName("should log POINT_LEDGER_MISMATCH for an account that has a balance but no ledger line")
        void catchesAccountWithoutLedger(CapturedOutput output) {
            long memberId = signUp();
            jdbcTemplate.update("INSERT INTO point_account (member_id, type, balance) VALUES (?, 'HOLD', 100)", memberId);
            long accountId = accountIdOf(memberId, "HOLD");

            reconciler.reconcileAll();

            assertThat(mismatchLineOf(output, accountId))
                    .hasValueSatisfying(line -> assertThat(line).endsWith(
                            "POINT_LEDGER_MISMATCH accountId=" + accountId + " balance=100 ledgerSum=0"));
        }

        @Test
        @DisplayName("should log no POINT_LEDGER_MISMATCH for an EARN account whose three ledger lines landed in three different slots")
        void slotsMatchingLedger(CapturedOutput output) {
            long accountId = seedEarnWithSlots(Map.of(1, 100L, 5, 200L, 12, 300L), 100, 200, 300);

            reconciler.reconcileAll();

            assertThat(mismatchedIds(output)).doesNotContain(accountId);
        }

        @Test
        @DisplayName("should log POINT_LEDGER_MISMATCH for an EARN account whose account row balance is raised by 100 with SQL while its slots match the ledger")
        void alertsRaisedEarnRow(CapturedOutput output) {
            long accountId = seedEarnWithSlots(Map.of(0, 200L, 9, 300L), 200, 300);
            shiftBalance(accountId, 100);

            reconciler.reconcileAll();

            assertThat(mismatchLineOf(output, accountId))
                    .hasValueSatisfying(line -> assertThat(line).endsWith(
                            "POINT_LEDGER_MISMATCH accountId=" + accountId + " balance=600 ledgerSum=500"));
        }

        // 공유 DB라 계정 하나를 더하기 전후 회차의 accounts 차이로 본다
        @Test
        @DisplayName("should count an EARN account with sixteen slots as one checked account")
        void countsSlottedAccountOnce(CapturedOutput output) {
            reconciler.reconcileAll();
            long before = Long.parseLong(lastSummary(output).group(2));
            seedEarnWithSlots(Map.of(4, 100L), 100);
            redis.delete(PointLedgerReconciler.ALL_LOCK_KEY);

            reconciler.reconcileAll();

            assertThat(Long.parseLong(lastSummary(output).group(2)) - before).isEqualTo(1);
        }

        @Test
        @DisplayName("should let only one of two daily reconciliations that start at the same time run")
        void onlyOneServerRunsAll() throws Exception {
            assertThat(raceTwo(reconciler::reconcileAll)).containsExactlyInAnyOrder(true, false);
        }
    }

    // 서버 2대 자리. 두 스레드가 같이 출발해 각자 대조를 부른다. 반환: 돌았는지(잠금을 잡았는지) 둘
    private List<Boolean> raceTwo(java.util.concurrent.Callable<Optional<LedgerReconcileResult>> run) throws Exception {
        ExecutorService servers = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Optional<LedgerReconcileResult>>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                runs.add(servers.submit(() -> {
                    start.await();
                    return run.call();
                }));
            }
            start.countDown();
            List<Boolean> ran = new ArrayList<>();
            for (Future<Optional<LedgerReconcileResult>> result : runs) {
                ran.add(result.get(60, TimeUnit.SECONDS).isPresent());
            }
            return ran;
        } finally {
            servers.shutdownNow();
        }
    }
}
