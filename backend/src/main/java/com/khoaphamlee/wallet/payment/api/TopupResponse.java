package com.khoaphamlee.wallet.payment.api;

import com.khoaphamlee.wallet.payment.application.TopupResult;
import java.time.Instant;
import java.util.UUID;

/** A created top-up order, as defined by {@code TopupResponse} in {@code docs/openapi.yaml}. */
public record TopupResponse(
        UUID transactionId, String referenceCode, String status, long amount, String paymentUrl, Instant expiresAt) {

    public static TopupResponse from(TopupResult result) {
        return new TopupResponse(
                result.transaction().id(),
                result.transaction().referenceCode(),
                result.transaction().status().name(),
                result.transaction().amount(),
                result.order().getPaymentUrl(),
                result.order().getExpiresAt());
    }
}
