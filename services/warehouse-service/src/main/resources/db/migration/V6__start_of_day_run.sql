-- Bookkeeping of the start-of-day job (architecture/database/warehouse-service.md, section 4.10).
CREATE TABLE start_of_day_run (
    warehouse_id      uuid           NOT NULL,
    business_date     date           NOT NULL,
    status            varchar(32)    NOT NULL DEFAULT 'RUNNING',
    attempts          int            NOT NULL DEFAULT 1,
    started_at        timestamptz    NOT NULL DEFAULT now(),
    lease_until       timestamptz,
    completed_at      timestamptz,
    reassigned_count  int            NOT NULL DEFAULT 0,
    assigned_count    int            NOT NULL DEFAULT 0,
    unassigned_count  int            NOT NULL DEFAULT 0,
    last_error        varchar(1000),
    CONSTRAINT pk_start_of_day_run PRIMARY KEY (warehouse_id, business_date),
    CONSTRAINT fk_start_of_day_run_warehouse FOREIGN KEY (warehouse_id) REFERENCES warehouse (id),
    CONSTRAINT ck_start_of_day_run_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_start_of_day_run_completed CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL))
);
