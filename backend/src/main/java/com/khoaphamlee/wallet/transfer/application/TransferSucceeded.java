package com.khoaphamlee.wallet.transfer.application;

import java.time.Instant;
import java.util.UUID;

/**
 * Event: money moved from one customer to another. Saved as JSON, so other code reads these field names.
 *
 * @param note null unless the sender wrote one
 */
public record TransferSucceeded(
        UUID transactionId,
        String referenceCode,
        UUID fromUserId,
        UUID toUserId,
        long amount,
        String note,
        Instant occurredAt) {

    public static final String TYPE = "TransferSucceeded";
}
