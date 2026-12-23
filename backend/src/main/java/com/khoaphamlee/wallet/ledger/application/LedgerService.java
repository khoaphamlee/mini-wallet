package com.khoaphamlee.wallet.ledger.application;

import com.khoaphamlee.wallet.ledger.domain.LedgerEntry;
import com.khoaphamlee.wallet.ledger.infra.LedgerEntryRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes the double-entry ledger. Entries are only ever inserted, never updated or deleted. */
@Service
public class LedgerService {

    private static final int MIN_LINES = 2;

    private final LedgerEntryRepository entries;

    public LedgerService(LedgerEntryRepository entries) {
        this.entries = entries;
    }

    /**
     * Writes all entries of one successful transaction, inside the caller's database transaction.
     *
     * <p>{@code MANDATORY} makes the call fail when there is no transaction. The entries, the wallet
     * balances and the transaction row must commit or roll back together.
     *
     * <p>Only the rules that the schema cannot check on a single row are checked here. Zero amounts
     * and two lines for the same wallet are rejected by the database constraints.
     *
     * @throws IllegalArgumentException if there are fewer than two lines or the amounts do not sum to
     *     zero. This is a bug in the calling code, not a client error, so it has no {@code ErrorCode}:
     *     the API returns 500 and the caller's transaction rolls back.
     * @throws ArithmeticException if the sum does not fit in a {@code long}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID transactionId, List<LedgerLine> lines) {
        requireBalanced(lines);

        entries.saveAll(lines.stream()
                .map(line -> LedgerEntry.of(transactionId, line.walletId(), line.amount(), line.balanceAfter()))
                .toList());
    }

    /**
     * The balance of a customer wallet right after a successful transaction.
     *
     * @throws IllegalStateException if that transaction has no entry with a balance for this wallet
     */
    @Transactional(readOnly = true)
    public long getBalanceAfter(UUID transactionId, UUID walletId) {
        return entries.findByTransactionIdAndWalletId(transactionId, walletId)
                .map(LedgerEntry::getBalanceAfter)
                .orElseThrow(() -> new IllegalStateException(
                        "No balance for wallet " + walletId + " in transaction " + transactionId));
    }

    /**
     * The balance of a customer wallet right after each of these transactions, by transaction id.
     * Transactions without an entry for this wallet are missing from the map.
     */
    @Transactional(readOnly = true)
    public Map<UUID, Long> getBalancesAfter(UUID walletId, Collection<UUID> transactionIds) {
        return entries.findByWalletIdAndTransactionIdIn(walletId, transactionIds).stream()
                .collect(Collectors.toMap(LedgerEntry::getTransactionId, LedgerEntry::getBalanceAfter));
    }

    private static void requireBalanced(List<LedgerLine> lines) {
        if (lines.size() < MIN_LINES) {
            throw new IllegalArgumentException("A transaction needs at least two ledger lines, got " + lines.size());
        }

        // addExact (ADR 0002): with plain +, an overflow could wrap around to exactly zero.
        long sum = 0;
        for (LedgerLine line : lines) {
            sum = Math.addExact(sum, line.amount());
        }
        if (sum != 0) {
            throw new IllegalArgumentException("Ledger lines must sum to zero, got " + sum);
        }
    }
}
