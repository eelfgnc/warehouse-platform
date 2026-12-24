-- Put away (architecture/database/inbound-service.md 4.6 to 4.8). Both tables are append-only history. The unique
-- constraint of the items also serves the lookup by put_away_id.

CREATE TABLE inbound_put_away (
    id                  uuid        NOT NULL,
    shipment_id         uuid        NOT NULL,
    seller_id           uuid        NOT NULL,
    warehouse_id        uuid        NOT NULL,
    recorded_by_user_id uuid        NOT NULL,
    recorded_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_inbound_put_away PRIMARY KEY (id),
    CONSTRAINT fk_inbound_put_away_shipment FOREIGN KEY (shipment_id) REFERENCES inbound_shipment (id)
);
CREATE INDEX ix_inbound_put_away_shipment_recorded ON inbound_put_away (shipment_id, recorded_at);

CREATE TABLE inbound_put_away_item (
    id          uuid    NOT NULL,
    put_away_id uuid    NOT NULL,
    shipment_id uuid    NOT NULL,
    line_id     uuid    NOT NULL,
    seller_id   uuid    NOT NULL,
    product_id  uuid    NOT NULL,
    location_id uuid    NOT NULL,
    quantity    int     NOT NULL,
    CONSTRAINT pk_inbound_put_away_item PRIMARY KEY (id),
    CONSTRAINT fk_inbound_put_away_item_put_away FOREIGN KEY (put_away_id) REFERENCES inbound_put_away (id),
    CONSTRAINT fk_inbound_put_away_item_shipment FOREIGN KEY (shipment_id) REFERENCES inbound_shipment (id),
    CONSTRAINT fk_inbound_put_away_item_line FOREIGN KEY (line_id) REFERENCES inbound_shipment_line (id),
    CONSTRAINT uq_inbound_put_away_item_location UNIQUE (put_away_id, line_id, location_id),
    CONSTRAINT ck_inbound_put_away_item_quantity CHECK (quantity > 0)
);
CREATE INDEX ix_inbound_put_away_item_shipment_line ON inbound_put_away_item (shipment_id, line_id);

ALTER TABLE inbound_unit
    ADD COLUMN put_away_item_id uuid,
    ADD CONSTRAINT fk_inbound_unit_put_away_item
        FOREIGN KEY (put_away_item_id) REFERENCES inbound_put_away_item (id),
    ADD CONSTRAINT ck_inbound_unit_put_away_accepted CHECK (outcome = 'ACCEPTED' OR put_away_item_id IS NULL);
CREATE INDEX ix_inbound_unit_put_away_item ON inbound_unit (put_away_item_id) WHERE put_away_item_id IS NOT NULL;

-- ADR-0018 decision 7: the application role cannot change history.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'inbound_app') THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON inbound_put_away, inbound_put_away_item FROM inbound_app;
    END IF;
END
$$;
