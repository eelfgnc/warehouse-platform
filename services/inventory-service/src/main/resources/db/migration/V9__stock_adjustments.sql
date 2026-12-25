-- Stock adjustments (architecture/database/inventory-service.md 4.13 and 4.14). The columns of DAMAGED adjustments are
-- there already; only the code that writes them is missing.

CREATE TABLE stock_adjustment (
    id                     uuid          NOT NULL,
    seller_id              uuid          NOT NULL,
    product_id             uuid          NOT NULL,
    sku                    varchar(64)   NOT NULL,
    tracking_mode          varchar(16)   NOT NULL,
    warehouse_id           uuid          NOT NULL,
    location_id            uuid          NOT NULL,
    stock_item_id          uuid          NOT NULL,
    quantity_delta         integer       NOT NULL,
    reason_code            varchar(24)   NOT NULL,
    damage_reason_code     varchar(20),
    note                   varchar(1000) NOT NULL,
    seller_note            varchar(500),
    quarantine_lot_id      uuid,
    quarantine_location_id uuid,
    adjusted_at            timestamptz   NOT NULL,
    created_at             timestamptz   NOT NULL DEFAULT now(),
    created_by             uuid          NOT NULL,
    CONSTRAINT pk_stock_adjustment PRIMARY KEY (id),
    CONSTRAINT fk_adjustment_stock_item FOREIGN KEY (stock_item_id) REFERENCES stock_item (id),
    CONSTRAINT fk_adjustment_lot FOREIGN KEY (quarantine_lot_id) REFERENCES quarantine_lot (id),
    CONSTRAINT ck_adjustment_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED')),
    CONSTRAINT ck_adjustment_reason CHECK (reason_code IN ('COUNT_CORRECTION', 'LOST', 'FOUND', 'DAMAGED')),
    -- 1 to 100 000 items per adjustment (TL-12)
    CONSTRAINT ck_adjustment_delta CHECK (quantity_delta <> 0 AND quantity_delta BETWEEN -100000 AND 100000),
    CONSTRAINT ck_adjustment_decrease CHECK (reason_code NOT IN ('LOST', 'DAMAGED') OR quantity_delta < 0),
    CONSTRAINT ck_adjustment_increase CHECK (reason_code <> 'FOUND' OR quantity_delta > 0),
    CONSTRAINT ck_adjustment_count CHECK (reason_code <> 'COUNT_CORRECTION' OR tracking_mode = 'QUANTITY'),
    CONSTRAINT ck_adjustment_note CHECK (length(btrim(note)) > 0),
    CONSTRAINT ck_adjustment_lot CHECK ((reason_code = 'DAMAGED') = (quarantine_lot_id IS NOT NULL)),
    CONSTRAINT ck_adjustment_damage_reason CHECK ((reason_code = 'DAMAGED') = (damage_reason_code IS NOT NULL)),
    CONSTRAINT ck_adjustment_damage_code CHECK (damage_reason_code IN ('DAMAGED', 'DEFECTIVE', 'WRONG_ITEM',
        'EXPIRED', 'MISSING_PARTS', 'NOT_LABELED', 'OTHER')),
    CONSTRAINT ck_adjustment_other_note CHECK (damage_reason_code IS DISTINCT FROM 'OTHER' OR seller_note IS NOT NULL),
    CONSTRAINT ck_adjustment_quarantine_location
        CHECK ((reason_code = 'DAMAGED') = (quarantine_location_id IS NOT NULL))
);
CREATE INDEX ix_adj_wh_created ON stock_adjustment (warehouse_id, created_at DESC);
CREATE INDEX ix_adj_product_created ON stock_adjustment (product_id, created_at DESC);
CREATE INDEX ix_adj_seller_created ON stock_adjustment (seller_id, created_at DESC);

CREATE TABLE stock_adjustment_unit (
    adjustment_id uuid        NOT NULL,
    unit_id       uuid        NOT NULL,
    seller_id     uuid        NOT NULL,
    from_status   varchar(24) NOT NULL,
    to_status     varchar(24) NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    created_by    uuid,
    CONSTRAINT pk_stock_adjustment_unit PRIMARY KEY (adjustment_id, unit_id),
    CONSTRAINT fk_adjustment_unit_adjustment FOREIGN KEY (adjustment_id) REFERENCES stock_adjustment (id),
    CONSTRAINT fk_adjustment_unit_unit FOREIGN KEY (unit_id) REFERENCES inventory_unit (id)
);

-- A DAMAGED adjustment and its lot refer to each other and are inserted in one transaction: the lot first.
ALTER TABLE quarantine_lot
    ADD CONSTRAINT fk_lot_source_adjustment FOREIGN KEY (source_adjustment_id) REFERENCES stock_adjustment (id)
        DEFERRABLE INITIALLY DEFERRED;

-- Append-only tables (data model, section 1): the app role may only read and insert.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inventory_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON stock_adjustment, stock_adjustment_unit FROM inventory_app;
    END IF;
END
$$;
