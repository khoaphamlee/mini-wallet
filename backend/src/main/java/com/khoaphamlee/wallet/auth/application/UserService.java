package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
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
}
