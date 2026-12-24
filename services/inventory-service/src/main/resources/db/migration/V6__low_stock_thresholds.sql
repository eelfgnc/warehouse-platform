-- Low-stock thresholds (architecture/database/inventory-service.md 4.15). The stock summaries read them (threshold,
-- lowStock); setting them and detecting low stock is not part of this migration's code yet.

CREATE TABLE low_stock_threshold (
    id               uuid        NOT NULL,
    seller_id        uuid        NOT NULL,
    product_id       uuid        NOT NULL,
    threshold        integer     NOT NULL,
    alert_state      varchar(8)  NOT NULL DEFAULT 'OK',
    last_detected_at timestamptz,
    last_resolved_at timestamptz,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    created_by       uuid,
    updated_by       uuid,
    version          bigint      NOT NULL DEFAULT 0,
    CONSTRAINT pk_low_stock_threshold PRIMARY KEY (id),
    CONSTRAINT uq_threshold_product UNIQUE (product_id),
    CONSTRAINT ck_threshold_value CHECK (threshold >= 1),
    CONSTRAINT ck_threshold_alert_state CHECK (alert_state IN ('OK', 'LOW'))
);
CREATE INDEX ix_threshold_seller_state ON low_stock_threshold (seller_id, alert_state);
