package com.khoaphamlee.wallet.admin.api;

import com.khoaphamlee.wallet.admin.application.AdminWallet;
import com.khoaphamlee.wallet.wallet.application.WalletDetails;
import java.time.Instant;
import java.util.UUID;

/** {@code AdminWalletResponse} in {@code docs/openapi.yaml}. */
public record AdminWalletResponse(
        UUID id,
        UUID userId,
        String ownerEmail,
        String ownerPhone,
        long balance,
        String status,
        Instant createdAt,
        Instant updatedAt) {

    static AdminWalletResponse from(AdminWallet adminWallet) {
        WalletDetails wallet = adminWallet.wallet();
        return new AdminWalletResponse(
                wallet.id(),
                wallet.userId(),
                adminWallet.owner().email(),
                adminWallet.owner().phone(),
                wallet.balance(),
                wallet.status().name(),
                wallet.createdAt(),
                wallet.updatedAt());
    }
}
