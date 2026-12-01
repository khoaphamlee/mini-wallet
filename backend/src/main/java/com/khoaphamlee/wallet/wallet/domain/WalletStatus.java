package com.khoaphamlee.wallet.wallet.domain;

/** A {@code LOCKED} wallet cannot send or receive money, but its owner can still see it (BR-08). */
public enum WalletStatus {
    ACTIVE,
    LOCKED
}
