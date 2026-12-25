-- Quarantine lots (architecture/database/inventory-service.md 4.10 to 4.12), created from rejected inspection items.
-- stock_adjustment does not exist yet: the migration that creates it adds the (deferrable) foreign key of
-- quarantine_lot.source_adjustment_id.

-- lot numbers are QL- and 8 digits (ADR-0018 decision 5); gaps are allowed
CREATE SEQUENCE quarantine_lot_number_seq AS bigint MAXVALUE 99999999;

CREATE TABLE quarantine_lot (
    id                          uuid         NOT NULL,
    lot_number                  varchar(20)  NOT NULL,
    seller_id                   uuid         NOT NULL,
    product_id                  uuid         NOT NULL,
    sku                         varchar(64)  NOT NULL,
    tracking_mode               varchar(16)  NOT NULL,
    warehouse_id                uuid         NOT NULL,
    location_id                 uuid         NOT NULL,
    quantity                    integer      NOT NULL,
    source_type                 varchar(16)  NOT NULL,
    source_shipment_id          uuid,
    source_shipment_number      varchar(20),
    source_shipment_line_id     uuid,
    source_adjustment_id        uuid,
    status                      varchar(24)  NOT NULL DEFAULT 'AWAITING_DECISION',
    decision                    varchar(24),
    decided_at                  timestamptz,
    decided_by                  uuid,
    return_recipient_name       varchar(200),
    return_recipient_phone      varchar(16),
    return_recipient_email      varchar(254),
    return_address_line1        varchar(200),
    return_address_line2        varchar(200),
    return_address_city         varchar(100),
    return_address_postal_code  varchar(20),
    return_address_region       varchar(100),
    return_address_country      char(2),
    return_order_id             uuid,
    return_picked_at            timestamptz,
    return_carrier              varchar(100),
    return_tracking_number      varchar(100),
    returned_at                 timestamptz,
    disposed_at                 timestamptz,
    disposed_by                 uuid,
    disposal_note               varchar(500),
    created_at                  timestamptz  NOT NULL DEFAULT now(),
    updated_at                  timestamptz  NOT NULL DEFAULT now(),
    created_by                  uuid,
    updated_by                  uuid,
    version                     bigint       NOT NULL DEFAULT 0,
    CONSTRAINT pk_quarantine_lot PRIMARY KEY (id),
    CONSTRAINT uq_lot_number UNIQUE (lot_number),
    CONSTRAINT ck_lot_number CHECK (lot_number ~ '^QL-[0-9]{8}$'),
    CONSTRAINT ck_lot_quantity CHECK (quantity > 0),
    CONSTRAINT ck_lot_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED')),
    CONSTRAINT ck_lot_source_type CHECK (source_type IN ('INSPECTION', 'ADJUSTMENT')),
    CONSTRAINT ck_lot_source_inspection CHECK (source_type <> 'INSPECTION' OR (source_shipment_id IS NOT NULL
        AND source_shipment_number IS NOT NULL AND source_shipment_line_id IS NOT NULL)),
    CONSTRAINT ck_lot_source_adjustment CHECK (source_type <> 'ADJUSTMENT' OR source_adjustment_id IS NOT NULL),
    CONSTRAINT ck_lot_status CHECK (status IN ('AWAITING_DECISION', 'DISPOSAL_REQUESTED', 'RETURN_REQUESTED',
        'DISPOSED', 'RETURNED')),
    CONSTRAINT ck_lot_decision CHECK (decision IN ('DISPOSE', 'RETURN_TO_SELLER')),
    CONSTRAINT ck_lot_status_decision CHECK ((status = 'AWAITING_DECISION') = (decision IS NULL)
        AND (status NOT IN ('DISPOSAL_REQUESTED', 'DISPOSED') OR decision = 'DISPOSE')
        AND (status NOT IN ('RETURN_REQUESTED', 'RETURNED') OR decision = 'RETURN_TO_SELLER')),
    CONSTRAINT ck_lot_decided CHECK (decision IS NULL OR (decided_at IS NOT NULL AND decided_by IS NOT NULL)),
    CONSTRAINT ck_lot_return_recipient CHECK (CASE WHEN decision = 'RETURN_TO_SELLER'
        THEN num_nulls(return_recipient_name, return_recipient_phone, return_recipient_email, return_address_line1,
                       return_address_city, return_address_postal_code, return_address_country) = 0
        ELSE num_nonnulls(return_recipient_name, return_recipient_phone, return_recipient_email, return_address_line1,
                          return_address_line2, return_address_city, return_address_postal_code, return_address_region,
                          return_address_country) = 0 END),
    CONSTRAINT ck_lot_return_phone CHECK (return_recipient_phone ~ '^\+[1-9][0-9]{1,14}$'),
    CONSTRAINT ck_lot_disposed CHECK ((status = 'DISPOSED') = (disposed_at IS NOT NULL)),
    CONSTRAINT ck_lot_returned CHECK ((status = 'RETURNED') = (returned_at IS NOT NULL))
);
-- one lot per rejected shipment line (UC-INVENTORY-012 BR-1, BR-5)
CREATE UNIQUE INDEX uq_lot_source_line ON quarantine_lot (source_shipment_line_id)
    WHERE source_shipment_line_id IS NOT NULL;
