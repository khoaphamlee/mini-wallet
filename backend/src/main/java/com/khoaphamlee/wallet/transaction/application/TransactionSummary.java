package com.khoaphamlee.wallet.transaction.application;

import com.khoaphamlee.wallet.transaction.domain.Transaction;
import com.khoaphamlee.wallet.transaction.domain.TransactionStatus;
import java.util.UUID;

/** Read-only view of a transaction, so other modules do not depend on the {@link Transaction} entity. */
public record TransactionSummary(UUID id, String referenceCode, TransactionStatus status, long amount) {

    static TransactionSummary from(Transaction transaction) {
        return new TransactionSummary(
                transaction.getId(), transaction.getReferenceCode(), transaction.getStatus(), transaction.getAmount());
    }
}
