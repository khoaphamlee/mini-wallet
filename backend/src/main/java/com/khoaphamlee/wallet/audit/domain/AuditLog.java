package com.khoaphamlee.wallet.audit.domain;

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
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One entry of {@code audit_logs}. Insert-only: a trigger in the database refuses anything else. */
@Entity
@Immutable
@Table(name = "audit_logs")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED) // required by JPA; application code uses of()
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * For a failed login this is the account that someone tried to open, which does not prove that its
     * owner did it. Null if no account has the email.
     */
    @Column(name = "actor_id")
    private UUID actorId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private AuditAction action;

    @Column(name = "target_type", length = 30)
    private String targetType;

    @Column(name = "target_id", length = 64)
    private String targetId;

    @Column(length = 45)
    private String ip;

    @Column(name = "user_agent", length = 300)
    private String userAgent;

    /** A JSON object with details. Never passwords, PINs, tokens or text typed by an unknown person. */
    @JdbcTypeCode(SqlTypes.JSON)
    private String metadata;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public static AuditLog of(
            AuditAction action,
            UUID actorId,
            String targetType,
            String targetId,
            String ip,
            String userAgent,
            String metadata,
            Instant createdAt) {
        AuditLog entry = new AuditLog();
        entry.action = action;
        entry.actorId = actorId;
        entry.targetType = targetType;
        entry.targetId = targetId;
        entry.ip = ip;
        entry.userAgent = userAgent;
        entry.metadata = metadata;
        entry.createdAt = createdAt;
        return entry;
    }
}
