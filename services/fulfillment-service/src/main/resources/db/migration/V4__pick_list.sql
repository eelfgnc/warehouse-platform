-- The pick list from the reservation result (architecture/database/fulfillment-service.md 3.4 and 3.5).
CREATE TABLE pick_allocation (
    id            uuid        NOT NULL,
    order_id      uuid        NOT NULL,
    line_id       uuid        NOT NULL,
    seller_id     uuid        NOT NULL,
    product_id    uuid        NOT NULL,
    sku           varchar(64) NOT NULL,
    location_id   uuid        NOT NULL,
    location_code varchar(64) NOT NULL,
    quantity      integer     NOT NULL,
    CONSTRAINT pk_pick_allocation PRIMARY KEY (id),
    CONSTRAINT fk_allocation_order FOREIGN KEY (order_id) REFERENCES fulfillment_order (id) ON DELETE CASCADE,
    CONSTRAINT fk_allocation_line FOREIGN KEY (line_id) REFERENCES fulfillment_order_line (id) ON DELETE CASCADE,
    CONSTRAINT uq_allocation_order_product_location UNIQUE (order_id, product_id, location_id),
    CONSTRAINT ck_allocation_quantity CHECK (quantity > 0)
);
CREATE INDEX ix_allocation_order ON pick_allocation (order_id);
CREATE INDEX ix_allocation_line ON pick_allocation (line_id);

CREATE TABLE pick_allocation_unit (
    allocation_id       uuid         NOT NULL,
    unit_id             uuid         NOT NULL,
    order_id            uuid         NOT NULL,
    seller_id           uuid         NOT NULL,
    barcode             varchar(64)  NOT NULL,
    manufacturer_serial varchar(100),
    CONSTRAINT pk_pick_allocation_unit PRIMARY KEY (allocation_id, unit_id),
    CONSTRAINT fk_unit_allocation FOREIGN KEY (allocation_id) REFERENCES pick_allocation (id) ON DELETE CASCADE,
    CONSTRAINT fk_unit_order FOREIGN KEY (order_id) REFERENCES fulfillment_order (id) ON DELETE CASCADE,
    CONSTRAINT uq_unit_order_unit UNIQUE (order_id, unit_id),
    CONSTRAINT uq_unit_order_barcode UNIQUE (order_id, barcode)
);
