package com.khoaphamlee.wallet.transaction.application;

import java.util.UUID;

/**
 * What another module must provide to create a top-up transaction.
 *
 * @param requestHash SHA-256 of the request content, 64 hex characters
 */
public record NewTopup(
        UUID systemWalletId, UUID userWalletId, long amount, UUID createdBy, UUID idempotencyKey, String requestHash) {}
