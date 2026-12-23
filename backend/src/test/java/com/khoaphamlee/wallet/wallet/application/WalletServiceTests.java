package com.khoaphamlee.wallet.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.wallet.domain.WalletStatus;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WalletServiceTests {

    @Autowired
    private WalletService walletService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    /** The test has no transaction, so {@code MANDATORY} must reject the call before any SQL runs. */
    @Test
    void createForFailsOutsideATransaction() {
        assertThatThrownBy(() -> walletService.createFor(UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void systemWalletCannotBeLocked() {
        UUID systemWallet = walletService.getSystemTopupWalletId();

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(
                        status -> walletService.changeStatus(systemWallet, WalletStatus.LOCKED)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.WALLET_NOT_FOUND));
    }
}
