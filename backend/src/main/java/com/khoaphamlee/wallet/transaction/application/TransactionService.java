package com.khoaphamlee.wallet.transaction.application;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.transaction.domain.ReferenceCode;
import com.khoaphamlee.wallet.transaction.domain.Transaction;
import com.khoaphamlee.wallet.transaction.infra.TransactionRepository;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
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
}
