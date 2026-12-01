package com.khoaphamlee.wallet.transaction.infra;

import com.khoaphamlee.wallet.transaction.domain.Transaction;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    Optional<Transaction> findByCreatedByAndIdempotencyKey(UUID createdBy, UUID idempotencyKey);
}
