package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;

import com.livestream.TestcontainersConfiguration;
import com.livestream.channel.Channel;
import com.livestream.channel.ChannelMapper;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;

// 측정(#81)이 쓰는 SQL 파일(perf/)을 진짜 Oracle에서 돌린다. 측정 결론(어긋난 계정 0)이 이 SQL에 달려 있다.
// 테스트마다 롤백한다(@Transactional) — 공유 DB에서 포인트 표를 통째로 비우므로 다른 테스트의 데이터
// (대조 테스트가 일부러 어긋나게 둔 계정 등)와 서로 영향을 주지 않게. 컨텍스트는 다른 통합 테스트와 같은 설정이다
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class DonationPerfSqlTest {

    // gradle 테스트의 작업 폴더는 backend다
    private static final Path VERIFY_SQL = Path.of("../perf/donation-verify.sql");
    private static final Path RESET_SQL = Path.of("../perf/donation-reset.sql");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MemberService memberService;

    @Autowired
    private ChannelMapper channelMapper;

    private record VerifyResult(long accounts, long mismatched) {
    }

    private static String unique() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 1_000_000));
    }

    private VerifyResult verify() throws IOException {
        String sql = Files.readString(VERIFY_SQL).strip();
        sql = sql.endsWith(";") ? sql.substring(0, sql.length() - 1) : sql;
        return jdbcTemplate.queryForObject(sql,
                (rs, i) -> new VerifyResult(rs.getLong("accounts"), rs.getLong("mismatched")));
    }

    // 측정에서는 sqlplus가 COMMIT까지 돌린다. 여기서는 테스트 트랜잭션을 롤백해야 하므로 COMMIT만 뺀다
    private void reset() throws IOException {
        String script = String.join("\n", Files.readAllLines(RESET_SQL).stream()
                .filter(line -> !line.strip().startsWith("--"))
                .toList());
        Arrays.stream(script.split(";"))
                .map(String::strip)
                .filter(statement -> !statement.isEmpty() && !statement.equalsIgnoreCase("COMMIT"))
                .forEach(jdbcTemplate::execute);
    }

    // 검사 대상만 남기려고 포인트 표를 비운다(롤백된다). reset 파일과 따로 두어 verify 테스트가 reset 구현에 기대지 않게 한다
    private void clearPointTables() {
        jdbcTemplate.update("DELETE FROM donation");
        jdbcTemplate.update("DELETE FROM point_ledger");
        jdbcTemplate.update("DELETE FROM point_request");
        jdbcTemplate.update("DELETE FROM point_account_slot");
        jdbcTemplate.update("DELETE FROM point_account");
    }

    // 적립 계정의 슬롯 16개. 주어진 슬롯에만 잔액을 둔다
    private void slots(long accountId, Map<Integer, Long> balances) {
        for (int slot = 0; slot < 16; slot++) {
            jdbcTemplate.update("INSERT INTO point_account_slot (account_id, slot, balance) VALUES (?, ?, ?)",
                    accountId, slot, balances.getOrDefault(slot, 0L));
        }
    }

    private long member() {
        return memberService.signUp(new SignUpRequest("p" + unique() + "@example.com", "abcd1234", "측정" + unique()))
                .id();
    }

    private long account(long memberId, String type, long balance) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO point_account (member_id, type, balance) VALUES (?, ?, ?)", new String[] {"id"});
            ps.setLong(1, memberId);
            ps.setString(2, type);
            ps.setLong(3, balance);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    private void ledger(long accountId, long amount) {
        jdbcTemplate.update("""
                INSERT INTO point_ledger (account_id, transfer_id, kind, amount, balance_after)
                VALUES (?, point_transfer_seq.NEXTVAL, 'CHARGE', ?, ?)""", accountId, amount, amount);
    }

    private long count(String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    @Nested
    @DisplayName("donation-verify.sql")
    class Verify {

        @Test
        @DisplayName("should count zero mismatched accounts when every balance equals its ledger sum")
        void zeroWhenConsistent() throws IOException {
            clearPointTables();
            long hold = account(member(), "HOLD", 5_000);
            ledger(hold, 5_000);
            long earn = account(member(), "EARN", 300);
            ledger(earn, 100);
            ledger(earn, 200);

            assertThat(verify().mismatched()).isZero();
        }

        @Test
        @DisplayName("should report how many accounts it checked")
        void reportsAccountsChecked() throws IOException {
            clearPointTables();
            long first = member();
            ledger(account(first, "HOLD", 1_000), 1_000);
            ledger(account(first, "EARN", 2_000), 2_000);
            ledger(account(member(), "HOLD", 3_000), 3_000);

            assertThat(verify().accounts()).isEqualTo(3);
        }

        @Test
        @DisplayName("should count a balance that is off by one point from its ledger sum as mismatched")
        void offByOne() throws IOException {
            clearPointTables();
            ledger(account(member(), "HOLD", 5_001), 5_000);

            assertThat(verify().mismatched()).isEqualTo(1);
        }

        @Test
        @DisplayName("should count an account with a nonzero balance and no ledger lines as mismatched")
        void balanceWithoutLedger() throws IOException {
            clearPointTables();
            account(member(), "HOLD", 1_000);

            assertThat(verify().mismatched()).isEqualTo(1);
        }

        @Test
        @DisplayName("should not count an account with a zero balance and no ledger lines")
        void zeroBalanceWithoutLedger() throws IOException {
            clearPointTables();
            account(member(), "HOLD", 0);

            assertThat(verify()).isEqualTo(new VerifyResult(1, 0));
        }

        @Test
        @DisplayName("should count a hold account whose balance differs from its ledger sum")
        void holdMismatch() throws IOException {
            clearPointTables();
            long donor = member();
            ledger(account(donor, "HOLD", 4_000), 5_000);
            ledger(account(member(), "HOLD", 2_000), 2_000);

            assertThat(verify().mismatched()).isEqualTo(1);
        }

        @Test
        @DisplayName("should not count an earned account whose ledger lines are spread over several slots that sum to the ledger")
        void slotsMatchingLedger() throws IOException {
            clearPointTables();
            long earn = account(member(), "EARN", 0);
            slots(earn, Map.of(0, 100L, 9, 200L));
            ledger(earn, 100);
            ledger(earn, 100);
            ledger(earn, 100);

            assertThat(verify().mismatched()).isZero();
        }

        @Test
        @DisplayName("should count an earned account whose slot sum differs from its ledger sum")
        void slotMismatch() throws IOException {
            clearPointTables();
            slots(account(member(), "EARN", 0), Map.of(6, 100L));
            ledger(account(member(), "HOLD", 2_000), 2_000);

            assertThat(verify().mismatched()).isEqualTo(1);
        }

        @Test
        @DisplayName("should count an earned account whose balance differs from its ledger sum")
        void earnMismatch() throws IOException {
            clearPointTables();
            ledger(account(member(), "EARN", 900), 1_000);
            ledger(account(member(), "HOLD", 2_000), 2_000);

            assertThat(verify().mismatched()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("donation-reset.sql")
    class Reset {

        // 네 표에 한 줄 이상씩 넣는다: 회원 → 채널 → 방송 → 계정·원장 → 후원·요청 기록
        private void fillPointTables() {
            long donor = member();
            long streamer = member();
            Channel channel = new Channel(streamer, "채널" + unique(), "");
            channelMapper.insert(channel);
            jdbcTemplate.update("INSERT INTO broadcast (channel_id) VALUES (?)", channel.getId());
            long broadcastId = jdbcTemplate.queryForObject(
                    "SELECT id FROM broadcast WHERE channel_id = ?", Long.class, channel.getId());
            ledger(account(donor, "HOLD", 1_000), 1_000);
            ledger(account(streamer, "EARN", 0), 0);
            jdbcTemplate.update("""
                    INSERT INTO donation (transfer_id, donor_member_id, channel_id, broadcast_id, amount, donor_nickname)
                    VALUES (point_transfer_seq.NEXTVAL, ?, ?, ?, 100, '측정')""", donor, channel.getId(), broadcastId);
            jdbcTemplate.update("""
                    INSERT INTO point_request (member_id, request_key, kind, fingerprint, status, lease_until)
                    VALUES (?, ?, 'DONATION', ?, 'DONE', SYSTIMESTAMP)""",
                    donor, UUID.randomUUID().toString(), "0".repeat(64));
        }

        @Test
        @DisplayName("should leave no donations, ledger lines, point requests or point accounts")
        void emptiesPointTables() throws IOException {
            fillPointTables();

            reset();

            assertThat(List.of(count("donation"), count("point_ledger"), count("point_request"),
                    count("point_account"))).containsOnly(0L);
        }

        @Test
        @DisplayName("should leave no earn slots")
        void emptiesEarnSlots() throws IOException {
            fillPointTables();
            // 방금 만든 적립 계정에만(다른 테스트가 커밋한 계정은 이미 슬롯이 있다)
            jdbcTemplate.update("""
                    INSERT INTO point_account_slot (account_id, slot, balance)
                    SELECT a.id, 0, 0 FROM point_account a
                    WHERE a.type = 'EARN'
                      AND NOT EXISTS (SELECT 1 FROM point_account_slot s WHERE s.account_id = a.id)""");

            reset();

            assertThat(count("point_account_slot")).isZero();
        }

        @Test
        @DisplayName("should keep members, channels and broadcasts")
        void keepsMembersChannelsBroadcasts() throws IOException {
            fillPointTables();
            List<Long> before = List.of(count("member"), count("channel"), count("broadcast"));

            reset();

            assertThat(List.of(count("member"), count("channel"), count("broadcast"))).isEqualTo(before);
        }
    }
}
