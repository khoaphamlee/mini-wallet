package com.khoaphamlee.wallet.wallet.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** US-05 and NFR-6 through the HTTP API, with the real security filters and a real PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WalletApiTests {

    private static final String MY_WALLET_URL = "/api/v1/wallets/me";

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

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
    }

    @Test
    void newCustomerHasAnEmptyActiveWallet() throws Exception {
        String body = """
                {"email": "%s", "phone": "%s", "fullName": "Pham Khoa", "password": "Password1"}
                """.formatted(randomEmail(), randomPhone());
        String registered = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID userId = UUID.fromString(JsonPath.read(registered, "$.id"));

        mockMvc.perform(getMyWalletAs(userId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(walletIdOf(userId).toString()))
                .andExpect(jsonPath("$.balance").value(0))
                .andExpect(jsonPath("$.currency").value("VND"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());
    }

    @Test
    void usersOnlySeeTheirOwnWallet() throws Exception {
        UUID alice = registerUser();
        UUID bob = registerUser();
        setBalance(alice, 100_000);
        setBalance(bob, 250_000);

        mockMvc.perform(getMyWalletAs(alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(walletIdOf(alice).toString()))
                .andExpect(jsonPath("$.balance").value(100_000));
        mockMvc.perform(getMyWalletAs(bob))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(walletIdOf(bob).toString()))
                .andExpect(jsonPath("$.balance").value(250_000));

        // Alice cannot switch to Bob's wallet with a request parameter: only the token counts.
        mockMvc.perform(getMyWalletAs(alice).param("userId", bob.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(walletIdOf(alice).toString()))
                .andExpect(jsonPath("$.balance").value(100_000));
    }

    @Test
    void ownerCanStillSeeALockedWallet() throws Exception {
        UUID userId = registerUser();
        jdbcTemplate.update("UPDATE wallets SET status = 'LOCKED' WHERE user_id = ?", userId);

        mockMvc.perform(getMyWalletAs(userId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"))
                .andExpect(jsonPath("$.balance").value(0));
    }

    @Test
    void requestWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(get(MY_WALLET_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void userWithoutWalletGetsNotFound() throws Exception {
        mockMvc.perform(getMyWalletAs(UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    private UUID registerUser() {
        return registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
    }

    private MockHttpServletRequestBuilder getMyWalletAs(UUID userId) {
        return get(MY_WALLET_URL).header("Authorization", "Bearer " + jwtService.createAccessToken(userId, "CUSTOMER"));
    }

    private UUID walletIdOf(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, userId);
    }

    private void setBalance(UUID userId, long balance) {
        jdbcTemplate.update("UPDATE wallets SET balance = ? WHERE user_id = ?", balance, userId);
    }
}
