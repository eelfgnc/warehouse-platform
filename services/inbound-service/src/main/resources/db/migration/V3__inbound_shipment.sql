-- Inbound shipments with lines and packages (architecture/database/inbound-service.md 4.1 to 4.3, 7). The tables of
-- inspection and put away come with their own issues.

CREATE SEQUENCE inbound_shipment_number_seq;

CREATE TABLE inbound_shipment (
    id                      uuid         NOT NULL,
    shipment_number         varchar(20)  NOT NULL,
    seller_id               uuid         NOT NULL,
    warehouse_id            uuid         NOT NULL,
    status                  varchar(20)  NOT NULL DEFAULT 'DRAFT',
    expected_arrival_date   date,
    ship_to_line1           varchar(200) NOT NULL,
    ship_to_line2           varchar(200),
    ship_to_city            varchar(100) NOT NULL,
    ship_to_postal_code     varchar(20),
    ship_to_region          varchar(100),
    ship_to_country         char(2)      NOT NULL,
    submitted_at            timestamptz,
    submitted_by_user_id    uuid,
    received_at             timestamptz,
    received_by_user_id     uuid,
    packages_received_count int,
    has_discrepancy         boolean,
    inspected_at            timestamptz,
    inspected_by_user_id    uuid,
    quarantine_location_id  uuid,
    completed_at            timestamptz,
    completed_by_user_id    uuid,
    cancelled_at            timestamptz,
    cancelled_by_user_id    uuid,
    cancelled_from_status   varchar(20),
    cancel_reason           varchar(1000),
    cancel_reason_code      varchar(30),
    cancel_note             varchar(1000),
    created_at              timestamptz  NOT NULL DEFAULT now(),
    created_by_user_id      uuid         NOT NULL,
    updated_at              timestamptz  NOT NULL DEFAULT now(),
    updated_by_user_id      uuid         NOT NULL,
    version                 bigint       NOT NULL DEFAULT 0,
    CONSTRAINT pk_inbound_shipment PRIMARY KEY (id),
    CONSTRAINT uq_inbound_shipment_shipment_number UNIQUE (shipment_number),
    CONSTRAINT ck_inbound_shipment_status
        CHECK (status IN ('DRAFT', 'SUBMITTED', 'RECEIVED', 'INSPECTED', 'COMPLETED', 'CANCELLED')),
    CONSTRAINT ck_inbound_shipment_cancelled_from
        CHECK (cancelled_from_status IS NULL OR cancelled_from_status IN ('DRAFT', 'SUBMITTED')),
    CONSTRAINT ck_inbound_shipment_cancel_reason_code
        CHECK (cancel_reason_code IS NULL
            OR cancel_reason_code IN ('NOT_ARRIVED', 'SELLER_REQUEST', 'DAMAGED_IN_TRANSIT', 'OTHER')),
    CONSTRAINT ck_inbound_shipment_packages_received
        CHECK (packages_received_count IS NULL OR packages_received_count >= 0),
    CONSTRAINT ck_inbound_shipment_draft CHECK (status <> 'DRAFT' OR submitted_at IS NULL),
    CONSTRAINT ck_inbound_shipment_submitted
        CHECK (status NOT IN ('SUBMITTED', 'RECEIVED', 'INSPECTED', 'COMPLETED')
            OR (submitted_at IS NOT NULL AND expected_arrival_date IS NOT NULL)),
    CONSTRAINT ck_inbound_shipment_received
        CHECK (status NOT IN ('RECEIVED', 'INSPECTED', 'COMPLETED')
            OR (received_at IS NOT NULL AND packages_received_count IS NOT NULL AND has_discrepancy IS NOT NULL)),
    CONSTRAINT ck_inbound_shipment_inspected
        CHECK (status NOT IN ('INSPECTED', 'COMPLETED') OR inspected_at IS NOT NULL),
    CONSTRAINT ck_inbound_shipment_completed
        CHECK (status <> 'COMPLETED' OR (completed_at IS NOT NULL AND completed_by_user_id IS NOT NULL)),
    CONSTRAINT ck_inbound_shipment_cancelled
        CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL AND cancelled_from_status IS NOT NULL))
);
CREATE INDEX ix_inbound_shipment_seller_created ON inbound_shipment (seller_id, created_at DESC);
CREATE INDEX ix_inbound_shipment_seller_status_created ON inbound_shipment (seller_id, status, created_at DESC);
CREATE INDEX ix_inbound_shipment_warehouse_status_arrival
    ON inbound_shipment (warehouse_id, status, expected_arrival_date);
