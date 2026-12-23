package com.khoaphamlee.wallet.auth.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.auth.domain.PhoneNumber;
import com.khoaphamlee.wallet.auth.infra.UserRepository;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import com.khoaphamlee.wallet.wallet.application.WalletService;
import com.zaxxer.hikari.HikariDataSource;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** What is inside the transaction of a registration, and what is not. The replaced beans need their own context. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RegistrationTransactionTests {

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private UserRepository users;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private WalletService walletService;

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;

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

    /** BCrypt is slow on purpose. A connection held meanwhile is missing for every other request. */
    @Test
    void noDatabaseConnectionIsHeldWhileThePasswordIsHashed() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        AtomicInteger connectionsInUse = new AtomicInteger(-1);
        doAnswer(invocation -> {
                    connectionsInUse.set(pool.getHikariPoolMXBean().getActiveConnections());
                    return invocation.callRealMethod();
                })
                .when(passwordEncoder)
                .encode(any());

        registrationService.register(randomEmail(), randomPhone(), "Test User", "Password1");

        assertThat(connectionsInUse).hasValue(0);
    }

    /** The email contains the name of the other constraint, and PostgreSQL repeats the email in its message. */
    @Test
    void duplicateEmailIsRecognisedByTheConstraintAndNotByTheMessage() {
        String email = "users_phone_key-" + randomEmail();
        anotherRequestRegistersFirst(email, randomPhone());

        assertThatThrownBy(() -> registrationService.register(email, randomPhone(), "Test User", "Password1"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS));
    }

    @Test
    void duplicatePhoneIsReportedWhenAnotherRequestWins() {
        String phone = randomPhone();
        anotherRequestRegistersFirst(randomEmail(), phone);

        assertThatThrownBy(() -> registrationService.register(randomEmail(), phone, "Test User", "Password1"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.PHONE_ALREADY_EXISTS));
    }

    /** Hashing happens after the duplicate checks, so a user saved at that moment gets past them. */
    private void anotherRequestRegistersFirst(String email, String phone) {
        doAnswer(invocation -> {
                    jdbcTemplate.update("""
                            INSERT INTO users (email, phone, full_name, password_hash, role, status)
                            VALUES (?, ?, 'Faster User', 'hash', 'CUSTOMER', 'ACTIVE')
                            """, email, PhoneNumber.normalize(phone));
                    return invocation.callRealMethod();
                })
                .when(passwordEncoder)
                .encode(any());
    }
}
