package com.khoaphamlee.wallet.transfer.application;

import com.khoaphamlee.wallet.auth.application.UserSummary;
import com.khoaphamlee.wallet.transfer.domain.NameMask;

/** The other user of a transfer, with only the details that may be shown: the name is masked. */
public record Recipient(String phone, String maskedName) {

    public static Recipient from(UserSummary user) {
        return new Recipient(user.phone(), NameMask.mask(user.fullName()));
    }
}
