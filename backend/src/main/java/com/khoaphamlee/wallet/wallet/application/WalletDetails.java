package com.khoaphamlee.wallet.wallet.application;

import com.khoaphamlee.wallet.wallet.domain.Wallet;
import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import java.time.Instant;
import java.util.UUID;

/** A customer wallet for other modules, which must not use the {@link Wallet} entity. */
public record WalletDetails(
        UUID id, UUID userId, long balance, WalletStatus status, Instant createdAt, Instant updatedAt) {

    static WalletDetails from(Wallet wallet) {
        return new WalletDetails(
                wallet.getId(),
                wallet.getUserId(),
                wallet.getBalance(),
                wallet.getStatus(),
                wallet.getCreatedAt(),
                wallet.getUpdatedAt());
    }
}
