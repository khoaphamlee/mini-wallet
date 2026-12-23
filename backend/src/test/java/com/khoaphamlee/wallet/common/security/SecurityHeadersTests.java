package com.khoaphamlee.wallet.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The headers that tell a browser what it must not do with a response (docs/security.md, A02). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SecurityHeadersTests {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
    }

    /** A normal answer, an error from security and an error from a controller. */
    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/api/v1/wallets/me", "/mock-gateway/pay/not-a-uuid"})
    void everyResponseHasTheSecurityHeaders(String path) throws Exception {
        MockHttpServletResponse response =
                mockMvc.perform(get(path)).andReturn().getResponse();

        assertThat(response.getHeader("Content-Security-Policy"))
                .isEqualTo("default-src 'none'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("same-origin");
        // Balances and tokens must not stay in the cache of a browser or proxy.
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
    }

    /** Behind Caddy, {@code forward-headers-strategy: native} makes the request count as HTTPS. */
    @Test
    void browserIsToldToStayOnHttps() throws Exception {
        String path = "/mock-gateway/pay/" + UUID.randomUUID();

        assertThat(mockMvc.perform(get(path).secure(true))
                        .andReturn()
                        .getResponse()
                        .getHeader("Strict-Transport-Security"))
                .contains("max-age=31536000");
        assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getHeader("Strict-Transport-Security"))
                .isNull();
    }
}
