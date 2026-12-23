package com.khoaphamlee.wallet.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.khoaphamlee.wallet.PostgresConfiguration.DatabaseOwner;
import com.khoaphamlee.wallet.RabbitMqConfiguration;
import com.khoaphamlee.wallet.TestcontainersConfiguration;
import com.khoaphamlee.wallet.notification.infra.NotificationQueueConfig;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/** ADR 0004 with a real RabbitMQ. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, RabbitMqConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OutboxRelayTests {

    private static final String EVENT_TYPE = "TransferSucceeded";

    @Autowired
    private DatabaseOwner databaseOwner;

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private RabbitMQContainer rabbitMq;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        databaseOwner.jdbc().update("DELETE FROM outbox_events");
        amqpAdmin.purgeQueue(NotificationQueueConfig.QUEUE);
    }

    @Test
    void eventIsPublishedOnceAndMarkedAsSent() {
        UUID eventId = saveEvent(EVENT_TYPE);

        relay.publishNewEvents();
        relay.publishNewEvents();

        Message message = receive();
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo(eventId.toString());
        assertThat(message.getMessageProperties().getType()).isEqualTo(EVENT_TYPE);
        assertThat(message.getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(message.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(new String(message.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"note\": \"Ăn trưa\"}");
        assertThat(receive()).isNull();
        assertThat(event(eventId))
                .containsEntry("status", "SENT")
                .containsEntry("attempts", 0)
                .hasEntrySatisfying("sent_at", sentAt -> assertThat(sentAt).isNotNull());
    }

    /** RabbitMQ confirms a message without a queue and drops it, so the confirm alone is not enough. */
    @Test
    void eventWithoutAQueueIsGivenUpAfterTenAttempts(CapturedOutput output) {
        UUID unknown = saveEvent("NobodyListens");
        UUID normal = saveEvent(EVENT_TYPE);

        relay.publishNewEvents();

        assertThat(event(unknown)).containsEntry("status", "NEW").containsEntry("attempts", 1);
        assertThat(event(normal)).containsEntry("status", "SENT");

        for (int attempt = 2; attempt <= 10; attempt++) {
            relay.publishNewEvents();
        }
        relay.publishNewEvents();

        assertThat(event(unknown)).containsEntry("status", "FAILED").containsEntry("attempts", 10);
        assertThat(output.getAll().lines())
                .filteredOn(line -> line.contains("ERROR") && line.contains("Gave up NobodyListens event " + unknown))
                .hasSize(1);
        assertThat(gauge("wallet.outbox.events", "status", "FAILED")).isEqualTo(1);
        assertThat(gauge("wallet.outbox.oldest.waiting")).isZero();
    }

    @Test
    void eventsWaitWhileRabbitMqIsDown(CapturedOutput output) throws Exception {
        UUID eventId = saveEvent(EVENT_TYPE);
        rabbitmqctl("stop_app");
        try {
            for (int i = 0; i < 12; i++) {
                relay.publishNewEvents();
            }

            assertThat(event(eventId)).containsEntry("status", "NEW").containsEntry("attempts", 0);
            assertThat(output.getAll()).containsOnlyOnce("RabbitMQ is not available");
            assertThat(gauge("wallet.outbox.events", "status", "NEW")).isEqualTo(1);
            assertThat(gauge("wallet.outbox.oldest.waiting")).isPositive();
        } finally {
            rabbitmqctl("start_app");
        }

        relay.publishNewEvents();

        assertThat(event(eventId)).containsEntry("status", "SENT");
        assertThat(receive().getMessageProperties().getMessageId()).isEqualTo(eventId.toString());
        assertThat(output.getAll()).containsOnlyOnce("RabbitMQ is available again");
    }

    @Test
    void twoInstancesPublishEveryEventOnce() throws Exception {
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < OutboxRelay.BATCH_SIZE + 50; i++) {
            expected.add(saveEvent(EVENT_TYPE).toString());
        }

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<?>> results =
                    List.of(executor.submit(relay::publishNewEvents), executor.submit(relay::publishNewEvents));
            for (Future<?> result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        }
        relay.publishNewEvents(); // if both read at different moments, some can be left

        List<String> received = new ArrayList<>();
        for (Message message = receive(); message != null; message = receive()) {
            received.add(message.getMessageProperties().getMessageId());
        }
        assertThat(received).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void eventsLockedByAnotherInstanceAreSkipped() {
        UUID locked = saveEvent(EVENT_TYPE);
        UUID free = saveEvent(EVENT_TYPE);

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForList("SELECT id FROM outbox_events WHERE id = ? FOR UPDATE", locked);

                // Waiting for the lock would fail after 3 seconds (lock_timeout).
                assertThat(executor.submit(relay::publishNewEvents)).succeedsWithin(Duration.ofSeconds(10));
                assertThat(event(free)).containsEntry("status", "SENT");
                assertThat(event(locked)).containsEntry("status", "NEW");
            });
        }
    }

    private UUID saveEvent(String eventType) {
        UUID transactionId = UUID.randomUUID();
        transactionTemplate.executeWithoutResult(
                status -> outboxService.append(eventType, transactionId, Map.of("note", "Ăn trưa")));
        return jdbcTemplate.queryForObject(
                "SELECT id FROM outbox_events WHERE aggregate_id = ?", UUID.class, transactionId);
    }

    /** @return null if the queue stays empty */
    private Message receive() {
        return rabbitTemplate.receive(NotificationQueueConfig.QUEUE, 500);
    }

    private Map<String, Object> event(UUID id) {
        return jdbcTemplate.queryForMap("SELECT * FROM outbox_events WHERE id = ?", id);
    }

    private void rabbitmqctl(String command) throws Exception {
        ExecResult result = rabbitMq.execInContainer("rabbitmqctl", command);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }

    private double gauge(String name, String... tags) {
        return meterRegistry.get(name).tags(tags).gauge().value();
    }
}
