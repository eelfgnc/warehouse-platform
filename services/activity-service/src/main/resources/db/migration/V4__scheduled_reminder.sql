-- Delayed notifications; v1 has one kind, the 14-day quarantine decision reminder (UC-ACTIVITY-006,
-- architecture/database/activity-service.md section 3.6). The app role gets its DML rights from V1.

CREATE TABLE scheduled_reminder (
    id                    uuid        NOT NULL,
    reminder_type         varchar(50) NOT NULL,
    subject_type          varchar(50) NOT NULL,
    subject_id            uuid        NOT NULL,
    seller_id             uuid        NOT NULL,
    due_at                timestamptz NOT NULL,
    status                varchar(20) NOT NULL DEFAULT 'PENDING',
    payload               jsonb       NOT NULL DEFAULT '{}'::jsonb,
    created_by_event_id   uuid,
    cancelled_by_event_id uuid,
    notification_id       uuid,
    sent_at               timestamptz,
    cancelled_at          timestamptz,
    created_at            timestamptz NOT NULL DEFAULT now(),
    updated_at            timestamptz NOT NULL DEFAULT now(),
    version               bigint      NOT NULL DEFAULT 0,
    CONSTRAINT pk_scheduled_reminder PRIMARY KEY (id),
    CONSTRAINT uq_scheduled_reminder_subject UNIQUE (reminder_type, subject_id),
    CONSTRAINT fk_scheduled_reminder_notification FOREIGN KEY (notification_id)
        REFERENCES notification (id) ON DELETE SET NULL,
    CONSTRAINT ck_scheduled_reminder_status CHECK (status IN ('PENDING', 'SENT', 'CANCELLED')),
    CONSTRAINT ck_scheduled_reminder_type CHECK (reminder_type IN ('QUARANTINE_DECISION')),
    CONSTRAINT ck_scheduled_reminder_subject_type CHECK (subject_type IN ('QUARANTINE_LOT')),
    CONSTRAINT ck_scheduled_reminder_sent CHECK (status <> 'SENT' OR sent_at IS NOT NULL),
    CONSTRAINT ck_scheduled_reminder_cancelled CHECK (status <> 'CANCELLED' OR cancelled_at IS NOT NULL)
);

CREATE INDEX ix_scheduled_reminder_due ON scheduled_reminder (due_at) WHERE status = 'PENDING';
CREATE INDEX ix_scheduled_reminder_finished ON scheduled_reminder (updated_at) WHERE status <> 'PENDING';
-- For ON DELETE SET NULL: without it every purged notification scans the whole table.
CREATE INDEX ix_scheduled_reminder_notification ON scheduled_reminder (notification_id)
    WHERE notification_id IS NOT NULL;
