-- The task queue (architecture/database/warehouse-service.md, sections 4.5 and 4.7 to 4.9).

-- 4.5 Absences; the endpoints come later, the assignment rule reads them.
CREATE TABLE staff_absence (
    id               uuid          NOT NULL,
    staff_member_id  uuid          NOT NULL,
    from_date        date          NOT NULL,
    to_date          date          NOT NULL,
    note             varchar(1000),
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid          NOT NULL,
    CONSTRAINT pk_staff_absence PRIMARY KEY (id),
    CONSTRAINT fk_staff_absence_staff_member FOREIGN KEY (staff_member_id) REFERENCES staff_member (id),
    CONSTRAINT ck_staff_absence_range CHECK (to_date >= from_date),
    CONSTRAINT ex_staff_absence_no_overlap
        EXCLUDE USING gist (staff_member_id WITH =, daterange(from_date, to_date, '[]') WITH &&)
);
CREATE INDEX ix_staff_absence_staff_to_date ON staff_absence (staff_member_id, to_date, from_date);

-- 4.7
CREATE TABLE task (
    id                          uuid           NOT NULL,
    type                        varchar(32)    NOT NULL,
    warehouse_id                uuid           NOT NULL,
    seller_id                   uuid           NOT NULL,
    source_type                 varchar(32)    NOT NULL,
    source_id                   uuid           NOT NULL,
    source_number               varchar(20)    NOT NULL,
    status                      varchar(32)    NOT NULL,
    assignee_staff_member_id    uuid,
    assigned_at                 timestamptz,
    started_at                  timestamptz,
    started_by_staff_member_id  uuid,
    completed_at                timestamptz,
    completed_by_user_id        uuid,
    cancelled_at                timestamptz,
    cancel_reason               varchar(1000),
    created_from_event_id       uuid           NOT NULL,
    created_at                  timestamptz    NOT NULL DEFAULT now(),
    updated_at                  timestamptz    NOT NULL DEFAULT now(),
    updated_by                  uuid,
    version                     bigint         NOT NULL DEFAULT 0,
    CONSTRAINT pk_task PRIMARY KEY (id),
    CONSTRAINT fk_task_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouse (id),
    CONSTRAINT fk_task_assignee FOREIGN KEY (assignee_staff_member_id) REFERENCES staff_member (id),
    CONSTRAINT fk_task_started_by FOREIGN KEY (started_by_staff_member_id) REFERENCES staff_member (id),
    CONSTRAINT uq_task_source_type UNIQUE (source_type, source_id, type),
    CONSTRAINT ck_task_type
        CHECK (type IN ('RECEIVING', 'INSPECTION', 'PUT_AWAY', 'PICKING', 'PACKING', 'DISPOSAL')),
    CONSTRAINT ck_task_source_type CHECK (source_type IN ('INBOUND_SHIPMENT', 'FULFILLMENT_ORDER', 'QUARANTINE_LOT')),
    CONSTRAINT ck_task_status
        CHECK (status IN ('UNASSIGNED', 'ASSIGNED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')),
    CONSTRAINT ck_task_type_matches_source CHECK (
        (source_type = 'INBOUND_SHIPMENT' AND type IN ('RECEIVING', 'INSPECTION', 'PUT_AWAY')) OR
        (source_type = 'FULFILLMENT_ORDER' AND type IN ('PICKING', 'PACKING')) OR
        (source_type = 'QUARANTINE_LOT' AND type = 'DISPOSAL')),
    CONSTRAINT ck_task_assignee_by_status CHECK (
        (status = 'UNASSIGNED' AND assignee_staff_member_id IS NULL) OR
        (status IN ('ASSIGNED', 'IN_PROGRESS') AND assignee_staff_member_id IS NOT NULL AND assigned_at IS NOT NULL) OR
        status IN ('COMPLETED', 'CANCELLED')),
    CONSTRAINT ck_task_started
        CHECK (status <> 'IN_PROGRESS' OR (started_at IS NOT NULL AND started_by_staff_member_id IS NOT NULL)),
    CONSTRAINT ck_task_completed CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL)),
    CONSTRAINT ck_task_cancelled CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL))
);
CREATE INDEX ix_task_assignee_status ON task (assignee_staff_member_id, status, created_at);
CREATE INDEX ix_task_warehouse_status ON task (warehouse_id, status, created_at);
CREATE INDEX ix_task_warehouse_type_status ON task (warehouse_id, type, status);

-- 4.8 Append-only history.
CREATE TABLE task_assignment (
    id                    uuid         NOT NULL,
    task_id               uuid         NOT NULL,
    from_staff_member_id  uuid,
    to_staff_member_id    uuid,
    reason                varchar(32)  NOT NULL,
    changed_by_user_id    uuid,
    changed_at            timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_task_assignment PRIMARY KEY (id),
    CONSTRAINT fk_task_assignment_task FOREIGN KEY (task_id) REFERENCES task (id),
    CONSTRAINT fk_task_assignment_from FOREIGN KEY (from_staff_member_id) REFERENCES staff_member (id),
    CONSTRAINT fk_task_assignment_to FOREIGN KEY (to_staff_member_id) REFERENCES staff_member (id),
    CONSTRAINT ck_task_assignment_reason CHECK (reason IN ('TASK_CREATED', 'MANUAL', 'START_OF_DAY', 'ABSENCE',
        'ASSIGNEE_DEACTIVATED', 'MEMBERSHIP_CHANGED', 'WORKER_AVAILABLE')),
    CONSTRAINT ck_task_assignment_changed CHECK (from_staff_member_id IS DISTINCT FROM to_staff_member_id),
    CONSTRAINT ck_task_assignment_manual_actor CHECK (reason <> 'MANUAL' OR changed_by_user_id IS NOT NULL)
);
CREATE INDEX ix_task_assignment_task ON task_assignment (task_id, changed_at);
CREATE INDEX ix_task_assignment_to_changed ON task_assignment (to_staff_member_id, changed_at DESC)
    WHERE to_staff_member_id IS NOT NULL;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'warehouse_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON task_assignment FROM warehouse_app;
    END IF;
END
$$;

-- 4.9 Read model for task cards; deliberately without foreign keys.
CREATE TABLE task_source_context (
    source_type    varchar(32)  NOT NULL,
    source_id      uuid         NOT NULL,
    source_number  varchar(20)  NOT NULL,
    seller_id      uuid         NOT NULL,
    warehouse_id   uuid         NOT NULL,
    source_status  varchar(32),
    attributes     jsonb        NOT NULL DEFAULT '{}',
    lines          jsonb        NOT NULL DEFAULT '[]',
    last_event_at  timestamptz  NOT NULL,
    created_at     timestamptz  NOT NULL DEFAULT now(),
    updated_at     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_task_source_context PRIMARY KEY (source_type, source_id),
    CONSTRAINT ck_task_source_context_source_type
        CHECK (source_type IN ('INBOUND_SHIPMENT', 'FULFILLMENT_ORDER', 'QUARANTINE_LOT')),
    CONSTRAINT ck_task_source_context_lines_array CHECK (jsonb_typeof(lines) = 'array'),
    CONSTRAINT ck_task_source_context_attributes_object CHECK (jsonb_typeof(attributes) = 'object')
);
