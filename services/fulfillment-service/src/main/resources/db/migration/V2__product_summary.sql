-- Read model of catalog's products (architecture/database/fulfillment-service.md 3.7). No table has a foreign key to
-- it (ADR-0018 decision 11). Rows are never deleted; deactivation is a flag.

CREATE TABLE product_summary (
    product_id           uuid         NOT NULL,
    seller_id            uuid         NOT NULL,
    sku                  varchar(64)  NOT NULL,
    name                 varchar(200) NOT NULL,
    tracking_mode        varchar(20)  NOT NULL,
    active               boolean      NOT NULL,
    tracking_mode_locked boolean      NOT NULL,
    source_version       bigint       NOT NULL,
    source_occurred_at   timestamptz  NOT NULL,
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_product_summary PRIMARY KEY (product_id),
    CONSTRAINT ck_product_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED'))
);
CREATE INDEX ix_product_summary_seller ON product_summary (seller_id);
