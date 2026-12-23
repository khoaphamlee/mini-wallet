package com.khoaphamlee.wallet.payment.mock;

import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;

/**
 * Mock gateway settings, read from {@code app.payment.mock-gateway.*}.
 *
 * @param baseUrl where the browser reaches this application, without a trailing slash; used for the
 *     payment page
 * @param callbackBaseUrl where the gateway itself reaches it; optional, by default the same address
 * @param secret shared key that signs callbacks; must be at least 32 bytes
 */
@Profile({"local", "demo"})
@ConfigurationProperties(prefix = "app.payment.mock-gateway")
public record MockGatewayProperties(String baseUrl, String callbackBaseUrl, String secret) {

    private static final int MIN_SECRET_BYTES = 32;

    /** Fails at startup instead of later, when the first callback is signed with a weak key. */
    public MockGatewayProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("app.payment.mock-gateway.base-url is required");
        }
        if (callbackBaseUrl == null || callbackBaseUrl.isBlank()) {
            callbackBaseUrl = baseUrl;
        }
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "app.payment.mock-gateway.secret must be at least " + MIN_SECRET_BYTES + " bytes");
        }
    }

    /** Records print every field by default; never let the secret end up in a log. */
    @Override
    public String toString() {
        return "MockGatewayProperties[baseUrl=" + baseUrl + ", callbackBaseUrl=" + callbackBaseUrl + ", secret=***]";
    }
}
