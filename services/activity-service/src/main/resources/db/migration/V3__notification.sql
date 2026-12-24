-- In-app notifications and per-user read state (UC-ACTIVITY-007, architecture/database/activity-service.md section 3.5).
-- The app role gets its DML rights from the default privileges of V1.

CREATE TABLE notification (
    id                    uuid          NOT NULL,
    dedup_key             varchar(200)  NOT NULL,
    type                  varchar(50)   NOT NULL,
    audience_type         varchar(20)   NOT NULL,
    audience_user_id      uuid,
    audience_seller_id    uuid,
    audience_role         varchar(30),
    audience_warehouse_id uuid,
    -- STORED: PostgreSQL 18 defaults to virtual generated columns, which cannot be indexed.
    audience_key          varchar(200)  NOT NULL GENERATED ALWAYS AS (
        CASE audience_type
            WHEN 'USER' THEN 'U:' || audience_user_id::text
            WHEN 'SELLER' THEN 'S:' || audience_seller_id::text
            WHEN 'ROLE' THEN 'R:' || audience_role
            WHEN 'WAREHOUSE_ROLE' THEN 'WR:' || audience_warehouse_id::text || ':' || audience_role
        END) STORED,
    title                 varchar(200)  NOT NULL,
    body                  varchar(1000) NOT NULL,
    link_resource_type    varchar(50),
    link_resource_id      uuid,
    source_event_id       uuid,
    source_event_type     varchar(200),
    occurred_at           timestamptz   NOT NULL,
    created_at            timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT pk_notification PRIMARY KEY (id),
    CONSTRAINT uq_notification_dedup_key UNIQUE (dedup_key),
    CONSTRAINT ck_notification_type CHECK (type IN (
        'SELLER_APPLICATION_SUBMITTED', 'SELLER_APPLICATION_APPROVED', 'SELLER_APPLICATION_REJECTED',
        'INBOUND_COUNT_DIFFERENCE', 'INBOUND_COMPLETED', 'QUARANTINE_DECISION_NEEDED',
        'QUARANTINE_DECISION_REMINDER', 'QUARANTINE_LOT_DISPOSED', 'LOW_STOCK', 'STOCK_ADJUSTED',
        'FULFILLMENT_ORDER_ON_HOLD', 'FULFILLMENT_ORDER_SHIPPED', 'TASK_ASSIGNED', 'TASK_WITHOUT_WORKER')),
    CONSTRAINT ck_notification_link_resource_type CHECK (link_resource_type IS NULL OR link_resource_type IN (
        'SELLER_APPLICATION', 'INBOUND_SHIPMENT', 'QUARANTINE_LOT', 'PRODUCT', 'FULFILLMENT_ORDER', 'TASK')),
    CONSTRAINT ck_notification_audience_type CHECK (audience_type IN ('USER', 'SELLER', 'ROLE', 'WAREHOUSE_ROLE')),
    CONSTRAINT ck_notification_audience_role CHECK (audience_role IS NULL OR audience_role IN (
        'ADMIN', 'WAREHOUSE_MANAGER', 'WAREHOUSE_WORKER', 'SELLER')),
    -- Exactly the columns of the audience type are set.
    CONSTRAINT ck_notification_audience_columns CHECK (
        (audience_user_id IS NOT NULL) = (audience_type = 'USER')
        AND (audience_seller_id IS NOT NULL) = (audience_type = 'SELLER')
        AND (audience_role IS NOT NULL) = (audience_type IN ('ROLE', 'WAREHOUSE_ROLE'))
        AND (audience_warehouse_id IS NOT NULL) = (audience_type = 'WAREHOUSE_ROLE')
        AND (audience_type <> 'WAREHOUSE_ROLE' OR audience_role <> 'SELLER')),
    CONSTRAINT ck_notification_link CHECK ((link_resource_type IS NULL) = (link_resource_id IS NULL))
);

CREATE INDEX ix_notification_audience ON notification (audience_key, created_at DESC, id DESC);
CREATE INDEX ix_notification_created_at ON notification (created_at);

-- A row exists = the user has read the notification.
CREATE TABLE notification_read (
    user_id         uuid        NOT NULL,
    notification_id uuid        NOT NULL,
    read_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_notification_read PRIMARY KEY (user_id, notification_id),
    CONSTRAINT fk_notification_read_notification FOREIGN KEY (notification_id)
        REFERENCES notification (id) ON DELETE CASCADE
);

CREATE INDEX ix_notification_read_notification ON notification_read (notification_id);
