-- Read models of data owned by other services (architecture/database/inventory-service.md 4.17) and the seller
-- totals per product (4.1). The read models have no foreign keys: events of different topics arrive in any order
-- (ADR-0018 decision 11). Rows are never deleted; deactivation is a flag (UC-INVENTORY-019 BR-3).

CREATE TABLE product_summary (
    product_id           uuid         NOT NULL,
    seller_id            uuid         NOT NULL,
    sku                  varchar(64)  NOT NULL,
    name                 varchar(200) NOT NULL,
    tracking_mode        varchar(16)  NOT NULL,
    active               boolean      NOT NULL,
    tracking_mode_locked boolean      NOT NULL,
    source_version       bigint       NOT NULL,
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_product_summary PRIMARY KEY (product_id),
    CONSTRAINT ck_product_summary_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED'))
);
CREATE INDEX ix_product_summary_seller_sku ON product_summary (seller_id, sku);
CREATE INDEX ix_product_summary_search ON product_summary USING gin ((sku || ' ' || name) gin_trgm_ops);

CREATE TABLE warehouse_summary (
    warehouse_id   uuid         NOT NULL,
    code           varchar(32)  NOT NULL,
    name           varchar(200) NOT NULL,
    country        char(2)      NOT NULL,
    active         boolean      NOT NULL,
    source_version bigint       NOT NULL,
    updated_at     timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_warehouse_summary PRIMARY KEY (warehouse_id)
);

CREATE TABLE location_summary (
    location_id    uuid        NOT NULL,
    warehouse_id   uuid        NOT NULL,
    code           varchar(64) NOT NULL,
    type           varchar(16) NOT NULL,
    active         boolean     NOT NULL,
    source_version bigint      NOT NULL,
    updated_at     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_location_summary PRIMARY KEY (location_id),
    CONSTRAINT ck_location_summary_type CHECK (type IN ('RECEIVING', 'STORAGE', 'QUARANTINE', 'PACKING', 'SHIPPING'))
);
CREATE INDEX ix_location_summary_wh ON location_summary (warehouse_id);

CREATE TABLE product_stock (
    product_id  uuid        NOT NULL,
    seller_id   uuid        NOT NULL,
    on_hand     integer     NOT NULL DEFAULT 0,
    reserved    integer     NOT NULL DEFAULT 0,
    available   integer     NOT NULL GENERATED ALWAYS AS (on_hand - reserved) STORED,
    quarantined integer     NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    updated_by  uuid,
    version     bigint      NOT NULL DEFAULT 0,
    CONSTRAINT pk_product_stock PRIMARY KEY (product_id),
    CONSTRAINT ck_product_stock_on_hand CHECK (on_hand >= 0),
    CONSTRAINT ck_product_stock_reserved CHECK (reserved >= 0),
    CONSTRAINT ck_product_stock_reserved_on_hand CHECK (reserved <= on_hand),
    CONSTRAINT ck_product_stock_quarantined CHECK (quarantined >= 0)
);
CREATE INDEX ix_product_stock_seller ON product_stock (seller_id, product_id);
