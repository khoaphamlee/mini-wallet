package com.khoaphamlee.wallet.transfer.application;

import java.util.UUID;

/**
 * One transfer request.
 *
 * @param toPhone in any format that registration accepts
 * @param note may be null
 */
public record TransferCommand(
        UUID senderId, UUID idempotencyKey, String toPhone, long amount, String note, String pin) {

    /** Records print every field by default; never let a PIN end up in a log. */
    @Override
    public String toString() {
        return "TransferCommand[senderId=" + senderId + ", idempotencyKey=" + idempotencyKey + ", amount=" + amount
                + ", pin=***]";
    }
}
