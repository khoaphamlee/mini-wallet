package com.khoaphamlee.wallet.history.application;

import com.khoaphamlee.wallet.auth.application.UserService;
import com.khoaphamlee.wallet.auth.application.UserSummary;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.common.time.VietnamTime;
import com.khoaphamlee.wallet.ledger.application.LedgerService;
import com.khoaphamlee.wallet.transaction.application.HistoryFilter;
import com.khoaphamlee.wallet.transaction.application.TransactionService;
import com.khoaphamlee.wallet.transaction.application.TransactionSummary;
import com.khoaphamlee.wallet.transaction.domain.TransactionStatus;
import com.khoaphamlee.wallet.transaction.domain.TransactionType;
import com.khoaphamlee.wallet.transfer.application.Recipient;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shows a user their past transactions (US-10). It only reads, and combines data that belongs to other
 * modules: transactions, ledger, wallets and users. A locked wallet keeps its history (BR-08).
 */
@Service
public class HistoryService {

    /** Limits that no real transaction reaches. They keep dates inside what PostgreSQL can store. */
    private static final LocalDate FIRST_DAY = LocalDate.of(2000, 1, 1);

    private static final LocalDate LAST_DAY = LocalDate.of(9999, 1, 1);

    private final WalletService walletService;
    private final TransactionService transactionService;
    private final LedgerService ledgerService;
    private final UserService userService;

    public HistoryService(
            WalletService walletService,
            TransactionService transactionService,
            LedgerService ledgerService,
            UserService userService) {
        this.walletService = walletService;
        this.transactionService = transactionService;
        this.ledgerService = ledgerService;
        this.userService = userService;
    }

    /**
     * Returns one page, newest first.
     *
     * @param type null for every type
     * @param status null for every status
     * @param from the first day in Vietnam, or null for no limit
     * @param to the last day in Vietnam, which is included, or null for no limit
     * @throws BusinessException {@code VALIDATION_ERROR} if {@code from} is after {@code to}, or {@code
     *     WALLET_NOT_FOUND}
     */
    @Transactional(readOnly = true)
    public Page<HistoryItem> list(
            UUID userId, TransactionType type, TransactionStatus status, LocalDate from, LocalDate to, Pageable page) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "from must not be after to");
        }
        LocalDate firstDay = from == null ? FIRST_DAY : withinLimits(from);
        LocalDate lastDay = to == null ? LAST_DAY : withinLimits(to);
        HistoryFilter filter = new HistoryFilter(
                type, status, VietnamTime.startOfDay(firstDay), VietnamTime.startOfDay(lastDay.plusDays(1)));

        UUID walletId =
                walletService.findWalletId(userId).orElseThrow(() -> new BusinessException(ErrorCode.WALLET_NOT_FOUND));
        Page<TransactionSummary> transactions = transactionService.findHistory(walletId, filter, page);
        return new PageImpl<>(addDetails(walletId, transactions.getContent()), page, transactions.getTotalElements());
    }

    /**
     * Returns one transaction of this user.
     *
     * @throws BusinessException {@code TRANSACTION_NOT_FOUND}, also for a transaction between other
     *     users, so nobody can find out which ids exist (NFR-6)
     */
    @Transactional(readOnly = true)
    public HistoryItem get(UUID userId, UUID transactionId) {
        return walletService
                .findWalletId(userId)
                .flatMap(walletId -> transactionService
                        .findForWallet(transactionId, walletId)
                        .map(transaction ->
                                addDetails(walletId, List.of(transaction)).getFirst()))
                .orElseThrow(() -> new BusinessException(ErrorCode.TRANSACTION_NOT_FOUND));
    }

    /** Loads balances, wallets and users with one query each, however many transactions there are. */
    private List<HistoryItem> addDetails(UUID walletId, List<TransactionSummary> transactions) {
        // Only for SUCCESS: a top-up read as PENDING could be completed before this second query.
        Map<UUID, Long> balances = ledgerService.getBalancesAfter(
                walletId,
                transactions.stream()
                        .filter(transaction -> transaction.status() == TransactionStatus.SUCCESS)
                        .map(TransactionSummary::id)
                        .toList());
        Map<UUID, UUID> owners = walletService.getOwnerIds(transactions.stream()
                .filter(transaction -> transaction.type() == TransactionType.TRANSFER)
                .map(transaction -> otherWallet(transaction, walletId))
                .collect(Collectors.toSet()));
        Map<UUID, UserSummary> users = userService.getSummaries(owners.values());

        return transactions.stream()
                .map(transaction -> {
                    UserSummary other = users.get(owners.get(otherWallet(transaction, walletId)));
                    return new HistoryItem(
                            transaction,
                            transaction.toWalletId().equals(walletId),
                            balances.get(transaction.id()),
                            other == null ? null : Recipient.from(other));
                })
                .toList();
    }

    private static LocalDate withinLimits(LocalDate day) {
        if (day.isBefore(FIRST_DAY)) {
            return FIRST_DAY;
        }
        return day.isAfter(LAST_DAY) ? LAST_DAY : day;
    }

    private static UUID otherWallet(TransactionSummary transaction, UUID walletId) {
        return transaction.toWalletId().equals(walletId) ? transaction.fromWalletId() : transaction.toWalletId();
    }
}
