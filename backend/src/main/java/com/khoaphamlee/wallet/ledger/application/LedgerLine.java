package com.khoaphamlee.wallet.ledger.application;

import java.util.UUID;

/**
 * One line that another module asks the ledger to write. Create it with {@link #forCustomer} or
 * {@link #forSystem}, which decide whether {@code balanceAfter} is filled.
 *
 * @param walletId the wallet whose money changes
 * @param amount whole dong: negative is a debit, positive is a credit
 * @param balanceAfter the wallet balance after this line; null for system wallets
 */
public record LedgerLine(UUID walletId, long amount, Long balanceAfter) {

    /** {@code balanceAfter} is a primitive {@code long} here, so a customer line always has a value. */
    public static LedgerLine forCustomer(UUID walletId, long amount, long balanceAfter) {
        return new LedgerLine(walletId, amount, balanceAfter);
    }

    /**
     * System wallets are not locked during a top-up, so their balance at this moment is unknown (ADR
     * 0005).
     */
    public static LedgerLine forSystem(UUID walletId, long amount) {
        return new LedgerLine(walletId, amount, null);
    }
}
