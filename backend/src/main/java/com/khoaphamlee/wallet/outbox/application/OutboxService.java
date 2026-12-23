package com.khoaphamlee.wallet.outbox.application;

import com.khoaphamlee.wallet.outbox.domain.OutboxEvent;
import com.khoaphamlee.wallet.outbox.infra.OutboxEventRepository;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saves events next to the change they describe (ADR 0004).
 *
 * <p>The database and RabbitMQ have no common transaction. Publishing directly could lose an event, or
 * announce a transfer that was rolled back. An event in the same database transaction is saved exactly
 * when the money moves, and is published afterwards.
 */
@Service
public class OutboxService {

    private static final String TRANSACTION = "TRANSACTION";

    private final OutboxEventRepository events;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public OutboxService(OutboxEventRepository events, JsonMapper jsonMapper, Clock clock) {
        this.events = events;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * Saves an event about a transaction, inside the caller's database transaction.
     *
     * @param eventType the name that consumers know. Never rename one that is in use.
     * @param payload written as JSON. It leaves the application, so it must not contain secrets or email
     *     addresses; ids of users are enough.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String eventType, UUID transactionId, Object payload) {
        events.save(OutboxEvent.of(
                TRANSACTION, transactionId, eventType, jsonMapper.writeValueAsString(payload), clock.instant()));
    }
}
