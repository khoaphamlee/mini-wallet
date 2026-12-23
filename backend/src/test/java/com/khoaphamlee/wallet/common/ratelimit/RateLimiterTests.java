package com.khoaphamlee.wallet.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.common.error.RateLimitExceededException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** The token buckets of BR-14, with a real Redis and a clock that the test moves. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RateLimiterTests {

    @Autowired
    private StringRedisTemplate redis;

    private final TestClock clock = new TestClock();
    private final String client = UUID.randomUUID().toString();
    private RateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        rateLimiter = new RateLimiter(redis, clock);
    }

    @Test
    void allTokensComeBackOneMinuteAfterTheFirstRequest() {
        use(RateLimit.LOGIN, 1);
        clock.advance(Duration.ofSeconds(20));
        use(RateLimit.LOGIN, 4);

        assertThat(refused(RateLimit.LOGIN, client).retryAfterSeconds()).isEqualTo(40);
        clock.advance(Duration.ofMillis(38_500));
        assertThat(refused(RateLimit.LOGIN, client).retryAfterSeconds()).isEqualTo(2); // 1.5 seconds, rounded up

        clock.advance(Duration.ofMillis(1_500));
        use(RateLimit.LOGIN, 5);
        assertThat(refused(RateLimit.LOGIN, client).retryAfterSeconds()).isEqualTo(60);
    }

    @Test
    void clientsAndLimitsAreCountedSeparately() {
        use(RateLimit.LOGIN, 5);
        refused(RateLimit.LOGIN, client);

        assertThatCode(() -> rateLimiter.check(RateLimit.LOGIN, "other-" + client))
                .doesNotThrowAnyException();
        assertThatCode(() -> rateLimiter.check(RateLimit.REGISTER, client)).doesNotThrowAnyException();
    }

    /** Each limiter stands for one instance of the application. */
    @Test
    void parallelRequestsToTwoInstancesShareOneLimit() throws Exception {
        RateLimiter otherInstance = new RateLimiter(redis, clock);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(40)) {
            var results = IntStream.range(0, 40)
                    .mapToObj(i -> executor.submit((Callable<Boolean>) () -> {
                        start.await();
                        try {
                            (i % 2 == 0 ? rateLimiter : otherInstance).check(RateLimit.TRANSFER, client);
                            return true;
                        } catch (RateLimitExceededException ex) {
                            return false;
                        }
                    }))
                    .toList();
            start.countDown();

            int allowed = 0;
            for (var result : results) {
                allowed += result.get() ? 1 : 0;
            }
            assertThat(allowed).isEqualTo(10);
        }
    }

    @Test
    void bucketIsDeletedFromRedisOnceItIsFullAgain() {
        use(RateLimit.LOGIN, 1);

        assertThat(redis.getExpire("rate:LOGIN:" + client, TimeUnit.SECONDS)).isBetween(50L, 61L);
    }

    /** Redis accepts connections but does not answer: allow the request after a short timeout. */
    @Test
    void hangingRedisDoesNotStopRequests() {
        use(RateLimit.LOGIN, 5);
        // Longer than the 1 s timeout.
        redis.execute(connection -> connection.execute("CLIENT", "PAUSE".getBytes(), "4000".getBytes()), true);
        try {
            long start = System.nanoTime();
            assertThatCode(() -> rateLimiter.check(RateLimit.LOGIN, client)).doesNotThrowAnyException();
            // Shorter than the pause, so the request did not simply wait for Redis to come back.
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_500));
        } finally {
            waitForRedis();
        }
    }

    private void use(RateLimit limit, int requests) {
        for (int i = 0; i < requests; i++) {
            rateLimiter.check(limit, client);
        }
    }

    private RateLimitExceededException refused(RateLimit limit, String client) {
        RateLimitExceededException ex =
                catchThrowableOfType(RateLimitExceededException.class, () -> rateLimiter.check(limit, client));
        assertThat(ex).isNotNull();
        return ex;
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

    private static class TestClock extends Clock {

        private Instant now = Instant.parse("2026-12-23T03:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }
}
