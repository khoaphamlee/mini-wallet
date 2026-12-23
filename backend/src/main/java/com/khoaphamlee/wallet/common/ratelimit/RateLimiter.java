package com.khoaphamlee.wallet.common.ratelimit;

import com.khoaphamlee.wallet.common.error.RateLimitExceededException;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Counts requests in token buckets in Redis, shared by all instances of the application (BR-14).
 *
 * <p>A bucket starts full. Each request takes one token, and all tokens come back one minute after the
 * first request. If Redis is down or does not answer within the timeout in {@code application.yaml},
 * every request is allowed (ADR 0008).
 */
@Component
public class RateLimiter {

    private static final Duration PERIOD = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final StringRedisTemplate redis;
    private final TimeMeter timeMeter;

    public RateLimiter(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.timeMeter = new ClockTimeMeter(clock);
    }

    /**
     * Takes one token.
     *
     * @param client the IP address or user id the limit is counted for
     * @throws RateLimitExceededException if no token is left
     */
    public void check(RateLimit limit, String client) {
        ConsumptionProbe probe;
        try {
            probe = redis.execute((RedisCallback<ConsumptionProbe>) connection -> takeToken(connection, limit, client));
        } catch (RuntimeException ex) {
            log.warn("Rate limit check in Redis failed, allowing the request: {}", ex.toString());
            return;
        }
        if (!probe.isConsumed()) {
            // Rounded up: a client that waits this long must not be refused again.
            long seconds = Math.ceilDiv(probe.getNanosToWaitForRefill(), TimeUnit.SECONDS.toNanos(1));
            throw new RateLimitExceededException(seconds);
        }
    }

    private ConsumptionProbe takeToken(RedisConnection connection, RateLimit limit, String client) {
        // Bucket4j has no support for Spring Data, so it gets the Lettuce connection behind it.
        @SuppressWarnings("unchecked")
        var commands = (RedisAsyncCommands<byte[], byte[]>) connection.getNativeConnection();
        byte[] key = ("rate:" + limit + ":" + client).getBytes(StandardCharsets.UTF_8);

        return Bucket4jLettuce.casBasedBuilder(commands)
                .clientClock(timeMeter)
                // A bucket that is full again needs no memory: a missing one counts as full.
                .expirationAfterWrite(
                        ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(1)))
                .build()
                .getProxy(key, () -> configuration(limit))
                .tryConsumeAndReturnRemaining(1);
    }

    private static BucketConfiguration configuration(RateLimit limit) {
        return BucketConfiguration.builder()
                .addLimit(
                        bandwidth -> bandwidth.capacity(limit.perMinute()).refillIntervally(limit.perMinute(), PERIOD))
                .build();
    }

    /** Lets tests control the time through the {@link Clock} bean, like everywhere else. */
    private record ClockTimeMeter(Clock clock) implements TimeMeter {

        @Override
        public long currentTimeNanos() {
            return TimeUnit.MILLISECONDS.toNanos(clock.millis());
        }

        @Override
        public boolean isWallClockBased() {
            return true;
        }
    }
}
