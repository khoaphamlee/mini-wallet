package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.auth.domain.PhoneNumber;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates customer accounts, each with an empty wallet (US-01). */
@Service
public class RegistrationService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final WalletService walletService;
    private final TransactionTemplate transactionTemplate;

    public RegistrationService(
            UserRepository users,
            PasswordEncoder passwordEncoder,
            WalletService walletService,
            TransactionTemplate transactionTemplate) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.walletService = walletService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Registers a new customer and creates their wallet in the same transaction: if either fails,
     * neither is saved.
     *
     * <p>Not {@code @Transactional}, because BCrypt is slow on purpose and a transaction would hold a
     * database connection meanwhile. {@link TransactionTemplate} covers only the two INSERTs.
     *
     * @throws BusinessException {@code EMAIL_ALREADY_EXISTS} or {@code PHONE_ALREADY_EXISTS}
     */
    public User register(String email, String phone, String fullName, String rawPassword) {
        String normalizedEmail = email.strip().toLowerCase(Locale.ROOT);
        String normalizedPhone = PhoneNumber.normalize(phone);

        // Fast, friendly checks for the common case.
        if (users.existsByEmail(normalizedEmail)) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
        if (users.existsByPhone(normalizedPhone)) {
            throw new BusinessException(ErrorCode.PHONE_ALREADY_EXISTS);
        }

        User user =
                User.register(normalizedEmail, normalizedPhone, fullName.strip(), passwordEncoder.encode(rawPassword));
        return transactionTemplate.execute(status -> {
            User saved = saveUser(user);
            walletService.createFor(saved.getId());
            return saved;
        });
    }

    /** Only the user INSERT is inside the try block: a wallet error must not look like a duplicate user. */
    private User saveUser(User user) {
        try {
            // saveAndFlush sends the INSERT now, so a duplicate fails here and not at commit time.
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            // Two requests with the same email can both pass the checks above at the same moment.
            // The UNIQUE constraints in the database stop the second one; report it the same way.
            throw duplicateError(ex);
        }
    }

    private static BusinessException duplicateError(DataIntegrityViolationException ex) {
        // Not the message: PostgreSQL repeats the email in it, and the user chooses the email.
        String constraint =
                ex.getCause() instanceof ConstraintViolationException violation ? violation.getConstraintName() : null;
        if ("users_phone_key".equals(constraint)) {
            return new BusinessException(ErrorCode.PHONE_ALREADY_EXISTS);
        }
        if ("users_email_key".equals(constraint)) {
            return new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
        throw ex;
    }
}
