package com.khoaphamlee.wallet.auth.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Separate class because {@code @MockitoBean} needs its own Spring context. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RegistrationRollbackTests {

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private UserRepository users;

    @MockitoBean
    private WalletService walletService;

    /** The user INSERT has already been flushed when the wallet fails, so only a rollback can remove it. */
    @Test
    void userIsNotSavedWhenWalletCreationFails() {
        String email = randomEmail();
        doThrow(new IllegalStateException("wallet creation failed"))
                .when(walletService)
                .createFor(any(UUID.class));

        assertThatThrownBy(() -> registrationService.register(email, randomPhone(), "Test User", "Password1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("wallet creation failed");

        verify(walletService).createFor(any(UUID.class));
        assertThat(users.existsByEmail(email)).isFalse();
    }
}
