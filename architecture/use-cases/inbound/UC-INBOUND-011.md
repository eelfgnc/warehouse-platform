# Maintain product, warehouse and location read models (inbound)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-011` |
| Service(s) | `inbound-service` (consumer); producers catalog-service and warehouse-service |
| Actors | system (`system:inbound-service`) |
| Goal | inbound-service keeps local copies of the product, warehouse and location data it validates against, so that its API never calls catalog or warehouse synchronously. |

## Preconditions

- Kafka topics `catalog.product.events`, `warehouse.warehouse.events` and `warehouse.location.events` exist.
- inbound-service has a client-credentials client for the backfill endpoints.

## Trigger

- Consumption of `catalog.ProductCreated/Updated/Deactivated/Reactivated.v1`, `warehouse.WarehouseCreated/Updated/Deactivated.v1`, `warehouse.LocationCreated/Updated/Deactivated.v1`.
- Manual or startup backfill via `/internal/v1/products`, `/internal/v1/warehouses`, `/internal/v1/locations`.

## Main flow

1. The consumer receives an event and starts a transaction.
2. It inserts the CloudEvents `id` into `processed_event` (`ON CONFLICT DO NOTHING`); zero rows means duplicate → commit and skip.
3. It upserts the read-model row by ID **only if the event's `version` is newer** than the stored `source_version`:
   - product: `sellerId`, `sku`, `name`, `trackingMode`, `trackingModeLocked`, `active`;
   - warehouse: `code`, `name`, address (`line1`, `line2`, `city`, `postalCode`, `region`, `country`), `timeZone`, `defaultForInbound`, `active`, `sourceOccurredAt` = event `occurredAt`;
   - location: `warehouseId`, `code`, `type`, `active`.
4. It commits.

```mermaid
sequenceDiagram
    participant K as Kafka
    participant IN as inbound-service consumer
    participant DB as inbound DB
    K--)IN: ProductUpdated / WarehouseUpdated / LocationDeactivated ...
    IN->>DB: insert processed_event (skip if duplicate)
    IN->>DB: upsert read model WHERE source_version < event.version
    IN->>DB: commit
```

## Alternative flows

- **A1 — Older or equal version:** the row is not changed (out-of-order delivery); the event is still marked processed.
- **A2 — Default-for-inbound moves:** two `WarehouseUpdated` events (old and new default) arrive on different keys in any order; the selection rule in UC-INBOUND-001 BR-4 tolerates the short period with zero or two defaults.
- **A3 — Backfill:** the service pages through the owner's `/internal/v1/...` endpoint and applies the same "newer version wins" rule.

## Error flows

- **E1 — Malformed or unknown event type:** unknown types are ignored; an unparseable payload or a missing required field is **non-retryable**: sent straight to `<topic>.dlt` without retries and logged at `ERROR` (TL-9).
- **E2 — Database unavailable (transient):** retried 3 times with backoff, then dead-letter topic; repaired by replay or backfill (TL-9).

## Business rules

- **BR-1:** Read models are never written by the API and never deleted; deactivation is a flag.
- **BR-2:** Events of one aggregate are ordered; events of different aggregates may arrive in any order. The `version` check makes processing order-independent.
- **BR-3:** Changes of a read model do not modify existing shipments: submitted snapshots (SKU, name, tracking mode, `shipTo`, warehouse) stay frozen. Drafts pick up changes on the next edit or at submit.
- **BR-4:** Handlers are idempotent (inbox + version check).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Event envelope | CloudEvents 1.0 with `id`, `type`, `data` | No retry; DLT + `ERROR` log (TL-9) |
| `data.version` | Present | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `product_summary`, `warehouse_summary`, `location_summary` (upsert), `processed_event` (insert; purged after 30 days).

## Events published / consumed

- **Consumed:** `catalog.Product*.v1`, `warehouse.Warehouse*.v1`, `warehouse.Location*.v1`.
- **Published:** none.

## Authorization

- No user. Backfill calls use inbound-service's client-credentials token, which carries the realm role `SERVICE` (TL-4).

## Audit and traceability

- No audit (read-model maintenance is not a critical action). Logs carry the event's `traceparent`.

## Open decisions

- **OD-1:** What triggers a backfill (startup when empty, admin endpoint, manual script)? Not specified anywhere. Recommendation: automatic on startup when the table is empty, plus a manual trigger documented in the runbook.

## Acceptance criteria

- [ ] A `ProductUpdated` with a higher `version` updates the row; one with a lower or equal version does not.
- [ ] The same event delivered twice changes the read model once and leaves one `processed_event` row.
- [ ] After `ProductDeactivated`, creating or submitting a shipment with that product returns `422 PRODUCT_INACTIVE`.
- [ ] After `LocationDeactivated`, a put away to that location returns `422 INVALID_LOCATION`.
- [ ] After the default-for-inbound flag moves, new shipments are assigned to the new default.
- [ ] Read-model changes never alter `SUBMITTED` or later shipments.
- [ ] An unparseable message goes to the dead-letter topic on the first attempt (no retries), is logged at `ERROR`, and does not block later messages.
- [ ] With the database unavailable, the event is retried 3 times and then dead-lettered.
