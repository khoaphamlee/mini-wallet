package com.khoaphamlee.wallet.transaction.infra;

import com.khoaphamlee.wallet.transaction.domain.Transaction;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    Optional<Transaction> findByCreatedByAndIdempotencyKey(UUID createdBy, UUID idempotencyKey);

    /** Uses the index on {@code (from_wallet_id, created_at)}. {@code SUM} of no rows is null, not 0. */
    @Query("""
            SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t
            WHERE t.fromWalletId = :fromWalletId
              AND t.type = com.khoaphamlee.wallet.transaction.domain.TransactionType.TRANSFER
              AND t.status = com.khoaphamlee.wallet.transaction.domain.TransactionStatus.SUCCESS
              AND t.createdAt >= :from
              AND t.createdAt < :until
            """)
    long sumSuccessfulTransfers(
            @Param("fromWalletId") UUID fromWalletId, @Param("from") Instant from, @Param("until") Instant until);
}
