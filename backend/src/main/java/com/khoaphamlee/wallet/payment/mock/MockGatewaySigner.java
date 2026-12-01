package com.khoaphamlee.wallet.payment.mock;

import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Signs mock gateway callbacks, and checks the signature with the same secret when one arrives.
 *
 * <p>HMAC instead of a plain hash: anyone can compute SHA-256 of a callback they made up, but only
 * someone who knows the secret can compute its HMAC.
 */
@Component
@Profile({"local", "demo"})
public class MockGatewaySigner {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    public MockGatewaySigner(MockGatewayProperties properties) {
        this.key = new SecretKeySpec(properties.secret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /** {@code hex(HMAC-SHA256(secret, orderId|providerRef|amount|status))}, in lowercase. */
    public String sign(UUID orderId, String providerRef, long amount, PaymentResult status) {
        String message = orderId + "|" + providerRef + "|" + amount + "|" + status;
        try {
            // Mac is not thread-safe, so create a new one for each call.
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is always available in the JDK", ex);
        }
    }

    /**
     * Compares in constant time. {@code String.equals} stops at the first different character, so its
     * response time could help an attacker guess a valid signature one character at a time.
     */
    public boolean isValid(String signature, UUID orderId, String providerRef, long amount, PaymentResult status) {
        byte[] expected = sign(orderId, providerRef, amount, status).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
    }
}
