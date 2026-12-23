package com.khoaphamlee.wallet.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** BR-06: five wrong PINs in a row lock the PIN for 15 minutes. */
class UserPinTests {

    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");
    private static final Instant LOCK_END = NOW.plus(Duration.ofMinutes(15));

    private final User user = User.register("user@example.com", "+84912345678", "Test User", "hash");

    @Test
    void onlyTheFifthWrongPinLocks() {
        recordWrongPins(4, NOW);
        assertThat(user.isPinLockedAt(NOW)).isFalse();

        recordWrongPins(1, NOW);
        assertThat(user.isPinLockedAt(NOW)).isTrue();
    }

    @Test
    void lockEndsAfterExactly15Minutes() {
        recordWrongPins(5, NOW);

        assertThat(user.isPinLockedAt(LOCK_END.minusMillis(1))).isTrue();
        assertThat(user.isPinLockedAt(LOCK_END)).isFalse();
    }

    @Test
    void correctPinResetsTheCounter() {
        recordWrongPins(4, NOW);
        user.recordCorrectPin();
        recordWrongPins(4, NOW);

        assertThat(user.isPinLockedAt(NOW)).isFalse();
    }

    @Test
    void userGetsFiveNewAttemptsAfterALock() {
        recordWrongPins(5, NOW);

        recordWrongPins(4, LOCK_END);
        assertThat(user.isPinLockedAt(LOCK_END)).isFalse();

        recordWrongPins(1, LOCK_END);
        assertThat(user.isPinLockedAt(LOCK_END)).isTrue();
    }

    @Test
    void lockedPinCannotBeChecked() {
        recordWrongPins(5, NOW);

        assertThatThrownBy(() -> user.recordWrongPin(NOW)).isInstanceOf(IllegalStateException.class);
        assertThat(user.getPinLockedUntil()).isEqualTo(LOCK_END);
    }

    private void recordWrongPins(int count, Instant now) {
        for (int i = 0; i < count; i++) {
            user.recordWrongPin(now);
        }
    }
}
