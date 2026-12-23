package com.khoaphamlee.wallet;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.khoaphamlee.wallet.auth.application.LoginService;
import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.RegistrationService;
import com.khoaphamlee.wallet.auth.application.TokenRefreshService;
import com.khoaphamlee.wallet.auth.domain.User;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.payment.application.PaymentCallback;
import com.khoaphamlee.wallet.payment.application.PaymentCallbackService;
import com.khoaphamlee.wallet.payment.application.TopupExpiryJob;
import com.khoaphamlee.wallet.payment.application.TopupService;
import com.khoaphamlee.wallet.payment.domain.PaymentResult;
import com.khoaphamlee.wallet.transfer.application.TransferCommand;
import com.khoaphamlee.wallet.transfer.application.TransferService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What is counted, and what is not. Other tests use the same registry, so each test compares the value
 * before and after.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class MetricsTests {

    private static final String PASSWORD = "Password1";
    private static final String PIN = "123456";
    private static final long AMOUNT = 50_000;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private PinService pinService;

    @Autowired
    private LoginService loginService;

    @Autowired
    private TokenRefreshService tokenRefreshService;

    @Autowired
    private TransferService transferService;

    @Autowired
    private TopupService topupService;

    @Autowired
    private PaymentCallbackService callbackService;

    @Autowired
    private TopupExpiryJob topupExpiryJob;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        alice = registrationService.register(randomEmail(), randomPhone(), "Alice", PASSWORD);
        bob = registrationService.register(randomEmail(), randomPhone(), "Bob", PASSWORD);
        pinService.change(alice.getId(), null, PIN);
        jdbcTemplate.update("UPDATE wallets SET balance = 100000 WHERE user_id = ?", alice.getId());
    }

    @Test
    void repeatedTransferIsCountedOnce() {
        double transfers = transfers("SUCCESS");
        double amount = registry.get("wallet.transfer.amount").summary().totalAmount();
        UUID key = UUID.randomUUID();

        transfer(key, AMOUNT, PIN);
        transfer(key, AMOUNT, PIN);

        assertThat(transfers("SUCCESS") - transfers).isEqualTo(1);
        assertThat(registry.get("wallet.transfer.amount").summary().totalAmount() - amount)
                .isEqualTo(AMOUNT);
    }

    @Test
    void refusedTransfersAreCountedByErrorCode() {
        double transfers = transfers("SUCCESS");
        double wrongPins = transfers("INVALID_PIN");
        double tooPoor = transfers("INSUFFICIENT_BALANCE");

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> transfer(UUID.randomUUID(), AMOUNT, "654321"));
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> transfer(UUID.randomUUID(), 100_001, PIN));

        assertThat(transfers("INVALID_PIN") - wrongPins).isEqualTo(1);
        assertThat(transfers("INSUFFICIENT_BALANCE") - tooPoor).isEqualTo(1);
        assertThat(transfers("SUCCESS")).isEqualTo(transfers);
    }

    @Test
    void topupIsCountedWhenItIsFinished() {
        double succeeded = topups("SUCCESS");
        UUID orderId = createTopup();
        assertThat(topups("SUCCESS")).isEqualTo(succeeded);

        // Gateways repeat their callbacks.
        callbackService.handle(paid(orderId));
        callbackService.handle(paid(orderId));

        assertThat(topups("SUCCESS") - succeeded).isEqualTo(1);
    }

    @Test
    void expiredTopupIsCounted() {
        double expired = topups("PAYMENT_EXPIRED");
        UUID orderId = createTopup();
        jdbcTemplate.update("UPDATE payment_orders SET expires_at = now() - interval '1 minute' WHERE id = ?", orderId);

        topupExpiryJob.expireUnpaidTopups();

        assertThat(topups("PAYMENT_EXPIRED")).isGreaterThan(expired);
    }

    @Test
    void topupThatIsRolledBackIsNotCounted() {
        double succeeded = topups("SUCCESS");
        UUID orderId = createTopup();

        transactionTemplate.executeWithoutResult(status -> {
            callbackService.handle(paid(orderId));
            status.setRollbackOnly();
        });

        assertThat(topups("SUCCESS")).isEqualTo(succeeded);
    }

    /** The failed login throws, but its audit entry is saved, so it counts. */
    @Test
    void attacksAreCounted() {
        double failedLogins = auditEvents("LOGIN_FAILED");
        double reusedTokens = auditEvents("REFRESH_TOKEN_REUSED");

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> loginService.login(alice.getEmail(), "Wrong-password1"));
        String refreshToken = loginService.login(alice.getEmail(), PASSWORD).refreshToken();
        tokenRefreshService.refresh(refreshToken);
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> tokenRefreshService.refresh(refreshToken));

        assertThat(auditEvents("LOGIN_FAILED") - failedLogins).isEqualTo(1);
        assertThat(auditEvents("REFRESH_TOKEN_REUSED") - reusedTokens).isEqualTo(1);
    }

    private void transfer(UUID key, long amount, String pin) {
        transferService.transfer(new TransferCommand(alice.getId(), key, bob.getPhone(), amount, null, pin));
    }

    private UUID createTopup() {
        return topupService
                .create(alice.getId(), UUID.randomUUID(), AMOUNT)
                .order()
                .getId();
    }

    private static PaymentCallback paid(UUID orderId) {
        return new PaymentCallback(orderId, "MOCK-" + orderId, AMOUNT, PaymentResult.SUCCESS, "{}");
    }

    private double transfers(String result) {
        return registry.counter("wallet.transfers", "result", result).count();
    }

    private double topups(String result) {
        return registry.get("wallet.topups").tag("result", result).counter().count();
    }

    private double auditEvents(String action) {
        return registry.get("wallet.audit.events")
                .tag("action", action)
                .counter()
                .count();
    }
}
