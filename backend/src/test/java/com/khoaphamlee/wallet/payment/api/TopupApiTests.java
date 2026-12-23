package com.khoaphamlee.wallet.payment.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** US-06 (creating the order), BR-03 and BR-10 through the HTTP API, with a real PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TopupApiTests {

    private static final String TOPUPS_URL = "/api/v1/topups";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private UUID userId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
        userId = registerUser();
    }

    @Test
    void createsAPendingTransactionAndAPaymentOrder() throws Exception {
        UUID key = UUID.randomUUID();
        Instant before = Instant.now();

        String response = mockMvc.perform(topup(userId, key.toString(), "500000"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.amount").value(500_000))
                .andReturn()
                .getResponse()
                .getContentAsString();

        UUID transactionId = UUID.fromString(JsonPath.read(response, "$.transactionId"));
        Map<String, Object> transaction =
                jdbcTemplate.queryForMap("SELECT * FROM transactions WHERE id = ?", transactionId);
        assertThat(transaction)
                .containsEntry("reference_code", JsonPath.read(response, "$.referenceCode"))
                .containsEntry("type", "TOPUP")
                .containsEntry("status", "PENDING")
                .containsEntry("amount", 500_000L)
                .containsEntry("from_wallet_id", systemWalletId())
                .containsEntry("to_wallet_id", walletIdOf(userId))
                .containsEntry("created_by", userId)
                .containsEntry("idempotency_key", key)
                .containsEntry("completed_at", null);

        Map<String, Object> order =
                jdbcTemplate.queryForMap("SELECT * FROM payment_orders WHERE transaction_id = ?", transactionId);
        String paymentUrl = JsonPath.read(response, "$.paymentUrl");
        assertThat(order)
                .containsEntry("provider", "MOCK")
                .containsEntry("status", "CREATED")
                .containsEntry("amount", 500_000L)
                .containsEntry("payment_url", paymentUrl)
                .containsEntry("provider_ref", null);
        assertThat(paymentUrl).isEqualTo("http://localhost:8080/mock-gateway/pay/" + order.get("id"));

        Instant expiresAt = Instant.parse(JsonPath.read(response, "$.expiresAt"));
        assertThat(expiresAt).isCloseTo(before.plus(15, ChronoUnit.MINUTES), within(30, ChronoUnit.SECONDS));
    }

    /** Money moves only after the gateway confirms the payment (#10). */
    @Test
    void doesNotChangeTheBalanceOrTheLedger() throws Exception {
        mockMvc.perform(topup(userId, newKey(), "500000")).andExpect(status().isCreated());

        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, userId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE wallet_id = ?", Integer.class, walletIdOf(userId)))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"10000", "50000000"})
    void acceptsTheLimits(String amount) throws Exception {
        mockMvc.perform(topup(userId, newKey(), amount)).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"9999", "50000001", "0", "-10000"})
    void rejectsAmountsOutOfRange(String amount) throws Exception {
        mockMvc.perform(topup(userId, newKey(), amount))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("AMOUNT_OUT_OF_RANGE"));

        assertThat(transactionCount(userId)).isZero();
    }

    /** A fraction must be refused, not silently cut to 10000 (ADR 0002). */
    @ParameterizedTest
    @ValueSource(strings = {"null", "10000.5", "\"abc\"", "99999999999999999999"})
    void rejectsInvalidAmounts(String amount) throws Exception {
        mockMvc.perform(topup(userId, newKey(), amount))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(transactionCount(userId)).isZero();
    }

    @Test
    void requiresAnIdempotencyKey() throws Exception {
        mockMvc.perform(topup(userId, null, "500000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
        mockMvc.perform(topup(userId, "not-a-uuid", "500000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));

        assertThat(transactionCount(userId)).isZero();
    }

    @Test
    void repeatedRequestReturnsTheSameOrder() throws Exception {
        String key = newKey();
        String first = mockMvc.perform(topup(userId, key, "500000"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();

        mockMvc.perform(topup(userId, key, "500000"))
                .andExpect(status().isCreated())
                .andExpect(content().string(first));

        assertThat(transactionCount(userId)).isEqualTo(1);
    }

    /** The stored response is replayed as it was, even if the order has changed since then. */
    @Test
    void repeatedRequestReturnsTheOriginalStatus() throws Exception {
        String key = newKey();
        mockMvc.perform(topup(userId, key, "500000")).andExpect(status().isCreated());
        jdbcTemplate.update(
                "UPDATE transactions SET status = 'SUCCESS', completed_at = now() WHERE created_by = ?", userId);

        mockMvc.perform(topup(userId, key, "500000"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void sameKeyWithAnotherAmountIsRejected() throws Exception {
        String key = newKey();
        mockMvc.perform(topup(userId, key, "500000")).andExpect(status().isCreated());

        mockMvc.perform(topup(userId, key, "600000"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(transactionCount(userId)).isEqualTo(1);
    }

    /** Keys are scoped per user (BR-10): another user's key must not reveal or block anything. */
    @Test
    void twoUsersCanUseTheSameKey() throws Exception {
        UUID otherUserId = registerUser();
        String key = newKey();

        mockMvc.perform(topup(userId, key, "500000")).andExpect(status().isCreated());
        mockMvc.perform(topup(otherUserId, key, "600000"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(600_000));

        assertThat(transactionCount(userId)).isEqualTo(1);
        assertThat(transactionCount(otherUserId)).isEqualTo(1);
    }

    @Test
    void lockedWalletCannotTopUp() throws Exception {
        jdbcTemplate.update("UPDATE wallets SET status = 'LOCKED' WHERE user_id = ?", userId);

        mockMvc.perform(topup(userId, newKey(), "500000"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WALLET_LOCKED"));

        assertThat(transactionCount(userId)).isZero();
    }

    @Test
    void userWithoutWalletGetsNotFound() throws Exception {
        mockMvc.perform(topup(UUID.randomUUID(), newKey(), "500000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
    }

    @Test
    void requestWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(post(TOPUPS_URL)
                        .header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 500000}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    /** {@code amount} is raw JSON, so tests can also send invalid values. */
    private MockHttpServletRequestBuilder topup(UUID asUser, String key, String amount) {
        MockHttpServletRequestBuilder request = post(TOPUPS_URL)
                .header("Authorization", "Bearer " + jwtService.createAccessToken(asUser, "CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\": " + amount + "}");
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    private UUID registerUser() {
        return registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private UUID walletIdOf(UUID ownerId) {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, ownerId);
    }

    private UUID systemWalletId() {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE code = 'SYSTEM_TOPUP'", UUID.class);
    }

    private int transactionCount(UUID createdBy) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM transactions WHERE created_by = ?", Integer.class, createdBy);
    }
}
