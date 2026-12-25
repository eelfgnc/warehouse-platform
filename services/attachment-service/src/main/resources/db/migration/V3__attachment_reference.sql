-- Business records that reference an attachment (architecture/database/attachment-service.md 3.2). Read by the
-- metadata endpoint; the rows are written by the linking event consumer.
CREATE TABLE attachment_reference (
    id                uuid         NOT NULL,
    attachment_id     uuid         NOT NULL,
    seller_id         uuid         NOT NULL,
    resource_type     varchar(30)  NOT NULL,
    resource_id       uuid         NOT NULL,
    source_event_id   uuid         NOT NULL,
    source_event_type varchar(200) NOT NULL,
    linked_at         timestamptz  NOT NULL,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_attachment_reference PRIMARY KEY (id),
    CONSTRAINT fk_attachment_reference_attachment
        FOREIGN KEY (attachment_id) REFERENCES attachment (id) ON DELETE RESTRICT,
    CONSTRAINT uq_attachment_reference UNIQUE (attachment_id, resource_type, resource_id),
    CONSTRAINT ck_attachment_reference_type
        CHECK (resource_type IN ('INBOUND_SHIPMENT', 'FULFILLMENT_ORDER', 'QUARANTINE_LOT'))
);
