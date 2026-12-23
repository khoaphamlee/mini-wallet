package com.khoaphamlee.wallet.outbox.domain;

public enum OutboxStatus {
    /** Waiting to be published. */
    NEW,
    SENT,
    /** Given up after too many attempts. A person must look at it. */
    FAILED
}
