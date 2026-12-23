package com.khoaphamlee.wallet.notification.infra;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Remembers which events a consumer has handled, in {@code processed_events}. */
@Repository
public class ProcessedEventRepository {

    private final JdbcClient jdbcClient;

    public ProcessedEventRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Saves the event, inside the caller's transaction. If the same event is being handled at this moment,
     * the INSERT waits until that transaction ends.
     *
     * @return false if this consumer has already handled the event
     */
    public boolean add(String consumer, UUID eventId, Instant now) {
        return jdbcClient
                        .sql("""
                                INSERT INTO processed_events (consumer, event_id, processed_at)
                                VALUES (:consumer, :eventId, :now)
                                ON CONFLICT DO NOTHING
                                """)
                        .param("consumer", consumer)
                        .param("eventId", eventId)
                        .param("now", now.atOffset(ZoneOffset.UTC))
                        .update()
                == 1;
    }
}
