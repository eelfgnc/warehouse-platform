-- Central audit log (UC-ACTIVITY-001, architecture/database/activity-service.md sections 3.1 and 3.2).

CREATE TABLE audit_entry (
    id            uuid         NOT NULL,
    event_id      uuid         NOT NULL,
    event_type    varchar(200) NOT NULL,
    event_source  varchar(100) NOT NULL,
    actor_id      text         NOT NULL,
    actor_roles   text[]       NOT NULL,
    seller_id     uuid,
    warehouse_id  uuid,
    action        varchar(100) NOT NULL,
    resource_type varchar(100) NOT NULL,
    resource_id   varchar(100) NOT NULL,
    occurred_at   timestamptz  NOT NULL,
    trace_id      varchar(64),
    details       jsonb        NOT NULL DEFAULT '{}'::jsonb,
    recorded_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_audit_entry PRIMARY KEY (id),
    CONSTRAINT uq_audit_entry_event_id UNIQUE (event_id),
    CONSTRAINT ck_audit_entry_action_format CHECK (action ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT ck_audit_entry_resource_type_format CHECK (resource_type ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT ck_audit_entry_details_object CHECK (jsonb_typeof(details) = 'object')
);

CREATE INDEX ix_audit_entry_occurred_at ON audit_entry (occurred_at DESC, id DESC);
CREATE INDEX ix_audit_entry_seller ON audit_entry (seller_id, occurred_at DESC, id DESC) WHERE seller_id IS NOT NULL;
CREATE INDEX ix_audit_entry_warehouse ON audit_entry (warehouse_id, occurred_at DESC, id DESC);
CREATE INDEX ix_audit_entry_resource ON audit_entry (resource_type, resource_id, occurred_at DESC);
CREATE INDEX ix_audit_entry_actor ON audit_entry (actor_id, occurred_at DESC);

-- Append-only, level 1: triggers. They are effective for every role, the owner included.
CREATE FUNCTION audit_entry_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'audit_entry is append-only' USING ERRCODE = '55000';
END
$$;

CREATE TRIGGER trg_audit_entry_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_entry
    FOR EACH ROW EXECUTE FUNCTION audit_entry_reject_change();

CREATE TRIGGER trg_audit_entry_no_truncate
    BEFORE TRUNCATE ON audit_entry
    FOR EACH STATEMENT EXECUTE FUNCTION audit_entry_reject_change();

-- Level 2: grants. The default privileges of V1 gave the app role UPDATE and DELETE on this new table.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'activity_app') THEN
        REVOKE ALL ON audit_entry FROM activity_app;
        GRANT SELECT, INSERT ON audit_entry TO activity_app;
    END IF;
END
$$;
