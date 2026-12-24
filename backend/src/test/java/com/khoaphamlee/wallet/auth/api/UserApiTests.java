package com.khoaphamlee.wallet.auth.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** US-04 and {@code GET /users/me} through the HTTP API, with the real security filters and PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class UserApiTests {

    private static final String ME_URL = "/api/v1/users/me";
    private static final String PIN_URL = "/api/v1/users/me/pin";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PinService pinService;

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
    void profileShowsWhetherThePinIsSet() throws Exception {
        User user = registerUser();

        getMe(user.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value(user.getEmail()))
                .andExpect(jsonPath("$.phone").value(user.getPhone()))
                .andExpect(jsonPath("$.fullName").value("Test User"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.pinSet").value(false))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.length()").value(7)); // nothing else, such as a hash

        putPin(user.getId(), "{\"newPin\": \"123456\"}").andExpect(status().isNoContent());

        getMe(user.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pinSet").value(true));
    }

    @Test
    void pinIsStoredAsABcryptHash() throws Exception {
        UUID userId = registerUser().getId();

        // The leading zeros must survive.
        putPin(userId, "{\"newPin\": \"001234\"}").andExpect(status().isNoContent());

        String hash = pinHash(userId);
        assertThat(hash).contains(":$2a$08$").doesNotContain("001234");
        assertThatCode(() -> pinService.verify(userId, "001234")).doesNotThrowAnyException();
    }

    @Test
    void changingThePinNeedsTheCurrentPin() throws Exception {
        UUID userId = registerUser().getId();
        putPin(userId, "{\"newPin\": \"123456\"}").andExpect(status().isNoContent());
        String oldHash = pinHash(userId);

        putPin(userId, "{\"currentPin\": \"999999\", \"newPin\": \"222222\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVALID_PIN"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
        assertThat(pinHash(userId)).isEqualTo(oldHash);

        putPin(userId, "{\"currentPin\": \"123456\", \"newPin\": \"222222\"}").andExpect(status().isNoContent());
        assertThatCode(() -> pinService.verify(userId, "222222")).doesNotThrowAnyException();
    }

    @Test
    void missingCurrentPinIsAValidationErrorAndNotAWrongAttempt() throws Exception {
        UUID userId = registerUser().getId();
        putPin(userId, "{\"newPin\": \"123456\"}").andExpect(status().isNoContent());
        String oldHash = pinHash(userId);

        putPin(userId, "{\"newPin\": \"222222\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(pinHash(userId)).isEqualTo(oldHash);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT pin_failed_attempts FROM users WHERE id = ?", Integer.class, userId))
                .isZero();
    }

    @Test
    void fiveWrongCurrentPinsLockThePin() throws Exception {
        UUID userId = registerUser().getId();
        putPin(userId, "{\"newPin\": \"123456\"}").andExpect(status().isNoContent());
        String oldHash = pinHash(userId);

        String wrongPin = "{\"currentPin\": \"999999\", \"newPin\": \"222222\"}";
        for (int i = 0; i < 4; i++) {
            putPin(userId, wrongPin).andExpect(jsonPath("$.code").value("INVALID_PIN"));
        }
        putPin(userId, wrongPin)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PIN_LOCKED"));

        putPin(userId, "{\"currentPin\": \"123456\", \"newPin\": \"222222\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PIN_LOCKED"));
        assertThat(pinHash(userId)).isEqualTo(oldHash);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"newPin\": null}",
                "{\"newPin\": \"\"}",
                "{\"newPin\": \"12345\"}",
                "{\"newPin\": \"1234567\"}",
                "{\"newPin\": \"12345a\"}",
                "{\"newPin\": \"123456\\n\"}",
                "{\"newPin\": \"١٢٣٤٥٦\"}",
            })
    void newPinMustBeExactlySixDigits(String body) throws Exception {
        UUID userId = registerUser().getId();

        putPin(userId, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("newPin"));

        assertThat(pinHash(userId)).isNull();
    }

    @Test
    void requestsWithoutTokenAreRejected() throws Exception {
        mockMvc.perform(get(ME_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        mockMvc.perform(put(PIN_URL).contentType(MediaType.APPLICATION_JSON).content("{\"newPin\": \"123456\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void tokenOfAnUnknownUserIsRejected() throws Exception {
        UUID unknownUser = UUID.randomUUID();

        getMe(unknownUser)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        putPin(unknownUser, "{\"newPin\": \"123456\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    void requestNeverPrintsThePins() {
        assertThat(new SetPinRequest("123456", "222222").toString()).doesNotContain("123456", "222222");
    }

    private User registerUser() {
        return registrationService.register(randomEmail(), randomPhone(), "Test User", "Password1");
    }

    private ResultActions getMe(UUID userId) throws Exception {
        return mockMvc.perform(get(ME_URL).header("Authorization", bearer(userId)));
    }

    private ResultActions putPin(UUID userId, String body) throws Exception {
        return mockMvc.perform(put(PIN_URL)
                .header("Authorization", bearer(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwtService.createAccessToken(userId, "CUSTOMER");
    }

    private String pinHash(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT pin_hash FROM users WHERE id = ?", String.class, userId);
    }
}
