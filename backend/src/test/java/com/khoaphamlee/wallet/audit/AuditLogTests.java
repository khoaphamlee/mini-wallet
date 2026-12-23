package com.khoaphamlee.wallet.audit;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.PostgresConfiguration.DatabaseOwner;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.audit.application.AuditLogCleanupJob;
import com.khoaphamlee.wallet.audit.application.AuditService;
import com.khoaphamlee.wallet.audit.domain.AuditAction;
import com.khoaphamlee.wallet.audit.infra.AuditLogRepository;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.web.context.WebApplicationContext;

/** Which actions are written to audit_logs (F8), through the HTTP API and a real PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AuditLogTests {

    private static final String PASSWORD = "Password1";
    private static final String PIN = "123456";
    private static final String WRONG_PIN = "654321";
    private static final String IP = "203.0.113.7";

    @Autowired
    private DatabaseOwner databaseOwner;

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

    @Autowired
    private AuditService auditService;

    @Autowired
    private AuditLogCleanupJob cleanupJob;

    @MockitoSpyBean
    private AuditLogRepository auditLogs;

    /** Unique per test, so entries without a user can be found too. */
    private final String userAgent = "Test browser " + UUID.randomUUID();

    private MockMvc mockMvc;
    private User user;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        user = registrationService.register(randomEmail(), randomPhone(), "Pham Khoa", PASSWORD);
    }

    @Test
    void successfulLoginIsLoggedWithIpBrowserAndTime() throws Exception {
        Instant before = Instant.now();
        login(user.getEmail(), PASSWORD).andExpect(status().isOk());

        assertThat(entries()).containsExactly(new Entry("LOGIN_SUCCESS", user.getId(), IP, null));
        Instant createdAt = jdbcTemplate
                .queryForObject(
                        "SELECT created_at FROM audit_logs WHERE user_agent = ?", OffsetDateTime.class, userAgent)
                .toInstant();
        assertThat(createdAt).isBetween(before.minusMillis(1), Instant.now().plusMillis(1));
    }

    @Test
    void failedLoginsAreLoggedWithTheReason() throws Exception {
        login(user.getEmail(), "Wrong-password1").andExpect(status().isUnauthorized());
        jdbcTemplate.update("UPDATE users SET status = 'DISABLED' WHERE id = ?", user.getId());
        login(user.getEmail(), PASSWORD).andExpect(status().isUnauthorized());

        assertThat(entries())
                .containsExactly(
                        new Entry("LOGIN_FAILED", user.getId(), IP, "WRONG_PASSWORD"),
                        new Entry("LOGIN_FAILED", user.getId(), IP, "USER_DISABLED"));
    }

    @Test
    void unknownEmailIsLoggedWithoutTheEmail() throws Exception {
        String email = randomEmail();
        login(email, PASSWORD).andExpect(status().isUnauthorized());

        assertThat(entries()).containsExactly(new Entry("LOGIN_FAILED", null, IP, "UNKNOWN_EMAIL"));
        assertThat(rowsAsText()).doesNotContain(email);
    }

    @Test
    void settingAndChangingThePinAreDifferentActions() throws Exception {
        setPin(null, PIN).andExpect(status().isNoContent());
        setPin(PIN, "111222").andExpect(status().isNoContent());

        assertThat(entries())
                .containsExactly(
                        new Entry("PIN_SET", user.getId(), IP, null), new Entry("PIN_CHANGED", user.getId(), IP, null));
    }

    /** The first four wrong PINs and the tries during the lock are not logged. */
    @Test
    void onlyTheWrongPinThatLocksThePinIsLogged() throws Exception {
        pinService.change(user.getId(), null, PIN);
        for (int i = 0; i < 4; i++) {
            setPin(WRONG_PIN, "111222").andExpect(status().isForbidden());
        }
        assertThat(entries()).isEmpty();

        // The fifth one through a transfer: both share one counter.
        transfer(WRONG_PIN).andExpect(status().isForbidden());
        transfer(PIN).andExpect(status().isForbidden());

        assertThat(entries()).containsExactly(new Entry("PIN_LOCKED", user.getId(), IP, null));
    }

    @Test
    void secretsAreNeverLogged() throws Exception {
        String tokens = login(user.getEmail(), PASSWORD)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString()
                .replaceAll("[{}\"]", "");
        login(user.getEmail(), "Wrong-password1");
        setPin(null, PIN);
        setPin(PIN, "111222");

        assertThat(entries()).hasSize(4);
        assertThat(rowsAsText()).doesNotContain(PASSWORD, "Wrong-password1", PIN, "111222");
        for (String part : tokens.split("[,:]")) {
            if (part.length() > 20) {
                assertThat(rowsAsText()).doesNotContain(part);
            }
        }
    }

    /** Saved together or not at all: without its entry, the PIN must not change. */
    @Test
    void pinIsNotSetIfItCannotBeLogged() throws Exception {
        doThrow(new IllegalStateException("audit log is broken"))
                .when(auditLogs)
                .save(any());

        setPin(null, PIN).andExpect(status().isInternalServerError());

        assertThat(jdbcTemplate.queryForObject("SELECT pin_hash FROM users WHERE id = ?", String.class, user.getId()))
                .isNull();
    }

    @Test
    void entryNeedsTheTransactionOfTheCaller() {
        assertThatThrownBy(() -> auditService.record(AuditAction.PIN_SET, user.getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void longBrowserNameIsCutAndDoesNotStopTheLogin() throws Exception {
        String longName = userAgent + "x".repeat(1_000);
        mockMvc.perform(withClient(post("/api/v1/auth/login"), longName)
                        .content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(user.getEmail(), PASSWORD)))
                .andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT user_agent FROM audit_logs WHERE actor_id = ?", String.class, user.getId()))
                .isEqualTo(longName.substring(0, 300));
    }

    /**
     * Spring Security refuses to read such a header. If that error rolled the transaction back, the fifth
     * wrong PIN would not be counted, and this client could guess forever.
     */
    @Test
    void unreadableBrowserNameNeitherStopsTheLoginNorThePinLock() throws Exception {
        String unreadable = "browser \u0080";
        mockMvc.perform(withClient(post("/api/v1/auth/login"), unreadable)
                        .content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(user.getEmail(), PASSWORD)))
                .andExpect(status().isOk());
        pinService.change(user.getId(), null, PIN);
        for (int i = 0; i < 5; i++) {
            setPin(unreadable, WRONG_PIN, "111222").andExpect(status().isForbidden());
        }
        setPin(unreadable, PIN, "111222").andExpect(status().isForbidden());

        assertThat(jdbcTemplate.queryForList(
                        "SELECT action FROM audit_logs WHERE actor_id = ? AND ip = ? AND user_agent IS NULL ORDER BY id",
                        String.class,
                        user.getId(),
                        IP))
                .containsExactly("LOGIN_SUCCESS", "PIN_LOCKED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPDATE audit_logs SET ip = NULL", "DELETE FROM audit_logs", "TRUNCATE audit_logs"})
    void databaseRefusesToChangeEntries(String sql) throws Exception {
        login(user.getEmail(), PASSWORD).andExpect(status().isOk());

        assertThatThrownBy(() -> databaseOwner.jdbc().execute(sql)).hasMessageContaining("audit_logs is insert-only");
    }

    /** Only the age decides. The application may not delete entries, but it may ask the database to do this. */
    @Test
    void entriesAreDeletedAfterTwelveMonths() {
        insertEntry("12 months 1 hour");
        insertEntry("11 months 28 days");

        cleanupJob.deleteExpiredEntries();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM audit_logs WHERE user_agent = ? AND created_at > now() - interval '12 months'",
                        Long.class,
                        userAgent))
                .isEqualTo(1);
        assertThat(entries()).hasSize(1);
    }

    private void insertEntry(String age) {
        jdbcTemplate.update(
                "INSERT INTO audit_logs (action, user_agent, created_at) VALUES ('LOGIN_FAILED', ?, now() - ?::interval)",
                userAgent,
                age);
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(
                withClient(post("/api/v1/auth/login"), userAgent).content("""
                {"email": "%s", "password": "%s"}
                """.formatted(email, password)));
    }

    private ResultActions setPin(String currentPin, String newPin) throws Exception {
        return setPin(userAgent, currentPin, newPin);
    }

    private ResultActions setPin(String userAgent, String currentPin, String newPin) throws Exception {
        String current = currentPin == null ? "null" : '"' + currentPin + '"';
        return mockMvc.perform(withClient(put("/api/v1/users/me/pin"), userAgent)
                .header("Authorization", bearer())
                .content("""
                        {"currentPin": %s, "newPin": "%s"}
                        """.formatted(current, newPin)));
    }

    private ResultActions transfer(String pin) throws Exception {
        User recipient = registrationService.register(randomEmail(), randomPhone(), "Recipient", PASSWORD);
        return mockMvc.perform(withClient(post("/api/v1/transfers"), userAgent)
                .header("Authorization", bearer())
                .header("Idempotency-Key", UUID.randomUUID())
                .content("""
                        {"toPhone": "%s", "amount": 1000, "pin": "%s"}
                        """.formatted(recipient.getPhone(), pin)));
    }

    private String bearer() {
        return "Bearer " + jwtService.createAccessToken(user.getId(), "CUSTOMER");
    }

    private static MockHttpServletRequestBuilder withClient(MockHttpServletRequestBuilder request, String userAgent) {
        return request.with(servletRequest -> {
                    servletRequest.setRemoteAddr(IP);
                    return servletRequest;
                })
                .header("User-Agent", userAgent)
                .contentType(MediaType.APPLICATION_JSON);
    }

    private List<Entry> entries() {
        return jdbcTemplate.query(
                "SELECT action, actor_id, ip, metadata ->> 'reason' FROM audit_logs WHERE user_agent = ? ORDER BY id",
                (row, index) ->
                        new Entry(row.getString(1), row.getObject(2, UUID.class), row.getString(3), row.getString(4)),
                userAgent);
    }

    /** Without ids and time, whose random digits could look like a PIN. */
    private String rowsAsText() {
        return jdbcTemplate.queryForObject("""
                SELECT string_agg((to_jsonb(a) - 'id' - 'actor_id' - 'created_at' - 'user_agent')::text, ' ')
                FROM audit_logs a WHERE user_agent = ?
                """, String.class, userAgent);
    }

    private record Entry(String action, UUID actorId, String ip, String reason) {}
}
