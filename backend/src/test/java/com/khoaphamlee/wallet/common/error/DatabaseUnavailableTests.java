package com.khoaphamlee.wallet.common.error;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Without a free database connection, a request fails soon and says that it can be sent again. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class DatabaseUnavailableTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private HikariDataSource dataSource;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JwtService jwtService;

    @Test
    void requestWithoutAFreeConnectionFailsSoonAndCanBeRepeated() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        User user = registrationService.register(randomEmail(), randomPhone(), "Alice", "Password1");
        String token = "Bearer " + jwtService.createAccessToken(user.getId(), "CUSTOMER");

        List<Connection> connections = new ArrayList<>();
        try {
            for (int i = 0; i < dataSource.getMaximumPoolSize(); i++) {
                connections.add(dataSource.getConnection());
            }

            long start = System.nanoTime();
            mockMvc.perform(get("/api/v1/wallets/me").header("Authorization", token))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("SERVICE_BUSY"));
            // Longer than the 3 seconds that another request may wait for a lock, and far below 30.
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isBetween(Duration.ofSeconds(4), Duration.ofSeconds(10));
        } finally {
            for (Connection connection : connections) {
                connection.close();
            }
        }

        mockMvc.perform(get("/api/v1/wallets/me").header("Authorization", token))
                .andExpect(status().isOk());
    }
}
