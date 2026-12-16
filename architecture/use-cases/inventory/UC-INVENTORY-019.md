# Maintain product, warehouse and location read models (inventory)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-019` |
| Service(s) | `inventory-service` (consumer); producers catalog-service, warehouse-service |
| Actors | system (`system:inventory-service`) |
| Goal | inventory-service keeps local copies of products (tracking mode, active), warehouses (country, code, active) and locations (code, type, active) for reservation, validation and display. |

## Preconditions

- Topics `catalog.product.events`, `warehouse.warehouse.events`, `warehouse.location.events` exist.

## Trigger

- `catalog.ProductCreated/Updated/Deactivated/Reactivated.v1`, `warehouse.WarehouseCreated/Updated/Deactivated.v1`, `warehouse.LocationCreated/Updated/Deactivated.v1`.
- Backfill via `/internal/v1/products`, `/internal/v1/warehouses`, `/internal/v1/locations` (client credentials).

## Main flow

1. Inbox insert (duplicate → skip).
2. Upsert the read-model row only if the event's `version` is newer than `source_version`:
   - product: `sellerId`, `sku`, `name`, `trackingMode`, `active`, `trackingModeLocked`;
   - warehouse: `code`, `name`, `country` (address country), `active`;
   - location: `warehouseId`, `code`, `type`, `active`.
3. `ProductCreated` additionally inserts the product's stock totals row with zeros (if missing).
4. Commit.

```mermaid
sequenceDiagram
    participant K as Kafka
    participant INV as inventory-service
    participant DB as inventory DB
    K--)INV: Product* / Warehouse* / Location*
    INV->>DB: processed_event
    INV->>DB: upsert WHERE source_version < version
    opt ProductCreated
        INV->>DB: insert product_stock (zeros) ON CONFLICT DO NOTHING
    end
```

## Alternative flows

- **A1 — Older version:** ignored. **A2 — Backfill:** same rule.

## Error flows

- **E1 — Unparseable payload or missing `data.version`:** non-retryable; straight to the DLT, logged at `ERROR` (TL-9).
- **E2 — Database unavailable (transient):** retried 3 times, then DLT (TL-9).

## Business rules

- **BR-1:** Deactivating a product makes new reservations fail with `PRODUCT_INACTIVE`; existing reservations are unaffected.
- **BR-2:** Deactivating a location or warehouse removes its stock from reservation and from the availability check; existing stock and reservations are unaffected (no automatic re-allocation).
- **BR-3:** Read models are never deleted and never written by the API.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `data.version` | Present | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `product_summary`, `warehouse_summary`, `location_summary`, `product_stock` (on `ProductCreated`), `processed_event`.

## Events published / consumed

- **Consumed:** as listed in the trigger. **Published:** none.

## Authorization

- No user; system action.

## Audit and traceability

- None.

## Open decisions

- **OD-1:** Backfill trigger not specified (see UC-INBOUND-011 OD-1).

## Acceptance criteria

- [ ] After `LocationDeactivated`, stock at that location is excluded from availability checks and new reservations, while existing reservations remain `ACTIVE`.
- [ ] After `ProductDeactivated`, new reservations for the product fail with `PRODUCT_INACTIVE`.
- [ ] `ProductCreated` creates a zero stock totals row; the product appears in the seller's stock summary with zeros.
- [ ] Older-version events do not overwrite newer data; duplicates are skipped.
