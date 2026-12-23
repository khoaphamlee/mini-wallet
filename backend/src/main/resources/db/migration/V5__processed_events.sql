-- V5: events that a consumer has already handled (F9, ADR 0004).
-- Design notes: docs/database.md

-- RabbitMQ can deliver an event more than once. The primary key lets each consumer handle it once.
CREATE TABLE processed_events (
    consumer     VARCHAR(50) NOT NULL,
    -- outbox_events.id. No foreign key: old outbox events will be deleted one day.
    event_id     UUID        NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (consumer, event_id)
);
