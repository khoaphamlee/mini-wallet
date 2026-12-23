package com.khoaphamlee.wallet.audit.application;

import com.khoaphamlee.wallet.audit.infra.AuditLogRepository;
import com.khoaphamlee.wallet.common.time.VietnamTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Deletes audit entries after 12 months, because they contain IP addresses (ADR 0009). */
@Component
public class AuditLogCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(AuditLogCleanupJob.class);

    private final AuditLogRepository auditLogs;

    public AuditLogCleanupJob(AuditLogRepository auditLogs) {
        this.auditLogs = auditLogs;
    }

    @Scheduled(cron = "0 0 3 * * *", zone = VietnamTime.ZONE_ID)
    @Transactional
    public void deleteExpiredEntries() {
        long deleted = auditLogs.deleteExpired();
        if (deleted > 0) {
            log.info("Deleted {} expired audit log entries", deleted);
        }
    }
}
