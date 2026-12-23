package com.khoaphamlee.wallet.outbox.application;

import com.khoaphamlee.wallet.outbox.domain.OutboxEvent;
import com.khoaphamlee.wallet.outbox.domain.OutboxStatus;
import com.khoaphamlee.wallet.outbox.infra.OutboxEventRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes saved events to RabbitMQ (ADR 0004).
 *
 * <p>Every event arrives at least once. If the application stops after RabbitMQ has a message but before
 * the commit, the event is published again. Consumers recognise it by the message id.
 */
@Component
public class OutboxRelay {

    static final int BATCH_SIZE = 100;

    private static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(5);

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository events;
    private final RabbitTemplate rabbitTemplate;
    private final TopicExchange eventsExchange;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /** Only to log an outage once, and not every two seconds. */
    private volatile boolean brokerAvailable = true;

    public OutboxRelay(
            OutboxEventRepository events,
            RabbitTemplate rabbitTemplate,
            TopicExchange eventsExchange,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this.events = events;
        this.rabbitTemplate = rabbitTemplate;
        this.eventsExchange = eventsExchange;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /** The transaction keeps the row locks while RabbitMQ answers, so no other instance sends the same events. */
    @Scheduled(fixedDelay = 2, timeUnit = TimeUnit.SECONDS)
    public void publishNewEvents() {
        transactionTemplate.executeWithoutResult(status -> publishBatch());
    }

    /**
     * Sends the whole batch first and then waits for the answers, because waiting after every message
     * would take one round trip per event.
     *
     * <p>If RabbitMQ cannot be reached or does not answer, that is not the fault of an event: the attempt
     * is not counted, and the events wait until it is back. Otherwise an outage of 20 seconds would be
     * enough to give up all of them.
     */
    private void publishBatch() {
        List<OutboxEvent> batch = events.findNewForUpdate(BATCH_SIZE);
        if (batch.isEmpty()) {
            return;
        }

        Map<OutboxEvent, CorrelationData> sent = new LinkedHashMap<>();
        String outage = null;
        try {
            for (OutboxEvent event : batch) {
                sent.put(event, send(event));
            }
        } catch (AmqpException ex) {
            outage = ex.toString();
        }

        long deadline = System.nanoTime() + CONFIRM_TIMEOUT.toNanos();
        for (Map.Entry<OutboxEvent, CorrelationData> entry : sent.entrySet()) {
            CorrelationData.Confirm confirm = awaitConfirm(entry.getValue(), deadline - System.nanoTime());
            if (confirm == null) {
                outage = "no answer within " + CONFIRM_TIMEOUT.toSeconds() + " s";
            } else {
                saveResult(entry.getKey(), confirm, entry.getValue().getReturned() != null);
            }
        }
        logAvailability(outage);
    }

    private CorrelationData send(OutboxEvent event) {
        Message message = MessageBuilder.withBody(event.getPayload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setMessageId(event.getId().toString())
                .setType(event.getEventType())
                .build();
        CorrelationData correlation = new CorrelationData(event.getId().toString());
        rabbitTemplate.send(eventsExchange.getName(), event.getEventType(), message, correlation);
        return correlation;
    }

    /** @return null if RabbitMQ did not answer in time */
    private static CorrelationData.Confirm awaitConfirm(CorrelationData correlation, long nanos) {
        try {
            return correlation.getFuture().get(Math.max(nanos, 0), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            return null;
        } catch (InterruptedException ex) {
            // The application is stopping. The events stay NEW.
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException ex) {
            throw new IllegalStateException("A publisher confirm never fails", ex);
        }
    }

    /**
     * RabbitMQ also confirms a message that no queue wants, and then throws it away. It returns such a
     * message before the confirm, so both answers are needed.
     */
    private void saveResult(OutboxEvent event, CorrelationData.Confirm confirm, boolean returned) {
        if (confirm.ack() && !returned) {
            event.markSent(clock.instant());
            return;
        }

        event.recordFailedAttempt();
        String reason = returned ? "no queue for this event type" : confirm.reason();
        if (event.getStatus() == OutboxStatus.FAILED) {
            log.error(
                    "Gave up {} event {} after {} attempts: {}",
                    event.getEventType(),
                    event.getId(),
                    event.getAttempts(),
                    reason);
        } else {
            log.warn("Could not publish {} event {}: {}", event.getEventType(), event.getId(), reason);
        }
    }

    private void logAvailability(String outage) {
        if (outage != null && brokerAvailable) {
            log.warn("RabbitMQ is not available, events wait in the outbox: {}", outage);
        } else if (outage == null && !brokerAvailable) {
            log.info("RabbitMQ is available again");
        }
        brokerAvailable = outage == null;
    }
}
