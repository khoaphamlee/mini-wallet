package com.khoaphamlee.wallet.payment.infra;

import com.khoaphamlee.wallet.payment.domain.PaymentOrder;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, UUID> {

    Optional<PaymentOrder> findByTransactionId(UUID transactionId);
}
