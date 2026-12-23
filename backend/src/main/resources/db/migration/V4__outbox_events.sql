-- V4: events waiting to be published to RabbitMQ (F9, ADR 0004).
-- Design notes: docs/database.md

CREATE TABLE outbox_events (
    -- Sent with the message. The consumer uses it to recognise an event that arrives twice.
    id             UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type VARCHAR(30) NOT NULL,
    aggregate_id   UUID        NOT NULL,
    -- No CHECK, like audit_logs.action: a new event should not need a migration.
    event_type     VARCHAR(50) NOT NULL,
    payload        JSONB       NOT NULL,
    status         VARCHAR(20) NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'SENT', 'FAILED')),
    attempts       SMALLINT    NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ NOT NULL,
    sent_at        TIMESTAMPTZ
);

-- For the relay. Partial, so it stays small although sent events are kept.
CREATE INDEX idx_outbox_events_new ON outbox_events (created_at) WHERE status = 'NEW';
