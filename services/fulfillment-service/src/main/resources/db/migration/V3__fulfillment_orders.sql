-- Orders with recipient, lines and packing photos (architecture/database/fulfillment-service.md 3.1 to 3.3 and 3.6).
-- The pick list tables come with the reservation result.

-- FO- and RS- numbers share this sequence (ADR-0018 decision 5).
CREATE SEQUENCE fulfillment_order_number_seq MAXVALUE 99999999;

CREATE TABLE fulfillment_order (
    id                       uuid          NOT NULL,
    order_number             varchar(20)   NOT NULL,
    seller_id                uuid          NOT NULL,
    order_type               varchar(20)   NOT NULL,
    status                   varchar(30)   NOT NULL,
    quarantine_lot_id        uuid,
    external_order_reference varchar(100),
    sales_channel            varchar(100),
    warehouse_id             uuid,
    reservation_id           uuid,
    reservation_attempts     integer       NOT NULL DEFAULT 1,
    hold_reason              varchar(30),
    hold_shortages           jsonb,
    held_at                  timestamptz,
    ready_for_picking_at     timestamptz,
    picking_task_id          uuid,
    picking_started_at       timestamptz,
    picking_started_by       uuid,
    picked_at                timestamptz,
    picked_by                uuid,
    parcel_weight_grams      integer,
    parcel_length_mm         integer,
    parcel_width_mm          integer,
    parcel_height_mm         integer,
    packed_at                timestamptz,
    packed_by                uuid,
    carrier                  varchar(100),
    tracking_number          varchar(100),
    shipped_at               timestamptz,
    shipped_by               uuid,
    cancelled_from_status    varchar(30),
    cancellation_reason      varchar(1000),
    cancellation_reason_code varchar(30),
    cancellation_note        varchar(1000),
    cancelled_at             timestamptz,
    cancelled_by             uuid,
    cancelled_by_role        varchar(30),
    created_at               timestamptz   NOT NULL DEFAULT now(),
    created_by               uuid,
    updated_at               timestamptz   NOT NULL DEFAULT now(),
    updated_by               uuid,
    version                  bigint        NOT NULL DEFAULT 0,
    CONSTRAINT pk_fulfillment_order PRIMARY KEY (id),
    CONSTRAINT uq_fulfillment_order_number UNIQUE (order_number),
    CONSTRAINT ck_fo_order_type CHECK (order_type IN ('STANDARD', 'RETURN_TO_SELLER')),
    CONSTRAINT ck_fo_status CHECK (status IN ('AWAITING_RESERVATION', 'ON_HOLD', 'READY_FOR_PICKING', 'PICKING',
                                              'PICKED', 'PACKED', 'SHIPPED', 'CANCELLED')),
    CONSTRAINT ck_fo_type_fields CHECK (
        (order_type = 'RETURN_TO_SELLER' AND quarantine_lot_id IS NOT NULL AND external_order_reference IS NULL
             AND sales_channel IS NULL AND reservation_id IS NULL)
        OR (order_type = 'STANDARD' AND quarantine_lot_id IS NULL)),
    CONSTRAINT ck_fo_created_by CHECK (order_type = 'RETURN_TO_SELLER' OR created_by IS NOT NULL),
    CONSTRAINT ck_fo_return_never_unreserved
        CHECK (order_type = 'STANDARD' OR status NOT IN ('AWAITING_RESERVATION', 'ON_HOLD')),
    CONSTRAINT ck_fo_warehouse_known
        CHECK (warehouse_id IS NOT NULL OR status IN ('AWAITING_RESERVATION', 'ON_HOLD', 'CANCELLED')),
    CONSTRAINT ck_fo_hold CHECK ((status = 'ON_HOLD') = (hold_reason IS NOT NULL AND held_at IS NOT NULL)),
    CONSTRAINT ck_fo_hold_reason
        CHECK (hold_reason IS NULL OR hold_reason IN ('INSUFFICIENT_STOCK', 'PRODUCT_INACTIVE')),
    CONSTRAINT ck_fo_attempts CHECK (reservation_attempts >= 1),
    CONSTRAINT ck_fo_picked
        CHECK (status NOT IN ('PICKED', 'PACKED', 'SHIPPED') OR (picked_at IS NOT NULL AND picked_by IS NOT NULL)),
    CONSTRAINT ck_fo_packed CHECK (status NOT IN ('PACKED', 'SHIPPED') OR (packed_at IS NOT NULL
        AND packed_by IS NOT NULL AND parcel_weight_grams IS NOT NULL AND parcel_length_mm IS NOT NULL
        AND parcel_width_mm IS NOT NULL AND parcel_height_mm IS NOT NULL)),
    CONSTRAINT ck_fo_parcel_limits CHECK (
        (parcel_weight_grams IS NULL OR parcel_weight_grams BETWEEN 1 AND 1000000)
        AND (parcel_length_mm IS NULL OR parcel_length_mm BETWEEN 1 AND 3000)
        AND (parcel_width_mm IS NULL OR parcel_width_mm BETWEEN 1 AND 3000)
        AND (parcel_height_mm IS NULL OR parcel_height_mm BETWEEN 1 AND 3000)),
    CONSTRAINT ck_fo_shipped CHECK (status <> 'SHIPPED' OR (carrier IS NOT NULL AND tracking_number IS NOT NULL
        AND shipped_at IS NOT NULL AND shipped_by IS NOT NULL)),
    CONSTRAINT ck_fo_tracking_not_blank CHECK ((tracking_number IS NULL OR length(btrim(tracking_number)) > 0)
        AND (carrier IS NULL OR length(btrim(carrier)) > 0)),
    CONSTRAINT ck_fo_cancelled CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL
        AND cancelled_by_role IS NOT NULL AND cancelled_from_status IS NOT NULL)),
    CONSTRAINT ck_fo_cancelled_from CHECK (cancelled_from_status IS NULL OR cancelled_from_status IN
        ('AWAITING_RESERVATION', 'ON_HOLD', 'READY_FOR_PICKING', 'PICKING')),
    CONSTRAINT ck_fo_cancelled_by_role
        CHECK (cancelled_by_role IS NULL OR cancelled_by_role IN ('SELLER', 'WAREHOUSE_MANAGER', 'ADMIN')),
    CONSTRAINT ck_fo_cancellation_reason_code CHECK (cancellation_reason_code IS NULL OR cancellation_reason_code IN
        ('ITEM_NOT_FOUND', 'ITEM_DAMAGED', 'SELLER_REQUEST', 'ADDRESS_ISSUE', 'OTHER')),
    CONSTRAINT ck_fo_cancellation_note_staff
        CHECK (cancellation_note IS NULL OR cancellation_reason_code IS NOT NULL),
    CONSTRAINT ck_fo_return_never_cancelled CHECK (order_type = 'STANDARD' OR status <> 'CANCELLED'),
    CONSTRAINT ck_fo_order_number_format CHECK (
        (order_type = 'STANDARD' AND order_number ~ '^FO-[0-9]{8}$')
        OR (order_type = 'RETURN_TO_SELLER' AND order_number ~ '^RS-[0-9]{8}$'))
);
CREATE UNIQUE INDEX uq_fulfillment_order_quarantine_lot ON fulfillment_order (quarantine_lot_id)
    WHERE quarantine_lot_id IS NOT NULL;
