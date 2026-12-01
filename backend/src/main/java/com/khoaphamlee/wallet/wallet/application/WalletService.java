package com.khoaphamlee.wallet.wallet.application;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.wallet.domain.Wallet;
import com.khoaphamlee.wallet.wallet.infra.WalletRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Creates and reads customer wallets. */
@Service
public class WalletService {

    private final WalletRepository wallets;

    public WalletService(WalletRepository wallets) {
        this.wallets = wallets;
    }

    /**
     * Creates an empty wallet for a new user, inside the caller's transaction.
     *
     * <p>{@code MANDATORY} makes the call fail when there is no transaction, so it can never commit
     * separately from the caller's work. {@code REQUIRES_NEW} would not work: a separate transaction
     * cannot see the uncommitted user that {@code wallets.user_id} refers to.
     *
     * <p>Returns nothing, so that other modules do not depend on the {@link Wallet} entity.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void createFor(UUID userId) {
        wallets.save(Wallet.openFor(userId));
    }

    /**
     * Returns the wallet owned by this user.
     *
     * @throws BusinessException {@code WALLET_NOT_FOUND} if the user has no wallet, for example an
     *     admin account created by hand
     */
    @Transactional(readOnly = true)
    public Wallet getByUserId(UUID userId) {
        return wallets.findByUserId(userId).orElseThrow(() -> new BusinessException(ErrorCode.WALLET_NOT_FOUND));
    }
}
