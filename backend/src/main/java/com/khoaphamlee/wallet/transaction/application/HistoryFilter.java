package com.khoaphamlee.wallet.transaction.application;

import com.khoaphamlee.wallet.transaction.domain.TransactionStatus;
import com.khoaphamlee.wallet.transaction.domain.TransactionType;
import java.time.Instant;

/**
 * Which transactions to list.
 *
 * @param type null for every type
 * @param status null for every status
 * @param from the first moment that is included
 * @param until the first moment that is no longer included
 */
public record HistoryFilter(TransactionType type, TransactionStatus status, Instant from, Instant until) {}
