package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.auth.domain.PhoneNumber;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.domain.UserStatus;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads user profiles. */
@Service
public class UserService {

    private final UserRepository users;

    public UserService(UserRepository users) {
        this.users = users;
    }

    /**
     * Returns the user a token belongs to.
     *
     * @throws BusinessException {@code INVALID_TOKEN} if that user no longer exists
     */
    @Transactional(readOnly = true)
    public User getById(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));
    }

    /**
     * Finds an active user by phone number, in any format that registration accepts. Other modules use
     * this method, so it returns a summary and not the {@link User} entity.
     *
     * @throws BusinessException {@code VALIDATION_ERROR} if this is not a Vietnamese mobile number
     */
    @Transactional(readOnly = true)
    public Optional<UserSummary> findActiveByPhone(String phone) {
        String normalizedPhone;
        try {
            normalizedPhone = PhoneNumber.normalize(phone);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "phone must be a Vietnamese mobile number");
        }
        return users.findByPhoneAndStatus(normalizedPhone, UserStatus.ACTIVE).map(UserSummary::from);
    }
}
