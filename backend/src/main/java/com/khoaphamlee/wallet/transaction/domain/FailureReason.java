package com.khoaphamlee.wallet.transaction.domain;

/** Why a transaction is {@code FAILED}. Clients see these names, so never rename one. */
public enum FailureReason {
    /** The gateway reported that the payment failed. */
    PAYMENT_FAILED,

    /** The order was not paid in time (BR-09). */
    PAYMENT_EXPIRED,

    /** The user paid, but the wallet was locked in the meantime (BR-08). Needs a manual refund. */
    WALLET_LOCKED
}
