package com.khoaphamlee.wallet.transfer.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.PostgresConfiguration.DatabaseOwner;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import java.net.URI;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** US-07 through the HTTP API, with the real security filters and a real PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RecipientApiTests {

    private static final String LOOKUP_URL = "/api/v1/recipients/lookup";

    @Autowired
    private DatabaseOwner databaseOwner;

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
    private UUID senderId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
        senderId = register("Sender").getId();
    }

    /** {@code %2B} is an encoded plus sign. An unencoded one arrives as a space. */
    @ParameterizedTest
    @ValueSource(strings = {"0", "84", "%2B84", "+84"})
    void findsTheRecipientInEveryPhoneFormat(String prefix) throws Exception {
        User recipient = register("NGUYEN VAN A");
        String lastNineDigits = recipient.getPhone().substring(3);

        lookupRaw(prefix + lastNineDigits)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value(recipient.getPhone()))
                .andExpect(jsonPath("$.maskedName").value("NGUYEN V*** A"))
                .andExpect(jsonPath("$.length()").value(2)); // no full name, email or id
    }

    /** All four answers must look the same, apart from the trace id. */
    @Test
    void everyUnavailableRecipientGetsTheSameNotFoundError() throws Exception {
        User lockedWallet = register("Locked Wallet");
        jdbcTemplate.update("UPDATE wallets SET status = 'LOCKED' WHERE user_id = ?", lockedWallet.getId());
        User disabledUser = register("Disabled User");
        jdbcTemplate.update("UPDATE users SET status = 'DISABLED' WHERE id = ?", disabledUser.getId());
        User noWallet = register("No Wallet");
        databaseOwner.jdbc().update("DELETE FROM wallets WHERE user_id = ?", noWallet.getId());

        String unknown = notFoundBody(unusedPhone());

        assertThat(notFoundBody(lockedWallet.getPhone())).isEqualTo(unknown);
        assertThat(notFoundBody(disabledUser.getPhone())).isEqualTo(unknown);
        assertThat(notFoundBody(noWallet.getPhone())).isEqualTo(unknown);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "123", "0212345678", "09012345678", "%2B12025550123", "abc"})
    void invalidPhoneIsAValidationError(String phone) throws Exception {
        lookupRaw(phone)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void missingPhoneIsAValidationError() throws Exception {
        mockMvc.perform(get(LOOKUP_URL).header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void requestWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(get(LOOKUP_URL).param("phone", "0901234567"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    private String notFoundBody(String phone) throws Exception {
        String body = lookupRaw(phone.replace("+", "%2B"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECIPIENT_NOT_FOUND"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return body.replaceAll("\"traceId\":\"[^\"]*\"", "");
    }

    /** Sends the query string exactly as written, so that the server has to decode it. */
    private ResultActions lookupRaw(String encodedPhone) throws Exception {
        return mockMvc.perform(
                get(URI.create(LOOKUP_URL + "?phone=" + encodedPhone)).header("Authorization", bearer()));
    }

    private String unusedPhone() {
        String phone;
        do {
            phone = "+84" + randomPhone().substring(1);
        } while (jdbcTemplate.queryForObject("SELECT count(*) FROM users WHERE phone = ?", Integer.class, phone) > 0);
        return phone;
    }

    private User register(String fullName) {
        return registrationService.register(randomEmail(), randomPhone(), fullName, "Password1");
    }

    private String bearer() {
        return "Bearer " + jwtService.createAccessToken(senderId, "CUSTOMER");
    }
}
