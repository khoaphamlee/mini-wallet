package com.khoaphamlee.wallet.auth.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code PUT /api/v1/users/me/pin}.
 *
 * @param currentPin required only when the user already has a PIN; {@code @Pattern} accepts null
 */
public record SetPinRequest(
        @Pattern(regexp = SetPinRequest.PIN_PATTERN, message = "must be exactly 6 digits")
        String currentPin,

        @NotNull @Pattern(regexp = SetPinRequest.PIN_PATTERN, message = "must be exactly 6 digits")
        String newPin) {

    static final String PIN_PATTERN = "[0-9]{6}";

    /** Records print every field by default; never let a PIN end up in a log. */
    @Override
    public String toString() {
        return "SetPinRequest[currentPin=***, newPin=***]";
    }
}
