package com.khoaphamlee.wallet.ledger.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** The ledger with a real PostgreSQL: mapping, constraints and the transaction boundary. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class LedgerServiceDatabaseTests {

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID systemWallet;
    private UUID customerWallet;
    private UUID transactionId;

    @BeforeEach
    void setUp() {
        UUID userId = registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
        customerWallet = jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, userId);
        systemWallet = jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE code = 'SYSTEM_TOPUP'", UUID.class);
        transactionId = insertTopUp(userId);
    }

    @Test
    void savesEntriesThatSumToZero() {
        recordInTransaction(List.of(
                LedgerLine.forSystem(systemWallet, -50_000), LedgerLine.forCustomer(customerWallet, 50_000, 50_000)));

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM ledger_entries WHERE transaction_id = ? ORDER BY id", transactionId);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0))
                .containsEntry("wallet_id", systemWallet)
                .containsEntry("amount", -50_000L)
                .containsEntry("balance_after", null);
        assertThat(rows.get(1))
                .containsEntry("wallet_id", customerWallet)
                .containsEntry("amount", 50_000L)
                .containsEntry("balance_after", 50_000L);
        assertThat(rows).allSatisfy(row -> assertThat(row.get("created_at")).isNotNull());
    }

    /** The test has no transaction, so {@code MANDATORY} must reject the call before any SQL runs. */
    @Test
    void recordFailsOutsideATransaction() {
        List<LedgerLine> lines = List.of(
                LedgerLine.forSystem(systemWallet, -50_000), LedgerLine.forCustomer(customerWallet, 50_000, 50_000));

        assertThatThrownBy(() -> ledgerService.record(transactionId, lines))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(countEntries()).isZero();
    }

    /** The entries join the caller's transaction, so a later failure in the caller removes them too. */
    @Test
    void entriesRollBackWithTheCaller() {
        List<LedgerLine> lines = List.of(
                LedgerLine.forSystem(systemWallet, -50_000), LedgerLine.forCustomer(customerWallet, 50_000, 50_000));

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
                    ledgerService.record(transactionId, lines);
                    // Same connection as the caller, so the uncommitted rows are visible here.
                    assertThat(countEntries()).isEqualTo(2);
                    throw new IllegalStateException("caller failed");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("caller failed");

        assertThat(countEntries()).isZero();
    }

    /** These lines sum to zero, so only the database constraint can reject them. */
    @Test
    void databaseRejectsTwoLinesForTheSameWallet() {
        List<LedgerLine> lines = List.of(
                LedgerLine.forCustomer(customerWallet, -50_000, 0),
                LedgerLine.forCustomer(customerWallet, 50_000, 50_000));

        assertThatThrownBy(() -> recordInTransaction(lines))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_ledger_entries_transaction_wallet");
        assertThat(countEntries()).isZero();
    }

    @Test
    void databaseRejectsZeroAmounts() {
        List<LedgerLine> lines =
                List.of(LedgerLine.forSystem(systemWallet, 0), LedgerLine.forCustomer(customerWallet, 0, 0));

        assertThatThrownBy(() -> recordInTransaction(lines))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ledger_entries_amount_check");
        assertThat(countEntries()).isZero();
    }

    private void recordInTransaction(List<LedgerLine> lines) {
        transactionTemplate.executeWithoutResult(status -> ledgerService.record(transactionId, lines));
    }

    private int countEntries() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM ledger_entries WHERE transaction_id = ?", Integer.class, transactionId);
    }

    /** Plain SQL, because the transaction entity does not exist yet. */
    private UUID insertTopUp(UUID userId) {
        String referenceCode = UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        return jdbcTemplate.queryForObject("""
                INSERT INTO transactions (reference_code, type, status, amount, from_wallet_id, to_wallet_id,
                                          created_by, idempotency_key, request_hash, completed_at)
                VALUES (?, 'TOPUP', 'SUCCESS', 50000, ?, ?, ?, gen_random_uuid(), repeat('0', 64), now())
                RETURNING id
                """, UUID.class, referenceCode, systemWallet, customerWallet, userId);
    }
}
