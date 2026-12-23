package com.khoaphamlee.wallet.history.application;

import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transfer.application.Recipient;

/**
 * A transaction as one of its two users sees it.
 *
 * @param incoming whether this user received the money
 * @param balanceAfter this user's balance right after the transaction; null unless {@code SUCCESS}
 * @param counterparty the other user of a transfer; null for a top-up
 */
public record HistoryItem(
        TransactionSummary transaction, boolean incoming, Long balanceAfter, Recipient counterparty) {}
