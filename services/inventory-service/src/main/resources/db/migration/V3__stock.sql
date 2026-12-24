-- Stock model (architecture/database/inventory-service.md 4.2 to 4.4 and 4.16). The tables reservation and
-- quarantine_lot do not exist yet: the migrations that create them add the foreign keys of
-- inventory_unit.current_reservation_id, inventory_unit.quarantine_lot_id and stock_movement.quarantine_lot_id.

CREATE TABLE stock_item (
    id               uuid        NOT NULL,
    seller_id        uuid        NOT NULL,
    product_id       uuid        NOT NULL,
    tracking_mode    varchar(16) NOT NULL,
    warehouse_id     uuid        NOT NULL,
    location_id      uuid        NOT NULL,
    on_hand          integer     NOT NULL DEFAULT 0,
    reserved         integer     NOT NULL DEFAULT 0,
    available        integer     NOT NULL GENERATED ALWAYS AS (on_hand - reserved) STORED,
    last_movement_at timestamptz,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    created_by       uuid,
    updated_by       uuid,
    version          bigint      NOT NULL DEFAULT 0,
    CONSTRAINT pk_stock_item PRIMARY KEY (id),
    CONSTRAINT uq_stock_item_location_product UNIQUE (location_id, product_id),
    CONSTRAINT fk_stock_item_product_stock FOREIGN KEY (product_id) REFERENCES product_stock (product_id),
    CONSTRAINT ck_stock_item_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED')),
    CONSTRAINT ck_stock_item_on_hand CHECK (on_hand >= 0),
    CONSTRAINT ck_stock_item_reserved CHECK (reserved >= 0),
    CONSTRAINT ck_stock_item_reserved_on_hand CHECK (reserved <= on_hand)
);
CREATE INDEX ix_stock_item_seller_product_wh ON stock_item (seller_id, product_id, warehouse_id)
    INCLUDE (location_id, on_hand, reserved);
CREATE INDEX ix_stock_item_wh_product ON stock_item (warehouse_id, product_id);
CREATE INDEX ix_stock_item_product ON stock_item (product_id);

CREATE TABLE inventory_unit (
    id                     uuid        NOT NULL,
    barcode                varchar(20) NOT NULL,
    manufacturer_serial    varchar(128),
    seller_id              uuid        NOT NULL,
    product_id             uuid        NOT NULL,
    warehouse_id           uuid        NOT NULL,
    location_id            uuid,
    status                 varchar(24) NOT NULL,
    current_reservation_id uuid,
    quarantine_lot_id      uuid,
    quarantine_reason_code varchar(20),
    source_shipment_id     uuid        NOT NULL,
    outbound_order_id      uuid,
    created_at             timestamptz NOT NULL DEFAULT now(),
    updated_at             timestamptz NOT NULL DEFAULT now(),
    created_by             uuid,
    updated_by             uuid,
    version                bigint      NOT NULL DEFAULT 0,
    CONSTRAINT pk_inventory_unit PRIMARY KEY (id),
    CONSTRAINT uq_inventory_unit_barcode UNIQUE (barcode),
    CONSTRAINT ck_inventory_unit_status CHECK (status IN ('AVAILABLE', 'RESERVED', 'PICKED', 'PACKED', 'SHIPPED',
        'QUARANTINED', 'DISPOSED', 'RETURNED_TO_SELLER', 'LOST')),
    CONSTRAINT ck_inventory_unit_reserved
        CHECK (status <> 'RESERVED' OR current_reservation_id IS NOT NULL),
    CONSTRAINT ck_inventory_unit_located
        CHECK (status NOT IN ('AVAILABLE', 'RESERVED', 'QUARANTINED') OR location_id IS NOT NULL),
    CONSTRAINT ck_inventory_unit_lot
        CHECK (status NOT IN ('QUARANTINED', 'DISPOSED', 'RETURNED_TO_SELLER') OR quarantine_lot_id IS NOT NULL),
    CONSTRAINT ck_inventory_unit_reason_code CHECK (quarantine_reason_code IN ('DAMAGED', 'DEFECTIVE', 'WRONG_ITEM',
        'EXPIRED', 'MISSING_PARTS', 'NOT_LABELED', 'OTHER')),
    CONSTRAINT ck_inventory_unit_reason_lot
        CHECK (quarantine_reason_code IS NULL OR quarantine_lot_id IS NOT NULL)
);
CREATE INDEX ix_inventory_unit_seller_product_status ON inventory_unit (seller_id, product_id, status);
CREATE INDEX ix_inventory_unit_alloc ON inventory_unit (location_id, product_id, id) WHERE status = 'AVAILABLE';
CREATE INDEX ix_inventory_unit_wh_status ON inventory_unit (warehouse_id, status, product_id);
CREATE INDEX ix_inventory_unit_reservation ON inventory_unit (current_reservation_id)
    WHERE current_reservation_id IS NOT NULL;
