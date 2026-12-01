package com.khoaphamlee.wallet.common.idempotency;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.util.UUID;

/** Reads the {@code Idempotency-Key} header, required on endpoints that create transactions (BR-10). */
public final class IdempotencyKey {

    public static final String HEADER = "Idempotency-Key";

    private IdempotencyKey() {}

    /**
     * @param headerValue the raw header, or {@code null} when the client did not send it
     * @throws BusinessException {@code IDEMPOTENCY_KEY_REQUIRED} if it is missing or not a UUID
     */
    public static UUID parse(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        try {
            UUID key = UUID.fromString(headerValue);
            // UUID.fromString also accepts short forms such as "1-1-1-1-1"; only take the full form.
            if (key.toString().equalsIgnoreCase(headerValue)) {
                return key;
            }
        } catch (IllegalArgumentException ex) {
            // Not a UUID: same error as below.
        }
        throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED, "Idempotency-Key must be a UUID");
    }
}
