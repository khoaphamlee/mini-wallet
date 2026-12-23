package com.khoaphamlee.wallet.wallet.application;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.wallet.domain.Wallet;
import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import com.khoaphamlee.wallet.wallet.infra.WalletRepository;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Creates and reads customer wallets. */
@Service
public class WalletService {

    private static final String SYSTEM_TOPUP = "SYSTEM_TOPUP";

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

    /**
     * Returns the id of the user's wallet if it can receive or send money. It takes no lock, so code
     * that changes a balance must check the status again after it locks the wallet.
     *
     * @throws BusinessException {@code WALLET_NOT_FOUND}, or {@code WALLET_LOCKED} (BR-08)
     */
    @Transactional(readOnly = true)
    public UUID getActiveWalletId(UUID userId) {
        Wallet wallet = getByUserId(userId);
        if (wallet.getStatus() == WalletStatus.LOCKED) {
            throw new BusinessException(ErrorCode.WALLET_LOCKED);
        }
        return wallet.getId();
    }

    /**
     * Whether the user has a wallet that can receive money. It takes no lock, so the answer can be
     * outdated by the time money moves.
     */
    @Transactional(readOnly = true)
    public boolean hasActiveWallet(UUID userId) {
        return wallets.existsByUserIdAndStatus(userId, WalletStatus.ACTIVE);
    }

    /** The system wallet that funds top-ups. Only its id is needed: its row is never locked (ADR 0005). */
    @Transactional(readOnly = true)
    public UUID getSystemTopupWalletId() {
        return wallets.findByCode(SYSTEM_TOPUP)
                .map(Wallet::getId)
                .orElseThrow(() -> new IllegalStateException("Migration V1 must create the SYSTEM_TOPUP wallet"));
    }

    /**
     * Locks the wallet row and adds money, inside the caller's transaction. The lock is held until that
     * transaction ends, so the returned balance stays correct for the ledger.
     *
     * <p>A locked wallet cannot receive money (BR-08). That case returns an empty result instead of
     * throwing: an exception would mark the caller's transaction as rollback-only, and the caller could
     * not save that the top-up failed.
     *
     * @return the balance after the credit, or empty if the wallet is {@code LOCKED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OptionalLong creditIfActive(UUID walletId, long amount) {
        Wallet wallet = wallets.findByIdForUpdate(walletId)
                .orElseThrow(() -> new IllegalStateException("Wallet " + walletId + " does not exist"));
        if (wallet.getStatus() == WalletStatus.LOCKED) {
            return OptionalLong.empty();
        }
        wallet.credit(amount);
        return OptionalLong.of(wallet.getBalance());
    }
}
