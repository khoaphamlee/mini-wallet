package com.khoaphamlee.wallet.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** The Redis layer of idempotency (US-09, BR-10), with a real Redis. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class IdempotencyServiceTests {

    private static final Answer ANSWER = new Answer("TX1", 30_000, Instant.parse("2026-12-23T03:00:00.123456Z"), null);

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private StringRedisTemplate redis;

    private final UUID userId = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final String redisKey = "idem:" + userId + ":" + key;
    private final AtomicInteger runs = new AtomicInteger();

    @Test
    void repeatedRequestGetsTheStoredResponseWithoutRunningAgain() {
        assertThat(execute("hash", this::succeed)).isEqualTo(ANSWER);
        assertThat(execute("hash", this::succeed)).isEqualTo(ANSWER);

        assertThat(runs).hasValue(1);
        assertThat(secondsToLive()).isBetween(86_340L, 86_400L);
    }

    @Test
    void keyIsClaimedForOneMinuteWhileTheRequestRuns() {
        execute("hash", () -> {
            assertThat(secondsToLive()).isBetween(50L, 60L);
            assertFailsWith(ErrorCode.DUPLICATE_REQUEST, () -> execute("hash", this::succeed));
            assertFailsWith(ErrorCode.IDEMPOTENCY_KEY_REUSED, () -> execute("other hash", this::succeed));
            return succeed();
        });

        assertThat(runs).hasValue(1);
    }

    @Test
    void finishedKeyCannotBeUsedForAnotherRequest() {
        execute("hash", this::succeed);

        assertFailsWith(ErrorCode.IDEMPOTENCY_KEY_REUSED, () -> execute("other hash", this::succeed));
        assertThat(runs).hasValue(1);
    }

    @Test
    void failedRequestFreesTheKey() {
        assertFailsWith(
                ErrorCode.INVALID_PIN,
                () -> execute("hash", () -> {
                    throw new BusinessException(ErrorCode.INVALID_PIN);
                }));

        assertThat(redis.hasKey(redisKey)).isFalse();
        assertThat(execute("hash", this::succeed)).isEqualTo(ANSWER);
    }

    @Test
    void anotherUserCanUseTheSameKey() {
        execute("hash", this::succeed);

        idempotencyService.execute(UUID.randomUUID(), key, "other hash", Answer.class, this::succeed);

        assertThat(runs).hasValue(2);
    }

    /** The first request took longer than its claim, and a retry now owns the key. */
    @Test
    void slowRequestDoesNotTouchTheClaimOfARetry() {
        execute("hash", () -> {
            redis.opsForValue().set(redisKey, "claim of the retry");
            return succeed();
        });
        assertThat(redis.opsForValue().get(redisKey)).isEqualTo("claim of the retry");

        redis.delete(redisKey);
        assertFailsWith(
                ErrorCode.SERVICE_BUSY,
                () -> execute("hash", () -> {
                    redis.opsForValue().set(redisKey, "claim of the retry");
                    throw new BusinessException(ErrorCode.SERVICE_BUSY);
                }));
        assertThat(redis.opsForValue().get(redisKey)).isEqualTo("claim of the retry");
    }

    /** Redis accepts connections but does not answer: the request still runs, after a short timeout. */
    @Test
    void hangingRedisDoesNotStopTheRequest() {
        pauseRedis();
        try {
            long start = System.nanoTime();
            assertThat(execute("hash", this::succeed)).isEqualTo(ANSWER);
            // Shorter than the pause, so the request did not simply wait for Redis to come back.
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_500));
        } finally {
            waitForRedis();
        }

        assertThat(runs).hasValue(1);
    }

    /** The work is done, so failing to store the response must not look like a failed request. */
    @Test
    void successIsReturnedEvenIfItCannotBeStored() {
        try {
            assertThat(execute("hash", () -> {
                        pauseRedis();
                        return succeed();
                    }))
                    .isEqualTo(ANSWER);
        } finally {
            waitForRedis();
        }

        assertThat(runs).hasValue(1);
    }

    private Answer succeed() {
        runs.incrementAndGet();
        return ANSWER;
    }

    private Answer execute(String hash, Supplier<Answer> action) {
        return idempotencyService.execute(userId, key, hash, Answer.class, action);
    }

    private long secondsToLive() {
        return redis.getExpire(redisKey, TimeUnit.SECONDS);
    }

    /** Longer than the 1 s command timeout in application.yaml. */
    private void pauseRedis() {
        redis.execute(connection -> connection.execute("CLIENT", "PAUSE".getBytes(), "4000".getBytes()), true);
    }

    private void waitForRedis() {
        for (int attempt = 0; attempt < 10; attempt++) {
            try {
                redis.hasKey("ping");
                return;
            } catch (QueryTimeoutException ex) {
                // Still paused.
            }
        }
        throw new AssertionError("Redis did not come back");
    }

    private static void assertFailsWith(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(code));
    }

    private record Answer(String code, long amount, Instant createdAt, String note) {}
}
