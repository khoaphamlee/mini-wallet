package com.khoaphamlee.wallet.transfer.api;

import com.khoaphamlee.wallet.transfer.application.Recipient;

/** {@code RecipientResponse} in {@code docs/openapi.yaml}. Never contains the full name or an id. */
public record RecipientResponse(String phone, String maskedName) {

    public static RecipientResponse from(Recipient recipient) {
        return new RecipientResponse(recipient.phone(), recipient.maskedName());
    }
}
