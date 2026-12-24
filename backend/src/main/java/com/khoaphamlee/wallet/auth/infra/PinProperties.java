package com.khoaphamlee.wallet.auth.infra;

import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for PIN hashes, read from {@code app.pin.*} (ADR 0010).
 *
 * @param key secret key that is part of every PIN hash; must be at least 32 bytes. If it is lost or
 *     changed, no PIN works any more and every user needs a new one
 */
@ConfigurationProperties(prefix = "app.pin")
public record PinProperties(String key) {

    private static final int MIN_KEY_BYTES = 32;

    /** Fails at startup instead of later, when the first PIN is hashed with a weak key. */
    public PinProperties {
        if (key == null || key.getBytes(StandardCharsets.UTF_8).length < MIN_KEY_BYTES) {
            throw new IllegalStateException("app.pin.key must be at least " + MIN_KEY_BYTES + " bytes");
        }
    }

    /** Records print every field by default; never let the key end up in a log. */
    @Override
    public String toString() {
        return "PinProperties[key=***]";
    }
}
