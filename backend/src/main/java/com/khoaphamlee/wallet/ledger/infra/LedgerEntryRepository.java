package com.khoaphamlee.wallet.ledger.infra;

import com.khoaphamlee.wallet.ledger.domain.LedgerEntry;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/**
 * Extends the empty {@link Repository} instead of {@code JpaRepository}, which would add {@code
 * delete} methods. Only the methods declared here exist, so deleting an entry does not compile.
 */
public interface LedgerEntryRepository extends Repository<LedgerEntry, Long> {

    <S extends LedgerEntry> List<S> saveAll(Iterable<S> entries);

    Optional<LedgerEntry> findByTransactionIdAndWalletId(UUID transactionId, UUID walletId);

    List<LedgerEntry> findByWalletIdAndTransactionIdIn(UUID walletId, Collection<UUID> transactionIds);
}
