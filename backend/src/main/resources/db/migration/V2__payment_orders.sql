-- V2: top-up orders sent to a payment gateway (US-06).
-- Design notes: docs/database.md

CREATE TABLE payment_orders (
    -- Sent to the gateway as orderId.
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id UUID         NOT NULL UNIQUE REFERENCES transactions (id),
    provider       VARCHAR(20)  NOT NULL CHECK (provider IN ('MOCK', 'VNPAY', 'MOMO')),
    -- The gateway's own id for the payment, known only after its callback.
    provider_ref   VARCHAR(64)  UNIQUE,
    amount         BIGINT       NOT NULL CHECK (amount > 0),
    status         VARCHAR(20)  NOT NULL CHECK (status IN ('CREATED', 'PAID', 'FAILED', 'EXPIRED')),
    payment_url    VARCHAR(500) NOT NULL,
    raw_callback   JSONB,
    expires_at     TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- For the job that expires unpaid orders (BR-09). Partial, so it stays small.
CREATE INDEX idx_payment_orders_created ON payment_orders (status, expires_at) WHERE status = 'CREATED';
