package com.khoaphamlee.wallet.admin.application;

import com.khoaphamlee.wallet.audit.application.AuditService;
import com.khoaphamlee.wallet.audit.application.AuditTarget;
import com.khoaphamlee.wallet.audit.domain.AuditAction;
import com.khoaphamlee.wallet.auth.application.UserService;
import com.khoaphamlee.wallet.wallet.application.WalletDetails;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets an admin see, lock and unlock customer wallets (US-11).
 *
 * <p>A module of its own, like {@code history}: it needs both {@code wallet} and {@code auth}, and {@code
 * wallet} must not depend on {@code auth}, which already depends on {@code wallet}.
 */
@Service
public class AdminWalletService {

    private final WalletService walletService;
    private final UserService userService;
    private final AuditService auditService;

    public AdminWalletService(WalletService walletService, UserService userService, AuditService auditService) {
        this.walletService = walletService;
        this.userService = userService;
        this.auditService = auditService;
    }

    /** @throws com.khoaphamlee.wallet.common.error.BusinessException {@code WALLET_NOT_FOUND}, also for a system wallet */
    @Transactional(readOnly = true)
    public AdminWallet get(UUID walletId) {
        return withOwner(walletService.getCustomerWallet(walletId));
    }

    /**
     * Locks or unlocks a wallet and logs who did it and why, in one transaction. If the wallet already has
     * this status, nothing changes and nothing is logged.
     *
     * @throws com.khoaphamlee.wallet.common.error.BusinessException {@code WALLET_NOT_FOUND}, also for a system wallet
     */
    @Transactional
    public AdminWallet changeStatus(UUID adminId, UUID walletId, WalletStatus status, String reason) {
        if (walletService.changeStatus(walletId, status)) {
            AuditAction action =
                    switch (status) {
                        case LOCKED -> AuditAction.WALLET_LOCKED;
                        case ACTIVE -> AuditAction.WALLET_UNLOCKED;
                    };
            auditService.record(action, adminId, AuditTarget.wallet(walletId), Map.of("reason", reason));
        }
        return withOwner(walletService.getCustomerWallet(walletId));
    }

    private AdminWallet withOwner(WalletDetails wallet) {
        return new AdminWallet(wallet, userService.getSummary(wallet.userId()));
    }
}
