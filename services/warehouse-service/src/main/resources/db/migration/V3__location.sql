-- architecture/database/warehouse-service.md, section 4.2.
-- The code uses COLLATE "C" so the unique index also serves the prefix search (code LIKE 'A-01%').
CREATE TABLE location (
    id              uuid                      NOT NULL,
    warehouse_id    uuid                      NOT NULL,
    code            varchar(64) COLLATE "C"   NOT NULL,
    type            varchar(32)               NOT NULL,
    active          boolean                   NOT NULL DEFAULT true,
    deactivated_at  timestamptz,
    deactivated_by  uuid,
    created_at      timestamptz               NOT NULL DEFAULT now(),
    created_by      uuid                      NOT NULL,
    updated_at      timestamptz               NOT NULL DEFAULT now(),
    updated_by      uuid,
    version         bigint                    NOT NULL DEFAULT 0,
    CONSTRAINT pk_location PRIMARY KEY (id),
    CONSTRAINT fk_location_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouse (id),
    CONSTRAINT uq_location_warehouse_code UNIQUE (warehouse_id, code),
    CONSTRAINT ck_location_code_format CHECK (code = upper(code) AND code ~ '^[A-Z0-9][A-Z0-9_.-]{0,63}$'),
    CONSTRAINT ck_location_type CHECK (type IN ('RECEIVING', 'STORAGE', 'QUARANTINE', 'PACKING', 'SHIPPING')),
    CONSTRAINT ck_location_deactivation CHECK (active = (deactivated_at IS NULL))
);

CREATE INDEX ix_location_warehouse_type_active ON location (warehouse_id, type, active);
