-- Baseline: the only technical table of ADR-0018 decision 6 that this service needs, the inbox. activity-service
-- publishes no events and its write APIs are naturally idempotent, so there is no outbox_event and no
-- idempotency_record (architecture/database/activity-service.md). Business tables come with the feature issues;
-- audit_entry must revoke UPDATE, DELETE and TRUNCATE from the app role (section 3.2).

-- 6.2 Inbox for idempotent consumers
CREATE TABLE processed_event (
    event_id     uuid         NOT NULL,
    event_type   varchar(200) NOT NULL,
    topic        varchar(200) NOT NULL,
    processed_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
);
CREATE INDEX ix_processed_event_processed_at ON processed_event (processed_at);

-- ADR-0018 decision 7: the owner role (running this migration) grants DML to the app role.
-- The role is created by the infra init script; the guard keeps the migration runnable
-- on a bare database. Default privileges cover tables added by later migrations.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'activity_app') THEN
        GRANT USAGE ON SCHEMA public TO activity_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO activity_app;
        GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO activity_app;
        ALTER DEFAULT PRIVILEGES IN SCHEMA public
            GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO activity_app;
        ALTER DEFAULT PRIVILEGES IN SCHEMA public
            GRANT USAGE, SELECT ON SEQUENCES TO activity_app;
    END IF;
END
$$;
