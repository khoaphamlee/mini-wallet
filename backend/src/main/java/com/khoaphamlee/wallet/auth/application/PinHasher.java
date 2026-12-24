package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.auth.infra.PinProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Hashes PINs with a secret key that is not in the database (ADR 0010).
 *
 * <p>There are only 1,000,000 PINs. BCrypt alone would not protect them from somebody who has copied the
 * database: trying all of them takes about a day. Without the key, no guess can be checked at all.
 *
 * <p>A stored hash is {@code <key id>:<BCrypt hash>}. The hash belongs to one user: copied to another
 * user, it does not match. Hashes from before the key are plain BCrypt and are replaced when the user
 * enters the correct PIN the next time.
 */
@Component
class PinHasher {

    private static final String ALGORITHM = "HmacSHA256";

    /** The key does the protection, so BCrypt can be 4 times faster than with the default of 10 (NFR-3). */
    private static final int BCRYPT_COST = 8;

    private static final String BCRYPT_START = "$2";

    private final PasswordEncoder bcrypt = new BCryptPasswordEncoder(BCRYPT_COST);
    private final SecretKeySpec key;
    private final String keyPrefix;

    PinHasher(PinProperties properties) {
        this.key = new SecretKeySpec(properties.key().getBytes(StandardCharsets.UTF_8), ALGORITHM);
        this.keyPrefix = HexFormat.of().formatHex(hmac("key id"), 0, 4) + ":";
    }

    String hash(UUID userId, String pin) {
        return keyPrefix + bcrypt.encode(withKey(userId, pin));
    }

    /**
     * @throws IllegalStateException if the hash was made with another key. Every PIN would look wrong then,
     *     and after five attempts all users would be locked, so this must not count as a wrong PIN
     */
    boolean matches(UUID userId, String pin, String storedHash) {
        if (isWithoutKey(storedHash)) {
            return bcrypt.matches(pin, storedHash);
        }
        if (!storedHash.startsWith(keyPrefix)) {
            throw new IllegalStateException("The PIN of user " + userId + " was hashed with another app.pin.key");
        }
        return bcrypt.matches(withKey(userId, pin), storedHash.substring(keyPrefix.length()));
    }

    boolean isWithoutKey(String storedHash) {
        return storedHash.startsWith(BCRYPT_START);
    }

    /** Base64, because BCrypt stops at a zero byte. The 44 characters are below its limit of 72 bytes. */
    private String withKey(UUID userId, String pin) {
        return Base64.getEncoder().encodeToString(hmac("pin:" + userId + ":" + pin));
    }

    private byte[] hmac(String text) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is always available in the JDK", ex);
        }
    }
}
