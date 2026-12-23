package com.khoaphamlee.wallet.audit.infra;

import com.khoaphamlee.wallet.audit.domain.AuditLog;
import org.springframework.data.repository.Repository;

/** Only declares {@code save}, for the same reason as {@code LedgerEntryRepository}. */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog entry);
}
