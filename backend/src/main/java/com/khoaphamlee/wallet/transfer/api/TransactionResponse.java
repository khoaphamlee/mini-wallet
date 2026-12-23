package com.khoaphamlee.wallet.transfer.api;

import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transfer.application.TransferResult;
import java.time.Instant;
import java.util.UUID;

/**
 * {@code TransactionResponse} in {@code docs/openapi.yaml}.
 *
 * @param direction {@code IN} or {@code OUT}, relative to the current user
 * @param balanceAfter the current user's balance right after this transaction
 */
public record TransactionResponse(
        UUID id,
        String referenceCode,
        String type,
        String status,
        String direction,
        long amount,
        Long balanceAfter,
        Counterparty counterparty,
        String note,
        String failureReason,
        Instant createdAt,
        Instant completedAt) {

    /** The other user of a transfer. */
    public record Counterparty(String phone, String maskedName) {}

    /** For the sender of a transfer. A saved transfer is always successful, so it has no failure reason. */
    public static TransactionResponse from(TransferResult result) {
        TransactionSummary transaction = result.transaction();
        return new TransactionResponse(
                transaction.id(),
                transaction.referenceCode(),
                transaction.type().name(),
                transaction.status().name(),
                "OUT",
                transaction.amount(),
                result.balanceAfter(),
                new Counterparty(result.recipient().phone(), result.recipient().maskedName()),
                transaction.note(),
                null,
                transaction.createdAt(),
                transaction.completedAt());
    }
}
