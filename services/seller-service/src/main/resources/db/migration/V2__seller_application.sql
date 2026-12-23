-- Seller application aggregate (architecture/database/seller-service.md, section 3.1).
CREATE TABLE seller_application (
    id                   uuid          NOT NULL,
    applicant_user_id    uuid          NOT NULL,
    applicant_email      varchar(254),
    company_name         varchar(200)  NOT NULL,
    contact_name         varchar(200)  NOT NULL,
    phone                varchar(16)   NOT NULL,
    address_line1        varchar(200)  NOT NULL,
    address_line2        varchar(200),
    address_city         varchar(100)  NOT NULL,
    address_postal_code  varchar(20),
    address_region       varchar(100),
    address_country      char(2)       NOT NULL,
    tax_number           varchar(50),
    status               varchar(20)   NOT NULL DEFAULT 'PENDING',
    rejection_reason     varchar(1000),
    decided_by_user_id   uuid,
    decided_at           timestamptz,
    submitted_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at           timestamptz   NOT NULL DEFAULT now(),
    version              bigint        NOT NULL DEFAULT 0,
    CONSTRAINT pk_seller_application PRIMARY KEY (id),
    CONSTRAINT ck_seller_application_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_seller_application_decision CHECK (
        CASE status
            WHEN 'PENDING' THEN decided_by_user_id IS NULL AND decided_at IS NULL AND rejection_reason IS NULL
            WHEN 'APPROVED' THEN decided_by_user_id IS NOT NULL AND decided_at IS NOT NULL AND rejection_reason IS NULL
            ELSE decided_by_user_id IS NOT NULL AND decided_at IS NOT NULL
                AND rejection_reason IS NOT NULL AND btrim(rejection_reason) <> ''
        END),
    CONSTRAINT ck_seller_application_phone CHECK (phone ~ '^\+[1-9][0-9]{1,14}$'),
    CONSTRAINT ck_seller_application_country CHECK (address_country ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_seller_application_required_text CHECK (btrim(company_name) <> '' AND btrim(contact_name) <> ''
        AND btrim(address_line1) <> '' AND btrim(address_city) <> '')
);

CREATE UNIQUE INDEX ux_seller_application_one_pending ON seller_application (applicant_user_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX ux_seller_application_one_approved ON seller_application (applicant_user_id) WHERE status = 'APPROVED';
CREATE INDEX ix_seller_application_applicant ON seller_application (applicant_user_id, submitted_at DESC);
CREATE INDEX ix_seller_application_status_submitted ON seller_application (status, submitted_at DESC, id);
CREATE INDEX ix_seller_application_submitted ON seller_application (submitted_at DESC, id);
