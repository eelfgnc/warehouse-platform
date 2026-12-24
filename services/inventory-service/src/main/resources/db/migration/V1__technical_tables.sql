-- Baseline: the canonical technical tables of ADR-0018 decision 6; no business tables (they come with the
-- feature issues). The DML grants at the end also apply to later tables: a migration that adds an append-only
-- table must revoke UPDATE, DELETE and TRUNCATE on it (architecture/database/inventory-service.md, 4.19).

-- For the trigram search of the product read model; the data model puts it in the first migration.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- 6.1 Transactional outbox (ADR-0006)
CREATE TABLE outbox_event (
    seq         bigint        GENERATED ALWAYS AS IDENTITY,
    event_id    uuid          NOT NULL,
    topic       varchar(200)  NOT NULL,
    message_key varchar(200)  NOT NULL,
    event_type  varchar(200)  NOT NULL,
    subject     varchar(200)  NOT NULL,
    payload     jsonb         NOT NULL,
    created_at  timestamptz   NOT NULL DEFAULT now(),
    sent_at     timestamptz,
    attempts    integer       NOT NULL DEFAULT 0,
    last_error  varchar(1000),
    CONSTRAINT pk_outbox_event PRIMARY KEY (seq),
    CONSTRAINT uq_outbox_event_event_id UNIQUE (event_id)
);
CREATE INDEX ix_outbox_event_pending ON outbox_event (seq) WHERE sent_at IS NULL;
CREATE INDEX ix_outbox_event_sent_at ON outbox_event (sent_at) WHERE sent_at IS NOT NULL;

-- 6.2 Inbox for idempotent consumers
CREATE TABLE processed_event (
    event_id     uuid         NOT NULL,
    event_type   varchar(200) NOT NULL,
    topic        varchar(200) NOT NULL,
    processed_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
);
CREATE INDEX ix_processed_event_processed_at ON processed_event (processed_at);

-- 6.3 Idempotency-Key results (api-conventions section 7)
CREATE TABLE idempotency_record (
    caller_id         uuid         NOT NULL,
    idempotency_key   varchar(64)  NOT NULL,
    operation         varchar(100) NOT NULL,
    request_hash      char(64)     NOT NULL,
    status            varchar(20)  NOT NULL DEFAULT 'IN_PROGRESS',
    response_status   integer,
    response_body     jsonb,
    response_location varchar(500),
    created_at        timestamptz  NOT NULL DEFAULT now(),
    completed_at      timestamptz,
    expires_at        timestamptz  NOT NULL,
    CONSTRAINT pk_idempotency_record PRIMARY KEY (caller_id, idempotency_key),
    CONSTRAINT ck_idempotency_record_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    CONSTRAINT ck_idempotency_record_completed
        CHECK ((status = 'COMPLETED') = (response_status IS NOT NULL AND completed_at IS NOT NULL)),
    CONSTRAINT ck_idempotency_record_2xx
        CHECK (response_status IS NULL OR response_status BETWEEN 200 AND 299)
);
CREATE INDEX ix_idempotency_record_expires_at ON idempotency_record (expires_at);

-- ADR-0018 decision 7: the owner role (running this migration) grants DML to the app role.
-- The role is created by the infra init script; the guard keeps the migration runnable
-- on a bare database. Default privileges cover tables added by later migrations.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inventory_app') THEN
        GRANT USAGE ON SCHEMA public TO inventory_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO inventory_app;
        GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO inventory_app;
        ALTER DEFAULT PRIVILEGES IN SCHEMA public
            GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO inventory_app;
        ALTER DEFAULT PRIVILEGES IN SCHEMA public
            GRANT USAGE, SELECT ON SEQUENCES TO inventory_app;
    END IF;
END
$$;