CREATE UNIQUE INDEX uq_lot_source_adjustment ON quarantine_lot (source_adjustment_id)
    WHERE source_adjustment_id IS NOT NULL;
CREATE INDEX ix_lot_seller_status ON quarantine_lot (seller_id, status, created_at DESC);
CREATE INDEX ix_lot_seller_product ON quarantine_lot (seller_id, product_id);
CREATE INDEX ix_lot_wh_status ON quarantine_lot (warehouse_id, status, created_at);
CREATE INDEX ix_lot_return_order ON quarantine_lot (return_order_id) WHERE return_order_id IS NOT NULL;
CREATE INDEX ix_lot_location_open ON quarantine_lot (location_id)
    WHERE status IN ('AWAITING_DECISION', 'DISPOSAL_REQUESTED', 'RETURN_REQUESTED');

CREATE TABLE quarantine_lot_reason (
    id          uuid        NOT NULL,
    lot_id      uuid        NOT NULL,
    seller_id   uuid        NOT NULL,
    reason_code varchar(20) NOT NULL,
    quantity    integer     NOT NULL,
    note        varchar(1000),
    created_at  timestamptz NOT NULL DEFAULT now(),
    created_by  uuid,
    CONSTRAINT pk_quarantine_lot_reason PRIMARY KEY (id),
    CONSTRAINT fk_lot_reason_lot FOREIGN KEY (lot_id) REFERENCES quarantine_lot (id),
    CONSTRAINT ck_lot_reason_code CHECK (reason_code IN ('DAMAGED', 'DEFECTIVE', 'WRONG_ITEM', 'EXPIRED',
        'MISSING_PARTS', 'NOT_LABELED', 'OTHER')),
    CONSTRAINT ck_lot_reason_quantity CHECK (quantity > 0),
    CONSTRAINT ck_lot_reason_note CHECK (reason_code <> 'OTHER' OR note IS NOT NULL)
);
CREATE INDEX ix_lot_reason_lot ON quarantine_lot_reason (lot_id);

CREATE TABLE quarantine_lot_attachment (
    lot_id        uuid        NOT NULL,
    attachment_id uuid        NOT NULL,
    seller_id     uuid        NOT NULL,
    position      smallint    NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    created_by    uuid,
    CONSTRAINT pk_quarantine_lot_attachment PRIMARY KEY (lot_id, attachment_id),
    CONSTRAINT fk_lot_attachment_lot FOREIGN KEY (lot_id) REFERENCES quarantine_lot (id)
);

ALTER TABLE inventory_unit
    ADD CONSTRAINT fk_inventory_unit_lot FOREIGN KEY (quarantine_lot_id) REFERENCES quarantine_lot (id);
ALTER TABLE stock_movement
    ADD CONSTRAINT fk_movement_lot FOREIGN KEY (quarantine_lot_id) REFERENCES quarantine_lot (id);

-- Append-only tables (data model, section 1): the app role may only read and insert.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inventory_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON quarantine_lot_reason, quarantine_lot_attachment FROM inventory_app;
    END IF;
END
$$;
