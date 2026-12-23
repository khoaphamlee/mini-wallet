package com.khoaphamlee.wallet.transfer.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.admin.application.AdminWalletService;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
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

/**
 * Transfers at the same moment (ADR 0003). The large test with 100 transfers comes in #16.
 *
 * <p>The first two tests call {@link WalletService#transfer} directly. In a full transfer, the PIN check
 * lets requests of one sender through one by one, which would hide a missing wallet lock.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TransferConcurrencyTests {

    private static final int THREADS = 8;
    private static final String PIN = "123456";

    @Autowired
    private TransferService transferService;

    @Autowired
    private WalletService walletService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private AdminWalletService adminWalletService;

    @Autowired
    private PinService pinService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User alice;
    private User bob;
    private UUID aliceWallet;
    private UUID bobWallet;

    @BeforeEach
    void setUp() {
        alice = registrationService.register(randomEmail(), randomPhone(), "Alice", "Password1");
        bob = registrationService.register(randomEmail(), randomPhone(), "Bob", "Password1");
        aliceWallet = walletId(alice);
        bobWallet = walletId(bob);
    }

    /** 100,000 is enough for three transfers of 30,000. The other five must see the updated balance. */
    @Test
    void parallelTransfersNeverSpendTheSameMoneyTwice() throws Exception {
        setBalance(aliceWallet, 100_000);

        List<Callable<ErrorCode>> transfers = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            transfers.add(() -> moveMoney(aliceWallet, bobWallet, 30_000));
        }
        List<ErrorCode> results = runTogether(transfers);

        assertThat(results).filteredOn(result -> result == null).hasSize(3);
        assertThat(results).filteredOn(ErrorCode.INSUFFICIENT_BALANCE::equals).hasSize(5);
        assertThat(balance(aliceWallet)).isEqualTo(10_000);
        assertThat(balance(bobWallet)).isEqualTo(90_000);
    }

    /** If each transfer locked its sender first, PostgreSQL would stop some of them with a deadlock. */
    @Test
    void transfersInOppositeDirectionsDoNotDeadlock() throws Exception {
        setBalance(aliceWallet, 1_000_000);
        setBalance(bobWallet, 1_000_000);
        int rounds = 20;

        List<Callable<ErrorCode>> transfers = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            UUID from = i % 2 == 0 ? aliceWallet : bobWallet;
            UUID to = i % 2 == 0 ? bobWallet : aliceWallet;
            transfers.add(() -> {
                for (int round = 0; round < rounds; round++) {
                    ErrorCode error = moveMoney(from, to, 1_000);
                    if (error != null) {
                        return error;
                    }
                }
                return null;
            });
        }

        assertThat(runTogether(transfers)).containsOnlyNulls();
        // As many transfers in each direction, so both wallets are back where they started.
        assertThat(balance(aliceWallet)).isEqualTo(1_000_000);
        assertThat(balance(bobWallet)).isEqualTo(1_000_000);
    }

    /**
     * A double click that spends the whole balance. The later requests find no money left, but they must
     * return the transfer that succeeded and not {@code INSUFFICIENT_BALANCE}.
     */
    @Test
    void sameKeyAtTheSameTimeTransfersOnceAndAllGetTheSameResult() throws Exception {
        pinService.change(alice.getId(), null, PIN);
        setBalance(aliceWallet, 30_000);
        TransferCommand command =
                new TransferCommand(alice.getId(), UUID.randomUUID(), bob.getPhone(), 30_000, null, PIN);

        List<Callable<TransferResult>> requests = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            requests.add(() -> transferService.transfer(command));
        }
        List<TransferResult> results = runTogether(requests);

        assertThat(results).hasSize(4).containsOnly(results.getFirst());
        assertThat(balance(aliceWallet)).isZero();
        assertThat(balance(bobWallet)).isEqualTo(30_000);
    }

    /** The same double click with enough money for two transfers: the unique constraint stops the second. */
    @Test
    void sameKeyAtTheSameTimeTransfersOnceEvenWithEnoughMoney() throws Exception {
        pinService.change(alice.getId(), null, PIN);
        setBalance(aliceWallet, 1_000_000);
        TransferCommand command =
                new TransferCommand(alice.getId(), UUID.randomUUID(), bob.getPhone(), 30_000, null, PIN);

        List<Callable<TransferResult>> requests = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            requests.add(() -> transferService.transfer(command));
        }
        List<TransferResult> results = runTogether(requests);

        assertThat(results).hasSize(4).containsOnly(results.getFirst());
        assertThat(balance(aliceWallet)).isEqualTo(970_000);
        assertThat(balance(bobWallet)).isEqualTo(30_000);
    }

    /**
     * Three transfers of 20,000,000 pass the PIN check, then wait together for the sender's wallet. If
     * the daily total were read before the lock, all three would see 0 and get through.
     */
    @Test
    void parallelTransfersCannotExceedTheDailyLimit() throws Exception {
        pinService.change(alice.getId(), null, PIN);
        setBalance(aliceWallet, 100_000_000);

        List<Future<ErrorCode>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForList(
                        "SELECT id FROM wallets WHERE id IN (?, ?) FOR UPDATE", UUID.class, aliceWallet, bobWallet);
                for (int i = 0; i < 3; i++) {
                    futures.add(executor.submit(() -> transfer(alice, bob, 20_000_000)));
                }
                waitUntilBlockedOnWallets(3);
            });
        }

        List<ErrorCode> results = new ArrayList<>();
        for (Future<ErrorCode> future : futures) {
            results.add(future.get());
        }
        assertThat(results).containsExactlyInAnyOrder(null, null, ErrorCode.DAILY_LIMIT_EXCEEDED);
        assertThat(balance(aliceWallet)).isEqualTo(60_000_000);
        assertThat(balance(bobWallet)).isEqualTo(40_000_000);
    }

    /** US-11: an admin locks the wallet while a transfer holds it. The transfer finishes, then the lock. */
    @Test
    void lockingAWalletWaitsForARunningTransfer() throws Exception {
        setBalance(aliceWallet, 100_000);

        Future<?> lock;
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            lock = transactionTemplate.execute(status -> {
                walletService.transfer(aliceWallet, bobWallet, 30_000);
                Future<?> waiting = executor.submit(() -> lockWallet(aliceWallet));
                waitUntilBlockedOnWallets(1);
                return waiting;
            });
        }
        lock.get();

        assertThat(balance(aliceWallet)).isEqualTo(70_000);
        assertThat(adminWalletService.get(aliceWallet).wallet().status()).isEqualTo(WalletStatus.LOCKED);
        assertThat(moveMoney(aliceWallet, bobWallet, 30_000)).isEqualTo(ErrorCode.WALLET_LOCKED);
        assertThat(balance(aliceWallet)).isEqualTo(70_000);
    }

    /**
     * The other way round: the transfer still sees an active wallet, because the lock is not committed
     * yet. It must check again after it got the row, or money would leave a locked wallet.
     */
    @Test
    void transferThatWaitsForTheLockOfAnAdminIsRefused() throws Exception {
        pinService.change(alice.getId(), null, PIN);
        setBalance(aliceWallet, 100_000);

        Future<ErrorCode> transfer;
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            transfer = transactionTemplate.execute(status -> {
                lockWallet(aliceWallet);
                Future<ErrorCode> waiting = executor.submit(() -> transfer(alice, bob, 30_000));
                waitUntilBlockedOnWallets(1);
                return waiting;
            });
        }

        assertThat(transfer.get()).isEqualTo(ErrorCode.WALLET_LOCKED);
        assertThat(balance(aliceWallet)).isEqualTo(100_000);
        assertThat(balance(bobWallet)).isZero();
    }

    /** Bob stands in for the admin: only the API checks the role. */
    private void lockWallet(UUID walletId) {
        adminWalletService.changeStatus(bob.getId(), walletId, WalletStatus.LOCKED, "Suspicious activity");
    }

    private ErrorCode transfer(User from, User to, long amount) {
        try {
            transferService.transfer(
                    new TransferCommand(from.getId(), UUID.randomUUID(), to.getPhone(), amount, null, PIN));
            return null;
        } catch (BusinessException ex) {
            return ex.errorCode();
        }
    }

    /**
     * Asks PostgreSQL how many queries on wallets are waiting for a lock. Inside a transaction
     * PostgreSQL keeps returning the first answer, so the snapshot is cleared before every check.
     */
    private void waitUntilBlockedOnWallets(int expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        Integer blocked = 0;
        while (System.nanoTime() < deadline) {
            jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
            blocked = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE wait_event_type = 'Lock' AND query ILIKE '%from wallets%'
                    """, Integer.class);
            if (blocked == expected) {
                return;
            }
        }
        throw new AssertionError("Expected " + expected + " blocked queries, but there are " + blocked);
    }

    /** Returns null on success. Any error that is not a business error fails the test. */
    private ErrorCode moveMoney(UUID from, UUID to, long amount) {
        try {
            transactionTemplate.executeWithoutResult(status -> walletService.transfer(from, to, amount));
            return null;
        } catch (BusinessException ex) {
            return ex.errorCode();
        }
    }

    private static <T> List<T> runTogether(List<Callable<T>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<T> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(calls.size())) {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
        }
        return results;
    }

    private UUID walletId(User user) {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, user.getId());
    }

    private long balance(UUID walletId) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE id = ?", Long.class, walletId);
    }

    private void setBalance(UUID walletId, long balance) {
        jdbcTemplate.update("UPDATE wallets SET balance = ? WHERE id = ?", balance, walletId);
    }
}
