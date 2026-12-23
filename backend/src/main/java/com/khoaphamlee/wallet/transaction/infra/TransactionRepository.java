package com.khoaphamlee.wallet.transaction.infra;

import com.khoaphamlee.wallet.transaction.domain.Transaction;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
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

    /**
     * One page of the transactions that this wallet sent or received, newest first.
     *
     * <p>Two queries joined with {@code UNION ALL}, so that each one reads its first rows from its own
     * index. With {@code from_wallet_id = ? OR to_wallet_id = ?} PostgreSQL reads and sorts everything
     * (measured in {@code docs/performance.md}). No row appears twice, because the two wallets of a
     * transaction always differ. {@code id} only decides the order of rows with the same time, so that
     * no row is repeated or skipped between two pages.
     *
     * @param end {@code offset + size}: how many rows of one direction the page can need at most
     */
    @Query(nativeQuery = true, value = """
            SELECT * FROM (
                (SELECT * FROM transactions
                 WHERE from_wallet_id = :walletId AND type IN (:types) AND status IN (:statuses)
                   AND created_at >= :from AND created_at < :until
                 ORDER BY created_at DESC, id DESC LIMIT :end)
                UNION ALL
                (SELECT * FROM transactions
                 WHERE to_wallet_id = :walletId AND type IN (:types) AND status IN (:statuses)
                   AND created_at >= :from AND created_at < :until
                 ORDER BY created_at DESC, id DESC LIMIT :end)
            ) AS history
            ORDER BY created_at DESC, id DESC LIMIT :size OFFSET :offset
            """)
    List<Transaction> findHistory(
            @Param("walletId") UUID walletId,
            @Param("types") Collection<String> types,
            @Param("statuses") Collection<String> statuses,
            @Param("from") Instant from,
            @Param("until") Instant until,
            @Param("size") int size,
            @Param("offset") long offset,
            @Param("end") long end);

    /** How many rows {@link #findHistory} has on all pages. */
    @Query(nativeQuery = true, value = """
            SELECT (SELECT count(*) FROM transactions
                    WHERE from_wallet_id = :walletId AND type IN (:types) AND status IN (:statuses)
                      AND created_at >= :from AND created_at < :until)
                 + (SELECT count(*) FROM transactions
                    WHERE to_wallet_id = :walletId AND type IN (:types) AND status IN (:statuses)
                      AND created_at >= :from AND created_at < :until)
            """)
    long countHistory(
            @Param("walletId") UUID walletId,
            @Param("types") Collection<String> types,
            @Param("statuses") Collection<String> statuses,
            @Param("from") Instant from,
            @Param("until") Instant until);
}
