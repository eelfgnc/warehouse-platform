-- Inspection result (architecture/database/inbound-service.md 4.4 to 4.6). inbound_unit.put_away_item_id comes with the
-- put-away tables it refers to.

CREATE SEQUENCE inbound_unit_barcode_seq;

CREATE TABLE inbound_line_rejection (
    id          uuid        NOT NULL,
    line_id     uuid        NOT NULL,
    shipment_id uuid        NOT NULL,
    seller_id   uuid        NOT NULL,
    reason_code varchar(20) NOT NULL,
    quantity    int         NOT NULL,
    note        varchar(1000),
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_inbound_line_rejection PRIMARY KEY (id),
    CONSTRAINT fk_inbound_line_rejection_line
        FOREIGN KEY (line_id) REFERENCES inbound_shipment_line (id) ON DELETE CASCADE,
    CONSTRAINT fk_inbound_line_rejection_shipment
        FOREIGN KEY (shipment_id) REFERENCES inbound_shipment (id) ON DELETE CASCADE,
    CONSTRAINT uq_inbound_line_rejection_reason UNIQUE (line_id, reason_code),
    CONSTRAINT ck_inbound_line_rejection_quantity CHECK (quantity > 0),
    CONSTRAINT ck_inbound_line_rejection_reason_code CHECK (reason_code IN
        ('DAMAGED', 'DEFECTIVE', 'WRONG_ITEM', 'EXPIRED', 'MISSING_PARTS', 'NOT_LABELED', 'OTHER')),
    CONSTRAINT ck_inbound_line_rejection_note
        CHECK (reason_code <> 'OTHER' OR (note IS NOT NULL AND btrim(note) <> ''))
);
CREATE INDEX ix_inbound_line_rejection_shipment ON inbound_line_rejection (shipment_id);

CREATE TABLE inbound_line_attachment (
    line_id       uuid        NOT NULL,
    attachment_id uuid        NOT NULL,
    shipment_id   uuid        NOT NULL,
    seller_id     uuid        NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_inbound_line_attachment PRIMARY KEY (line_id, attachment_id),
    CONSTRAINT fk_inbound_line_attachment_line
        FOREIGN KEY (line_id) REFERENCES inbound_shipment_line (id) ON DELETE CASCADE,
    CONSTRAINT fk_inbound_line_attachment_shipment
        FOREIGN KEY (shipment_id) REFERENCES inbound_shipment (id) ON DELETE CASCADE
);
CREATE INDEX ix_inbound_line_attachment_shipment ON inbound_line_attachment (shipment_id);

CREATE TABLE inbound_unit (
    id                  uuid        NOT NULL,
    shipment_id         uuid        NOT NULL,
    line_id             uuid        NOT NULL,
    seller_id           uuid        NOT NULL,
    product_id          uuid        NOT NULL,
    unit_index          integer     NOT NULL,
    barcode             varchar(20) NOT NULL,
    manufacturer_serial varchar(100),
    outcome             varchar(20) NOT NULL,
    reason_code         varchar(20),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_inbound_unit PRIMARY KEY (id),
    CONSTRAINT fk_inbound_unit_shipment
        FOREIGN KEY (shipment_id) REFERENCES inbound_shipment (id) ON DELETE CASCADE,
    CONSTRAINT fk_inbound_unit_line
        FOREIGN KEY (line_id) REFERENCES inbound_shipment_line (id) ON DELETE CASCADE,
    CONSTRAINT uq_inbound_unit_barcode UNIQUE (barcode),
    CONSTRAINT uq_inbound_unit_line_index UNIQUE (line_id, unit_index),
    CONSTRAINT ck_inbound_unit_index CHECK (unit_index >= 0),
    CONSTRAINT ck_inbound_unit_outcome CHECK (outcome IN ('ACCEPTED', 'REJECTED')),
    CONSTRAINT ck_inbound_unit_reason_code CHECK (reason_code IS NULL OR (outcome = 'REJECTED' AND reason_code IN
        ('DAMAGED', 'DEFECTIVE', 'WRONG_ITEM', 'EXPIRED', 'MISSING_PARTS', 'NOT_LABELED', 'OTHER')))
);
CREATE UNIQUE INDEX uq_inbound_unit_line_serial ON inbound_unit (line_id, manufacturer_serial)
    WHERE manufacturer_serial IS NOT NULL;
CREATE INDEX ix_inbound_unit_shipment_line ON inbound_unit (shipment_id, line_id);
CREATE INDEX ix_inbound_unit_serial ON inbound_unit (seller_id, product_id, manufacturer_serial)
    WHERE manufacturer_serial IS NOT NULL;
