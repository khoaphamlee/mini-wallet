package com.khoaphamlee.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;

/** NFR-8: what Prometheus reads in production, and that nobody else can read it. */
@ProductionTest
class PrometheusEndpointTests {

    @LocalServerPort
    private int port;

    @LocalManagementPort
    private int managementPort;

    @Test
    void metricsAreOnlyOnTheManagementPort() throws Exception {
        assertThat(get(managementPort, "/actuator/prometheus").statusCode()).isEqualTo(200);
        assertThat(get(port, "/actuator/prometheus").statusCode()).isEqualTo(404);
        assertThat(get(managementPort, "/actuator/env").statusCode()).isEqualTo(401);
    }

    /** Every name that a dashboard or an alert uses. The counters exist before the first event. */
    @Test
    void metricsHaveTheDocumentedNames() throws Exception {
        assertThat(get(port, "/api/v1/wallets/me").statusCode()).isEqualTo(401);

        assertThat(get(managementPort, "/actuator/prometheus").body())
                .contains(
                        "wallet_transfers_total{result=\"SUCCESS\"} ",
                        "wallet_transfer_amount_sum ",
                        "wallet_topups_total{result=\"SUCCESS\"} ",
                        "wallet_topups_total{result=\"PAYMENT_EXPIRED\"} ",
                        "wallet_audit_events_total{action=\"LOGIN_FAILED\"} ",
                        "wallet_audit_events_total{action=\"PIN_LOCKED\"} ",
                        "wallet_audit_events_total{action=\"REFRESH_TOKEN_REUSED\"} ",
                        "wallet_reconciliation_mismatches ",
                        "wallet_outbox_events{status=\"NEW\"} ",
                        "wallet_outbox_events{status=\"FAILED\"} ",
                        "wallet_outbox_oldest_waiting_seconds ",
                        "wallet_emails_total{result=\"FAILED\"} ",
                        "http_server_requests_seconds_bucket{",
                        "le=\"0.3\"");
    }

    /** Metrics are kept for a long time and seen by more people than the database. */
    @Test
    void metricsHaveNoIds() throws Exception {
        String unknownId = "00000000-0000-0000-0000-000000000001";
        assertThat(get(port, "/mock-gateway/pay/" + unknownId).statusCode()).isEqualTo(404);

        assertThat(get(managementPort, "/actuator/prometheus").body())
                .contains("uri=\"/mock-gateway/pay/{orderId}\"")
                .doesNotContain(unknownId);
    }

    @Test
    void deploymentCanAskWhetherTheApplicationIsReady() throws Exception {
        assertThat(get(managementPort, "/actuator/health/readiness").statusCode())
                .isEqualTo(200);
    }

    private static HttpResponse<String> get(int port, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
