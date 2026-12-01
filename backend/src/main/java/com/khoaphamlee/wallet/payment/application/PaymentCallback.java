package com.khoaphamlee.wallet.payment.application;

import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import java.util.UUID;

/**
 * A payment result from a gateway, in a form that does not depend on the gateway. Create it only
 * <strong>after</strong> checking the gateway's signature.
 *
 * @param providerRef the gateway's own id for the payment
 * @param rawJson the callback as JSON, kept for investigations
 */
public record PaymentCallback(UUID orderId, String providerRef, long amount, PaymentResult result, String rawJson) {}
