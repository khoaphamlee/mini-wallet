package com.khoaphamlee.wallet.payment.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Row locks used by the callback: what must wait, and what must not (ADR 0003, ADR 0005). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PaymentCallbackConcurrencyTests {

    private static final int THREADS = 8;
    private static final long AMOUNT = 50_000;

    @Autowired
    private PaymentCallbackService callbackService;

    @Autowired
    private TopupService topupService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID userId;
    private UUID walletId;

    @BeforeEach
    void setUp() {
        userId = registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, userId);
    }

    @Test
    void sameCallbackAtTheSameTimeCreditsOnce() throws Exception {
        PaymentCallback callback = successFor(newOrder());

        handleTogether(Collections.nCopies(THREADS, callback));

        assertThat(balance()).isEqualTo(AMOUNT);
        assertThat(balancesAfter()).containsExactly(AMOUNT);
    }

    /** Without the wallet lock, two credits could start from the same balance and lose money. */
    @Test
    void differentOrdersForOneWalletAreAllCredited() throws Exception {
        List<PaymentCallback> callbacks = new ArrayList<>();
        List<Long> expectedBalances = new ArrayList<>();
        for (int i = 1; i <= THREADS; i++) {
            callbacks.add(successFor(newOrder()));
            expectedBalances.add(i * AMOUNT);
        }

        handleTogether(callbacks);

        assertThat(balance()).isEqualTo(THREADS * AMOUNT);
        // Each ledger line continues from the one before it, with no gap and no repeated balance.
        assertThat(balancesAfter()).containsExactlyElementsOf(expectedBalances);
    }

    /**
     * Another transaction holds the lock that a normal UPDATE, or our own row lock, would need on the
     * system wallet. If a callback tried either, it would wait, and {@code get} would time out.
     *
     * <p>{@code FOR NO KEY UPDATE} and not {@code FOR UPDATE}: inserting a ledger entry makes PostgreSQL
     * take a shared {@code FOR KEY SHARE} lock for the foreign key. Top-ups can hold that lock together,
     * so it does not make them wait for each other, but a plain {@code FOR UPDATE} would block it.
     */
    @Test
    void callbackDoesNotWaitForTheSystemWallet() {
        PaymentCallback callback = successFor(newOrder());

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForList(
                        "SELECT id FROM wallets WHERE code = 'SYSTEM_TOPUP' FOR NO KEY UPDATE", UUID.class);

                Future<?> result = executor.submit(() -> callbackService.handle(callback));
                assertThat(result).succeedsWithin(Duration.ofSeconds(10));
            });
        }

        assertThat(balance()).isEqualTo(AMOUNT);
    }

    private void handleTogether(List<PaymentCallback> callbacks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(callbacks.size())) {
            List<Future<?>> results = new ArrayList<>();
            for (PaymentCallback callback : callbacks) {
                results.add(executor.submit(() -> {
                    start.await();
                    callbackService.handle(callback);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> result : results) {
                // Throws if the callback failed: every callback must be acknowledged.
                result.get(30, TimeUnit.SECONDS);
            }
        }
    }

    private PaymentOrder newOrder() {
        return topupService.create(userId, UUID.randomUUID(), AMOUNT).order();
    }

    private static PaymentCallback successFor(PaymentOrder order) {
        return new PaymentCallback(order.getId(), "MOCK-" + order.getId(), AMOUNT, PaymentResult.SUCCESS, "{}");
    }

    private long balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE id = ?", Long.class, walletId);
    }

    private List<Long> balancesAfter() {
        return jdbcTemplate.queryForList(
                "SELECT balance_after FROM ledger_entries WHERE wallet_id = ? ORDER BY id", Long.class, walletId);
    }
}
