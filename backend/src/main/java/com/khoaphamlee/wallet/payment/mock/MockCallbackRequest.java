package com.khoaphamlee.wallet.payment.mock;

import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** {@code PaymentCallbackRequest} in {@code docs/openapi.yaml}. */
record MockCallbackRequest(
        @NotNull UUID orderId,
        @NotBlank @Size(max = 64) String providerRef,
        @NotNull Long amount,
        @NotNull PaymentResult status,
        @NotBlank String signature) {

    /** Records print every field by default; never let the signature end up in a log. */
    @Override
    public String toString() {
        return "MockCallbackRequest[orderId=" + orderId + ", providerRef=" + providerRef + ", amount=" + amount
                + ", status=" + status + ", signature=***]";
    }
}
