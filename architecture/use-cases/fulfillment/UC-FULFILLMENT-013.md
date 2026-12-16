# Keep the product read model up to date

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-013` |
| Service(s) | `fulfillment-service` (consumer), `catalog-service` (producer and backfill endpoint) |
| Actors | System |
| Goal | fulfillment-service has a current local copy of each product (owner, SKU, name, tracking mode, active) so that it can validate order lines without calling catalog-service. |

## Preconditions

- catalog-service publishes `catalog.Product*.v1` on topic `catalog.product.events` and offers `GET /internal/v1/products?updatedFrom=` for backfill.

## Trigger

- Events `catalog.ProductCreated.v1`, `catalog.ProductUpdated.v1`, `catalog.ProductDeactivated.v1`, `catalog.ProductReactivated.v1` (payload: `ProductSnapshot` = `productId`, `sellerId`, `sku`, `name`, `barcode`, `trackingMode`, `active`, `trackingModeLocked`, weight/dimensions, `version`; plus `occurredAt`).
- Backfill: on first start, or after an outage longer than Kafka retention (7 days).

## Main flow

1. Inbox check; duplicates skipped.
2. The consumer looks up `product_summary` by `productId`.
3. If no row exists, or the event's `version` is greater than `source_version`, the row is inserted/updated with `seller_id`, `sku`, `name`, `tracking_mode`, `active`, `tracking_mode_locked`, `source_version`, `source_occurred_at`.
4. Otherwise (older or equal version) the event is ignored (inbox row recorded).

```mermaid
sequenceDiagram
    participant C as catalog-service
    participant K as Kafka
    participant F as fulfillment-service
    C--)K: ProductCreated/Updated/Deactivated/Reactivated
    K--)F: event
    F->>F: inbox; version > source_version ? upsert : ignore
    Note over F,C: Backfill: GET /internal/v1/products?updatedFrom=max(source_occurred_at), same upsert rule
```

## Alternative flows

- **A1 — Backfill:** a job pages through `GET /internal/v1/products?updatedFrom=<max(source_occurred_at)>` with a client-credentials token and applies the same version rule.
- **A2 — Out-of-order events:** an older snapshot arriving after a newer one is ignored.

## Error flows

- **E1 — Malformed event** (unparseable, or a required snapshot field missing): non-retryable, straight to the DLT `catalog.product.events.dlt`, logged at `ERROR` (TL-9).
- **E1a — Database unavailable:** transient; retried 3 times, then DLT (TL-9).
- **E2 — catalog-service unavailable during backfill:** the job retries later; event processing continues.

## Business rules

- **BR-1:** The latest snapshot by `version` wins; older versions never overwrite newer data.
- **BR-2:** Existing orders are not changed when a product changes; order lines keep their creation-time snapshot.
- **BR-3:** Deactivation blocks **new** orders and retries (`PRODUCT_INACTIVE`); orders already created continue.
- **BR-4:** No other table has a foreign key to `product_summary`.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `ProductSnapshot` | `productId`, `sellerId`, `sku`, `name`, `trackingMode`, `active`, `version` present | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `product_summary`: upsert. `processed_event`: insert.

## Events published / consumed

- Consumed: `catalog.ProductCreated.v1`, `catalog.ProductUpdated.v1`, `catalog.ProductDeactivated.v1`, `catalog.ProductReactivated.v1`.
- Published: none.

## Authorization

- Not applicable (event consumer). Backfill uses fulfillment-service's client-credentials token, which carries the realm role `SERVICE` (TL-4).

## Audit and traceability

- None (read-model maintenance is not a critical action).

## Open decisions

- None.

## Acceptance criteria

- [ ] A `ProductCreated` makes the product orderable by its seller (UC-FULFILLMENT-001 accepts it).
- [ ] A `ProductDeactivated` makes new orders for it fail with `422 PRODUCT_INACTIVE`; existing orders are unchanged.
- [ ] A snapshot with a lower `version` than the stored one does not change the row.
- [ ] A duplicate event is processed once.
- [ ] The backfill job fills an empty `product_summary` from the catalog endpoint.
