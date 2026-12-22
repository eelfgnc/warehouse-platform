-- Read models of data owned by other services (architecture/database/inbound-service.md section 5). No foreign keys:
-- events of different aggregates arrive in any order (ADR-0018 decision 11).

CREATE TABLE product_summary (
    product_id           uuid         NOT NULL,
    seller_id            uuid         NOT NULL,
    sku                  varchar(64)  NOT NULL,
    name                 varchar(200) NOT NULL,
    tracking_mode        varchar(20)  NOT NULL,
    tracking_mode_locked boolean      NOT NULL DEFAULT false,
    active               boolean      NOT NULL,
    source_version       bigint       NOT NULL,
    synced_at            timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_product_summary PRIMARY KEY (product_id),
    CONSTRAINT ck_product_summary_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED'))
);
CREATE INDEX ix_product_summary_seller_id_sku ON product_summary (seller_id, sku);

CREATE TABLE warehouse_summary (
    warehouse_id        uuid         NOT NULL,
    code                varchar(32)  NOT NULL,
    name                varchar(200) NOT NULL,
    address_line1       varchar(200) NOT NULL,
    address_line2       varchar(200),
    address_city        varchar(100) NOT NULL,
    address_postal_code varchar(20),
    address_region      varchar(100),
    address_country     char(2)      NOT NULL,
    time_zone           varchar(64)  NOT NULL,
    default_for_inbound boolean      NOT NULL DEFAULT false,
    active              boolean      NOT NULL,
    source_version      bigint       NOT NULL,
    source_occurred_at  timestamptz  NOT NULL,
    synced_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_warehouse_summary PRIMARY KEY (warehouse_id)
);
-- Not unique on purpose: two defaults can exist for a moment while the flag moves (D2).
CREATE INDEX ix_warehouse_summary_receiving ON warehouse_summary (source_occurred_at DESC)
    WHERE default_for_inbound AND active;

CREATE TABLE location_summary (
    location_id    uuid        NOT NULL,
    warehouse_id   uuid        NOT NULL,
    code           varchar(64) NOT NULL,
    type           varchar(20) NOT NULL,
    active         boolean     NOT NULL,
    source_version bigint      NOT NULL,
    synced_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_location_summary PRIMARY KEY (location_id),
    CONSTRAINT ck_location_summary_type CHECK (type IN ('RECEIVING', 'STORAGE', 'QUARANTINE', 'PACKING', 'SHIPPING'))
);
CREATE INDEX ix_location_summary_warehouse_id_type_code ON location_summary (warehouse_id, type, code);
