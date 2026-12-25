-- Stock moves between two locations of one warehouse (architecture/database/inventory-service.md 4.14a and 4.14b).

CREATE TABLE stock_move (
    id                 uuid          NOT NULL,
    seller_id          uuid          NOT NULL,
    product_id         uuid          NOT NULL,
    sku                varchar(64)   NOT NULL,
    tracking_mode      varchar(16)   NOT NULL,
    warehouse_id       uuid          NOT NULL,
    from_location_id   uuid          NOT NULL,
    to_location_id     uuid          NOT NULL,
    from_stock_item_id uuid          NOT NULL,
    to_stock_item_id   uuid          NOT NULL,
    quantity           integer       NOT NULL,
    note               varchar(1000),
    moved_at           timestamptz   NOT NULL,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    created_by         uuid          NOT NULL,
    CONSTRAINT pk_stock_move PRIMARY KEY (id),
    CONSTRAINT fk_move_from_stock_item FOREIGN KEY (from_stock_item_id) REFERENCES stock_item (id),
    CONSTRAINT fk_move_to_stock_item FOREIGN KEY (to_stock_item_id) REFERENCES stock_item (id),
    CONSTRAINT ck_move_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED')),
    CONSTRAINT ck_move_quantity CHECK (quantity BETWEEN 1 AND 100000),
    CONSTRAINT ck_move_locations CHECK (from_location_id <> to_location_id),
    CONSTRAINT ck_move_stock_items CHECK (from_stock_item_id <> to_stock_item_id)
);
CREATE INDEX ix_move_wh_created ON stock_move (warehouse_id, created_at DESC);
CREATE INDEX ix_move_product_created ON stock_move (product_id, created_at DESC);
CREATE INDEX ix_move_from_location ON stock_move (from_location_id, created_at DESC);
CREATE INDEX ix_move_to_location ON stock_move (to_location_id, created_at DESC);

CREATE TABLE stock_move_unit (
    move_id   uuid NOT NULL,
    unit_id   uuid NOT NULL,
    seller_id uuid NOT NULL,
    CONSTRAINT pk_stock_move_unit PRIMARY KEY (move_id, unit_id),
    CONSTRAINT fk_move_unit_move FOREIGN KEY (move_id) REFERENCES stock_move (id),
    CONSTRAINT fk_move_unit_unit FOREIGN KEY (unit_id) REFERENCES inventory_unit (id)
);
CREATE INDEX ix_move_unit_unit ON stock_move_unit (unit_id);

-- Append-only tables (data model, section 1): the app role may only read and insert.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inventory_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON stock_move, stock_move_unit FROM inventory_app;
    END IF;
END
$$;
