-- Product aggregate (architecture/database/catalog-service.md, section 3.1).
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE product (
    id                                   uuid          NOT NULL,
    seller_id                            uuid          NOT NULL,
    sku                                  varchar(64)   NOT NULL,
    name                                 varchar(200)  NOT NULL,
    description                          varchar(4000),
    weight_grams                         integer       NOT NULL,
    length_mm                            integer       NOT NULL,
    width_mm                             integer       NOT NULL,
    height_mm                            integer       NOT NULL,
    tracking_mode                        varchar(16)   NOT NULL,
    tracking_mode_locked                 boolean       NOT NULL DEFAULT false,
    tracking_mode_locked_at              timestamptz,
    tracking_mode_locked_by_shipment_id  uuid,
    barcode                              varchar(14),
    active                               boolean       NOT NULL DEFAULT true,
    deactivated_at                       timestamptz,
    deactivated_by                       uuid,
    created_at                           timestamptz   NOT NULL DEFAULT now(),
    created_by                           uuid          NOT NULL,
    updated_at                           timestamptz   NOT NULL DEFAULT now(),
    updated_by                           uuid,
    version                              bigint        NOT NULL DEFAULT 0,
    CONSTRAINT pk_product PRIMARY KEY (id),
    CONSTRAINT ck_product_sku_format CHECK (char_length(sku) BETWEEN 1 AND 64 AND sku = btrim(sku)),
    CONSTRAINT ck_product_name CHECK (char_length(btrim(name)) BETWEEN 1 AND 200),
    CONSTRAINT ck_product_weight CHECK (weight_grams > 0),
    CONSTRAINT ck_product_dimensions CHECK (length_mm > 0 AND width_mm > 0 AND height_mm > 0),
    CONSTRAINT ck_product_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED')),
    CONSTRAINT ck_product_lock_consistency CHECK (tracking_mode_locked = (tracking_mode_locked_at IS NOT NULL)),
    CONSTRAINT ck_product_barcode CHECK (barcode IS NULL OR barcode ~ '^([0-9]{8}|[0-9]{12,14})$'),
    CONSTRAINT ck_product_deactivation CHECK (active = (deactivated_at IS NULL))
);

CREATE UNIQUE INDEX uq_product_seller_sku ON product (seller_id, lower(sku));
CREATE INDEX ix_product_seller_created ON product (seller_id, created_at DESC, id);
CREATE INDEX ix_product_created ON product (created_at DESC, id);
CREATE INDEX ix_product_sku ON product (lower(sku));
CREATE INDEX ix_product_updated ON product (updated_at, id);
CREATE INDEX ix_product_search_trgm ON product USING gin (lower(sku || ' ' || name) gin_trgm_ops);
