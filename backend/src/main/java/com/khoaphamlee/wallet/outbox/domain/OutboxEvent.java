package com.khoaphamlee.wallet.outbox.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Something that happened and must be published, mapped to {@code outbox_events} (ADR 0004). */
@Entity
@Table(name = "outbox_events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // required by JPA; application code uses of()
public class OutboxEvent {

    /** ADR 0004: after this many failed attempts, a person must look at the event. */
    static final int MAX_ATTEMPTS = 10;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** What the event is about, for example {@code TRANSACTION}, and the id of that row. */
    @Column(name = "aggregate_type", nullable = false, length = 30)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false, length = 50)
    private String eventType;

    /** A JSON object. Never passwords, PINs, tokens or email addresses. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OutboxStatus status;

    /** How many times publishing failed. */
    @Column(nullable = false)
    private short attempts;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    public static OutboxEvent of(
            String aggregateType, UUID aggregateId, String eventType, String payload, Instant createdAt) {
        OutboxEvent event = new OutboxEvent();
        event.aggregateType = aggregateType;
        event.aggregateId = aggregateId;
        event.eventType = eventType;
        event.payload = payload;
        event.status = OutboxStatus.NEW;
        event.createdAt = createdAt;
        return event;
    }

    public void markSent(Instant now) {
        status = OutboxStatus.SENT;
        sentAt = now;
    }

    /** Stays {@code NEW} and is tried again, until there were too many attempts. */
    public void recordFailedAttempt() {
        attempts++;
        if (attempts >= MAX_ATTEMPTS) {
            status = OutboxStatus.FAILED;
        }
    }
}
