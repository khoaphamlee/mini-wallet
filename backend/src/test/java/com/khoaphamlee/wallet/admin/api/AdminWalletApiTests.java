package com.khoaphamlee.wallet.admin.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.audit.infra.AuditLogRepository;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** US-11 through the HTTP API. What happens during a transfer is in {@code TransferConcurrencyTests}. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AdminWalletApiTests {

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

    @MockitoSpyBean
    private AuditLogRepository auditLogs;

    private MockMvc mockMvc;
    private User admin;
    private User owner;
    private User other;
    private UUID walletId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        admin = register();
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.getId());
        owner = register();
        other = register();
        walletId = walletIdOf(owner);
        jdbcTemplate.update(
                "UPDATE wallets SET balance = 100000 WHERE user_id IN (?, ?)", owner.getId(), other.getId());
    }

    @Test
    void adminSeesAWalletWithItsOwner() throws Exception {
        getWallet(admin, "ADMIN", walletId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$.id").value(walletId.toString()))
                .andExpect(jsonPath("$.userId").value(owner.getId().toString()))
                .andExpect(jsonPath("$.ownerEmail").value(owner.getEmail()))
                .andExpect(jsonPath("$.ownerPhone").value(owner.getPhone()))
                .andExpect(jsonPath("$.balance").value(100_000))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());
    }

    /** BR-08: no money in or out, but the owner still sees everything. Unlocking makes it work again. */
    @Test
    void lockedWalletCannotSendOrReceiveUntilItIsUnlocked() throws Exception {
        pinService.change(owner.getId(), null, PIN);
        pinService.change(other.getId(), null, PIN);

        changeStatus("LOCKED", "Reported as stolen")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"))
                .andExpect(jsonPath("$.ownerEmail").value(owner.getEmail()));

        transfer(owner, other)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WALLET_LOCKED"));
        transfer(other, owner)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WALLET_LOCKED"));
        mockMvc.perform(get("/api/v1/wallets/me").header("Authorization", bearer(owner, "CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"))
                .andExpect(jsonPath("$.balance").value(100_000));
        mockMvc.perform(get("/api/v1/transactions").header("Authorization", bearer(owner, "CUSTOMER")))
                .andExpect(status().isOk());

        changeStatus("ACTIVE", "Owner called back").andExpect(status().isOk());
        transfer(owner, other).andExpect(status().isCreated());
    }

    @Test
    void everyChangeIsLoggedWithAdminWalletAndReason() throws Exception {
        changeStatus("LOCKED", "  Bị báo mất điện thoại 😀 ").andExpect(status().isOk());
        changeStatus("ACTIVE", "Đã xác minh").andExpect(status().isOk());

        assertThat(logEntries())
                .containsExactly(
                        "WALLET_LOCKED|" + admin.getId() + "|WALLET|Bị báo mất điện thoại 😀",
                        "WALLET_UNLOCKED|" + admin.getId() + "|WALLET|Đã xác minh");
    }

    /** Otherwise the log would say that the second admin locked it. */
    @Test
    void sameStatusAgainChangesAndLogsNothing() throws Exception {
        changeStatus("LOCKED", "First").andExpect(status().isOk());
        String updatedAt = updatedAt();

        changeStatus("LOCKED", "Second")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"));

        assertThat(logEntries()).hasSize(1);
        assertThat(updatedAt()).isEqualTo(updatedAt);
    }

    @Test
    void responseHasTheNewUpdateTime() throws Exception {
        String before = updatedAt();

        String response =
                changeStatus("LOCKED", "Reason").andReturn().getResponse().getContentAsString();

        assertThat(updatedAt()).isNotEqualTo(before);
        // Without the last digits, because PostgreSQL rounds to microseconds.
        assertThat(response).contains(updatedAt().substring(0, 22));
    }

    /** Saved together or not at all: a wallet must not be locked without a trace. */
    @Test
    void walletIsNotLockedIfItCannotBeLogged() throws Exception {
        doThrow(new IllegalStateException("audit log is broken"))
                .when(auditLogs)
                .save(any());

        changeStatus("LOCKED", "Reason").andExpect(status().isInternalServerError());

        assertThat(statusOf(walletId)).isEqualTo("ACTIVE");
    }

    /** Not even the owner of the wallet. */
    @Test
    void customerGetsAccessDenied() throws Exception {
        getWallet(owner, "CUSTOMER", walletId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        changeStatus(owner, "CUSTOMER", walletId, "{\"status\": \"LOCKED\", \"reason\": \"x\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        assertThat(statusOf(walletId)).isEqualTo("ACTIVE");
    }

    /** A system wallet has no owner, and locking it would make no sense. */
    @Test
    void unknownAndSystemWalletsAreNotFound() throws Exception {
        UUID system = jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE code = 'SYSTEM_TOPUP'", UUID.class);
        for (UUID id : List.of(UUID.randomUUID(), system)) {
            getWallet(admin, "ADMIN", id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
            changeStatus(admin, "ADMIN", id, "{\"status\": \"LOCKED\", \"reason\": \"x\"}")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        }

        assertThat(statusOf(system)).isEqualTo("ACTIVE");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"reason\": \"x\"}",
                "{\"status\": \"LOCKED\"}",
                "{\"status\": \"LOCKED\", \"reason\": \"  \"}",
                "{\"status\": \"LOCKED\", \"reason\": \"a\\u0000b\"}",
                "{\"status\": \"DELETED\", \"reason\": \"x\"}",
                "{\"status\": 1, \"reason\": \"x\"}",
            })
    void invalidBodyIsAValidationError(String body) throws Exception {
        changeStatus(admin, "ADMIN", walletId, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(statusOf(walletId)).isEqualTo("ACTIVE");
    }

    @Test
    void reasonCanHave200CharactersButNot201() throws Exception {
        changeStatus("LOCKED", "ă".repeat(201)).andExpect(status().isBadRequest());
        changeStatus("LOCKED", "ă".repeat(200)).andExpect(status().isOk());
    }

    /** Half of an emoji is not valid Unicode, but it must not cause an error of the server. */
    @Test
    void brokenEmojiInTheReasonDoesNotFail() throws Exception {
        changeStatus("LOCKED", "broken \\ud83d emoji").andExpect(status().isOk());
    }

    private ResultActions getWallet(User user, String role, UUID id) throws Exception {
        return mockMvc.perform(get("/api/v1/admin/wallets/{id}", id).header("Authorization", bearer(user, role)));
    }

    private ResultActions changeStatus(String status, String reason) throws Exception {
        return changeStatus(admin, "ADMIN", walletId, """
                {"status": "%s", "reason": "%s"}
                """.formatted(status, reason));
    }

    private ResultActions changeStatus(User user, String role, UUID id, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/admin/wallets/{id}/status", id)
                .header("Authorization", bearer(user, role))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions transfer(User from, User to) throws Exception {
        return mockMvc.perform(post("/api/v1/transfers")
                .header("Authorization", bearer(from, "CUSTOMER"))
                .header("Idempotency-Key", UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"toPhone": "%s", "amount": 1000, "pin": "%s"}
                        """.formatted(to.getPhone(), PIN)));
    }

    private String bearer(User user, String role) {
        return "Bearer " + jwtService.createAccessToken(user.getId(), role);
    }

    private User register() {
        return registrationService.register(randomEmail(), randomPhone(), "Pham Khoa", "Password1");
    }

    private UUID walletIdOf(User user) {
        return jdbcTemplate.queryForObject("SELECT id FROM wallets WHERE user_id = ?", UUID.class, user.getId());
    }

    private String statusOf(UUID id) {
        return jdbcTemplate.queryForObject("SELECT status FROM wallets WHERE id = ?", String.class, id);
    }

    private String updatedAt() {
        return jdbcTemplate.queryForObject(
                "SELECT to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US') FROM wallets WHERE id = ?",
                String.class,
                walletId);
    }

    private List<String> logEntries() {
        return jdbcTemplate.queryForList("""
                SELECT concat_ws('|', action, actor_id, target_type, metadata ->> 'reason')
                FROM audit_logs WHERE target_id = ? ORDER BY id
                """, String.class, walletId.toString());
    }
}
