package com.khoaphamlee.wallet.wallet.domain;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A wallet, mapped to the {@code wallets} table created by migration V1. */
@Entity
@Table(name = "wallets")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // required by JPA; application code uses openFor()
public class Wallet {

    private static final String VND = "VND";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Plain id, so this module does not depend on {@code auth}. Null for system wallets. */
    @Column(name = "user_id")
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WalletType type;

    /** Only system wallets have a code, for example {@code SYSTEM_TOPUP}. */
    @Column(length = 30)
    private String code;

    /** {@code CHAR(3)} in the schema, so tell Hibernate it is a fixed-length CHAR, not VARCHAR. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency;

    /** Whole dong, never a floating point type (BR-01, ADR 0002). */
    @Column(nullable = false)
    private long balance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WalletStatus status;

    /**
     * A safety net against an update without a row lock. All current updates, of the balance and of the
     * status, take a pessimistic row lock (ADR 0003).
     */
    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * A new, empty customer wallet.
     *
     * <p>Required values are set here because Hibernate lists every mapped column in its INSERT, so
     * the column defaults in the schema are not used.
     */
    public static Wallet openFor(UUID userId) {
        Wallet wallet = new Wallet();
        wallet.userId = userId;
        wallet.type = WalletType.USER;
        wallet.currency = VND;
        wallet.balance = 0;
        wallet.status = WalletStatus.ACTIVE;
        return wallet;
    }

    /**
     * Adds money. Call it only while holding the row lock, or two credits could overwrite each other.
     *
     * @throws ArithmeticException if the balance does not fit in a {@code long}
     */
    public void credit(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Credit amount must be positive, got " + amount);
        }
        balance = Math.addExact(balance, amount);
    }

    /**
     * Takes money out. Call it only while holding the row lock, or two debits could both see enough
     * money and spend it twice.
     *
     * @throws BusinessException {@code INSUFFICIENT_BALANCE} (BR-02)
     */
    public void debit(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Debit amount must be positive, got " + amount);
        }
        if (balance < amount) {
            throw new BusinessException(ErrorCode.INSUFFICIENT_BALANCE);
        }
        balance -= amount;
    }

    /**
     * Locks or unlocks the wallet (BR-08). Call it only while holding the row lock, so that no transfer is
     * between its own check of the status and its commit.
     *
     * @return false if the wallet already had this status
     */
    public boolean changeStatus(WalletStatus newStatus) {
        if (status == newStatus) {
            return false;
        }
        status = newStatus;
        return true;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
