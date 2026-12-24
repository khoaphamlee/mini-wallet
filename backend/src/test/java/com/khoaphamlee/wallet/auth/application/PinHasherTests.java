package com.khoaphamlee.wallet.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.auth.infra.PinProperties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** ADR 0010: a copy of the database is not enough to guess a PIN. */
class PinHasherTests {

    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_USER = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private final PinHasher hasher = hasherWithKey("a-key-that-is-only-used-in-this-test");

    @Test
    void onlyTheCorrectPinMatches() {
        String hash = hasher.hash(USER, "001234");

        assertThat(hasher.matches(USER, "001234", hash)).isTrue();
        assertThat(hasher.matches(USER, "001235", hash)).isFalse();
        assertThat(hasher.matches(USER, "1234", hash)).isFalse();
    }

    @Test
    void hashFitsTheColumnAndDiffersEveryTime() {
        String hash = hasher.hash(USER, "123456");

        assertThat(hash).matches("[0-9a-f]{8}:\\$2a\\$08\\$.{53}").hasSizeLessThanOrEqualTo(100);
        assertThat(hasher.hash(USER, "123456")).isNotEqualTo(hash);
    }

    /** What somebody with a copy of the database, but without the key, can try. */
    @Test
    void pinCannotBeGuessedWithoutTheKey() {
        String hash = hasher.hash(USER, "123456");

        assertThat(new BCryptPasswordEncoder().matches("123456", hash.substring(hash.indexOf('$'))))
                .isFalse();
    }

    /** Otherwise somebody who can write to the database could give another user their own PIN. */
    @Test
    void hashOfAnotherUserDoesNotMatch() {
        assertThat(hasher.matches(OTHER_USER, "123456", hasher.hash(USER, "123456")))
                .isFalse();
    }

    /** With "false" as the answer, a wrong setting would lock the PINs of all users. */
    @Test
    void anotherKeyIsAnErrorAndNotAWrongPin() {
        String hash =
                hasherWithKey("another-key-that-is-only-used-in-this-test").hash(USER, "123456");

        assertThatThrownBy(() -> hasher.matches(USER, "123456", hash)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void hashFromBeforeTheKeyStillWorks() {
        String oldHash = new BCryptPasswordEncoder().encode("123456");

        assertThat(hasher.isWithoutKey(oldHash)).isTrue();
        assertThat(hasher.matches(USER, "123456", oldHash)).isTrue();
        assertThat(hasher.matches(USER, "654321", oldHash)).isFalse();
        assertThat(hasher.isWithoutKey(hasher.hash(USER, "123456"))).isFalse();
    }

    @Test
    void shortKeyIsRefusedAndTheKeyIsNeverPrinted() {
        assertThatThrownBy(() -> new PinProperties("too-short")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new PinProperties(null)).isInstanceOf(IllegalStateException.class);
        assertThat(new PinProperties("a-key-that-is-only-used-in-this-test")).hasToString("PinProperties[key=***]");
    }

    private static PinHasher hasherWithKey(String key) {
        return new PinHasher(new PinProperties(key));
    }
}
