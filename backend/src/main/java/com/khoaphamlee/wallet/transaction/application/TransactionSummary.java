package com.khoaphamlee.wallet.transaction.application;

import com.khoaphamlee.wallet.transaction.domain.FailureReason;
import com.khoaphamlee.wallet.transaction.domain.Transaction;
import com.khoaphamlee.wallet.transaction.domain.TransactionStatus;
import com.khoaphamlee.wallet.transaction.domain.TransactionType;
import java.time.Instant;
import java.util.UUID;

/**
 * Read-only view of a transaction, so other modules do not depend on the {@link Transaction} entity.
 *
 * @param note null unless the sender of a transfer wrote one
 * @param failureReason null unless {@code FAILED}
 * @param completedAt null while {@code PENDING}
 */
public record TransactionSummary(
        UUID id,
        String referenceCode,
        TransactionType type,
        TransactionStatus status,
        long amount,
        UUID fromWalletId,
        UUID toWalletId,
        String note,
        FailureReason failureReason,
        Instant createdAt,
        Instant completedAt) {

    static TransactionSummary from(Transaction transaction) {
        return new TransactionSummary(
                transaction.getId(),
                transaction.getReferenceCode(),
                transaction.getType(),
                transaction.getStatus(),
                transaction.getAmount(),
                transaction.getFromWalletId(),
                transaction.getToWalletId(),
                transaction.getNote(),
                transaction.getFailureReason(),
                transaction.getCreatedAt(),
                transaction.getCompletedAt());
    }
}
