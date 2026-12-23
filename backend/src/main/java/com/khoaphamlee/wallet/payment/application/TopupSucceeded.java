package com.khoaphamlee.wallet.payment.application;

import java.time.Instant;
import java.util.UUID;

/** Event: a customer's wallet was topped up. Saved as JSON, so other code reads these field names. */
public record TopupSucceeded(UUID transactionId, String referenceCode, UUID userId, long amount, Instant occurredAt) {

    public static final String TYPE = "TopupSucceeded";
}
