package com.khoaphamlee.wallet.history.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * US-10 through the HTTP API. Most rows are inserted with fixed dates, so the results do not depend on
 * when the tests run.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class HistoryApiTests {

    private static final String URL = "/api/v1/transactions";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PinService pinService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private MockMvc mockMvc;
    private User alice;
    private User bob;
    private UUID aliceWallet;
    private UUID bobWallet;
    private UUID systemWallet;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
        alice = register("NGUYEN VAN AN");
        bob = register("TRAN THI BINH");
        aliceWallet = walletId(alice);
        bobWallet = walletId(bob);
        systemWallet = jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE code = 'SYSTEM_TOPUP'", UUID.class);
    }

    @Test
    void bothUsersSeeATransferFromTheirOwnSide() throws Exception {
        pinService.change(alice.getId(), null, "123456");
        jdbcTemplate.update("UPDATE wallets SET balance = 100000 WHERE id = ?", aliceWallet);
        String created = mockMvc.perform(post("/api/v1/transfers")
                        .header("Authorization", bearer(alice))
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"toPhone": "%s", "amount": 30000, "note": "Lunch", "pin": "123456"}
                                """.formatted(bob.getPhone())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(created, "$.id");

        Map<String, Object> sent = JsonPath.read(body(list(alice, "")), "$.content[0]");
        // The sender gets exactly what POST /transfers returned.
        assertThat(sent).isEqualTo(JsonPath.read(created, "$"));
        assertThat(JsonPath.<Map<String, Object>>read(body(detail(alice, id)), "$"))
                .isEqualTo(sent);

        list(bob, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(id))
                .andExpect(jsonPath("$.content[0].direction").value("IN"))
                .andExpect(jsonPath("$.content[0].amount").value(30_000))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(30_000))
                .andExpect(jsonPath("$.content[0].counterparty.phone").value(alice.getPhone()))
                .andExpect(jsonPath("$.content[0].counterparty.maskedName").value("NGUYEN V*** AN"))
                .andExpect(jsonPath("$.content[0].counterparty.length()").value(2))
                .andExpect(jsonPath("$.content[0].note").value("Lunch"));
    }

    @Test
    void topupsAreIncomingWithoutCounterparty() throws Exception {
        UUID paid = save("TOPUP", "SUCCESS", systemWallet, aliceWallet, "2026-03-03T03:00:00Z");
        jdbcTemplate.update(
                "INSERT INTO ledger_entries (transaction_id, wallet_id, amount, balance_after) VALUES (?, ?, 1000, 1000)",
                paid,
                aliceWallet);
        jdbcTemplate.update(
                "INSERT INTO ledger_entries (transaction_id, wallet_id, amount) VALUES (?, ?, -1000)",
                paid,
                systemWallet);
        UUID expired = save("TOPUP", "FAILED", systemWallet, aliceWallet, "2026-03-02T03:00:00Z");
        jdbcTemplate.update("UPDATE transactions SET failure_reason = 'PAYMENT_EXPIRED' WHERE id = ?", expired);
        save("TOPUP", "PENDING", systemWallet, aliceWallet, "2026-03-01T03:00:00Z");

        list(alice, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].direction").value("IN"))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(1_000))
                .andExpect(jsonPath("$.content[0].counterparty").isEmpty())
                .andExpect(jsonPath("$.content[0].failureReason").isEmpty())
                .andExpect(jsonPath("$.content[1].status").value("FAILED"))
                .andExpect(jsonPath("$.content[1].direction").value("IN"))
                .andExpect(jsonPath("$.content[1].failureReason").value("PAYMENT_EXPIRED"))
                .andExpect(jsonPath("$.content[1].balanceAfter").isEmpty())
                .andExpect(jsonPath("$.content[2].status").value("PENDING"))
                .andExpect(jsonPath("$.content[2].completedAt").isEmpty());
    }

    /** Sent and received rows alternate, and some have the same time, so a wrong merge would show. */
    @Test
    void pagesAreNewestFirstWithoutGapsOrRepeats() throws Exception {
        List<UUID> newestFirst = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            Instant time = Instant.parse("2026-03-01T00:00:00Z").plusSeconds(i / 4);
            boolean sent = i % 2 == 0;
            newestFirst.add(save(
                    "TRANSFER",
                    "SUCCESS",
                    sent ? aliceWallet : bobWallet,
                    sent ? bobWallet : aliceWallet,
                    time.toString()));
        }
        // The same order as in the query: by time, then by id.
        List<String> expected = jdbcTemplate.queryForList(
                "SELECT id::text FROM transactions WHERE created_by = ? ORDER BY created_at DESC, id DESC",
                String.class,
                alice.getId());
        assertThat(expected).hasSameSizeAs(newestFirst);

        list(alice, "")
                .andExpect(jsonPath("$.content.length()").value(20))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(25))
                .andExpect(jsonPath("$.totalPages").value(2));

        List<String> collected = new ArrayList<>();
        for (int page = 0; page < 4; page++) {
            collected.addAll(ids(list(alice, "?size=7&page=" + page)));
        }
        assertThat(collected).isEqualTo(expected);

        list(alice, "?size=7&page=4")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(25));
    }

    @Test
    void filtersByTypeAndStatus() throws Exception {
        UUID transfer = save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, "2026-03-04T00:00:00Z");
        UUID topup = save("TOPUP", "SUCCESS", systemWallet, aliceWallet, "2026-03-03T00:00:00Z");
        UUID failed = save("TOPUP", "FAILED", systemWallet, aliceWallet, "2026-03-02T00:00:00Z");

        assertThat(ids(list(alice, "?type=TRANSFER"))).containsExactly(transfer.toString());
        assertThat(ids(list(alice, "?type=TOPUP"))).containsExactly(topup.toString(), failed.toString());
        assertThat(ids(list(alice, "?status=SUCCESS"))).containsExactly(transfer.toString(), topup.toString());
        assertThat(ids(list(alice, "?type=TOPUP&status=FAILED"))).containsExactly(failed.toString());
        list(alice, "?type=TOPUP&status=PENDING")
                .andExpect(jsonPath("$.totalElements").value(0));
        list(alice, "?type=TOPUP").andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void datesAreWholeDaysInVietnam() throws Exception {
        String before = save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, "2026-03-09T16:59:59.999999Z")
                .toString(); // 9 March, 23:59:59 in Vietnam
        String first = save("TRANSFER", "SUCCESS", bobWallet, aliceWallet, "2026-03-09T17:00:00Z")
                .toString(); // 10 March, 00:00
        String last = save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, "2026-03-10T16:59:59.999999Z")
                .toString(); // 10 March, 23:59:59
        String after = save("TRANSFER", "SUCCESS", bobWallet, aliceWallet, "2026-03-10T17:00:00Z")
                .toString(); // 11 March, 00:00

        assertThat(ids(list(alice, "?from=2026-03-10&to=2026-03-10"))).containsExactly(last, first);
        assertThat(ids(list(alice, "?from=2026-03-10"))).containsExactly(after, last, first);
        assertThat(ids(list(alice, "?to=2026-03-10"))).containsExactly(last, first, before);
        list(alice, "?from=2026-03-10&to=2026-03-10")
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    /** Valid ISO dates, but outside the range that PostgreSQL can store. */
    @Test
    void extremeDatesAndPagesAreNoError() throws Exception {
        save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, "2026-03-09T00:00:00Z");

        mockMvc.perform(get(URL).param("from", "-999999-01-01")
                        .param("to", "+999999-12-31")
                        .header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(get(URL).param("from", "+999999-12-31").header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get(URL).param("to", "-999999-01-01").header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        list(alice, "?page=2147483647&size=100")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "size=0",
                "size=101",
                "page=-1",
                "page=abc",
                "type=REFUND",
                "status=DONE",
                "from=10-03-2026",
                "to=2026-02-30",
                "from=2026-03-11&to=2026-03-10"
            })
    void invalidParametersAreRejected(String query) throws Exception {
        list(alice, "?" + query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void largestPageSizeIsAccepted() throws Exception {
        list(alice, "?size=100")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));
    }

    @Test
    void otherUsersTransactionsAreHidden() throws Exception {
        User carol = register("LE VAN CUONG");
        UUID id = save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, "2026-03-09T00:00:00Z");

        list(carol, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));

        // The same answer for a transaction of others and for one that does not exist.
        for (UUID unknown : List.of(id, UUID.randomUUID())) {
            detail(carol, unknown.toString())
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("TRANSACTION_NOT_FOUND"))
                    .andExpect(jsonPath("$.detail").value("Transaction not found"));
        }
        detail(alice, id.toString()).andExpect(status().isOk());
        detail(bob, id.toString()).andExpect(status().isOk());
    }

    @Test
    void malformedIdIsRejected() throws Exception {
        detail(alice, "not-a-uuid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void lockedWalletKeepsItsHistory() throws Exception {
        UUID id = save("TRANSFER", "SUCCESS", aliceWallet, bobWallet, "2026-03-09T00:00:00Z");
        jdbcTemplate.update("UPDATE wallets SET status = 'LOCKED' WHERE id = ?", aliceWallet);

        list(alice, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        detail(alice, id.toString()).andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource({"''", "/2f1a4c0e-0000-4000-8000-000000000000"})
    void loginIsRequired(String path) throws Exception {
        mockMvc.perform(get(URL + path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    /** One query per row (N+1) would be slow for a page of 100 with many different counterparties. */
    @Test
    void numberOfQueriesDoesNotGrowWithThePage() throws Exception {
        for (int i = 0; i < 10; i++) {
            save("TRANSFER", "SUCCESS", aliceWallet, walletId(register("User")), "2026-03-09T00:00:00Z");
        }

        Statistics statistics =
                entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            assertThat(ids(list(alice, "?size=2"))).hasSize(2);
            long forTwo = statistics.getPrepareStatementCount();

            statistics.clear();
            assertThat(ids(list(alice, "?size=10"))).hasSize(10);
            assertThat(statistics.getPrepareStatementCount()).isPositive().isEqualTo(forTwo);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private ResultActions list(User user, String query) throws Exception {
        return mockMvc.perform(get(URL + query).header("Authorization", bearer(user)));
    }

    private ResultActions detail(User user, String id) throws Exception {
        return mockMvc.perform(get(URL + "/" + id).header("Authorization", bearer(user)));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static List<String> ids(ResultActions result) throws Exception {
        return JsonPath.read(body(result), "$.content[*].id");
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.createAccessToken(user.getId(), "CUSTOMER");
    }

    private User register(String fullName) {
        return registrationService.register(randomEmail(), randomPhone(), fullName, "Password1");
    }

    private UUID walletId(User user) {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, user.getId());
    }

    /** Saves a row of 1,000 VND created by Alice. It has no ledger entries. */
    private UUID save(String type, String status, UUID from, UUID to, String createdAt) {
        return jdbcTemplate.queryForObject(
                """
                INSERT INTO transactions (reference_code, type, status, amount, from_wallet_id, to_wallet_id,
                                          created_by, idempotency_key, request_hash, created_at)
                VALUES (?, ?, ?, 1000, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """,
                UUID.class,
                UUID.randomUUID().toString().substring(0, 20),
                type,
                status,
                from,
                to,
                alice.getId(),
                UUID.randomUUID(),
                "0".repeat(64),
                Timestamp.from(Instant.parse(createdAt)));
    }
}
