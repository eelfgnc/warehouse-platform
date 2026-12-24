-- Cancellations of orders without a reservation (architecture/database/inventory-service.md 4.9a). Nothing is ever
-- deleted: a dead letter of the order can be replayed late.

CREATE TABLE order_cancellation (
    fulfillment_order_id uuid        NOT NULL,
    seller_id            uuid        NOT NULL,
    created_at           timestamptz NOT NULL DEFAULT now(),
    created_by           uuid,
    CONSTRAINT pk_order_cancellation PRIMARY KEY (fulfillment_order_id)
);

-- Append-only table (data model, section 1): the app role may only read and insert.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inventory_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON order_cancellation FROM inventory_app;
    END IF;
END
$$;
