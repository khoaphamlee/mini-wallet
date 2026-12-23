package com.khoaphamlee.wallet.transfer.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/transfers}.
 *
 * @param amount whole dong. {@code Long}, not {@code long}, so a missing amount is a validation error
 *     instead of 0. The range is checked in the service, because it returns 422 and not 400.
 * @param note optional. Control characters are refused: PostgreSQL cannot store {@code \0}, and a note
 *     is a single line.
 */
public record TransferRequest(
        @NotBlank String toPhone,

        @NotNull Long amount,

        @Size(max = 100) @Pattern(regexp = "\\P{Cntrl}*", message = "must not contain control characters")
        String note,

        @NotNull @Pattern(regexp = "[0-9]{6}", message = "must be exactly 6 digits")
        String pin) {

    /** Records print every field by default; never let a PIN end up in a log. */
    @Override
    public String toString() {
        return "TransferRequest[toPhone=" + toPhone + ", amount=" + amount + ", note=" + note + ", pin=***]";
    }
}
