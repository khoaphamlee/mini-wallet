package com.khoaphamlee.wallet.payment.application;

import com.khoaphamlee.wallet.payment.domain.PaymentProvider;
import java.time.Instant;
import java.util.UUID;

/**
 * A payment gateway, seen from our side. The mock gateway implements it now; a real one such as VNPay
 * or MoMo can replace it without changing {@link TopupService}.
 */
public interface PaymentGateway {

    PaymentProvider provider();

    /**
     * Returns the page where the user pays this order. A real gateway may need a network call here, so
     * never call this method inside a database transaction.
     *
     * @return a URL of at most 500 characters
     */
    String createPaymentUrl(UUID orderId, long amount, Instant expiresAt);
}
