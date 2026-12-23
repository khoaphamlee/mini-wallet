package com.khoaphamlee.wallet.transaction.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A top-up or a transfer, mapped to {@code transactions}. */
@Entity
@Table(name = "transactions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // required by JPA; application code uses the factory methods
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reference_code", nullable = false, length = 20)
    private String referenceCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionStatus status;

    /** Whole dong (BR-01, ADR 0002). */
    @Column(nullable = false)
    private long amount;

    @Column(name = "from_wallet_id", nullable = false)
    private UUID fromWalletId;

    @Column(name = "to_wallet_id", nullable = false)
    private UUID toWalletId;

    /** The user who made the request. Unique together with {@code idempotencyKey}. */
    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "idempotency_key", nullable = false)
    private UUID idempotencyKey;

    /** SHA-256 of the request, to detect the same key sent with different content. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    /** The sender's message. Only transfers can have one. */
    @Column(length = 100)
    private String note;

    /** Null unless {@code FAILED}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "failure_reason", length = 50)
    private FailureReason failureReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** When the transaction became {@code SUCCESS} or {@code FAILED}; null while {@code PENDING}. */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** A top-up waiting for the payment gateway. Money moves only when its callback succeeds. */
    public static Transaction pendingTopup(
            String referenceCode,
            UUID systemWalletId,
            UUID userWalletId,
            long amount,
            UUID createdBy,
            UUID idempotencyKey,
            String requestHash) {
        Transaction transaction = new Transaction();
        transaction.referenceCode = referenceCode;
        transaction.type = TransactionType.TOPUP;
        transaction.status = TransactionStatus.PENDING;
        transaction.amount = amount;
        transaction.fromWalletId = systemWalletId;
        transaction.toWalletId = userWalletId;
        transaction.createdBy = createdBy;
        transaction.idempotencyKey = idempotencyKey;
        transaction.requestHash = requestHash;
        return transaction;
    }

    /**
     * A transfer whose money moves in the same database transaction. It is never {@code PENDING}: it is
     * saved as {@code SUCCESS}, or not at all.
     */
    public static Transaction completedTransfer(
            String referenceCode,
            UUID fromWalletId,
            UUID toWalletId,
            long amount,
            String note,
            UUID createdBy,
            UUID idempotencyKey,
            String requestHash,
            Instant now) {
        Transaction transaction = new Transaction();
        transaction.referenceCode = referenceCode;
        transaction.type = TransactionType.TRANSFER;
        transaction.status = TransactionStatus.SUCCESS;
        transaction.amount = amount;
        transaction.fromWalletId = fromWalletId;
        transaction.toWalletId = toWalletId;
        transaction.note = note;
        transaction.createdBy = createdBy;
        transaction.idempotencyKey = idempotencyKey;
        transaction.requestHash = requestHash;
        transaction.createdAt = now;
        transaction.completedAt = now;
        return transaction;
    }

    public void succeed(Instant now) {
        requirePending();
        status = TransactionStatus.SUCCESS;
        completedAt = now;
    }

    public void fail(FailureReason reason, Instant now) {
        requirePending();
        status = TransactionStatus.FAILED;
        failureReason = reason;
        completedAt = now;
    }

    /** A completed transaction never changes again (BR-07). Reaching this is a bug, not a client error. */
    private void requirePending() {
        if (status != TransactionStatus.PENDING) {
            throw new IllegalStateException("Transaction " + id + " is already " + status);
        }
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
