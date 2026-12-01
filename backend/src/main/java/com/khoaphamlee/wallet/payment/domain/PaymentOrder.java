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

    /** Whole dong. The callback must report exactly this amount. */
    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentOrderStatus status;

    @Column(name = "payment_url", nullable = false, length = 500)
    private String paymentUrl;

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
