package com.khoaphamlee.wallet.wallet.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.IllegalTransactionStateException;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WalletServiceTests {

    @Autowired
    private WalletService walletService;

    /** The test has no transaction, so {@code MANDATORY} must reject the call before any SQL runs. */
    @Test
    void createForFailsOutsideATransaction() {
        assertThatThrownBy(() -> walletService.createFor(UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
