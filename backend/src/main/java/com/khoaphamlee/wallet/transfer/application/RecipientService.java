package com.khoaphamlee.wallet.transfer.application;

import com.khoaphamlee.wallet.auth.application.UserService;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.transfer.domain.NameMask;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import org.springframework.stereotype.Service;

/** Finds the person behind a phone number before a transfer (US-07). */
@Service
public class RecipientService {

    private final UserService userService;
    private final WalletService walletService;

    public RecipientService(UserService userService, WalletService walletService) {
        this.userService = userService;
        this.walletService = walletService;
    }

    /**
     * An unknown phone, a disabled user, and a missing or locked wallet all give the same error, so the
     * sender does not learn that somebody's account is locked.
     *
     * @throws BusinessException {@code RECIPIENT_NOT_FOUND}, or {@code VALIDATION_ERROR} if this is not
     *     a Vietnamese mobile number
     */
    public Recipient lookup(String phone) {
        return userService
                .findActiveByPhone(phone)
                .filter(user -> walletService.hasActiveWallet(user.id()))
                .map(user -> new Recipient(user.phone(), NameMask.mask(user.fullName())))
                .orElseThrow(() -> new BusinessException(ErrorCode.RECIPIENT_NOT_FOUND));
    }
}