CREATE INDEX ix_inbound_shipment_warehouse_created ON inbound_shipment (warehouse_id, created_at DESC);
CREATE INDEX ix_inbound_shipment_number_prefix ON inbound_shipment (shipment_number varchar_pattern_ops);
CREATE INDEX ix_inbound_shipment_status_created ON inbound_shipment (status, created_at DESC);

CREATE TABLE inbound_shipment_line (
    id                uuid         NOT NULL,
    shipment_id       uuid         NOT NULL,
    seller_id         uuid         NOT NULL,
    line_no           smallint     NOT NULL,
    product_id        uuid         NOT NULL,
    sku               varchar(64)  NOT NULL,
    product_name      varchar(200) NOT NULL,
    tracking_mode     varchar(20)  NOT NULL,
    expected_quantity int          NOT NULL,
    received_quantity int,
    accepted_quantity int,
    rejected_quantity int,
    put_away_quantity int          NOT NULL DEFAULT 0,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_inbound_shipment_line PRIMARY KEY (id),
    CONSTRAINT fk_inbound_shipment_line_shipment
        FOREIGN KEY (shipment_id) REFERENCES inbound_shipment (id) ON DELETE CASCADE,
    CONSTRAINT uq_inbound_shipment_line_no UNIQUE (shipment_id, line_no),
    CONSTRAINT uq_inbound_shipment_line_product UNIQUE (shipment_id, product_id),
    CONSTRAINT ck_inbound_shipment_line_tracking_mode CHECK (tracking_mode IN ('QUANTITY', 'SERIALIZED')),
    CONSTRAINT ck_inbound_shipment_line_expected CHECK (expected_quantity BETWEEN 1 AND 100000),
    CONSTRAINT ck_inbound_shipment_line_received CHECK (received_quantity IS NULL OR received_quantity >= 0),
    CONSTRAINT ck_inbound_shipment_line_serialized_max
        CHECK (tracking_mode <> 'SERIALIZED'
            OR (expected_quantity <= 2000 AND (received_quantity IS NULL OR received_quantity <= 2000))),
    CONSTRAINT ck_inbound_shipment_line_inspected
        CHECK ((accepted_quantity IS NULL) = (rejected_quantity IS NULL)),
    CONSTRAINT ck_inbound_shipment_line_inspection_sum
        CHECK (accepted_quantity IS NULL
            OR (accepted_quantity >= 0 AND rejected_quantity >= 0 AND received_quantity IS NOT NULL
                AND accepted_quantity + rejected_quantity = received_quantity)),
    CONSTRAINT ck_inbound_shipment_line_put_away
        CHECK (put_away_quantity >= 0 AND put_away_quantity <= COALESCE(accepted_quantity, 0))
);
CREATE INDEX ix_inbound_shipment_line_seller_product ON inbound_shipment_line (seller_id, product_id);

CREATE TABLE inbound_package (
    id              uuid          NOT NULL,
    shipment_id     uuid          NOT NULL,
    seller_id       uuid          NOT NULL,
    package_no      smallint      NOT NULL,
    carrier         varchar(100),
    tracking_number varchar(100),
    receipt_flags   varchar(30)[] NOT NULL DEFAULT '{}',
    created_at      timestamptz   NOT NULL DEFAULT now(),
    updated_at      timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT pk_inbound_package PRIMARY KEY (id),
    CONSTRAINT fk_inbound_package_shipment
        FOREIGN KEY (shipment_id) REFERENCES inbound_shipment (id) ON DELETE CASCADE,
    CONSTRAINT uq_inbound_package_no UNIQUE (shipment_id, package_no),
    CONSTRAINT ck_inbound_package_no CHECK (package_no >= 1),
    CONSTRAINT ck_inbound_package_receipt_flags
        CHECK (receipt_flags <@ ARRAY['NOT_ARRIVED', 'DAMAGED_PACKAGING']::varchar[])
);
