package com.khoaphamlee.wallet.wallet.infra;

import com.khoaphamlee.wallet.wallet.domain.Wallet;
import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import com.khoaphamlee.wallet.wallet.domain.WalletType;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WalletRepository extends JpaRepository<Wallet, UUID> {

    Optional<Wallet> findByUserId(UUID userId);

    Optional<Wallet> findByCode(String code);

    Optional<Wallet> findByIdAndType(UUID id, WalletType type);

    boolean existsByUserIdAndStatus(UUID userId, WalletStatus status);

    /**
     * Locks the wallet row until the transaction ends (ADR 0003). Do not load the same wallet earlier in
     * the transaction: Hibernate could return that older copy with an outdated balance.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM Wallet w WHERE w.id = :id")
    Optional<Wallet> findByIdForUpdate(@Param("id") UUID id);
}
