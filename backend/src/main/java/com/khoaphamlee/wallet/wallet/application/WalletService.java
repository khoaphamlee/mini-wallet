package com.khoaphamlee.wallet.wallet.application;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.wallet.domain.Wallet;
import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import com.khoaphamlee.wallet.wallet.domain.WalletType;
import com.khoaphamlee.wallet.wallet.infra.WalletRepository;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Creates, reads and locks customer wallets, and moves money between them. */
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

    /** The id of the user's wallet, whatever its status. Empty if the user has no wallet. */
    @Transactional(readOnly = true)
    public Optional<UUID> findWalletId(UUID userId) {
        return wallets.findByUserId(userId).map(Wallet::getId);
    }

    /** @throws IllegalStateException if the wallet does not exist or is a system wallet */
    @Transactional(readOnly = true)
    public UUID getOwnerId(UUID walletId) {
        return wallets.findById(walletId)
                .map(Wallet::getUserId)
                .orElseThrow(() -> new IllegalStateException("Wallet " + walletId + " has no owner"));
    }

    /** The owners of these wallets, by wallet id. System wallets have no owner and are left out. */
    @Transactional(readOnly = true)
    public Map<UUID, UUID> getOwnerIds(Collection<UUID> walletIds) {
        return wallets.findAllById(walletIds).stream()
                .filter(wallet -> wallet.getUserId() != null)
                .collect(Collectors.toMap(Wallet::getId, Wallet::getUserId));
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
        Wallet wallet = lock(walletId);
        if (wallet.getStatus() == WalletStatus.LOCKED) {
            return OptionalLong.empty();
        }
        wallet.credit(amount);
        return OptionalLong.of(wallet.getBalance());
    }

    /**
     * Locks both wallet rows and moves money between them, inside the caller's transaction. The locks
     * are held until that transaction ends, so the returned balances stay correct for the ledger.
     *
     * <p>The wallet with the smaller id is always locked first, whoever is sending (ADR 0003). If each
     * transfer locked its sender first, A paying B and B paying A at the same time could each hold one
     * wallet and wait forever for the other: a deadlock.
     *
     * <p>Status and balance are checked only after locking, because both can change while waiting.
     *
     * @throws BusinessException {@code WALLET_LOCKED} (BR-08) or {@code INSUFFICIENT_BALANCE} (BR-02).
     *     The caller's transaction must then roll back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public TransferBalances transfer(UUID fromWalletId, UUID toWalletId, long amount) {
        // Compared as text, which gives the same order as PostgreSQL. UUID.compareTo does not, so SQL
        // that locks wallets with ORDER BY id could otherwise use a different order than this method.
        boolean senderFirst = fromWalletId.toString().compareTo(toWalletId.toString()) < 0;
        Wallet first = lock(senderFirst ? fromWalletId : toWalletId);
        Wallet second = lock(senderFirst ? toWalletId : fromWalletId);
        Wallet from = senderFirst ? first : second;
        Wallet to = senderFirst ? second : first;

        requireActive(from, "Your wallet is locked");
        requireActive(to, "The recipient's wallet is locked");
        from.debit(amount);
        to.credit(amount);
        return new TransferBalances(from.getBalance(), to.getBalance());
    }

    /** @throws BusinessException {@code WALLET_NOT_FOUND}, also for a system wallet */
    @Transactional(readOnly = true)
    public WalletDetails getCustomerWallet(UUID walletId) {
        return wallets.findByIdAndType(walletId, WalletType.USER)
                .map(WalletDetails::from)
                .orElseThrow(() -> new BusinessException(ErrorCode.WALLET_NOT_FOUND));
    }

    /**
     * Locks or unlocks a customer wallet, inside the caller's transaction. It waits for a transfer that
     * holds the row, and every later transfer waits for this change, so no money moves after it commits.
     *
     * @return false if the wallet already had this status
     * @throws BusinessException {@code WALLET_NOT_FOUND}, also for a system wallet
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean changeStatus(UUID walletId, WalletStatus status) {
        Wallet wallet = wallets.findByIdForUpdate(walletId)
                .filter(found -> found.getType() == WalletType.USER)
                .orElseThrow(() -> new BusinessException(ErrorCode.WALLET_NOT_FOUND));
        return wallet.changeStatus(status);
    }

    private Wallet lock(UUID walletId) {
        return wallets.findByIdForUpdate(walletId)
                .orElseThrow(() -> new IllegalStateException("Wallet " + walletId + " does not exist"));
    }

    private static void requireActive(Wallet wallet, String detail) {
        if (wallet.getStatus() == WalletStatus.LOCKED) {
            throw new BusinessException(ErrorCode.WALLET_LOCKED, detail);
        }
    }
}
