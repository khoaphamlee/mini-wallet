-- Test data for the load tests: 5,000 customers and 500,000 transactions over the last year.
-- Customer 1 has 100,000 of them (NFR-4). All sums match the ledger, so the reconciliation finds nothing.
-- Customers 1 to 2,000 have the PIN 246810. Only for the separate database that run.sh starts.
\set ON_ERROR_STOP on
BEGIN;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE FUNCTION pg_temp.user_id(n bigint) RETURNS uuid LANGUAGE sql IMMUTABLE AS
    $$ SELECT ('00000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid $$;
CREATE FUNCTION pg_temp.wallet_id(n bigint) RETURNS uuid LANGUAGE sql IMMUTABLE AS
    $$ SELECT ('00000000-0000-4000-9000-' || lpad(n::text, 12, '0'))::uuid $$;

INSERT INTO users (id, email, phone, full_name, password_hash, role, status)
SELECT pg_temp.user_id(n), 'load-' || n || '@example.com', '+849' || lpad(n::text, 8, '0'), 'Load Test ' || n,
       '!', 'CUSTOMER', 'ACTIVE'
FROM generate_series(1, 5000) n;

-- The same as PinHasher. Every user needs an own hash, so this takes a while.
UPDATE users
SET pin_hash = substr(encode(hmac('key id', :'pin_key', 'sha256'), 'hex'), 1, 8) || ':'
    || crypt(encode(hmac('pin:' || id || ':246810', :'pin_key', 'sha256'), 'base64'), gen_salt('bf', 8))
WHERE id BETWEEN pg_temp.user_id(1) AND pg_temp.user_id(2000);

INSERT INTO wallets (id, user_id, type)
SELECT pg_temp.wallet_id(n), pg_temp.user_id(n), 'USER' FROM generate_series(1, 5000) n;

-- One top-up for everybody, one year ago.
INSERT INTO transactions (reference_code, type, status, amount, from_wallet_id, to_wallet_id, created_by,
                          idempotency_key, request_hash, created_at, completed_at)
SELECT 'LOADTOP' || n, 'TOPUP', 'SUCCESS', 1000000000, system.id, pg_temp.wallet_id(n), pg_temp.user_id(n),
       gen_random_uuid(), repeat('0', 64), now() - interval '366 days', now() - interval '366 days'
FROM generate_series(1, 5000) n, (SELECT id FROM wallets WHERE code = 'SYSTEM_TOPUP') system;

-- Transfers 1 to 60,000 are sent by customer 1 and the next 40,000 are received. The rest is between others.
-- The multiplication mixes the times, so that the transfers of customer 1 are spread over the whole year.
INSERT INTO transactions (reference_code, type, status, amount, from_wallet_id, to_wallet_id, created_by,
                          idempotency_key, request_hash, created_at, completed_at)
SELECT 'LOADTRF' || n, 'TRANSFER', 'SUCCESS', 1000, pg_temp.wallet_id(sender), pg_temp.wallet_id(recipient),
       pg_temp.user_id(sender), gen_random_uuid(), repeat('0', 64), at, at
FROM (
    SELECT n,
           CASE WHEN n <= 60000 THEN 1 ELSE 2 + n % 4999 END AS sender,
           CASE WHEN n > 60000 AND n <= 100000 THEN 1 ELSE 2 + (n + 1234) % 4999 END AS recipient,
           now() - interval '1 day' - (n::bigint * 7919 % 495000) * interval '1 minute' AS at
    FROM generate_series(1, 495000) n
) t;

INSERT INTO ledger_entries (transaction_id, wallet_id, amount, balance_after, created_at)
SELECT id, wallet_id, amount,
       CASE WHEN type = 'USER'
            THEN sum(amount) OVER (PARTITION BY wallet_id ORDER BY created_at, id ROWS UNBOUNDED PRECEDING) END,
       created_at
FROM (
    SELECT t.id, t.from_wallet_id AS wallet_id, -t.amount AS amount, t.created_at FROM transactions t
    UNION ALL
    SELECT t.id, t.to_wallet_id, t.amount, t.created_at FROM transactions t
) entry JOIN (SELECT id AS wallet, type FROM wallets) w ON w.wallet = entry.wallet_id;

UPDATE wallets w SET balance = l.total
FROM (SELECT wallet_id, sum(amount) AS total FROM ledger_entries GROUP BY wallet_id) l
WHERE l.wallet_id = w.id AND w.type = 'USER';
COMMIT;
VACUUM ANALYZE;
