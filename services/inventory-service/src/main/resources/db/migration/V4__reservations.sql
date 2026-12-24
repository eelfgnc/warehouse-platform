-- Reservation model (architecture/database/inventory-service.md 4.5 to 4.9). Nothing is ever deleted.

CREATE TABLE reservation (
    id                   uuid        NOT NULL,
    fulfillment_order_id uuid        NOT NULL,
    seller_id            uuid        NOT NULL,
    warehouse_id         uuid        NOT NULL,
    recipient_country    char(2)     NOT NULL,
    status               varchar(16) NOT NULL DEFAULT 'ACTIVE',
    reserved_at          timestamptz NOT NULL,
    consumed_at          timestamptz,
    released_at          timestamptz,
    release_reason       varchar(32),
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    created_by           uuid,
    updated_by           uuid,
    version              bigint      NOT NULL DEFAULT 0,
    CONSTRAINT pk_reservation PRIMARY KEY (id),
    CONSTRAINT uq_reservation_order UNIQUE (fulfillment_order_id),
    CONSTRAINT ck_reservation_status CHECK (status IN ('ACTIVE', 'CONSUMED', 'RELEASED')),
    CONSTRAINT ck_reservation_consumed CHECK ((status = 'CONSUMED') = (consumed_at IS NOT NULL)),
    CONSTRAINT ck_reservation_released
        CHECK ((status = 'RELEASED') = (released_at IS NOT NULL AND release_reason IS NOT NULL)),
    CONSTRAINT ck_reservation_release_reason CHECK (release_reason IN ('ORDER_CANCELLED'))
);
CREATE INDEX ix_reservation_wh_status ON reservation (warehouse_id, status);

CREATE TABLE reservation_line (
    id             uuid        NOT NULL,
    reservation_id uuid        NOT NULL,
    seller_id      uuid        NOT NULL,
    order_line_id  uuid        NOT NULL,
    product_id     uuid        NOT NULL,
    sku            varchar(64) NOT NULL,
    quantity       integer     NOT NULL,
    CONSTRAINT pk_reservation_line PRIMARY KEY (id),
    CONSTRAINT uq_reservation_line_order_line UNIQUE (reservation_id, order_line_id),
    CONSTRAINT fk_reservation_line_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT ck_reservation_line_quantity CHECK (quantity > 0)
);

CREATE TABLE reservation_allocation (
    id             uuid        NOT NULL,
    reservation_id uuid        NOT NULL,
    seller_id      uuid        NOT NULL,
    product_id     uuid        NOT NULL,
    stock_item_id  uuid        NOT NULL,
    location_id    uuid        NOT NULL,
    location_code  varchar(64) NOT NULL,
    quantity       integer     NOT NULL,
    CONSTRAINT pk_reservation_allocation PRIMARY KEY (id),
    CONSTRAINT uq_reservation_allocation_item UNIQUE (reservation_id, stock_item_id),
    CONSTRAINT fk_allocation_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT fk_allocation_stock_item FOREIGN KEY (stock_item_id) REFERENCES stock_item (id),
    CONSTRAINT ck_allocation_quantity CHECK (quantity > 0)
);
CREATE INDEX ix_allocation_stock_item ON reservation_allocation (stock_item_id);

CREATE TABLE reservation_allocation_unit (
    allocation_id uuid NOT NULL,
    unit_id       uuid NOT NULL,
    seller_id     uuid NOT NULL,
    CONSTRAINT pk_reservation_allocation_unit PRIMARY KEY (allocation_id, unit_id),
    CONSTRAINT fk_alloc_unit_allocation FOREIGN KEY (allocation_id) REFERENCES reservation_allocation (id),
    CONSTRAINT fk_alloc_unit_unit FOREIGN KEY (unit_id) REFERENCES inventory_unit (id)
);
CREATE INDEX ix_alloc_unit_unit ON reservation_allocation_unit (unit_id);

CREATE TABLE reservation_attempt (
    id                   uuid        NOT NULL,
    fulfillment_order_id uuid        NOT NULL,
    seller_id            uuid        NOT NULL,
    attempt_no           integer     NOT NULL,
    trigger_event_id     uuid        NOT NULL,
    outcome              varchar(16) NOT NULL,
    failure_reason       varchar(32),
    shortages            jsonb,
    reservation_id       uuid,
    attempted_at         timestamptz NOT NULL,
    created_at           timestamptz NOT NULL DEFAULT now(),
    created_by           uuid,
    CONSTRAINT pk_reservation_attempt PRIMARY KEY (id),
    CONSTRAINT uq_reservation_attempt_no UNIQUE (fulfillment_order_id, attempt_no),
    CONSTRAINT fk_attempt_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (id),
    CONSTRAINT ck_attempt_outcome CHECK (outcome IN ('SUCCEEDED', 'FAILED')),
    CONSTRAINT ck_attempt_succeeded CHECK ((outcome = 'SUCCEEDED') = (reservation_id IS NOT NULL)),
    CONSTRAINT ck_attempt_failed CHECK ((outcome = 'FAILED') = (failure_reason IS NOT NULL)),
    CONSTRAINT ck_attempt_failure_reason CHECK (failure_reason IN ('INSUFFICIENT_STOCK', 'PRODUCT_INACTIVE')),
    CONSTRAINT ck_attempt_no CHECK (attempt_no >= 1)
);

ALTER TABLE inventory_unit
    ADD CONSTRAINT fk_inventory_unit_reservation
        FOREIGN KEY (current_reservation_id) REFERENCES reservation (id);

-- Append-only tables (data model, section 1): the app role may only read and insert.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inventory_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON reservation_line, reservation_allocation, reservation_allocation_unit,
            reservation_attempt FROM inventory_app;
    END IF;
END
$$;
