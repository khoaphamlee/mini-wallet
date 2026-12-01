package com.khoaphamlee.wallet.wallet.api;

import com.khoaphamlee.wallet.wallet.domain.Wallet;
import java.time.Instant;
import java.util.UUID;

/** The owner's view of a wallet, as defined by {@code WalletResponse} in {@code docs/openapi.yaml}. */
public record WalletResponse(UUID id, long balance, String currency, String status, Instant updatedAt) {

    public static WalletResponse from(Wallet wallet) {
        return new WalletResponse(
                wallet.getId(),
                wallet.getBalance(),
                wallet.getCurrency(),
                wallet.getStatus().name(),
                wallet.getUpdatedAt());
    }
}
