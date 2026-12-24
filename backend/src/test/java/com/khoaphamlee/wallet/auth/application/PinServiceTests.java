package com.khoaphamlee.wallet.auth.application;

import static com.khoaphamlee.wallet.auth.AuthTestData.randomEmail;
import static com.khoaphamlee.wallet.auth.AuthTestData.randomPhone;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/** PIN checks as transfers will use them (BR-06), and requests that arrive at the same time. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PinServiceTests {

    private static final String PIN = "123456";
    private static final String WRONG_PIN = "654321";

    @Autowired
    private PinService pinService;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void correctPinIsAcceptedAndResetsTheCounter() {
        UUID userId = registerUserWithPin();
        verifyWrongPins(userId, 4);
        assertThat(failedAttempts(userId)).isEqualTo(4);

        pinService.verify(userId, PIN);

        assertThat(failedAttempts(userId)).isZero();
    }

    @Test
    void userWithoutPinGetsPinNotSet() {
        UUID userId = registerUser();

        assertFailsWith(ErrorCode.PIN_NOT_SET, () -> pinService.verify(userId, PIN));
        assertThat(failedAttempts(userId)).isZero();
    }

    @Test
    void fifthWrongPinLocksEvenTheCorrectPin() {
        UUID userId = registerUserWithPin();
        verifyWrongPins(userId, 4);

        assertFailsWith(ErrorCode.PIN_LOCKED, () -> pinService.verify(userId, WRONG_PIN));

        assertFailsWith(ErrorCode.PIN_LOCKED, () -> pinService.verify(userId, PIN));
    }

    @Test
    void pinWorksAgainAfterTheLockEnds() {
        UUID userId = registerUserWithPin();
        verifyWrongPins(userId, 4);
        assertFailsWith(ErrorCode.PIN_LOCKED, () -> pinService.verify(userId, WRONG_PIN));

        jdbcTemplate.update("UPDATE users SET pin_locked_until = now() - INTERVAL '1 second' WHERE id = ?", userId);

        assertThatCode(() -> pinService.verify(userId, PIN)).doesNotThrowAnyException();
        assertThat(failedAttempts(userId)).isZero();
    }

    /** Hashes from before ADR 0010 have no key. The correct PIN is needed to replace them. */
    @Test
    void oldHashIsReplacedAtTheFirstCorrectPin() {
        UUID userId = registerUser();
        String oldHash = new BCryptPasswordEncoder().encode(PIN);
        jdbcTemplate.update("UPDATE users SET pin_hash = ? WHERE id = ?", oldHash, userId);

        assertFailsWith(ErrorCode.INVALID_PIN, () -> pinService.verify(userId, WRONG_PIN));
        assertThat(pinHash(userId)).isEqualTo(oldHash);

        pinService.verify(userId, PIN);
        String newHash = pinHash(userId);
        assertThat(newHash).contains(":$2a$08$");

        pinService.verify(userId, PIN);
        assertThat(pinHash(userId)).isEqualTo(newHash);
        assertFailsWith(ErrorCode.INVALID_PIN, () -> pinService.verify(userId, WRONG_PIN));
    }

    /** A server with the wrong key must not lock its users. */
    @Test
    void hashOfAnotherKeyIsNotCountedAsAWrongPin() {
        UUID userId = registerUserWithPin();
        jdbcTemplate.update("UPDATE users SET pin_hash = 'ffffffff' || substr(pin_hash, 9) WHERE id = ?", userId);

        assertThatThrownBy(() -> pinService.verify(userId, PIN)).isInstanceOf(IllegalStateException.class);

        assertThat(failedAttempts(userId)).isZero();
    }

    /** Otherwise a caller that rolls back would give an attacker unlimited guesses. */
    @Test
    void wrongPinIsCountedEvenIfTheCallerRollsBack() {
        UUID userId = registerUserWithPin();

        assertFailsWith(
                ErrorCode.INVALID_PIN,
                () -> transactionTemplate.executeWithoutResult(status -> pinService.verify(userId, WRONG_PIN)));

        assertThat(failedAttempts(userId)).isEqualTo(1);
    }

    /** Without the row lock, all requests would read the same counter and get more than five guesses. */
    @Test
    void parallelWrongPinsAreAllCounted() throws Exception {
        UUID userId = registerUserWithPin();

        List<ErrorCode> results = runTogether(8, i -> pinService.verify(userId, WRONG_PIN));

        // Four plain errors, then the fifth guess locks the PIN and the other three are not checked.
        assertThat(results).filteredOn(ErrorCode.INVALID_PIN::equals).hasSize(4);
        assertThat(results).filteredOn(ErrorCode.PIN_LOCKED::equals).hasSize(4);
        assertThat(failedAttempts(userId)).isEqualTo(5);
    }

    /** The second request sees the PIN of the first one, so it cannot silently replace it. */
    @Test
    void onlyOneOfTwoParallelFirstPinsIsSaved() throws Exception {
        UUID userId = registerUser();
        String[] pins = {"111111", "222222"};

        List<ErrorCode> results = runTogether(2, i -> pinService.change(userId, null, pins[i]));

        assertThat(results).containsExactlyInAnyOrder(null, ErrorCode.VALIDATION_ERROR);
        String savedPin = pins[results.indexOf(null)];
        assertThatCode(() -> pinService.verify(userId, savedPin)).doesNotThrowAnyException();
    }

    /** Starts all calls at the same moment. Returns each call's error code, or null if it succeeded. */
    private static List<ErrorCode> runTogether(int count, IntConsumer call) throws Exception {
        CountDownLatch startTogether = new CountDownLatch(1);
        List<Future<ErrorCode>> futures = new ArrayList<>();
        List<ErrorCode> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(count)) {
            for (int i = 0; i < count; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    startTogether.await();
                    try {
                        call.accept(index);
                        return null;
                    } catch (BusinessException ex) {
                        return ex.errorCode();
                    }
                }));
            }
            startTogether.countDown();
            for (Future<ErrorCode> future : futures) {
                results.add(future.get());
            }
        }
        return results;
    }

    private void verifyWrongPins(UUID userId, int count) {
        for (int i = 0; i < count; i++) {
            assertFailsWith(ErrorCode.INVALID_PIN, () -> pinService.verify(userId, WRONG_PIN));
        }
    }

    private static void assertFailsWith(ErrorCode expected, Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(expected));
    }

    private UUID registerUserWithPin() {
        UUID userId = registerUser();
        pinService.change(userId, null, PIN);
        return userId;
    }

    private UUID registerUser() {
        return registrationService
                .register(randomEmail(), randomPhone(), "Test User", "Password1")
                .getId();
    }

    private String pinHash(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT pin_hash FROM users WHERE id = ?", String.class, userId);
    }

    private int failedAttempts(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT pin_failed_attempts FROM users WHERE id = ?", Integer.class, userId);
    }
}