CREATE INDEX ix_fo_seller_created ON fulfillment_order (seller_id, created_at DESC, id DESC);
CREATE INDEX ix_fo_seller_status_created ON fulfillment_order (seller_id, status, created_at DESC);
CREATE INDEX ix_fo_warehouse_status_created ON fulfillment_order (warehouse_id, status, created_at DESC)
    WHERE warehouse_id IS NOT NULL;
CREATE INDEX ix_fo_status_created ON fulfillment_order (status, created_at DESC);
CREATE INDEX ix_fo_external_ref ON fulfillment_order (seller_id, external_order_reference)
    WHERE external_order_reference IS NOT NULL;
CREATE INDEX ix_fo_external_ref_global ON fulfillment_order (external_order_reference)
    WHERE external_order_reference IS NOT NULL;

-- Buyer personal data (PII), apart from the order so that it is clearly delimited.
CREATE TABLE fulfillment_order_recipient (
    order_id      uuid         NOT NULL,
    seller_id     uuid         NOT NULL,
    name          varchar(200) NOT NULL,
    phone         varchar(16)  NOT NULL,
    email         varchar(254) NOT NULL,
    address_line1 varchar(200) NOT NULL,
    address_line2 varchar(200),
    city          varchar(100) NOT NULL,
    postal_code   varchar(20),
    region        varchar(100),
    country       char(2)      NOT NULL,
    CONSTRAINT pk_fulfillment_order_recipient PRIMARY KEY (order_id),
    CONSTRAINT fk_recipient_order FOREIGN KEY (order_id) REFERENCES fulfillment_order (id) ON DELETE CASCADE,
    CONSTRAINT ck_recipient_country CHECK (country ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_recipient_phone CHECK (phone ~ '^\+[1-9][0-9]{1,14}$'),
    CONSTRAINT ck_recipient_name_not_blank CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_recipient_email_not_blank CHECK (length(btrim(email)) > 0)
);

CREATE TABLE fulfillment_order_line (
    id            uuid         NOT NULL,
    order_id      uuid         NOT NULL,
    seller_id     uuid         NOT NULL,
    line_no       smallint     NOT NULL,
    product_id    uuid         NOT NULL,
    sku           varchar(64)  NOT NULL,
    product_name  varchar(200) NOT NULL,
    tracking_mode varchar(20)  NOT NULL,
    quantity      integer      NOT NULL,
    CONSTRAINT pk_fulfillment_order_line PRIMARY KEY (id),
    CONSTRAINT fk_line_order FOREIGN KEY (order_id) REFERENCES fulfillment_order (id) ON DELETE CASCADE,
    CONSTRAINT uq_line_order_product UNIQUE (order_id, product_id),
    CONSTRAINT uq_line_order_line_no UNIQUE (order_id, line_no),
    CONSTRAINT ck_line_quantity CHECK (quantity BETWEEN 1 AND 100000),
    CONSTRAINT ck_line_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED')),
    CONSTRAINT ck_line_no CHECK (line_no >= 1)
);

-- Written at packing; the seller detail already reads it (PO-2).
CREATE TABLE parcel_attachment (
    order_id      uuid        NOT NULL,
    attachment_id uuid        NOT NULL,
    seller_id     uuid        NOT NULL,
    position      smallint    NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_parcel_attachment PRIMARY KEY (order_id, attachment_id),
    CONSTRAINT fk_parcel_attachment_order FOREIGN KEY (order_id) REFERENCES fulfillment_order (id) ON DELETE CASCADE,
    CONSTRAINT uq_parcel_attachment_position UNIQUE (order_id, position),
    CONSTRAINT ck_parcel_attachment_position CHECK (position BETWEEN 1 AND 10)
);