CREATE INDEX ix_inventory_unit_lot ON inventory_unit (quarantine_lot_id) WHERE quarantine_lot_id IS NOT NULL;
CREATE INDEX ix_inventory_unit_location ON inventory_unit (location_id) WHERE location_id IS NOT NULL;

CREATE TABLE inventory_unit_history (
    id           uuid        NOT NULL,
    unit_id      uuid        NOT NULL,
    seller_id    uuid        NOT NULL,
    from_status  varchar(24),
    to_status    varchar(24) NOT NULL,
    warehouse_id uuid        NOT NULL,
    location_id  uuid,
    cause        varchar(24) NOT NULL,
    cause_id     uuid,
    occurred_at  timestamptz NOT NULL,
    created_by   uuid,
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_inventory_unit_history PRIMARY KEY (id),
    CONSTRAINT fk_unit_history_unit FOREIGN KEY (unit_id) REFERENCES inventory_unit (id),
    CONSTRAINT ck_unit_history_from_status CHECK (from_status IN ('AVAILABLE', 'RESERVED', 'PICKED', 'PACKED',
        'SHIPPED', 'QUARANTINED', 'DISPOSED', 'RETURNED_TO_SELLER', 'LOST')),
    CONSTRAINT ck_unit_history_to_status CHECK (to_status IN ('AVAILABLE', 'RESERVED', 'PICKED', 'PACKED',
        'SHIPPED', 'QUARANTINED', 'DISPOSED', 'RETURNED_TO_SELLER', 'LOST')),
    CONSTRAINT ck_unit_history_cause CHECK (cause IN ('PUT_AWAY', 'INSPECTION_REJECTED', 'RESERVED', 'RELEASED',
        'PICKED', 'PACKED', 'SHIPPED', 'ADJUSTMENT', 'DISPOSAL', 'RETURN_SHIPPED', 'MOVE'))
);
CREATE INDEX ix_unit_history_unit ON inventory_unit_history (unit_id, occurred_at);

CREATE TABLE stock_movement (
    id                uuid        NOT NULL,
    seller_id         uuid        NOT NULL,
    product_id        uuid        NOT NULL,
    warehouse_id      uuid        NOT NULL,
    location_id       uuid        NOT NULL,
    stock_item_id     uuid,
    quarantine_lot_id uuid,
    movement_type     varchar(24) NOT NULL,
    on_hand_delta     integer     NOT NULL DEFAULT 0,
    reserved_delta    integer     NOT NULL DEFAULT 0,
    quarantined_delta integer     NOT NULL DEFAULT 0,
    source_type       varchar(24) NOT NULL,
    source_id         uuid        NOT NULL,
    occurred_at       timestamptz NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    created_by        uuid,
    CONSTRAINT pk_stock_movement PRIMARY KEY (id),
    CONSTRAINT fk_movement_stock_item FOREIGN KEY (stock_item_id) REFERENCES stock_item (id),
    CONSTRAINT ck_movement_type CHECK (movement_type IN ('PUT_AWAY', 'RESERVE', 'RELEASE', 'PICK', 'ADJUSTMENT',
        'MOVE_OUT', 'MOVE_IN', 'QUARANTINE_IN', 'QUARANTINE_DISPOSED', 'QUARANTINE_RETURNED')),
    CONSTRAINT ck_movement_source_type CHECK (source_type IN ('INBOUND_SHIPMENT', 'FULFILLMENT_ORDER', 'RESERVATION',
        'STOCK_ADJUSTMENT', 'STOCK_MOVE', 'QUARANTINE_LOT')),
    CONSTRAINT ck_movement_target CHECK (stock_item_id IS NOT NULL OR quarantine_lot_id IS NOT NULL),
    CONSTRAINT ck_movement_delta CHECK (on_hand_delta <> 0 OR reserved_delta <> 0 OR quarantined_delta <> 0)
);
CREATE INDEX ix_movement_stock_item ON stock_movement (stock_item_id, occurred_at);
CREATE INDEX ix_movement_source ON stock_movement (source_type, source_id);

-- Append-only tables (data model, section 1): the app role may only read and insert.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inventory_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON inventory_unit_history, stock_movement FROM inventory_app;
    END IF;
END
$$;
