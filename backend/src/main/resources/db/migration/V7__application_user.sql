-- V7: rights of the application, and how long the audit log is kept (ADR 0009).
--
-- In production Flyway connects as the owner of the tables, and the application as wallet_app. A new
-- table needs a GRANT in its own migration. Without it the tests fail, because they use wallet_app too.

-- On a server this user already exists with a password (deploy/postgres/create-app-user.sh). On a
-- developer machine nobody needs to log in as this user.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'wallet_app') THEN
        CREATE ROLE wallet_app NOLOGIN;
    END IF;
END;
$$;

-- No DELETE anywhere: the application never deletes a row.
GRANT SELECT, INSERT, UPDATE
    ON users, refresh_tokens, wallets, transactions, payment_orders, outbox_events TO wallet_app;

-- Written once, never changed.
GRANT SELECT, INSERT ON ledger_entries, audit_logs, processed_events TO wallet_app;

-- The audit log contains IP addresses, which are personal data, so it is not kept forever. The old
-- trigger refused every DELETE. The new one lets only expired entries go, whoever asks for it.
DROP TRIGGER audit_logs_insert_only ON audit_logs;

CREATE TRIGGER audit_logs_insert_only
    BEFORE UPDATE OR TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION reject_audit_log_change();

CREATE FUNCTION audit_logs_expire_before() RETURNS timestamptz LANGUAGE sql STABLE AS $$
    SELECT now() - interval '12 months';
$$;

CREATE TRIGGER audit_logs_delete_only_expired
    BEFORE DELETE ON audit_logs
    FOR EACH ROW WHEN (OLD.created_at >= audit_logs_expire_before())
    EXECUTE FUNCTION reject_audit_log_change();

-- SECURITY DEFINER runs with the rights of the owner. So the application can delete expired entries, but
-- has no right to delete anything else.
CREATE FUNCTION delete_expired_audit_logs() RETURNS bigint
    LANGUAGE sql SECURITY DEFINER SET search_path = public, pg_temp AS $$
    WITH deleted AS (
        DELETE FROM audit_logs WHERE created_at < audit_logs_expire_before() RETURNING 1
    )
    SELECT count(*) FROM deleted;
$$;

REVOKE ALL ON FUNCTION delete_expired_audit_logs() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION delete_expired_audit_logs() TO wallet_app;

-- Entries are added in the order of their time. For such data a BRIN index is tiny.
CREATE INDEX idx_audit_logs_created ON audit_logs USING brin (created_at);
