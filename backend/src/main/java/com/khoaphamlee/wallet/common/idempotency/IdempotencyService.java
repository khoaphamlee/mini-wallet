package com.khoaphamlee.wallet.common.idempotency;

import com.khoaphamlee.wallet.common.error.BusinessException;
import com.khoaphamlee.wallet.common.error.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a request at most once per {@code Idempotency-Key} and replays its response (US-09, BR-10).
 *
 * <p>Redis is the fast first layer, not the guarantee. If it is down or loses data, requests still run,
 * and {@code UNIQUE (created_by, idempotency_key)} in PostgreSQL stops a duplicate (ADR 0007).
 */
@Service
public class IdempotencyService {

    /** Short, so a key is not blocked for long if the application dies while processing. */
    static final Duration PROCESSING_TTL = Duration.ofSeconds(60);

    /** BR-10. */
    static final Duration DONE_TTL = Duration.ofHours(24);

    /** Saves the value only if the key is free. Returns null then, or else the value already there. */
    private static final RedisScript<String> CLAIM = new DefaultRedisScript<>(
            "return redis.call('SET', KEYS[1], ARGV[1], 'NX', 'GET', 'PX', ARGV[2])", String.class);

    /**
     * The next two scripts change the key only while it still holds this request's own claim. A request
     * slower than {@link #PROCESSING_TTL} may have lost the key to a retry, whose claim must survive.
     */
    private static final RedisScript<Long> COMPLETE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
                return 1
            end
            return 0
            """, Long.class);

    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;

    public IdempotencyService(StringRedisTemplate redis, JsonMapper jsonMapper) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Runs the action, or returns the stored response if this request already succeeded. A failed action
     * frees the key, so the client can fix the problem and retry with the same key.
     *
     * @param requestHash identifies the content of the request, without secrets such as the PIN
     * @param action must itself refuse to do the work twice, because Redis may be unavailable
     * @throws BusinessException {@code DUPLICATE_REQUEST} while the first request is still running, or
     *     {@code IDEMPOTENCY_KEY_REUSED} if the key belongs to a request with other content
     */
    public <T> T execute(
            UUID userId, UUID idempotencyKey, String requestHash, Class<T> responseType, Supplier<T> action) {
        String key = "idem:" + userId + ":" + idempotencyKey;
        // The random owner makes every claim unique, even for two requests with the same content.
        String claim = jsonMapper.writeValueAsString(
                new Entry(Status.PROCESSING, requestHash, UUID.randomUUID().toString(), null));

        Entry existing;
        try {
            String value = redis.execute(CLAIM, List.of(key), claim, millis(PROCESSING_TTL));
            existing = value == null ? null : jsonMapper.readValue(value, Entry.class);
        } catch (DataAccessException | JacksonException ex) {
            log.warn("Idempotency check in Redis failed, relying on the database: {}", ex.toString());
            return action.get();
        }
        if (existing != null) {
            return replay(existing, requestHash, responseType);
        }

        T response;
        try {
            response = action.get();
        } catch (RuntimeException | Error ex) {
            release(key, claim);
            throw ex;
        }
        complete(key, claim, requestHash, response);
        return response;
    }

    private <T> T replay(Entry existing, String requestHash, Class<T> responseType) {
        if (!existing.hash().equals(requestHash)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        if (existing.status() == Status.PROCESSING) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST);
        }
        return jsonMapper.treeToValue(existing.body(), responseType);
    }

    /** The money has already moved, so a Redis error here must not turn the success into an error. */
    private void complete(String key, String claim, String requestHash, Object response) {
        try {
            String done = jsonMapper.writeValueAsString(
                    new Entry(Status.DONE, requestHash, null, jsonMapper.valueToTree(response)));
            redis.execute(COMPLETE, List.of(key), claim, done, millis(DONE_TTL));
        } catch (DataAccessException | JacksonException ex) {
            log.warn("Could not store an idempotent response in Redis: {}", ex.toString());
        }
    }

    /** Must not hide the error of the action. The key expires by itself after {@link #PROCESSING_TTL}. */
    private void release(String key, String claim) {
        try {
            redis.execute(RELEASE, List.of(key), claim);
        } catch (DataAccessException ex) {
            log.warn("Could not release an idempotency key in Redis: {}", ex.toString());
        }
    }

    private static String millis(Duration duration) {
        return String.valueOf(duration.toMillis());
    }

    private enum Status {
        PROCESSING,
        DONE
    }

    /** The JSON value in Redis. {@code owner} is only set while processing, {@code body} only when done. */
    private record Entry(Status status, String hash, String owner, JsonNode body) {}
}
