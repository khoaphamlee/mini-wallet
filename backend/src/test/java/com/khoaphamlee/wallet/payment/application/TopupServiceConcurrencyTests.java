package com.khoaphamlee.wallet.payment.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** The database constraint as the last line of defence for idempotency (BR-10). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TopupServiceConcurrencyTests {

    private static final int THREADS = 8;

    @Autowired
    private TopupService topupService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void concurrentRequestsWithTheSameKeyCreateOneOrder() throws Exception {
        UUID userId = registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
        UUID key = UUID.randomUUID();
        CountDownLatch start = new CountDownLatch(1);
        Set<UUID> orderIds = new HashSet<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
            List<Future<UUID>> results = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return topupService.create(userId, key, 50_000).order().getId();
                }));
            }
            start.countDown();
            for (Future<UUID> result : results) {
                orderIds.add(result.get(30, TimeUnit.SECONDS));
            }
        }

        // Every request succeeds and gets the same order.
        assertThat(orderIds).hasSize(1);
        Integer transactions = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM transactions WHERE created_by = ?", Integer.class, userId);
        assertThat(transactions).isEqualTo(1);
    }
}
