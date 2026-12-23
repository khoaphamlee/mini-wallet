package com.khoaphamlee.wallet.payment.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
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

/** BR-09: top-ups that nobody paid in time, and payments that arrive after that. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class TopupExpiryJobTests {

    private static final long AMOUNT = 50_000;

    @Autowired
    private TopupExpiryJob job;

    @Autowired
    private PaymentCallbackService callbackService;

    @Autowired
    private TopupService topupService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID userId;

    @BeforeEach
    void setUp() {
        userId = registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
    }

    @Test
    void unpaidOrderExpiresAndItsTransactionFails() {
        PaymentOrder order = overdueOrder();

        job.expireUnpaidTopups();

        assertThat(order(order))
                .containsEntry("status", "EXPIRED")
                .containsEntry("provider_ref", null)
                .containsEntry("raw_callback", null);
        assertExpiredWithoutCredit(order);
    }

    @Test
    void orderThatCanStillBePaidIsLeftAlone() {
        PaymentOrder order = newOrder();

        job.expireUnpaidTopups();

        assertThat(order(order)).containsEntry("status", "CREATED");
        assertThat(transaction(order)).containsEntry("status", "PENDING");
    }

    @Test
    void paidOrderIsLeftAlone() {
        PaymentOrder order = newOrder();
        callbackService.handle(callback(order, PaymentResult.SUCCESS));
        makeOverdue(order);

        job.expireUnpaidTopups();

        assertThat(order(order)).containsEntry("status", "PAID");
        assertThat(transaction(order)).containsEntry("status", "SUCCESS");
        assertThat(balance()).isEqualTo(AMOUNT);
    }

    /** The first order is broken on purpose: its transaction is already completed. */
    @Test
    void orderThatCannotBeExpiredDoesNotStopTheOthers(CapturedOutput output) {
        PaymentOrder broken = overdueOrder();
        jdbcTemplate.update(
                "UPDATE transactions SET status = 'SUCCESS', completed_at = now() WHERE id = ?",
                broken.getTransactionId());
        jdbcTemplate.update(
                "UPDATE payment_orders SET expires_at = now() - interval '1 day' WHERE id = ?", broken.getId());
        PaymentOrder healthy = overdueOrder();

        job.expireUnpaidTopups();

        assertThat(order(broken)).containsEntry("status", "CREATED");
        assertThat(output.getAll()).contains("Could not expire order " + broken.getId());
        assertExpiredWithoutCredit(healthy);
        // Other tests share this database.
        jdbcTemplate.update("UPDATE payment_orders SET status = 'PAID' WHERE id = ?", broken.getId());
    }

    /** Without the saved callback, nobody could find the money to refund. */
    @Test
    void paymentAfterTheJobIsSavedForARefundOnce(CapturedOutput output) {
        PaymentOrder order = overdueOrder();
        job.expireUnpaidTopups();

        callbackService.handle(callback(order, PaymentResult.SUCCESS));
        callbackService.handle(callback(order, PaymentResult.SUCCESS));

        assertPaymentIsSaved(order);
        assertExpiredWithoutCredit(order);
        assertThat(output.getAll())
                .containsOnlyOnce("Order " + order.getId() + " was paid after it expired: refund it manually");
    }

    @Test
    void failedPaymentAfterTheJobChangesNothing(CapturedOutput output) {
        PaymentOrder order = overdueOrder();
        job.expireUnpaidTopups();
        Map<String, Object> before = order(order);

        callbackService.handle(callback(order, PaymentResult.FAILED));

        assertThat(order(order)).isEqualTo(before);
        assertThat(output.getAll()).doesNotContain("Order " + order.getId() + " was paid");
    }

    /** Two instances run the job while the payment arrives. The result is the same whoever is first. */
    @Test
    void jobsAndCallbackAtTheSameTimeGiveOneResult() throws Exception {
        List<PaymentOrder> orders = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            orders.add(overdueOrder());
        }
        List<Runnable> actions = new ArrayList<>(List.of(job::expireUnpaidTopups, job::expireUnpaidTopups));
        orders.forEach(order -> actions.add(() -> callbackService.handle(callback(order, PaymentResult.SUCCESS))));

        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(actions.size())) {
            List<Future<?>> results = new ArrayList<>();
            for (Runnable action : actions) {
                results.add(executor.submit(() -> {
                    start.await();
                    action.run();
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        }

        for (PaymentOrder order : orders) {
            assertPaymentIsSaved(order);
            assertExpiredWithoutCredit(order);
        }
    }

    private PaymentOrder newOrder() {
        return topupService.create(userId, UUID.randomUUID(), AMOUNT).order();
    }

    private PaymentOrder overdueOrder() {
        PaymentOrder order = newOrder();
        makeOverdue(order);
        return order;
    }

    private void makeOverdue(PaymentOrder order) {
        jdbcTemplate.update(
                "UPDATE payment_orders SET expires_at = now() - interval '1 minute' WHERE id = ?", order.getId());
    }

    private static PaymentCallback callback(PaymentOrder order, PaymentResult result) {
        return new PaymentCallback(
                order.getId(), "MOCK-" + order.getId(), AMOUNT, result, "{\"status\": \"" + result + "\"}");
    }

    private void assertPaymentIsSaved(PaymentOrder order) {
        assertThat(order(order))
                .containsEntry("status", "EXPIRED")
                .containsEntry("provider_ref", "MOCK-" + order.getId());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT raw_callback ->> 'status' FROM payment_orders WHERE id = ?",
                        String.class,
                        order.getId()))
                .isEqualTo("SUCCESS");
    }

    private void assertExpiredWithoutCredit(PaymentOrder order) {
        assertThat(transaction(order))
                .containsEntry("status", "FAILED")
                .containsEntry("failure_reason", "PAYMENT_EXPIRED")
                .hasEntrySatisfying(
                        "completed_at", completedAt -> assertThat(completedAt).isNotNull());
        assertThat(balance()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE transaction_id = ?",
                        Integer.class,
                        order.getTransactionId()))
                .isZero();
    }

    private Map<String, Object> order(PaymentOrder order) {
        return jdbcTemplate.queryForMap("SELECT * FROM payment_orders WHERE id = ?", order.getId());
    }

    private Map<String, Object> transaction(PaymentOrder order) {
        return jdbcTemplate.queryForMap("SELECT * FROM transactions WHERE id = ?", order.getTransactionId());
    }

    private long balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, userId);
    }
}
