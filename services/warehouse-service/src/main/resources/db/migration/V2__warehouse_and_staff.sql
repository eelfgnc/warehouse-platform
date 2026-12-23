-- Warehouses and the staff tables needed to resolve a caller's warehouse scope
-- (architecture/database/warehouse-service.md, sections 4.1, 4.3 and 4.4).
CREATE TABLE warehouse (
    id                   uuid          NOT NULL,
    code                 varchar(32)   NOT NULL,
    name                 varchar(200)  NOT NULL,
    address_line1        varchar(200)  NOT NULL,
    address_line2        varchar(200),
    address_city         varchar(100)  NOT NULL,
    address_postal_code  varchar(20),
    address_region       varchar(100),
    address_country      char(2)       NOT NULL,
    time_zone            varchar(64)   NOT NULL,
    day_start_time       time(0)       NOT NULL DEFAULT '06:00',
    default_for_inbound  boolean       NOT NULL DEFAULT false,
    active               boolean       NOT NULL DEFAULT true,
    deactivated_at       timestamptz,
    deactivated_by       uuid,
    created_at           timestamptz   NOT NULL DEFAULT now(),
    created_by           uuid          NOT NULL,
    updated_at           timestamptz   NOT NULL DEFAULT now(),
    updated_by           uuid,
    version              bigint        NOT NULL DEFAULT 0,
    CONSTRAINT pk_warehouse PRIMARY KEY (id),
    CONSTRAINT uq_warehouse_code UNIQUE (code),
    CONSTRAINT ck_warehouse_code_format CHECK (code = upper(code) AND code ~ '^[A-Z0-9][A-Z0-9_-]{0,31}$'),
    CONSTRAINT ck_warehouse_country CHECK (address_country ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_warehouse_day_start_minute CHECK (extract(second FROM day_start_time) = 0),
    CONSTRAINT ck_warehouse_default_is_active CHECK (NOT default_for_inbound OR active),
    CONSTRAINT ck_warehouse_deactivation CHECK (active = (deactivated_at IS NULL))
);

CREATE UNIQUE INDEX uq_warehouse_default_for_inbound ON warehouse (default_for_inbound) WHERE default_for_inbound;

CREATE TABLE staff_member (
    id                uuid          NOT NULL,
    keycloak_user_id  uuid,
    username          varchar(255)  NOT NULL,
    first_name        varchar(100)  NOT NULL,
    last_name         varchar(100)  NOT NULL,
    email             varchar(254)  NOT NULL,
    role              varchar(32)   NOT NULL,
    status            varchar(32)   NOT NULL DEFAULT 'PROVISIONING',
    activated_at      timestamptz,
    deactivated_at    timestamptz,
    deactivated_by    uuid,
    created_at        timestamptz   NOT NULL DEFAULT now(),
    created_by        uuid          NOT NULL,
    updated_at        timestamptz   NOT NULL DEFAULT now(),
    updated_by        uuid,
    version           bigint        NOT NULL DEFAULT 0,
    CONSTRAINT pk_staff_member PRIMARY KEY (id),
    CONSTRAINT uq_staff_member_keycloak_user_id UNIQUE (keycloak_user_id),
    CONSTRAINT uq_staff_member_username UNIQUE (username),
    CONSTRAINT uq_staff_member_email UNIQUE (email),
    CONSTRAINT ck_staff_member_username_lower CHECK (username = lower(username)),
    CONSTRAINT ck_staff_member_email_lower CHECK (email = lower(email)),
    CONSTRAINT ck_staff_member_role CHECK (role IN ('WAREHOUSE_WORKER', 'WAREHOUSE_MANAGER')),
    CONSTRAINT ck_staff_member_status CHECK (status IN ('PROVISIONING', 'ACTIVE', 'INACTIVE')),
    CONSTRAINT ck_staff_member_linked CHECK (status <> 'ACTIVE' OR keycloak_user_id IS NOT NULL)
);

CREATE INDEX ix_staff_member_role_status ON staff_member (role, status);

CREATE TABLE staff_membership (
    staff_member_id  uuid         NOT NULL,
    warehouse_id     uuid         NOT NULL,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    created_by       uuid         NOT NULL,
    CONSTRAINT pk_staff_membership PRIMARY KEY (staff_member_id, warehouse_id),
    CONSTRAINT fk_staff_membership_staff_member FOREIGN KEY (staff_member_id) REFERENCES staff_member (id) ON DELETE CASCADE,
    CONSTRAINT fk_staff_membership_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouse (id)
);

CREATE INDEX ix_staff_membership_warehouse ON staff_membership (warehouse_id, staff_member_id);
