package com.khoaphamlee.wallet.transaction.application;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.common.time.VietnamTime;
import com.khoaphamlee.wallet.transaction.domain.FailureReason;
import com.khoaphamlee.wallet.transaction.domain.ReferenceCode;
import com.khoaphamlee.wallet.transaction.domain.Transaction;
import com.khoaphamlee.wallet.transaction.domain.TransactionStatus;
import com.khoaphamlee.wallet.transaction.domain.TransactionType;
import com.khoaphamlee.wallet.transaction.infra.TransactionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Owns the {@code transactions} table, which both top-ups and transfers write to. */
@Service
public class TransactionService {

    private final TransactionRepository transactions;
    private final Clock clock;

    public TransactionService(TransactionRepository transactions, Clock clock) {
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * Saves a {@code PENDING} top-up inside the caller's database transaction, so it commits together
     * with the payment order.
     *
     * @throws org.springframework.dao.DataIntegrityViolationException if the user already used this
     *     idempotency key. PostgreSQL then refuses any more SQL in the caller's transaction, so the
     *     caller must let it roll back before calling {@link #findByIdempotencyKey}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public TransactionSummary createPendingTopup(NewTopup topup) {
        Transaction transaction = Transaction.pendingTopup(
                ReferenceCode.generate(clock.instant()),
                topup.systemWalletId(),
                topup.userWalletId(),
                topup.amount(),
                topup.createdBy(),
                topup.idempotencyKey(),
                topup.requestHash());
        // Flush now: the row must exist before the caller inserts rows that refer to it.
        return TransactionSummary.from(transactions.saveAndFlush(transaction));
    }

    /**
     * Saves a {@code SUCCESS} transfer inside the database transaction that moves the money.
     *
     * @throws org.springframework.dao.DataIntegrityViolationException if the user already used this
     *     idempotency key; see {@link #createPendingTopup}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public TransactionSummary createTransfer(NewTransfer transfer) {
        // PostgreSQL stores microseconds. Cut the rest now, so a repeated request returns the same value.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Transaction transaction = Transaction.completedTransfer(
                ReferenceCode.generate(now),
                transfer.fromWalletId(),
                transfer.toWalletId(),
                transfer.amount(),
                transfer.note(),
                transfer.createdBy(),
                transfer.idempotencyKey(),
                transfer.requestHash(),
                now);
        // Flush now: the row must exist before the ledger entries that refer to it.
        return TransactionSummary.from(transactions.saveAndFlush(transaction));
    }

    /**
     * The total of all {@code SUCCESS} transfers this wallet sent during one Vietnam calendar day
     * (BR-05), including a transfer saved earlier in the caller's transaction.
     *
     * <p>{@code MANDATORY}: the total is only reliable while the caller's transaction holds the lock on
     * this wallet. Without it, two transfers could both read the total before the other one is saved.
     *
     * @param moment any time during that day
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long sumTransfersSentOnDayOf(UUID fromWalletId, Instant moment) {
        return transactions.sumSuccessfulTransfers(
                fromWalletId, VietnamTime.startOfDay(moment), VietnamTime.startOfNextDay(moment));
    }

    /**
     * Finds the transaction this user already created with this key.
     *
     * @throws BusinessException {@code IDEMPOTENCY_KEY_REUSED} if the key was used with a different
     *     request
     */
    @Transactional(readOnly = true)
    public Optional<TransactionSummary> findByIdempotencyKey(UUID userId, UUID idempotencyKey, String requestHash) {
        Optional<Transaction> existing = transactions.findByCreatedByAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent() && !existing.get().getRequestHash().equals(requestHash)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        return existing.map(TransactionSummary::from);
    }

    /** @throws IllegalStateException if it does not exist: callers pass an id from a foreign key */
    @Transactional(readOnly = true)
    public TransactionSummary getById(UUID transactionId) {
        return TransactionSummary.from(load(transactionId));
    }

    /**
     * Marks a {@code PENDING} transaction as {@code SUCCESS}, inside the caller's database transaction.
     *
     * <p>This method takes no lock. The caller must make sure that only one thread completes the
     * transaction; for top-ups, the lock on the payment order does that.
     *
     * @throws IllegalStateException if the transaction is already completed (BR-07)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markSucceeded(UUID transactionId) {
        load(transactionId).succeed(clock.instant());
    }

    /** Same rules as {@link #markSucceeded}, for a transaction that failed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markFailed(UUID transactionId, FailureReason reason) {
        load(transactionId).fail(reason, clock.instant());
    }

    private Transaction load(UUID transactionId) {
        return transactions
                .findById(transactionId)
                .orElseThrow(() -> new IllegalStateException("Transaction " + transactionId + " does not exist"));
    }

    /** One page of the transactions that this wallet sent or received, newest first (US-10). */
    @Transactional(readOnly = true)
    public Page<TransactionSummary> findHistory(UUID walletId, HistoryFilter filter, Pageable page) {
        List<String> types = names(filter.type(), TransactionType.values());
        List<String> statuses = names(filter.status(), TransactionStatus.values());
        long offset = page.getOffset();

        List<TransactionSummary> content = transactions
                .findHistory(
                        walletId,
                        types,
                        statuses,
                        filter.from(),
                        filter.until(),
                        page.getPageSize(),
                        offset,
                        offset + page.getPageSize())
                .stream()
                .map(TransactionSummary::from)
                .toList();
        long total = transactions.countHistory(walletId, types, statuses, filter.from(), filter.until());
        return new PageImpl<>(content, page, total);
    }

    /** Empty if the transaction does not exist, or if this wallet took no part in it. */
    @Transactional(readOnly = true)
    public Optional<TransactionSummary> findForWallet(UUID transactionId, UUID walletId) {
        return transactions
                .findById(transactionId)
                .filter(transaction -> transaction.getFromWalletId().equals(walletId)
                        || transaction.getToWalletId().equals(walletId))
                .map(TransactionSummary::from);
    }

    /** Without a filter, the query gets every value. */
    private static List<String> names(Enum<?> wanted, Enum<?>[] all) {
        return wanted != null
                ? List.of(wanted.name())
                : Arrays.stream(all).map(Enum::name).toList();
    }
}
