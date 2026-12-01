package com.khoaphamlee.wallet.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * One line of the ledger, mapped to {@code ledger_entries}. Insert-only: there are no methods that
 * change state, and {@code @Immutable} makes Hibernate skip dirty checking, so it never sends an
 * UPDATE for a loaded entry.
 */
@Entity
@Immutable
@Table(name = "ledger_entries")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // required by JPA; application code uses of()
public class LedgerEntry {

    /** Identity instead of UUID: the table is append-only and grows fast (docs/database.md). */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    @Column(name = "wallet_id", nullable = false)
    private UUID walletId;

    /** Whole dong (ADR 0002). Negative is a debit, positive is a credit; never zero. */
    @Column(nullable = false)
    private long amount;

    /** {@code Long}, not {@code long}, because it is null for system wallets (ADR 0005). */
    @Column(name = "balance_after")
    private Long balanceAfter;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public static LedgerEntry of(UUID transactionId, UUID walletId, long amount, Long balanceAfter) {
        LedgerEntry entry = new LedgerEntry();
        entry.transactionId = transactionId;
        entry.walletId = walletId;
        entry.amount = amount;
        entry.balanceAfter = balanceAfter;
        return entry;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
