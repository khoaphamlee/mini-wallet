package com.khoaphamlee.wallet.payment.domain;

/** Every order starts as {@code CREATED} and ends in exactly one of the other states. */
public enum PaymentOrderStatus {
    CREATED,
    PAID,
    FAILED,
    EXPIRED
}
