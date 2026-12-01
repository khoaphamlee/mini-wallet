package com.khoaphamlee.wallet.transaction.domain;

/** Only top-ups start as {@code PENDING}. A {@code SUCCESS} transaction never changes again (BR-07). */
public enum TransactionStatus {
    PENDING,
    SUCCESS,
    FAILED
}
