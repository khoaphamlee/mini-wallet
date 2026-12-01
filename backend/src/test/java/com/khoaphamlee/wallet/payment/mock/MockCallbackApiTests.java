package com.khoaphamlee.wallet.payment.mock;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import com.khoaphamlee.wallet.payment.application.TopupResult;
import com.khoaphamlee.wallet.payment.application.TopupService;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** US-06 (the callback) and ADR 0005 through the HTTP API, with a real PostgreSQL and no access token. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class MockCallbackApiTests {

    private static final long AMOUNT = 50_000;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TopupService topupService;

    @Autowired
    private MockGatewaySigner signer;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private UUID userId;
    private UUID orderId;
    private UUID transactionId;
    private String providerRef;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
        userId = registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
        TopupResult topup = topupService.create(userId, UUID.randomUUID(), AMOUNT);
        orderId = topup.order().getId();
        transactionId = topup.transaction().id();
        providerRef = "MOCK-" + orderId;
    }

    @Test
    void successCreditsTheWalletAndWritesTheLedger() throws Exception {
        Map<String, Object> systemWalletBefore = systemWallet();

        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true));

        assertThat(transaction())
                .containsEntry("status", "SUCCESS")
                .containsEntry("failure_reason", null)
                .hasEntrySatisfying(
                        "completed_at", completedAt -> assertThat(completedAt).isNotNull());
        assertThat(order()).containsEntry("status", "PAID").containsEntry("provider_ref", providerRef);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT raw_callback ->> 'providerRef' FROM payment_orders WHERE id = ?",
                        String.class,
                        orderId))
                .isEqualTo(providerRef);
        assertThat(balance()).isEqualTo(AMOUNT);

        List<Map<String, Object>> ledger = ledger();
        assertThat(ledger).hasSize(2);
        assertThat(ledger.get(0))
                .containsEntry("wallet_id", systemWalletBefore.get("id"))
                .containsEntry("amount", -AMOUNT)
                .containsEntry("balance_after", null);
        assertThat(ledger.get(1))
                .containsEntry("wallet_id", walletId())
                .containsEntry("amount", AMOUNT)
                .containsEntry("balance_after", AMOUNT);

        // The system wallet row does not change, not even its version (ADR 0005).
        assertThat(systemWallet()).isEqualTo(systemWalletBefore);
    }

    @Test
    void failureLeavesTheBalanceUnchanged() throws Exception {
        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.FAILED).andExpect(status().isOk());

        assertThat(order()).containsEntry("status", "FAILED");
        assertFailedWithoutCredit("PAYMENT_FAILED");
    }

    @Test
    void repeatedCallbackIsAcknowledgedAndIgnored() throws Exception {
        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS).andExpect(status().isOk());
        Map<String, Object> orderAfterFirst = order();
        Map<String, Object> transactionAfterFirst = transaction();

        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true));
        // A different result for a finished order is ignored too.
        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.FAILED).andExpect(status().isOk());

        assertThat(order()).isEqualTo(orderAfterFirst);
        assertThat(transaction()).isEqualTo(transactionAfterFirst);
        assertThat(balance()).isEqualTo(AMOUNT);
        assertThat(ledger()).hasSize(2);
    }

    @Test
    void successAfterFailureIsIgnored() throws Exception {
        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.FAILED).andExpect(status().isOk());
        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS).andExpect(status().isOk());

        assertThat(order()).containsEntry("status", "FAILED");
        assertFailedWithoutCredit("PAYMENT_FAILED");
    }

    @Test
    void invalidSignatureIsRejectedAndLogged(CapturedOutput output) throws Exception {
        // Signed as FAILED, then changed to SUCCESS on the way.
        String signature = signer.sign(orderId, providerRef, AMOUNT, PaymentResult.FAILED);

        send(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS, signature)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SIGNATURE"));
        send(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS, "not-a-signature")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SIGNATURE"));

        assertThat(output.getAll().lines())
                .anyMatch(line -> line.contains("WARN") && line.contains("invalid signature for order " + orderId));
        assertThat(output.getAll()).doesNotContain(signature);
        assertStillPending();
    }

    /** Without a valid signature, the answer is the same for existing and unknown orders. */
    @Test
    void invalidSignatureDoesNotRevealWhetherTheOrderExists() throws Exception {
        send(UUID.randomUUID(), providerRef, AMOUNT, PaymentResult.SUCCESS, "not-a-signature")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SIGNATURE"));
    }

    @Test
    void amountMismatchIsRejectedEvenWithAValidSignature() throws Exception {
        sendSigned(orderId, providerRef, AMOUNT + 1, PaymentResult.SUCCESS)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AMOUNT_MISMATCH"));

        assertStillPending();
    }

    @Test
    void unknownOrderIsNotFound() throws Exception {
        sendSigned(UUID.randomUUID(), providerRef, AMOUNT, PaymentResult.SUCCESS)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PAYMENT_ORDER_NOT_FOUND"));
    }

    @Test
    void missingFieldsAreRejected() throws Exception {
        mockMvc.perform(post(MockCallbackSender.CALLBACK_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\": \"" + orderId + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertStillPending();
    }

    /** BR-09, before the expiry job has changed the order. */
    @Test
    void successAfterExpiryIsAcknowledgedButNotCredited(CapturedOutput output) throws Exception {
        jdbcTemplate.update("UPDATE payment_orders SET expires_at = now() - interval '1 second' WHERE id = ?", orderId);

        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS).andExpect(status().isOk());

        assertThat(order()).containsEntry("status", "EXPIRED").containsEntry("provider_ref", providerRef);
        assertFailedWithoutCredit("PAYMENT_EXPIRED");
        assertThat(output.getAll()).contains("Order " + orderId + " was paid after it expired");
    }

    /** BR-08: the payment is recorded as PAID, so the money to refund can be found. */
    @Test
    void walletLockedAfterTheOrderIsNotCredited(CapturedOutput output) throws Exception {
        jdbcTemplate.update("UPDATE wallets SET status = 'LOCKED' WHERE user_id = ?", userId);

        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS).andExpect(status().isOk());

        assertThat(order()).containsEntry("status", "PAID");
        assertFailedWithoutCredit("WALLET_LOCKED");
        assertThat(output.getAll()).contains("Order " + orderId + " was paid but its wallet is locked");
    }

    /**
     * UNIQUE (provider_ref) stops one payment from paying two orders. It fails only when the UPDATE is
     * sent, after the credit and ledger code has run, so this also proves that everything rolls back.
     */
    @Test
    void onePaymentCannotPayTwoOrders() throws Exception {
        sendSigned(orderId, providerRef, AMOUNT, PaymentResult.SUCCESS).andExpect(status().isOk());
        TopupResult second = topupService.create(userId, UUID.randomUUID(), AMOUNT);

        sendSigned(second.order().getId(), providerRef, AMOUNT, PaymentResult.SUCCESS)
                .andExpect(status().isInternalServerError());

        assertThat(balance()).isEqualTo(AMOUNT);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT status FROM transactions WHERE id = ?",
                        String.class,
                        second.transaction().id()))
                .isEqualTo("PENDING");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE transaction_id = ?",
                        Integer.class,
                        second.transaction().id()))
                .isZero();
    }

    private ResultActions sendSigned(UUID order, String ref, long amount, PaymentResult result) throws Exception {
        return send(order, ref, amount, result, signer.sign(order, ref, amount, result));
    }

    private ResultActions send(UUID order, String ref, long amount, PaymentResult result, String signature)
            throws Exception {
        String body = """
                {"orderId": "%s", "providerRef": "%s", "amount": %d, "status": "%s", "signature": "%s"}
                """.formatted(order, ref, amount, result, signature);
        return mockMvc.perform(post(MockCallbackSender.CALLBACK_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void assertFailedWithoutCredit(String reason) {
        assertThat(transaction())
                .containsEntry("status", "FAILED")
                .containsEntry("failure_reason", reason)
                .hasEntrySatisfying(
                        "completed_at", completedAt -> assertThat(completedAt).isNotNull());
        assertThat(balance()).isZero();
        assertThat(ledger()).isEmpty();
    }

    private void assertStillPending() {
        assertThat(transaction()).containsEntry("status", "PENDING").containsEntry("completed_at", null);
        assertThat(order()).containsEntry("status", "CREATED").containsEntry("provider_ref", null);
        assertThat(balance()).isZero();
        assertThat(ledger()).isEmpty();
    }

    private Map<String, Object> transaction() {
        return jdbcTemplate.queryForMap("SELECT * FROM transactions WHERE id = ?", transactionId);
    }

    private Map<String, Object> order() {
        return jdbcTemplate.queryForMap("SELECT * FROM payment_orders WHERE id = ?", orderId);
    }

    private List<Map<String, Object>> ledger() {
        return jdbcTemplate.queryForList(
                "SELECT * FROM ledger_entries WHERE transaction_id = ? ORDER BY id", transactionId);
    }

    private Map<String, Object> systemWallet() {
        return jdbcTemplate.queryForMap("SELECT * FROM wallets WHERE code = 'SYSTEM_TOPUP'");
    }

    private UUID walletId() {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, userId);
    }

    private long balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, userId);
    }
}
