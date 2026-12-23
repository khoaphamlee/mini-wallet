package com.khoaphamlee.wallet.audit.domain;

/** What happened. Stored by name, so never rename a constant that is already in the database. */
public enum AuditAction {
    LOGIN_SUCCESS,
    LOGIN_FAILED,
    /** The first PIN of a user. */
    PIN_SET,
    PIN_CHANGED,
    /** The fifth wrong PIN in a row (BR-06). Single wrong PINs are not logged. */
    PIN_LOCKED,
    WALLET_LOCKED,
    WALLET_UNLOCKED
}
