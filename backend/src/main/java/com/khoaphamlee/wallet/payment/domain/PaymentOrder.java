package com.khoaphamlee.wallet.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

/**
 * A top-up order sent to a payment gateway, mapped to {@code payment_orders}.
 *
 * <p>The application chooses the id, because the payment URL contains it and is created before the
 * row is saved. Spring Data normally treats an entity that already has an id as existing, and would
 * run a useless SELECT before the INSERT. {@link Persistable#isNew()} tells it the truth.
 */
@Entity
@Table(name = "payment_orders")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // required by JPA; application code uses create()
public class PaymentOrder implements Persistable<UUID> {

    /** BR-09: an order that is not paid within 15 minutes expires. */
    public static final Duration TIME_TO_PAY = Duration.ofMinutes(15);

    @Id
    private UUID id;

    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentProvider provider;

    /** The gateway's own id for the payment, null until its callback. Unique: one payment, one order. */
    @Column(name = "provider_ref", length = 64)
    private String providerRef;

    /** Whole dong. The callback must report exactly this amount. */
    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentOrderStatus status;

    @Column(name = "payment_url", nullable = false, length = 500)
    private String paymentUrl;

    /** The callback that decided the result, or paid too late, as JSON. Ignored ones do not overwrite it. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_callback")
    private String rawCallback;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static PaymentOrder create(
            UUID id, UUID transactionId, PaymentProvider provider, long amount, String paymentUrl, Instant expiresAt) {
        PaymentOrder order = new PaymentOrder();
        order.id = id;
        order.transactionId = transactionId;
        order.provider = provider;
        order.amount = amount;
        order.status = PaymentOrderStatus.CREATED;
        order.paymentUrl = paymentUrl;
        order.expiresAt = expiresAt;
        return order;
    }

    /** Only an open order can still be paid, fail or expire. */
    public boolean isOpen() {
        return status == PaymentOrderStatus.CREATED;
    }

    public boolean isExpiredAt(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public void markPaid(String providerRef, String rawCallback) {
        close(PaymentOrderStatus.PAID, providerRef, rawCallback);
    }

    public void markFailed(String providerRef, String rawCallback) {
        close(PaymentOrderStatus.FAILED, providerRef, rawCallback);
    }

    /** For a callback that arrives after {@code expiresAt}. */
    public void markExpired(String providerRef, String rawCallback) {
        close(PaymentOrderStatus.EXPIRED, providerRef, rawCallback);
    }

    /** For the expiry job: no callback has arrived. */
    public void markExpired() {
        close(PaymentOrderStatus.EXPIRED, null, null);
    }

    /** The expiry job closed this order, and no payment for it is known yet. */
    public boolean isExpiredWithoutPayment() {
        return status == PaymentOrderStatus.EXPIRED && providerRef == null;
    }

    /** Keeps a payment that arrived after the expiry job, so the money to refund can be found. */
    public void recordLatePayment(String providerRef, String rawCallback) {
        if (!isExpiredWithoutPayment()) {
            throw new IllegalStateException("Payment order " + id + " cannot take a late payment");
        }
        this.providerRef = providerRef;
        this.rawCallback = rawCallback;
    }

    private void close(PaymentOrderStatus newStatus, String providerRef, String rawCallback) {
        if (!isOpen()) {
            throw new IllegalStateException("Payment order " + id + " is already " + status);
        }
        this.status = newStatus;
        this.providerRef = providerRef;
        this.rawCallback = rawCallback;
    }

    /** {@code createdAt} is set just before the INSERT, so it is null only for an unsaved order. */
    @Override
    public boolean isNew() {
        return createdAt == null;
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
