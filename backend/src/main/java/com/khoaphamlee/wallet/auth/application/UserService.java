package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.auth.domain.PhoneNumber;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.domain.UserStatus;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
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
        return users.findByPhoneAndStatus(normalizePhone(phone), UserStatus.ACTIVE)
                .map(UserSummary::from);
    }

    /**
     * Returns the phone number in the {@code +84} form that is stored for every user.
     *
     * @throws BusinessException {@code VALIDATION_ERROR} if this is not a Vietnamese mobile number
     */
    public String normalizePhone(String phone) {
        try {
            return PhoneNumber.normalize(phone);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "phone must be a Vietnamese mobile number");
        }
    }

    /**
     * Returns a user in any status, for showing who took part in a past transaction.
     *
     * @throws IllegalStateException if the user does not exist: callers pass an id from a foreign key
     */
    @Transactional(readOnly = true)
    public UserSummary getSummary(UUID userId) {
        return users.findById(userId)
                .map(UserSummary::from)
                .orElseThrow(() -> new IllegalStateException("User " + userId + " does not exist"));
    }

    /** Like {@link #getSummary} for many users with one query, by user id. */
    @Transactional(readOnly = true)
    public Map<UUID, UserSummary> getSummaries(Collection<UUID> userIds) {
        return users.findAllById(userIds).stream()
                .map(UserSummary::from)
                .collect(Collectors.toMap(UserSummary::id, Function.identity()));
    }
}
