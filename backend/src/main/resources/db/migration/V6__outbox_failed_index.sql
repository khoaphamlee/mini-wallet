-- V6: the metrics count events that were given up every few seconds. Sent events are kept, so without
-- an index each count would read the whole table.
CREATE INDEX idx_outbox_events_failed ON outbox_events (created_at) WHERE status = 'FAILED';
