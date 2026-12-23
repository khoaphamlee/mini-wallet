package com.khoaphamlee.wallet.transfer.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.common.idempotency.IdempotencyService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import com.khoaphamlee.wallet.payment.application.TopupService;
import com.khoaphamlee.wallet.transfer.application.TransferCommand;
import com.khoaphamlee.wallet.transfer.application.TransferService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

/** US-08 through the HTTP API, with the real security filters and a real PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TransferApiTests {

    private static final String PIN = "123456";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PinService pinService;

    @Autowired
    private TopupService topupService;

    @Autowired
    private TransferService transferService;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private User sender;
    private User recipient;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
        sender = register("Sender");
        recipient = register("NGUYEN VAN A");
        pinService.change(sender.getId(), null, PIN);
        setBalance(sender, 100_000);
    }

    @Test
    void transferMovesMoneyAndWritesTheLedger() throws Exception {
        String body = transfer(UUID.randomUUID(), json(recipient.getPhone(), 30_000, " Tien an trua ", PIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.referenceCode").isNotEmpty())
                .andExpect(jsonPath("$.type").value("TRANSFER"))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.direction").value("OUT"))
                .andExpect(jsonPath("$.amount").value(30_000))
                .andExpect(jsonPath("$.balanceAfter").value(70_000))
                .andExpect(jsonPath("$.counterparty.phone").value(recipient.getPhone()))
                .andExpect(jsonPath("$.counterparty.maskedName").value("NGUYEN V*** A"))
                .andExpect(jsonPath("$.counterparty.length()").value(2))
                .andExpect(jsonPath("$.note").value("Tien an trua"))
                .andExpect(jsonPath("$.failureReason").isEmpty())
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.completedAt").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(balance(sender)).isEqualTo(70_000);
        assertThat(balance(recipient)).isEqualTo(30_000);

        UUID transactionId = UUID.fromString(JsonPath.read(body, "$.id"));
        List<Map<String, Object>> ledger = jdbcTemplate.queryForList(
                "SELECT wallet_id, amount, balance_after FROM ledger_entries WHERE transaction_id = ? ORDER BY amount",
                transactionId);
        assertThat(ledger)
                .containsExactly(
                        Map.of("wallet_id", walletId(sender), "amount", -30_000L, "balance_after", 70_000L),
                        Map.of("wallet_id", walletId(recipient), "amount", 30_000L, "balance_after", 30_000L));
    }

    @Test
    void wholeBalanceCanBeSent() throws Exception {
        transfer(json(recipient.getPhone(), 100_000, null, PIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.balanceAfter").value(0))
                .andExpect(jsonPath("$.note").isEmpty());

        assertThat(balance(sender)).isZero();
    }

    @Test
    void insufficientBalanceChangesNothing() throws Exception {
        transfer(json(recipient.getPhone(), 100_001, null, PIN))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        assertNoMoneyMoved();
    }

    @Test
    void transferToYourselfIsRejected() throws Exception {
        transfer(json(sender.getPhone(), 30_000, null, PIN))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("SELF_TRANSFER_NOT_ALLOWED"));

        assertNoMoneyMoved();
    }

    @Test
    void lockedSenderOrRecipientWalletIsRejected() throws Exception {
        lockWallet(recipient);
        transfer(json(recipient.getPhone(), 30_000, null, PIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WALLET_LOCKED"))
                .andExpect(jsonPath("$.detail").value("The recipient's wallet is locked"));
        assertNoMoneyMoved();

        User other = register("Other Recipient");
        lockWallet(sender);
        transfer(json(other.getPhone(), 30_000, null, PIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WALLET_LOCKED"));
        assertNoMoneyMoved();
        assertThat(balance(other)).isZero();
    }

    @Test
    void unknownOrDisabledRecipientIsNotFound() throws Exception {
        jdbcTemplate.update("UPDATE users SET status = 'DISABLED' WHERE id = ?", recipient.getId());
        transfer(json(recipient.getPhone(), 30_000, null, PIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECIPIENT_NOT_FOUND"));
        assertNoMoneyMoved();
    }

    @Test
    void wrongPinsAreCountedAndThenLockTransfers() throws Exception {
        for (int i = 0; i < 4; i++) {
            transfer(json(recipient.getPhone(), 30_000, null, "999999"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("INVALID_PIN"));
        }
        transfer(json(recipient.getPhone(), 30_000, null, "999999"))
                .andExpect(jsonPath("$.code").value("PIN_LOCKED"));
        transfer(json(recipient.getPhone(), 30_000, null, PIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PIN_LOCKED"));

        assertNoMoneyMoved();
    }

    @Test
    void userWithoutPinCannotTransfer() throws Exception {
        setBalance(recipient, 50_000);

        transferAs(recipient, UUID.randomUUID(), json(sender.getPhone(), 30_000, null, PIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PIN_NOT_SET"));

        assertThat(balance(recipient)).isEqualTo(50_000);
        assertThat(balance(sender)).isEqualTo(100_000);
    }

    /** The key also works with the phone in another format. The PIN is not checked again. */
    @Test
    void sameKeyReturnsTheOriginalTransfer() throws Exception {
        UUID key = UUID.randomUUID();
        String first = transfer(key, json(recipient.getPhone(), 30_000, "Lunch", PIN))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        transfer(json(recipient.getPhone(), 20_000, null, PIN)).andExpect(status().isCreated());

        String localPhone = "0" + recipient.getPhone().substring(3);
        String second = transfer(key, json(localPhone, 30_000, "Lunch", "999999"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat(balance(sender)).isEqualTo(50_000);
        assertThat(balance(recipient)).isEqualTo(50_000);
    }

    /** The outer call holds the key, exactly like a first request that has not finished yet. */
    @Test
    void sameKeyWhileTheFirstRequestIsRunningIsAConflict() {
        UUID key = UUID.randomUUID();
        String body = json(recipient.getPhone(), 30_000, null, PIN);
        String hash = transferService.requestHash(
                new TransferCommand(sender.getId(), key, recipient.getPhone(), 30_000, null, PIN));

        idempotencyService.execute(sender.getId(), key, hash, String.class, () -> {
            try {
                transfer(key, body)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("DUPLICATE_REQUEST"));
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            return "done";
        });

        assertNoMoneyMoved();
    }

    @Test
    void sameKeyWithAnotherRequestIsRejected() throws Exception {
        UUID key = UUID.randomUUID();
        transfer(key, json(recipient.getPhone(), 30_000, null, PIN)).andExpect(status().isCreated());
        User other = register("Other Recipient");

        for (String changed : List.of(
                json(recipient.getPhone(), 30_001, null, PIN),
                json(recipient.getPhone(), 30_000, "note", PIN),
                json(other.getPhone(), 30_000, null, PIN))) {
            transfer(key, changed)
                    .andExpect(status().is(422))
                    .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        }

        assertThat(balance(sender)).isEqualTo(70_000);
    }

    @Test
    void keyOfATopupCannotBeReusedForATransfer() throws Exception {
        UUID key = UUID.randomUUID();
        topupService.create(sender.getId(), key, 30_000);

        transfer(key, json(recipient.getPhone(), 30_000, null, PIN))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertNoMoneyMoved();
    }

    /** A failed request saves nothing, so the client can fix the problem and send the same key again. */
    @Test
    void sameKeyCanBeRetriedAfterAFailure() throws Exception {
        UUID key = UUID.randomUUID();
        String body = json(recipient.getPhone(), 150_000, null, PIN);
        transfer(key, body).andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        setBalance(sender, 200_000);

        transfer(key, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.balanceAfter").value(50_000));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"toPhone\": \"123\", \"amount\": 30000, \"pin\": \"123456\"}",
                "{\"amount\": 30000, \"pin\": \"123456\"}",
                "{\"toPhone\": \"0901234567\", \"pin\": \"123456\"}",
                "{\"toPhone\": \"0901234567\", \"amount\": 30000.5, \"pin\": \"123456\"}",
                "{\"toPhone\": \"0901234567\", \"amount\": 30000}",
                "{\"toPhone\": \"0901234567\", \"amount\": 30000, \"pin\": \"12345\"}",
                "{\"toPhone\": \"0901234567\", \"amount\": 30000, \"pin\": \"123456\", \"note\": \"a\\u0000b\"}",
            })
    void invalidBodyIsAValidationError(String body) throws Exception {
        transfer(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void noteCanHave100CharactersButNot101() throws Exception {
        transfer(json(recipient.getPhone(), 1_000, "ă".repeat(100), PIN)).andExpect(status().isCreated());
        transfer(json(recipient.getPhone(), 1_000, "ă".repeat(101), PIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("note"));
    }

    @ParameterizedTest
    @ValueSource(longs = {Long.MIN_VALUE, -30_000, 0, 999, 20_000_001, Long.MAX_VALUE})
    void amountOutOfRangeIsRejected(long amount) throws Exception {
        transfer(json(recipient.getPhone(), amount, null, PIN))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("AMOUNT_OUT_OF_RANGE"));

        assertNoMoneyMoved();
    }

    @ParameterizedTest
    @ValueSource(longs = {1_000, 20_000_000})
    void smallestAndLargestAmountAreAllowed(long amount) throws Exception {
        setBalance(sender, 20_000_000);

        transfer(json(recipient.getPhone(), amount, null, PIN)).andExpect(status().isCreated());

        assertThat(balance(recipient)).isEqualTo(amount);
    }

    @Test
    void dailyLimitCanBeReachedButNotExceeded() throws Exception {
        setBalance(sender, 100_000_000);
        for (long amount : new long[] {20_000_000, 20_000_000, 9_000_000}) {
            transfer(json(recipient.getPhone(), amount, null, PIN)).andExpect(status().isCreated());
        }

        transfer(json(recipient.getPhone(), 1_000_001, null, PIN))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("DAILY_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.detail")
                        .value("The daily limit is 50000000 VND; you can still send 1000000 VND today"));
        // The money had already moved inside the transaction, so this also proves the rollback.
        assertThat(balance(sender)).isEqualTo(51_000_000);
        assertThat(balance(recipient)).isEqualTo(49_000_000);

        transfer(json(recipient.getPhone(), 1_000_000, null, PIN)).andExpect(status().isCreated());
        transfer(json(recipient.getPhone(), 1_000, null, PIN))
                .andExpect(jsonPath("$.code").value("DAILY_LIMIT_EXCEEDED"));
        assertThat(balance(recipient)).isEqualTo(50_000_000);
    }

    @Test
    void idempotencyKeyAndTokenAreRequired() throws Exception {
        String body = json(recipient.getPhone(), 30_000, null, PIN);
        mockMvc.perform(post("/api/v1/transfers")
                        .header("Authorization", bearer(sender))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        assertNoMoneyMoved();
    }

    /** Spring Security refuses to read such a header, which must not look like an error of the server. */
    @Test
    void malformedHeaderIsAValidationError() throws Exception {
        mockMvc.perform(post("/api/v1/transfers")
                        .header("Authorization", "Bearer " + jwtService.createAccessToken(sender.getId(), "CUSTOMER"))
                        .header("Idempotency-Key", "key \u0080")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(recipient.getPhone(), 30_000, null, PIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertNoMoneyMoved();
    }

    /** Another transaction keeps the recipient's wallet locked for longer than the lock timeout. */
    @Test
    void busyWalletReturns503AfterTheLockTimeout() {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForList(
                        "SELECT id FROM wallets WHERE id = ? FOR UPDATE", UUID.class, walletId(recipient));

                Future<ResultActions> response =
                        executor.submit(() -> transfer(json(recipient.getPhone(), 30_000, null, PIN)));

                assertThat(response)
                        .succeedsWithin(Duration.ofSeconds(10))
                        .satisfies(result -> result.andExpect(status().isServiceUnavailable())
                                .andExpect(jsonPath("$.code").value("SERVICE_BUSY"))
                                .andExpect(jsonPath("$.traceId").isNotEmpty()));
            });
        }

        assertNoMoneyMoved();
    }

    @Test
    void requestNeverPrintsThePin() {
        String pin = "987654"; // unlike PIN, not a part of the phone number
        assertThat(new TransferRequest("0901234567", 1_000L, null, pin).toString())
                .doesNotContain(pin);
    }

    private void assertNoMoneyMoved() {
        assertThat(balance(sender)).isEqualTo(100_000);
        assertThat(balance(recipient)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM transactions WHERE from_wallet_id = ?", Integer.class, walletId(sender)))
                .isZero();
    }

    private ResultActions transfer(String body) throws Exception {
        return transfer(UUID.randomUUID(), body);
    }

    private ResultActions transfer(UUID key, String body) throws Exception {
        return transferAs(sender, key, body);
    }

    private ResultActions transferAs(User user, UUID key, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/transfers")
                .header("Authorization", bearer(user))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String json(String toPhone, long amount, String note, String pin) {
        String noteValue = note == null ? "null" : "\"" + note + "\"";
        return """
                {"toPhone": "%s", "amount": %d, "note": %s, "pin": "%s"}
                """.formatted(toPhone, amount, noteValue, pin);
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

    private long balance(User user) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, user.getId());
    }

    private void setBalance(User user, long balance) {
        jdbcTemplate.update("UPDATE wallets SET balance = ? WHERE user_id = ?", balance, user.getId());
    }

    private void lockWallet(User user) {
        jdbcTemplate.update("UPDATE wallets SET status = 'LOCKED' WHERE user_id = ?", user.getId());
    }
}
