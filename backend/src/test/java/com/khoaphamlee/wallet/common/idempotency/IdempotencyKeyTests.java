package com.khoaphamlee.wallet.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class IdempotencyKeyTests {

    @Test
    void acceptsUuidsInAnyCase() {
        UUID key = UUID.randomUUID();

        assertThat(IdempotencyKey.parse(key.toString())).isEqualTo(key);
        assertThat(IdempotencyKey.parse(key.toString().toUpperCase(Locale.ROOT)))
                .isEqualTo(key);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "abc", "1-1-1-1-1", "11111111-2222-3333-4444-55555555555g"})
    void rejectsMissingOrMalformedKeys(String header) {
        assertThatThrownBy(() -> IdempotencyKey.parse(header))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REQUIRED));
    }
}
