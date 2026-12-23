package com.khoaphamlee.wallet.audit.application;

import com.khoaphamlee.wallet.audit.domain.AuditAction;
import com.khoaphamlee.wallet.audit.domain.AuditLog;
import com.khoaphamlee.wallet.audit.infra.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records security-relevant actions with the IP address and browser of the current request.
 *
 * <p>{@code MANDATORY}: an entry is part of the caller's transaction, so an action and its entry are
 * saved together or not at all. A caller that records a failure and then throws must commit anyway,
 * with {@code noRollbackFor}.
 */
@Service
public class AuditService {

    private static final int MAX_IP_LENGTH = 45;
    private static final int MAX_USER_AGENT_LENGTH = 300;

    private final AuditLogRepository auditLogs;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public AuditService(AuditLogRepository auditLogs, JsonMapper jsonMapper, Clock clock) {
        this.auditLogs = auditLogs;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /** @param actorId may be null, see {@link AuditLog} */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditAction action, UUID actorId) {
        save(action, actorId, null, null);
    }

    /** @param metadata details without secrets and without text typed by an unknown person */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditAction action, UUID actorId, Map<String, String> metadata) {
        save(action, actorId, null, jsonMapper.writeValueAsString(metadata));
    }

    /** For an action of one person on something else, such as an admin locking a customer's wallet. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditAction action, UUID actorId, AuditTarget target, Map<String, String> metadata) {
        save(action, actorId, target, jsonMapper.writeValueAsString(metadata));
    }

    private void save(AuditAction action, UUID actorId, AuditTarget target, String metadata) {
        String ip = null;
        String userAgent = null;
        // There is no request in a scheduled job.
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            ip = truncate(request.getRemoteAddr(), MAX_IP_LENGTH);
            userAgent = truncate(userAgent(request), MAX_USER_AGENT_LENGTH);
        }
        auditLogs.save(AuditLog.of(
                action,
                actorId,
                target == null ? null : target.type(),
                target == null ? null : target.id(),
                ip,
                userAgent,
                metadata,
                clock.instant()));
    }

    /**
     * Spring Security throws when a header has characters it does not allow. The client chooses its
     * User-Agent, so this must never fail: the error would roll the caller's transaction back, and with
     * it the counter of wrong PINs.
     */
    private static String userAgent(HttpServletRequest request) {
        try {
            return request.getHeader(HttpHeaders.USER_AGENT);
        } catch (RequestRejectedException ex) {
            return null;
        }
    }

    /** The client chooses its User-Agent, and a long one must not make the login fail either. */
    private static String truncate(String text, int maxLength) {
        return text == null || text.length() <= maxLength ? text : text.substring(0, maxLength);
    }
}
