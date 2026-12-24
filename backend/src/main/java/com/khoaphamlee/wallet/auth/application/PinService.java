package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.audit.application.AuditService;
import com.khoaphamlee.wallet.audit.domain.AuditAction;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sets, changes and checks the transaction PIN (US-04, BR-06).
 *
 * <p>Both public methods share one counter of wrong PINs, so nobody can use the change-PIN endpoint to
 * get extra guesses. The user row is locked before the PIN is checked. Without the lock, many parallel
 * requests could all read the same counter and try far more than five PINs.
 *
 * <p>{@code noRollbackFor}: by default an exception rolls the transaction back, which would also undo
 * the counter update and the audit log entry. A wrong PIN must be saved and reported as an error at
 * the same time.
 */
@Service
public class PinService {

    private static final Logger log = LoggerFactory.getLogger(PinService.class);

    private final UserRepository users;
    private final PinHasher pinHasher;
    private final AuditService auditService;
    private final Clock clock;

    public PinService(UserRepository users, PinHasher pinHasher, AuditService auditService, Clock clock) {
        this.users = users;
        this.pinHasher = pinHasher;
        this.auditService = auditService;
        this.clock = clock;
    }

    /**
     * Sets the first PIN, or changes the existing one. {@code currentPin} is ignored if the user has no
     * PIN yet.
     *
     * @param currentPin may be null; required only when a PIN already exists
     * @throws BusinessException {@code VALIDATION_ERROR} if {@code currentPin} is required but missing
     *     (this does not count as a wrong PIN), {@code INVALID_PIN} or {@code PIN_LOCKED}
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public void change(UUID userId, String currentPin, String newPin) {
        User user = lockUser(userId);
        boolean pinWasSet = user.isPinSet();
        if (pinWasSet) {
            if (currentPin == null) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR, "currentPin is required to change an existing PIN");
            }
            check(user, currentPin);
        }
        user.changePin(pinHasher.hash(userId, newPin));
        auditService.record(pinWasSet ? AuditAction.PIN_CHANGED : AuditAction.PIN_SET, userId);
    }

    /**
     * Confirms an action, such as a transfer, with the user's PIN.
     *
     * <p>{@code REQUIRES_NEW} commits the counter even if the caller's own transaction rolls back
     * because of the error. Still, call this before opening a transaction: checking a PIN is slow on
     * purpose, and a nested call holds two database connections.
     *
     * @throws BusinessException {@code PIN_NOT_SET}, {@code INVALID_PIN} or {@code PIN_LOCKED}
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = BusinessException.class)
    public void verify(UUID userId, String pin) {
        User user = lockUser(userId);
        if (!user.isPinSet()) {
            throw new BusinessException(ErrorCode.PIN_NOT_SET);
        }
        check(user, pin);
        if (pinHasher.isWithoutKey(user.getPinHash())) {
            // Only now is the PIN known, so this is the moment to replace a hash from before ADR 0010.
            user.changePin(pinHasher.hash(userId, pin));
        }
    }

    private void check(User user, String pin) {
        Instant now = clock.instant();
        if (user.isPinLockedAt(now)) {
            // Do not compare the PIN: the answer must not reveal whether this guess was correct.
            throw new BusinessException(ErrorCode.PIN_LOCKED);
        }
        if (pinHasher.matches(user.getId(), pin, user.getPinHash())) {
            user.recordCorrectPin();
            return;
        }
        user.recordWrongPin(now);
        if (user.isPinLockedAt(now)) {
            log.warn("PIN of user {} is locked until {}", user.getId(), user.getPinLockedUntil());
            auditService.record(AuditAction.PIN_LOCKED, user.getId());
            throw new BusinessException(ErrorCode.PIN_LOCKED);
        }
        throw new BusinessException(ErrorCode.INVALID_PIN);
    }

    /** A valid token whose user no longer exists is treated like any other invalid token. */
    private User lockUser(UUID userId) {
        return users.findByIdForUpdate(userId).orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));
    }
}
