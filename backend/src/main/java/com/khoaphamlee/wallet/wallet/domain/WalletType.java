package com.khoaphamlee.wallet.wallet.domain;

/** {@code USER} wallets belong to a user; {@code SYSTEM} wallets have a code and no owner (ADR 0005). */
public enum WalletType {
    USER,
    SYSTEM
}
