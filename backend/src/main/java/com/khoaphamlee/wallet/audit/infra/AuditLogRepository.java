package com.khoaphamlee.wallet.audit.infra;

import com.khoaphamlee.wallet.audit.domain.AuditLog;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Has no way to change or delete a chosen entry, for the same reason as {@code LedgerEntryRepository}. */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog entry);

    /** The database decides what is expired: the application has no right to delete entries (ADR 0009). */
    @Query(nativeQuery = true, value = "SELECT delete_expired_audit_logs()")
    long deleteExpired();
}
