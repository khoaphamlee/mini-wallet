package com.khoaphamlee.wallet.wallet.infra;

import com.khoaphamlee.wallet.wallet.domain.Wallet;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WalletRepository extends JpaRepository<Wallet, UUID> {

    Optional<Wallet> findByUserId(UUID userId);

    Optional<Wallet> findByCode(String code);
}
