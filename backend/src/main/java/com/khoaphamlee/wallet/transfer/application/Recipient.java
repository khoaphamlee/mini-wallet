package com.khoaphamlee.wallet.transfer.application;

import com.khoaphamlee.wallet.auth.application.UserSummary;
import com.khoaphamlee.wallet.transfer.domain.NameMask;

/** Someone who can receive money, with only the details the sender may see. */
public record Recipient(String phone, String maskedName) {

    static Recipient from(UserSummary user) {
        return new Recipient(user.phone(), NameMask.mask(user.fullName()));
    }
}
