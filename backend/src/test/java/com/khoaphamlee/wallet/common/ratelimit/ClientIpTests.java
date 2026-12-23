package com.khoaphamlee.wallet.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Which IP address the login limit is counted for. Needs a real Tomcat, because Tomcat reads
 * {@code X-Forwarded-For}. The test itself connects from 127.0.0.1.
 */
class ClientIpTests {

    /** With application-prod.yaml, as on the demo server. The database and Redis settings are replaced by the containers. */
    @Nested
    @SpringBootTest(
            webEnvironment = WebEnvironment.RANDOM_PORT,
            properties = {
                "app.rate-limit.enabled=true",
                "DB_URL=unused",
                "DB_USERNAME=unused",
                "DB_PASSWORD=unused",
                "REDIS_HOST=unused",
                "RABBITMQ_HOST=unused",
                "RABBITMQ_USERNAME=unused",
                "RABBITMQ_PASSWORD=unused",
                "MAIL_HOST=unused",
                "MAIL_USERNAME=unused",
                "MAIL_PASSWORD=unused",
                "MAIL_FROM=unused",
                "JWT_SECRET=test-secret-that-is-only-used-in-this-test",
                "CORS_ALLOWED_ORIGINS=https://wallet.example.com",
                "MOCK_GATEWAY_BASE_URL=https://wallet.example.com",
                "MOCK_GATEWAY_SECRET=test-secret-that-is-only-used-in-this-test"
            })
    @ActiveProfiles({"prod", "demo"})
    @Import(TestcontainersConfiguration.class)
    class Production {

        @LocalServerPort
        private int port;

        /** 127.0.0.1 is a private address, so the test looks like the reverse proxy. */
        @Test
        void usesTheAddressAddedByTheProxy() throws Exception {
            for (int i = 0; i < 5; i++) {
                // The client made up the first address. The proxy added the last one.
                assertThat(login(port, "198.51.100." + i + ", 203.0.113.7")).isEqualTo(401);
            }

            assertThat(login(port, "198.51.100.99, 203.0.113.7")).isEqualTo(429);
            assertThat(login(port, "203.0.113.8")).isEqualTo(401);
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "app.rate-limit.enabled=true")
    @Import(TestcontainersConfiguration.class)
    class WithoutProxy {

        @LocalServerPort
        private int port;

        @Test
        void ignoresTheHeader() throws Exception {
            for (int i = 0; i < 5; i++) {
                assertThat(login(port, "203.0.113." + i)).isEqualTo(401);
            }

            assertThat(login(port, "203.0.113.99")).isEqualTo(429);
        }
    }

    private static int login(int port, String forwardedFor) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"email": "nobody@example.com", "password": "Password1"}
                        """))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }
}
