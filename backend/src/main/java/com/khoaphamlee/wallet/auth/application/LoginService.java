package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.audit.application.AuditService;
import com.khoaphamlee.wallet.audit.domain.AuditAction;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.domain.UserStatus;
import com.khoaphamlee.wallet.auth.infra.JwtService;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Logs a user in with email and password (US-02).
 *
 * <p>Every failure, whether the email is unknown, the password is wrong or the account is disabled,
 * gives the same {@code INVALID_CREDENTIALS} error, so nobody can find out which emails are
 * registered. Only the audit log knows the reason.
 *
 * <p>{@code noRollbackFor}: the audit log entry of a failed login must be saved although the login ends
 * with an exception.
 */
@Service
public class LoginService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final AuditService auditService;

    /** BCrypt hash of a random value, checked when the email is unknown. See {@link #login}. */
    private final String dummyPasswordHash;

    public LoginService(
            UserRepository users,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RefreshTokenService refreshTokenService,
            AuditService auditService) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.auditService = auditService;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional(noRollbackFor = BusinessException.class)
    public LoginResult login(String email, String rawPassword) {
        Optional<User> found = users.findByEmail(email.strip().toLowerCase(Locale.ROOT));

        if (found.isEmpty()) {
            // BCrypt takes around 100 ms. Without this call an unknown email would answer much faster
            // than a wrong password, and the response time alone would reveal who is registered.
            passwordEncoder.matches(rawPassword, dummyPasswordHash);
            // Without the email: people sometimes type their password into the wrong field.
            throw loginFailed(null, "UNKNOWN_EMAIL");
        }

        User user = found.get();
        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw loginFailed(user.getId(), "WRONG_PASSWORD");
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw loginFailed(user.getId(), "USER_DISABLED");
        }

        String accessToken =
                jwtService.createAccessToken(user.getId(), user.getRole().name());
        String refreshToken = refreshTokenService.issue(user.getId());
        auditService.record(AuditAction.LOGIN_SUCCESS, user.getId());
        return new LoginResult(accessToken, refreshToken, jwtService.accessTokenTtl());
    }

    private BusinessException loginFailed(UUID userId, String reason) {
        auditService.record(AuditAction.LOGIN_FAILED, userId, Map.of("reason", reason));
        return new BusinessException(ErrorCode.INVALID_CREDENTIALS);
    }
}
