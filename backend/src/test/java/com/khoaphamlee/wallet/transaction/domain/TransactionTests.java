package com.khoaphamlee.wallet.transaction.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** BR-07: a completed transaction never changes again. */
class TransactionTests {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void successfulTransactionCannotChange() {
        Transaction transaction = pendingTopup();
        transaction.succeed(NOW);

        assertThatThrownBy(() -> transaction.fail(FailureReason.PAYMENT_FAILED, NOW.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transaction.succeed(NOW.plusSeconds(1))).isInstanceOf(IllegalStateException.class);

        assertThat(transaction.getStatus()).isEqualTo(TransactionStatus.SUCCESS);
        assertThat(transaction.getFailureReason()).isNull();
        assertThat(transaction.getCompletedAt()).isEqualTo(NOW);
    }

    @Test
    void failedTransactionCannotSucceedLater() {
        Transaction transaction = pendingTopup();
        transaction.fail(FailureReason.PAYMENT_EXPIRED, NOW);

        assertThatThrownBy(() -> transaction.succeed(NOW)).isInstanceOf(IllegalStateException.class);

        assertThat(transaction.getStatus()).isEqualTo(TransactionStatus.FAILED);
        assertThat(transaction.getFailureReason()).isEqualTo(FailureReason.PAYMENT_EXPIRED);
    }

    private static Transaction pendingTopup() {
        return Transaction.pendingTopup(
                "TX261201TEST", UUID.randomUUID(), UUID.randomUUID(), 50_000, UUID.randomUUID(), UUID.randomUUID(), "");
    }
}
