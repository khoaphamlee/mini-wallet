package com.khoaphamlee.wallet.transfer.api;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * NFR-2 when Redis is down: transfers still work, and the unique constraint in PostgreSQL alone stops a
 * second one. This context has no Redis container; nothing listens on port 1.
 */
@SpringBootTest(
        properties = {"spring.data.redis.host=localhost", "spring.data.redis.port=1", "app.rate-limit.enabled=true"})
class TransferWithoutRedisTests {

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

    private MockMvc mockMvc;

    @Test
    void sameKeyStillTransfersOnlyOnce() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        User sender = registrationService.register(randomEmail(), randomPhone(), "Sender", "Password1");
        User recipient = registrationService.register(randomEmail(), randomPhone(), "Recipient", "Password1");
        pinService.change(sender.getId(), null, "123456");
        jdbcTemplate.update("UPDATE wallets SET balance = 100000 WHERE user_id = ?", sender.getId());
        UUID key = UUID.randomUUID();

        String first = transfer(sender, recipient, key, 30_000)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        // Changes the balance, so the repeated answer must come from saved data.
        transfer(sender, recipient, UUID.randomUUID(), 20_000).andExpect(status().isCreated());
        String second = transfer(sender, recipient, key, 30_000)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        transfer(sender, recipient, key, 40_000)
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(second).isEqualTo(first);
        assertThat(balance(sender)).isEqualTo(50_000);
        assertThat(balance(recipient)).isEqualTo(50_000);
    }

    /** So a deployment that asks for the readiness keeps the application running (ADR 0007). */
    @Test
    void applicationIsStillReady() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        mockMvc.perform(get("/actuator/health")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    private ResultActions transfer(User from, User to, UUID key, long amount) throws Exception {
        return mockMvc.perform(post("/api/v1/transfers")
                .header("Authorization", "Bearer " + jwtService.createAccessToken(from.getId(), "CUSTOMER"))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"toPhone": "%s", "amount": %d, "pin": "123456"}
                        """.formatted(to.getPhone(), amount)));
    }

    private long balance(User user) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallets WHERE user_id = ?", Long.class, user.getId());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PostgresOnly {

        @Bean
        @ServiceConnection
        PostgreSQLContainer postgresContainer() {
            return new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));
        }
    }
}
