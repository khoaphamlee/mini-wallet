-- V3: log of security-relevant actions (F8).
-- Design notes: docs/database.md

CREATE TABLE audit_logs (
    id          BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Null for system jobs, and for a failed login with an unknown email.
    actor_id    UUID         REFERENCES users (id),
    -- No CHECK, unlike other enums: new actions should not need a migration.
    action      VARCHAR(50)  NOT NULL,
    target_type VARCHAR(30),
    target_id   VARCHAR(64),
    ip          VARCHAR(45),
    user_agent  VARCHAR(300),
    metadata    JSONB,
    created_at  TIMESTAMPTZ  NOT NULL
);

CREATE INDEX idx_audit_logs_actor ON audit_logs (actor_id, created_at DESC);

-- Insert-only, also for code that forgets the rule. The application owns the table, so REVOKE would
-- not stop it reliably: an owner can grant the rights back, and a superuser ignores them.
CREATE FUNCTION reject_audit_log_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_logs is insert-only, % is not allowed', TG_OP;
END;
$$;

CREATE TRIGGER audit_logs_insert_only
    BEFORE UPDATE OR DELETE OR TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION reject_audit_log_change();
