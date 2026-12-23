package com.khoaphamlee.wallet.reconciliation.infra;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Compares wallets, transactions and the ledger with SQL, across the tables of three modules.
 *
 * <p>Each check is one statement on purpose. PostgreSQL gives a statement one consistent view of the
 * data, and money is moved in one database transaction, so a transfer is seen completely or not at all.
 * Reading the wallets first and the ledger later would report differences that do not exist.
 */
@Repository
public class ReconciliationRepository {

    /** Enough to find the cause. A bug that breaks every wallet must not fill the memory or the log. */
    public static final int MAX_DIFFERENCES = 100;

    private final JdbcClient jdbcClient;

    public ReconciliationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /** Customer wallets whose balance is not the sum of their ledger entries. */
    public List<WalletDifference> findWalletDifferences() {
        return jdbcClient
                .sql("""
                        SELECT w.id AS wallet_id, w.balance, COALESCE(SUM(l.amount), 0)::bigint AS ledger_sum
                        FROM wallets w
                        LEFT JOIN ledger_entries l ON l.wallet_id = w.id
                        WHERE w.type = 'USER'
                        GROUP BY w.id
                        HAVING w.balance <> COALESCE(SUM(l.amount), 0)
                        ORDER BY w.id
                        LIMIT :limit
                        """)
                .param("limit", MAX_DIFFERENCES)
                .query(WalletDifference.class)
                .list();
    }

    /**
     * Successful transactions without a balanced double entry, and other transactions that have ledger
     * entries although no money may have moved.
     */
    public List<TransactionDifference> findTransactionDifferences() {
        return jdbcClient
                .sql("""
                        SELECT t.id AS transaction_id, t.status, COUNT(l.id) AS entries,
                               COALESCE(SUM(l.amount), 0)::bigint AS ledger_sum
                        FROM transactions t
                        LEFT JOIN ledger_entries l ON l.transaction_id = t.id
                        GROUP BY t.id
                        HAVING (t.status = 'SUCCESS' AND (COUNT(l.id) < 2 OR SUM(l.amount) <> 0))
                            OR (t.status <> 'SUCCESS' AND COUNT(l.id) > 0)
                        ORDER BY t.id
                        LIMIT :limit
                        """)
                .param("limit", MAX_DIFFERENCES)
                .query(TransactionDifference.class)
                .list();
    }

    /** Zero in a correct double-entry ledger. */
    public long sumLedger() {
        return jdbcClient
                .sql("SELECT COALESCE(SUM(amount), 0)::bigint FROM ledger_entries")
                .query(Long.class)
                .single();
    }

    /**
     * Sets the balance of every system wallet to the sum of its entries (ADR 0005). Top-ups can go on:
     * they only take a {@code FOR KEY SHARE} lock on this row, which an UPDATE of the balance allows.
     */
    public void updateSystemWallets() {
        jdbcClient.sql("""
                        UPDATE wallets w
                        SET balance = (SELECT COALESCE(SUM(l.amount), 0) FROM ledger_entries l WHERE l.wallet_id = w.id),
                            updated_at = now()
                        WHERE w.type = 'SYSTEM'
                        """).update();
    }

    public record WalletDifference(UUID walletId, long balance, long ledgerSum) {}

    public record TransactionDifference(UUID transactionId, String status, long entries, long ledgerSum) {}
}
