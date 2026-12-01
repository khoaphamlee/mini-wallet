package com.khoaphamlee.wallet.payment.infra;

import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, UUID> {

    Optional<PaymentOrder> findByTransactionId(UUID transactionId);

    /**
     * Locks the order row until the transaction ends. A second callback for the same order waits here,
     * then reads the status that the first one saved.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM PaymentOrder o WHERE o.id = :id")
    Optional<PaymentOrder> findByIdForUpdate(@Param("id") UUID id);
}
