package com.khoaphamlee.wallet.auth.application;

import com.khoaphamlee.wallet.auth.domain.User;
import java.util.UUID;

/** What other modules may know about a user. {@code fullName} is not masked. */
public record UserSummary(UUID id, String email, String phone, String fullName) {

    static UserSummary from(User user) {
        return new UserSummary(user.getId(), user.getEmail(), user.getPhone(), user.getFullName());
    }
}
