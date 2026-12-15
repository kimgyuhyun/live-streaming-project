package com.livestream.donation;

import static org.assertj.core.api.Assertions.assertThat;

import com.livestream.TestcontainersConfiguration;
import com.livestream.member.MemberService;
import com.livestream.member.SignUpRequest;
import java.util.List;
import java.util.UUID;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class PointLedgerReconcilerPaymentIntegrationTest {

    @Autowired
    private PointLedgerReconciler reconciler;

    @Autowired
    private MemberService memberService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void clearLocks() {
        redis.delete(List.of(PointLedgerReconciler.RECENT_LOCK_KEY, PointLedgerReconciler.ALL_LOCK_KEY));
    }

    @Nested
    @DisplayName("reconcileAll")
    class ReconcileAll {

        @Test
        @DisplayName("should report zero mismatches and no ERROR logs when paid charges, cancelled charges, automatic cancellations and free charges agree")
        void acceptsNormalMix(CapturedOutput output) {
            LedgerReconcileResult before = reconciler.reconcileAll().orElseThrow();
            redis.delete(PointLedgerReconciler.ALL_LOCK_KEY);
            Account account = account(2_000, 0);
            String credited = payment(account, "CREDITED", 1_000, 1);
            ledger(account, credited, "CHARGE", 1_000, 1_000);
            String cancelled = payment(account, "CANCELLED", 1_000, 1);
            ledger(account, cancelled, "CHARGE", 1_000, 2_000);
            ledger(account, cancelled, "CHARGE_CANCEL", -1_000, 1_000);
            String rejected = payment(account, "REJECTED", 1_000, 1);
            ledger(account, null, "CHARGE", 1_000, 2_000);
            int logStart = output.getOut().length();

            LedgerReconcileResult result = reconciler.reconcileAll().orElseThrow();

            // 공유 DB의 기존 경보는 회차 전후 차이에서 제외한다.
            assertThat(result.mismatches() - before.mismatches()).isZero();
            assertThat(result.paymentMismatches() - before.paymentMismatches()).isZero();
            assertThat(result.heldMismatches() - before.heldMismatches()).isZero();
            assertThat(errorLines(output.getOut().substring(logStart))).noneMatch(line ->
                    line.contains("accountId=" + account.id() + " ") || line.endsWith("accountId=" + account.id())
                            || line.contains("paymentId=" + credited) || line.contains("paymentId=" + cancelled)
                            || line.contains("paymentId=" + rejected));
        }

        @Test
        @DisplayName("should log one payment ERROR and preserve the data when the ledger line of a credited payment was deleted")
        void alertsWithoutRepairingDeletedCharge(CapturedOutput output) {
            Account account = account(1_000, 0);
            String paymentId = payment(account, "CREDITED", 1_000, 1);
            ledger(account, paymentId, "CHARGE", 1_000, 1_000);
            assertThat(jdbc.update("""
                    DELETE FROM point_ledger
                    WHERE charge_payment_id = (SELECT id FROM charge_payment WHERE payment_id = ?)
                    """, paymentId)).isEqualTo(1);

            reconciler.reconcileAll().orElseThrow();

            assertPaymentAlert(output, paymentId, "CREDITED", 0);
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM point_ledger WHERE account_id = ?
                    """, Long.class, account.id())).isZero();
            assertThat(jdbc.queryForMap("SELECT status, amount FROM charge_payment WHERE payment_id = ?", paymentId))
                    .containsEntry("STATUS", "CREDITED");
            assertThat(jdbc.queryForObject("SELECT amount FROM charge_payment WHERE payment_id = ?", Long.class, paymentId))
                    .isEqualTo(1_000);
            assertThat(jdbc.queryForObject("SELECT balance FROM point_account WHERE id = ?", Long.class, account.id()))
                    .isEqualTo(1_000);
        }

        @Test
        @DisplayName("should alert for a cancelled payment when its cancellation ledger line is missing")
        void alertsMissingCancellation(CapturedOutput output) {
            Account account = account(1_000, 0);
            String paymentId = payment(account, "CANCELLED", 1_000, 1);
            ledger(account, paymentId, "CHARGE", 1_000, 1_000);

            reconciler.reconcileAll().orElseThrow();

            assertPaymentAlert(output, paymentId, "CANCELLED", 1_000);
        }

        @Test
        @DisplayName("should alert for a rejected payment when a charge ledger line is linked to it")
        void alertsRejectedWithCharge(CapturedOutput output) {
            Account account = account(1_000, 0);
            String paymentId = payment(account, "REJECTED", 1_000, 1);
            ledger(account, paymentId, "CHARGE", 1_000, 1_000);

            reconciler.reconcileAll().orElseThrow();

            assertPaymentAlert(output, paymentId, "REJECTED", 1_000);
        }

        @Test
        @DisplayName("should alert for wrong amounts when a credited payment has the wrong charge amount and a cancelled payment has a nonzero ledger sum")
        void alertsWrongLedgerAmounts(CapturedOutput output) {
            Account account = account(3_000, 0);
            String credited = payment(account, "CREDITED", 1_000, 1);
            ledger(account, credited, "CHARGE", 2_000, 2_000);
            String cancelled = payment(account, "CANCELLED", 2_000, 1);
            ledger(account, cancelled, "CHARGE", 2_000, 4_000);
            ledger(account, cancelled, "CHARGE_CANCEL", -1_000, 3_000);

            reconciler.reconcileAll().orElseThrow();

            assertPaymentAlert(output, credited, "CREDITED", 2_000);
            assertPaymentAlert(output, cancelled, "CANCELLED", 1_000);
        }

        @Test
        @DisplayName("should alert for raised held when the member has no payment and the hourly reconciliation skips the account")
        void findsHeldWithoutPaymentOnlyInDailyRun(CapturedOutput output) {
            Account account = account(2_000, 0);
            ledger(account, null, "CHARGE", 2_000, 2_000);
            raiseHeld(account);

            reconciler.reconcileRecent().orElseThrow();
            assertThat(heldAlerts(output, account)).isEmpty();
            reconciler.reconcileAll().orElseThrow();

            assertThat(heldAlerts(output, account)).hasSize(1);
        }

        @Test
        @Transactional(propagation = Propagation.NOT_SUPPORTED)
        @DisplayName("should report no mismatch when a cancellation transaction has written changes and has not committed")
        void ignoresUncommittedCancellation(CapturedOutput output) {
            Account account = account(1_000, 0);
            String paymentId = payment(account, "CREDITED", 1_000, 1);
            ledger(account, paymentId, "CHARGE", 1_000, 1_000);
            LedgerReconcileResult before = reconciler.reconcileAll().orElseThrow();
            redis.delete(PointLedgerReconciler.ALL_LOCK_KEY);

            TransactionTemplate writer = new TransactionTemplate(transactionManager);
            TransactionTemplate reader = new TransactionTemplate(transactionManager);
            reader.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            LedgerReconcileResult result = writer.execute(transaction -> {
                transaction.setRollbackOnly();
                assertThat(jdbc.update("UPDATE charge_payment SET status = 'CANCELLING' WHERE payment_id = ?", paymentId))
                        .isEqualTo(1);
                return reader.execute(read -> reconciler.reconcileAll().orElseThrow());
            });

            assertThat(result.paymentMismatches()).isEqualTo(before.paymentMismatches());
            assertThat(result.heldMismatches()).isEqualTo(before.heldMismatches());
            assertThat(paymentAlerts(output, paymentId)).isEmpty();
            assertThat(heldAlerts(output, account)).isEmpty();
        }
    }

    @Nested
    @DisplayName("reconcileRecent")
    class ReconcileRecent {

        @Test
        @DisplayName("should report no mismatch when held equals the sum of recent and old cancelling payments for a selected account")
        void includesOldCancellingPaymentsInHeld(CapturedOutput output) {
            LedgerReconcileResult before = reconciler.reconcileRecent().orElseThrow();
            redis.delete(PointLedgerReconciler.RECENT_LOCK_KEY);
            Account account = account(3_000, 3_000);
            String recent = payment(account, "CANCELLING", 1_000, 1);
            ledger(account, recent, "CHARGE", 1_000, 1_000);
            String old = payment(account, "CANCELLING", 2_000, 90);
            ledger(account, old, "CHARGE", 2_000, 3_000);

            LedgerReconcileResult result = reconciler.reconcileRecent().orElseThrow();

            assertThat(result.paymentMismatches()).isEqualTo(before.paymentMismatches());
            assertThat(result.heldMismatches()).isEqualTo(before.heldMismatches());
            assertThat(paymentAlerts(output, recent)).isEmpty();
            assertThat(paymentAlerts(output, old)).isEmpty();
            assertThat(heldAlerts(output, account)).isEmpty();
        }

        @Test
        @DisplayName("should alert for each mismatched payment when only one of its five activity timestamps is 69 minutes old")
        void selectsEachActivityTimestamp(CapturedOutput output) {
            Account account = account(0, 0);
            List<String> paymentIds = List.of("created_at", "credited_at", "cancel_requested_at",
                    "cancel_failed_at", "cancelled_at").stream().map(column -> {
                        String paymentId = payment(account, "CREDITED", 1_000, 71);
                        jdbc.update("UPDATE charge_payment SET " + column
                                + " = SYSTIMESTAMP - INTERVAL '69' MINUTE WHERE payment_id = ?", paymentId);
                        return paymentId;
                    }).toList();

            reconciler.reconcileRecent().orElseThrow();

            for (String paymentId : paymentIds) {
                assertPaymentAlert(output, paymentId, "CREDITED", 0);
            }
        }

        @Test
        @DisplayName("should skip a mismatched payment whose charge is 71 minutes old while the daily reconciliation alerts")
        void skipsOldMismatchUntilDailyRun(CapturedOutput output) {
            String paymentId = payment(account(0, 0), "CREDITED", 1_000, 71);
            jdbc.update("UPDATE charge_payment SET credited_at = created_at WHERE payment_id = ?", paymentId);

            reconciler.reconcileRecent().orElseThrow();
            assertThat(paymentAlerts(output, paymentId)).isEmpty();
            reconciler.reconcileAll().orElseThrow();

            assertPaymentAlert(output, paymentId, "CREDITED", 0);
        }

        @Test
        @DisplayName("should log one account ERROR and preserve held when held is raised for a member with recent payments")
        void alertsOnceForHeldWithRecentPayments(CapturedOutput output) {
            Account account = account(2_000, 0);
            for (int balanceAfter : List.of(1_000, 2_000)) {
                String paymentId = payment(account, "CREDITED", 1_000, 1);
                ledger(account, paymentId, "CHARGE", 1_000, balanceAfter);
            }
            raiseHeld(account);

            reconciler.reconcileRecent().orElseThrow();

            assertThat(heldAlerts(output, account)).hasSize(1);
            assertThat(jdbc.queryForObject("SELECT held FROM point_account WHERE id = ?", Long.class, account.id()))
                    .isEqualTo(1_000);
        }
    }

    private Account account(long balance, long held) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        long memberId = memberService.signUp(new SignUpRequest(
                "payment" + suffix + "@example.com", "abcd1234", "충전" + suffix)).id();
        jdbc.update("INSERT INTO point_account (member_id, type, balance, held) VALUES (?, 'HOLD', ?, ?)",
                memberId, balance, held);
        long id = jdbc.queryForObject("SELECT id FROM point_account WHERE member_id = ? AND type = 'HOLD'",
                Long.class, memberId);
        return new Account(id, memberId);
    }

    private String payment(Account account, String status, long amount, long minutesAgo) {
        String paymentId = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
                INSERT INTO charge_payment (payment_id, member_id, method, status, amount, created_at)
                VALUES (?, ?, 'KAKAOPAY', ?, ?, SYSTIMESTAMP - NUMTODSINTERVAL(?, 'MINUTE'))
                """, paymentId, account.memberId(), status, amount, minutesAgo);
        return paymentId;
    }

    private void ledger(Account account, String paymentId, String kind, long amount, long balanceAfter) {
        jdbc.update("""
                INSERT INTO point_ledger (account_id, charge_payment_id, transfer_id, kind, amount, balance_after)
                VALUES (?, (SELECT id FROM charge_payment WHERE payment_id = ?),
                        point_transfer_seq.NEXTVAL, ?, ?, ?)
                """, account.id(), paymentId, kind, amount, balanceAfter);
    }

    private void raiseHeld(Account account) {
        assertThat(jdbc.update("UPDATE point_account SET held = held + 1000 WHERE id = ?", account.id())).isEqualTo(1);
    }

    private static void assertPaymentAlert(CapturedOutput output, String paymentId, String status, long ledgerSum) {
        assertThat(paymentAlerts(output, paymentId)).singleElement().asString().endsWith(
                "CHARGE_PAYMENT_MISMATCH paymentId=" + paymentId + " status=" + status + " ledgerSum=" + ledgerSum);
    }

    private static List<String> paymentAlerts(CapturedOutput output, String paymentId) {
        return errorLines(output.getOut()).stream()
                .filter(line -> line.contains("CHARGE_PAYMENT_MISMATCH paymentId=" + paymentId + " "))
                .toList();
    }

    private static List<String> heldAlerts(CapturedOutput output, Account account) {
        return errorLines(output.getOut()).stream()
                .filter(line -> line.endsWith("POINT_HELD_MISMATCH accountId=" + account.id()))
                .toList();
    }

    private static List<String> errorLines(String output) {
        return output.lines().filter(line -> line.matches(".*\\sERROR\\s.*")).toList();
    }

    private record Account(long id, long memberId) {
    }
}
