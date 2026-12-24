-- Desired-state Keycloak sync bookkeeping, one row per staff member
-- (architecture/database/warehouse-service.md, section 4.6).
CREATE TABLE keycloak_sync_job (
    staff_member_id     uuid           NOT NULL,
    status              varchar(32)    NOT NULL DEFAULT 'CREATE_PENDING',
    desired_revision    bigint         NOT NULL DEFAULT 1,
    synced_revision     bigint         NOT NULL DEFAULT 0,
    attempts            int            NOT NULL DEFAULT 0,
    next_attempt_at     timestamptz,
    lease_until         timestamptz,
    last_attempt_at     timestamptz,
    last_error_code     varchar(64),
    last_error_message  varchar(1000),
    last_synced_at      timestamptz,
    created_at          timestamptz    NOT NULL DEFAULT now(),
    updated_at          timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT pk_keycloak_sync_job PRIMARY KEY (staff_member_id),
    CONSTRAINT fk_keycloak_sync_job_staff_member FOREIGN KEY (staff_member_id)
        REFERENCES staff_member (id) ON DELETE CASCADE,
    CONSTRAINT ck_keycloak_sync_job_status CHECK (status IN ('CREATE_PENDING', 'PENDING', 'SYNCED', 'FAILED')),
    CONSTRAINT ck_keycloak_sync_job_revisions CHECK (synced_revision <= desired_revision AND attempts >= 0),
    CONSTRAINT ck_keycloak_sync_job_synced CHECK (status <> 'SYNCED' OR synced_revision = desired_revision)
);

CREATE INDEX ix_keycloak_sync_job_due ON keycloak_sync_job (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX ix_keycloak_sync_job_status ON keycloak_sync_job (status);

-- Staff that already exist (the sample staff of local development) get their row: linked ones are in sync.
INSERT INTO keycloak_sync_job (staff_member_id, status, desired_revision, synced_revision, last_synced_at)
SELECT id,
       CASE WHEN keycloak_user_id IS NULL THEN 'CREATE_PENDING' ELSE 'SYNCED' END,
       1,
       CASE WHEN keycloak_user_id IS NULL THEN 0 ELSE 1 END,
       activated_at
FROM staff_member;
