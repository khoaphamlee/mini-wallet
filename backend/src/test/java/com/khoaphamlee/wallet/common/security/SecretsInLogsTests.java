package com.khoaphamlee.wallet.common.security;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.infra.JwtProperties;
import com.khoaphamlee.wallet.common.web.TraceIdFilter;
import java.util.List;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * NFR-5: no password, PIN, token or hash in the logs, whether a request succeeds, is refused or is invalid.
 *
 * <p>Spring logs request and response bodies at DEBUG. That is off in every profile, but someone may switch
 * it on to look for a bug, so the test does too.
 */
@SpringBootTest(
        properties = {
            "logging.level.org.springframework.web=DEBUG",
            "logging.level.org.springframework.security=DEBUG",
            "logging.level.com.khoaphamlee.wallet=DEBUG"
        })
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class SecretsInLogsTests {

    private static final String PASSWORD = "Correct-horse-1";
    private static final String WRONG_PASSWORD = "Wrong-battery-2";
    private static final String TOO_SHORT_PASSWORD = "Stapl3";
    private static final String PIN = "804713";
    private static final String NEW_PIN = "915824";
    private static final String WRONG_PIN = "620935";
    private static final String TOO_LONG_PIN = "73104628";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private TraceIdFilter traceIdFilter;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtProperties jwtProperties;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
    }

    @Test
    void noSecretIsLogged(CapturedOutput output) throws Exception {
        String email = randomEmail();
        String friendPhone = randomPhone();
        send(201, null, post("/api/v1/auth/register"), registration(email, randomPhone(), PASSWORD));
        send(201, null, post("/api/v1/auth/register"), registration(randomEmail(), friendPhone, PASSWORD));
        send(409, null, post("/api/v1/auth/register"), registration(email, randomPhone(), PASSWORD));
        send(400, null, post("/api/v1/auth/register"), registration(randomEmail(), randomPhone(), TOO_SHORT_PASSWORD));

        String login = send(200, null, post("/api/v1/auth/login"), login(email, PASSWORD));
        send(401, null, post("/api/v1/auth/login"), login(email, WRONG_PASSWORD));
        String firstRefreshToken = JsonPath.read(login, "$.refreshToken");
        String refreshed = send(200, null, post("/api/v1/auth/refresh"), refresh(firstRefreshToken));
        String accessToken = JsonPath.read(refreshed, "$.accessToken");

        send(204, accessToken, put("/api/v1/users/me/pin"), "{\"newPin\": \"%s\"}".formatted(PIN));
        send(204, accessToken, put("/api/v1/users/me/pin"), changePin(PIN, NEW_PIN));
        send(403, accessToken, put("/api/v1/users/me/pin"), changePin(WRONG_PIN, PIN));
        send(400, accessToken, put("/api/v1/users/me/pin"), changePin(NEW_PIN, TOO_LONG_PIN));

        jdbcTemplate.update(
                "UPDATE wallets SET balance = 100000 WHERE user_id = (SELECT id FROM users WHERE email = ?)", email);
        send(201, accessToken, transfer(), transfer(friendPhone, NEW_PIN));
        send(403, accessToken, transfer(), transfer(friendPhone, WRONG_PIN));
        send(400, accessToken, transfer(), transfer(friendPhone, TOO_LONG_PIN));
        send(401, accessToken + "x", transfer(), transfer(friendPhone, NEW_PIN));

        // Reuse of an old token: a warning in the log, and the end of all sessions.
        send(401, null, post("/api/v1/auth/refresh"), refresh(firstRefreshToken));

        String log = output.getAll();
        // Otherwise the test would also pass if nothing was logged.
        assertThat(log).contains("LoginRequest[", "TransferRequest[", "Revoked refresh token reused");
        assertThat(log)
                .doesNotContain(PASSWORD, WRONG_PASSWORD, TOO_SHORT_PASSWORD)
                .doesNotContain(PIN, NEW_PIN, WRONG_PIN, TOO_LONG_PIN)
                .doesNotContain(JsonPath.<String>read(login, "$.accessToken"), accessToken)
                .doesNotContain(firstRefreshToken, JsonPath.<String>read(refreshed, "$.refreshToken"));
        assertThat(log).doesNotContain(hashes(email));
    }

    @Test
    void signingKeyIsMasked() {
        assertThat(jwtProperties.toString()).contains("accessTokenTtl=PT15M").doesNotContain(jwtProperties.secret());
    }

    private List<String> hashes(String email) {
        List<String> hashes = jdbcTemplate.queryForList("""
                SELECT unnest(ARRAY[u.password_hash, u.pin_hash]) FROM users u WHERE u.email = ?
                UNION ALL
                SELECT r.token_hash FROM refresh_tokens r JOIN users u ON u.id = r.user_id WHERE u.email = ?
                """, String.class, email, email);
        assertThat(hashes).hasSize(4).doesNotContainNull();
        return hashes;
    }

    private String send(int expectedStatus, String token, MockHttpServletRequestBuilder request, String body)
            throws Exception {
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        var response = mockMvc.perform(
                        request.contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(body).isEqualTo(expectedStatus);
        return response.getContentAsString();
    }

    private static MockHttpServletRequestBuilder transfer() {
        return post("/api/v1/transfers").header("Idempotency-Key", UUID.randomUUID());
    }

    private static String registration(String email, String phone, String password) {
        return """
                {"email": "%s", "phone": "%s", "fullName": "Pham Khoa", "password": "%s"}
                """.formatted(email, phone, password);
    }

    private static String login(String email, String password) {
        return "{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password);
    }

    private static String refresh(String refreshToken) {
        return "{\"refreshToken\": \"%s\"}".formatted(refreshToken);
    }

    private static String changePin(String currentPin, String newPin) {
        return "{\"currentPin\": \"%s\", \"newPin\": \"%s\"}".formatted(currentPin, newPin);
    }

    private static String transfer(String toPhone, String pin) {
        return "{\"toPhone\": \"%s\", \"amount\": 1000, \"pin\": \"%s\"}".formatted(toPhone, pin);
    }
}
