package com.khoaphamlee.wallet.transaction.application;

import java.util.UUID;

/**
 * What another module must provide to save a transfer.
 *
 * @param note may be null
 * @param requestHash SHA-256 of the request content, 64 hex characters
 */
public record NewTransfer(
        UUID fromWalletId,
        UUID toWalletId,
        long amount,
        String note,
        UUID createdBy,
        UUID idempotencyKey,
        String requestHash) {}
