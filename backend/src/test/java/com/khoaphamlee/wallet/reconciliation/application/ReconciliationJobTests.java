package com.khoaphamlee.wallet.reconciliation.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.PostgresConfiguration.DatabaseOwner;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.payment.application.PaymentCallback;
import com.khoaphamlee.wallet.payment.application.PaymentCallbackService;
import com.khoaphamlee.wallet.payment.application.TopupResult;
import com.khoaphamlee.wallet.payment.application.TopupService;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * US-12. The job looks at the whole database, and other tests change balances directly. The extra
 * property gives this class its own Spring context, and with it its own database.
 */
@SpringBootTest(properties = "test.own-database=reconciliation")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ReconciliationJobTests {

    private static final long AMOUNT = 50_000;

    @Autowired
    private DatabaseOwner databaseOwner;

    @Autowired
    private ReconciliationJob job;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TopupService topupService;

    @Autowired
    private PaymentCallbackService callbackService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MeterRegistry meterRegistry;

    private UUID userId;
    private UUID walletId;

    @BeforeEach
    void setUp() {
        databaseOwner.jdbc().execute("TRUNCATE transactions CASCADE");
        jdbcTemplate.update("UPDATE wallets SET balance = 0");
        userId = registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, userId);
    }

    @Test
    void correctDataHasNoDifferences(CapturedOutput output) {
        topUp();
        topupService.create(userId, UUID.randomUUID(), AMOUNT); // still pending

        job.reconcile();

        assertNoDifferences(output);
    }

    /** The balance stays wrong: the job reports it and leaves the decision to a person. */
    @Test
    void wrongBalanceIsReportedAndNotCorrected(CapturedOutput output) {
        topUp();
        jdbcTemplate.update("UPDATE wallets SET balance = balance + 1 WHERE id = ?", walletId);

        job.reconcile();

        assertThat(errors(output))
                .hasSize(2)
                .anyMatch(line ->
                        line.contains("wallet " + walletId + " has balance 50001, but its ledger sums to 50000"))
                .anyMatch(line -> line.contains("differences in 1 wallets and 0 transactions"));
        assertThat(balance(walletId)).isEqualTo(AMOUNT + 1);
        assertThat(mismatches()).isEqualTo(1);

        jdbcTemplate.update("UPDATE wallets SET balance = balance - 1 WHERE id = ?", walletId);
        job.reconcile();
        assertThat(mismatches()).isZero();
    }

    /** A wallet without entries is not skipped. */
    @Test
    void balanceWithoutAnyLedgerEntryIsReported(CapturedOutput output) {
        jdbcTemplate.update("UPDATE wallets SET balance = 7 WHERE id = ?", walletId);

        job.reconcile();

        assertThat(errors(output))
                .anyMatch(line -> line.contains("wallet " + walletId + " has balance 7, but its ledger sums to 0"));
    }

    @Test
    void missingEntryIsReportedForTheTransactionAndTheWholeLedger(CapturedOutput output) {
        UUID transactionId = topUp();
        databaseOwner
                .jdbc()
                .update(
                        "DELETE FROM ledger_entries WHERE transaction_id = ? AND wallet_id <> ?",
                        transactionId,
                        walletId);

        job.reconcile();

        assertThat(errors(output))
                .hasSize(3)
                .anyMatch(line -> line.contains(
                        "transaction " + transactionId + " is SUCCESS with 1 ledger entries that sum to 50000"))
                .anyMatch(line -> line.contains("the whole ledger sums to 50000 instead of 0"))
                .anyMatch(line -> line.contains("differences in 0 wallets and 1 transactions"));
    }

    @Test
    void entriesOfAnUnsuccessfulTransactionAreReported(CapturedOutput output) {
        UUID transactionId = topUp();
        jdbcTemplate.update("UPDATE transactions SET status = 'FAILED' WHERE id = ?", transactionId);

        job.reconcile();

        assertThat(errors(output))
                .anyMatch(line -> line.contains(
                        "transaction " + transactionId + " is FAILED with 2 ledger entries that sum to 0"));
    }

    /** ADR 0005: this balance is only correct after the job. */
    @Test
    void systemWalletGetsTheSumOfItsEntries() {
        topUp();
        topUp();
        assertThat(systemBalance()).isZero();

        job.reconcile();

        assertThat(systemBalance()).isEqualTo(-2 * AMOUNT);
    }

    /** If the job waited for this lock, or kept its own, top-ups would stop during the night. */
    @Test
    void jobDoesNotWaitForATopupThatIsNotFinished() throws Exception {
        PaymentCallback callback = newPayment();
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            transactionTemplate.executeWithoutResult(status -> {
                callbackService.handle(callback);
                assertThat(executor.submit(job::reconcile)).succeedsWithin(Duration.ofSeconds(10));
            });
        }

        assertThat(balance(walletId)).isEqualTo(AMOUNT);
        // The job could not see the open transaction, so the next run adds its amount.
        assertThat(systemBalance()).isZero();
    }

    @Test
    void moneyThatMovesDuringTheJobCausesNoFalseAlarm(CapturedOutput output) throws Exception {
        List<PaymentCallback> payments = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            payments.add(newPayment());
        }

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Future<?>> results = new ArrayList<>();
            for (PaymentCallback payment : payments) {
                results.add(executor.submit(() -> callbackService.handle(payment)));
            }
            while (results.stream().anyMatch(result -> !result.isDone())) {
                job.reconcile();
            }
            for (Future<?> result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        }
        job.reconcile();

        assertNoDifferences(output);
        assertThat(balance(walletId)).isEqualTo(100 * AMOUNT);
        assertThat(systemBalance()).isEqualTo(-100 * AMOUNT);
    }

    /** @return the id of the transaction */
    private UUID topUp() {
        TopupResult topup = topupService.create(userId, UUID.randomUUID(), AMOUNT);
        callbackService.handle(successFor(topup));
        return topup.transaction().id();
    }

    private PaymentCallback newPayment() {
        return successFor(topupService.create(userId, UUID.randomUUID(), AMOUNT));
    }

    private static PaymentCallback successFor(TopupResult topup) {
        UUID orderId = topup.order().getId();
        return new PaymentCallback(orderId, "MOCK-" + orderId, AMOUNT, PaymentResult.SUCCESS, "{}");
    }

    private static void assertNoDifferences(CapturedOutput output) {
        assertThat(errors(output)).isEmpty();
        assertThat(output.getAll()).contains("Reconciliation finished without differences");
    }

    private static List<String> errors(CapturedOutput output) {
        return output.getAll()
                .lines()
                .filter(line -> line.contains("ERROR") && line.contains("Reconciliation"))
                .toList();
    }

    private long balance(UUID id) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE id = ?", Long.class, id);
    }

    private long systemBalance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE code = 'SYSTEM_TOPUP'", Long.class);
    }

    private double mismatches() {
        return meterRegistry.get("wallet.reconciliation.mismatches").gauge().value();
    }
}
