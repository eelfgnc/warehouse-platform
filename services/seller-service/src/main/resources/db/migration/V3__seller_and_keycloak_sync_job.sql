-- The approved seller and its desired-state sync jobs (architecture/database/seller-service.md, sections 3.2, 3.3).
CREATE TABLE seller (
    id                     uuid          NOT NULL,
    application_id         uuid          NOT NULL,
    keycloak_user_id       uuid          NOT NULL,
    company_name           varchar(200)  NOT NULL,
    contact_name           varchar(200)  NOT NULL,
    phone                  varchar(16)   NOT NULL,
    address_line1          varchar(200)  NOT NULL,
    address_line2          varchar(200),
    address_city           varchar(100)  NOT NULL,
    address_postal_code    varchar(20),
    address_region         varchar(100),
    address_country        char(2)       NOT NULL,
    tax_number             varchar(50),
    provisioning_status    varchar(20)   NOT NULL DEFAULT 'PENDING',
    provisioning_synced_at timestamptz,
    created_at             timestamptz   NOT NULL DEFAULT now(),
    created_by             uuid          NOT NULL,
    updated_at             timestamptz   NOT NULL DEFAULT now(),
    updated_by             uuid,
    version                bigint        NOT NULL DEFAULT 0,
    CONSTRAINT pk_seller PRIMARY KEY (id),
    CONSTRAINT fk_seller_application FOREIGN KEY (application_id)
        REFERENCES seller_application (id) ON DELETE RESTRICT,
    CONSTRAINT ux_seller_application UNIQUE (application_id),
    CONSTRAINT ux_seller_keycloak_user UNIQUE (keycloak_user_id),
    CONSTRAINT ck_seller_provisioning_status CHECK (provisioning_status IN ('PENDING', 'SYNCED', 'FAILED')),
    CONSTRAINT ck_seller_synced_at CHECK (provisioning_status <> 'SYNCED' OR provisioning_synced_at IS NOT NULL),
    CONSTRAINT ck_seller_phone CHECK (phone ~ '^\+[1-9][0-9]{1,14}$'),
    CONSTRAINT ck_seller_country CHECK (address_country ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_seller_required_text CHECK (btrim(company_name) <> '' AND btrim(contact_name) <> ''
        AND btrim(address_line1) <> '' AND btrim(address_city) <> '')
);

CREATE INDEX ix_seller_company_name ON seller (lower(company_name), id);
CREATE INDEX ix_seller_provisioning_status ON seller (provisioning_status, lower(company_name), id);

CREATE TABLE keycloak_sync_job (
    id               uuid          NOT NULL,
    seller_id        uuid          NOT NULL,
    keycloak_user_id uuid          NOT NULL,
    trigger          varchar(20)   NOT NULL,
    status           varchar(20)   NOT NULL DEFAULT 'PENDING',
    attempt_count    integer       NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz   NOT NULL DEFAULT now(),
    last_attempt_at  timestamptz,
    last_error       varchar(1000),
    completed_at     timestamptz,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid          NOT NULL,
    updated_at       timestamptz   NOT NULL DEFAULT now(),
    version          bigint        NOT NULL DEFAULT 0,
    CONSTRAINT pk_keycloak_sync_job PRIMARY KEY (id),
    CONSTRAINT fk_keycloak_sync_job_seller FOREIGN KEY (seller_id) REFERENCES seller (id) ON DELETE RESTRICT,
    CONSTRAINT ck_keycloak_sync_job_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT ck_keycloak_sync_job_trigger CHECK (trigger IN ('APPROVAL', 'ADMIN_RETRY')),
    CONSTRAINT ck_keycloak_sync_job_completed CHECK ((status = 'PENDING') = (completed_at IS NULL)),
    CONSTRAINT ck_keycloak_sync_job_attempts CHECK (attempt_count >= 0)
);

CREATE UNIQUE INDEX ux_keycloak_sync_job_one_open ON keycloak_sync_job (seller_id) WHERE status = 'PENDING';
CREATE INDEX ix_keycloak_sync_job_due ON keycloak_sync_job (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX ix_keycloak_sync_job_seller ON keycloak_sync_job (seller_id, created_at DESC);
