package com.khoaphamlee.wallet.transaction.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * BR-05: which transactions count towards the daily limit. The dates are fixed, so the result does not
 * depend on when the test runs.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class DailyTransferTotalTests {

    /** 01:00 on 23 December in Vietnam, but still 22 December in UTC. */
    private static final Instant MOMENT = Instant.parse("2026-12-22T18:00:00Z");

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID aliceId;
    private UUID aliceWallet;
    private UUID bobWallet;

    @BeforeEach
    void setUp() {
        aliceId = register();
        aliceWallet = walletId(aliceId);
        bobWallet = walletId(register());
    }

    @Test
    void dayStartsAndEndsAtMidnightInVietnam() {
        saveTransfer(1, "2026-12-22T16:59:59.999999Z"); // 22 December, 23:59:59 in Vietnam
        saveTransfer(20, "2026-12-22T17:00:00Z"); // 23 December, 00:00
        saveTransfer(300, "2026-12-23T16:59:59.999999Z"); // 23 December, 23:59:59
        saveTransfer(4_000, "2026-12-23T17:00:00Z"); // 24 December, 00:00

        assertThat(sentOnDayOf(aliceWallet)).isEqualTo(320);
    }

    @Test
    void onlySuccessfulOutgoingTransfersCount() {
        String time = MOMENT.toString();
        save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, 1, time);
        save("TRANSFER", "FAILED", aliceWallet, bobWallet, 20, time);
        save("TRANSFER", "PENDING", aliceWallet, bobWallet, 300, time);
        save("TOPUP", "SUCCESS", aliceWallet, bobWallet, 4_000, time);
        save("TRANSFER", "SUCCESS", bobWallet, aliceWallet, 50_000, time);

        assertThat(sentOnDayOf(aliceWallet)).isEqualTo(1);
    }

    @Test
    void walletWithoutTransfersHasSentNothing() {
        assertThat(sentOnDayOf(aliceWallet)).isZero();
    }

    /** Without the caller's transaction there is no wallet lock, so the total would not be reliable. */
    @Test
    void failsOutsideATransaction() {
        assertThatThrownBy(() -> transactionService.sumTransfersSentOnDayOf(aliceWallet, MOMENT))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private long sentOnDayOf(UUID walletId) {
        return transactionTemplate.execute(status -> transactionService.sumTransfersSentOnDayOf(walletId, MOMENT));
    }

    private void saveTransfer(long amount, String createdAt) {
        save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, amount, createdAt);
    }

    private void save(String type, String status, UUID from, UUID to, long amount, String createdAt) {
        jdbcTemplate.update(
                """
                INSERT INTO transactions (reference_code, type, status, amount, from_wallet_id, to_wallet_id,
                                          created_by, idempotency_key, request_hash, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID().toString().substring(0, 20),
                type,
                status,
                amount,
                from,
                to,
                aliceId,
                UUID.randomUUID(),
                "0".repeat(64),
                Timestamp.from(Instant.parse(createdAt)));
    }

    private UUID register() {
        return registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
    }

    private UUID walletId(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, userId);
    }
}
