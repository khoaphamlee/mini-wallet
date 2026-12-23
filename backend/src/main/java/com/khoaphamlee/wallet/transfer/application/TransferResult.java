package com.khoaphamlee.wallet.transfer.application;

import com.khoaphamlee.wallet.transaction.application.TransactionSummary;

/**
 * A successful transfer, as the sender may see it.
 *
 * @param balanceAfter the sender's balance right after this transfer
 */
public record TransferResult(TransactionSummary transaction, long balanceAfter, Recipient recipient) {}
