package com.khoaphamlee.wallet.transfer.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * NFR-1: 100 transfers at the same time through the whole API, with a real PostgreSQL and Redis. {@code
 * TransferConcurrencyTests} covers single rules, such as the lock order, with fewer threads.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ParallelTransfersTests {

    private static final int REQUESTS = 100;
    private static final String CREATED = "CREATED";
    private static final String PIN = "123456";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PinService pinService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    /** The money is enough for 70 of the 100 transfers. */
    @Test
    void hundredTransfersFromOneWalletKeepEveryBalanceExact() throws Exception {
        User sender = registerWithBalance(700_000);
        List<User> recipients = List.of(registerWithBalance(0), registerWithBalance(0), registerWithBalance(0));

        List<Callable<String>> requests = new ArrayList<>();
        for (int i = 0; i < REQUESTS; i++) {
            User recipient = recipients.get(i % recipients.size());
            requests.add(() -> transfer(sender, recipient, 10_000));
        }
        List<String> results = runTogether(requests);

        assertThat(results).filteredOn(CREATED::equals).hasSize(70);
        assertThat(results).filteredOn("INSUFFICIENT_BALANCE"::equals).hasSize(30);
        assertThat(balance(sender)).isZero();
        assertThat(recipients.stream().mapToLong(this::balance).sum()).isEqualTo(700_000);

        // Each transfer saw the balance left by the one before it: 690,000, then 680,000, down to 0. A
        // negative or repeated value would mean that two transfers used the same balance.
        assertThat(jdbcTemplate.queryForList(
                        "SELECT balance_after FROM ledger_entries WHERE wallet_id = ? ORDER BY balance_after",
                        Long.class,
                        walletId(sender)))
                .containsExactlyElementsOf(
                        LongStream.range(0, 70).mapToObj(i -> i * 10_000).toList());
        assertLedgerIsBalanced(sender, 70);
    }

    @Test
    void hundredTransfersInOppositeDirectionsFinishWithoutDeadlock() throws Exception {
        User alice = registerWithBalance(1_000_000);
        User bob = registerWithBalance(1_000_000);

        List<Callable<String>> requests = new ArrayList<>();
        for (int i = 0; i < REQUESTS / 2; i++) {
            requests.add(() -> transfer(alice, bob, 10_000));
            requests.add(() -> transfer(bob, alice, 4_000));
        }

        // A deadlock or a lock timeout would show up here as SERVICE_BUSY.
        assertThat(runTogether(requests)).hasSize(REQUESTS).containsOnly(CREATED);
        assertThat(balance(alice)).isEqualTo(700_000);
        assertThat(balance(bob)).isEqualTo(1_300_000);
        assertLedgerIsBalanced(alice, REQUESTS);
    }

    /** Every transaction of this user has two entries that add up to zero. */
    private void assertLedgerIsBalanced(User user, int expectedTransactions) {
        List<Long> sums = jdbcTemplate.queryForList("""
                SELECT sum(e.amount) FROM transactions t JOIN ledger_entries e ON e.transaction_id = t.id
                WHERE ? IN (t.from_wallet_id, t.to_wallet_id)
                GROUP BY t.id HAVING count(*) = 2
                """, Long.class, walletId(user));
        assertThat(sums).hasSize(expectedTransactions).containsOnly(0L);
    }

    /** Returns {@link #CREATED} or the error code. */
    private String transfer(User from, User to, long amount) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(post("/api/v1/transfers")
                        .header("Authorization", "Bearer " + jwtService.createAccessToken(from.getId(), "CUSTOMER"))
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"toPhone": "%s", "amount": %d, "pin": "%s"}
                                """.formatted(to.getPhone(), amount, PIN)))
                .andReturn()
                .getResponse();
        return response.getStatus() == 201 ? CREATED : JsonPath.read(response.getContentAsString(), "$.code");
    }

    /** One thread per request; all of them start at the same moment. */
    private static List<String> runTogether(List<Callable<String>> requests) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<String> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(requests.size())) {
            List<Future<String>> futures = new ArrayList<>();
            for (Callable<String> request : requests) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return request.call();
                }));
            }
            start.countDown();
            for (Future<String> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
        }
        return results;
    }

    private User registerWithBalance(long balance) {
        User user = registrationService.register(randomEmail(), randomPhone(), "Test User", "Password1");
        pinService.change(user.getId(), null, PIN);
        jdbcTemplate.update("UPDATE wallets SET balance = ? WHERE user_id = ?", balance, user.getId());
        return user;
    }

    private UUID walletId(User user) {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, user.getId());
    }

    private long balance(User user) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, user.getId());
    }
}
