# Manage low-stock thresholds

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-004` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Seller, Admin (read only) |
| Goal | The seller sets, changes or removes a per-product low-stock threshold so it is alerted when its total available stock of that product falls below it. |

## Preconditions

- The caller has role `SELLER` (writes, reads) or `ADMIN` (reads).
- The product exists in inventory's product read model and belongs to the seller.

## Trigger

- `GET /api/v1/low-stock-thresholds` (list).
- `PUT /api/v1/low-stock-thresholds/{productId}` (set or change).
- `DELETE /api/v1/low-stock-thresholds/{productId}` (remove).

## Main flow

1. **List:** returns the seller's thresholds: `productId`, `sku`, `threshold`, `alertState` (`OK`, `LOW`), `lastDetectedAt`, `lastResolvedAt`, `version`.
2. **Set/change:** the frontend sends `PUT /api/v1/low-stock-thresholds/{productId}` with `{ threshold, version? }`.
3. inventory-service checks the product belongs to the seller, locks the product's stock row and the threshold row, creates or updates the threshold.
4. It evaluates the alert rule against the seller's **total available** stock of the product across all warehouses (UC-INVENTORY-018):
   - state `OK` (or new) and `available < threshold` → state `LOW`, outbox `LowStockDetected` (fires immediately);
   - state `LOW` and `available >= threshold` → state `OK`, outbox `LowStockResolved`.
5. It writes audit `LOW_STOCK_THRESHOLD_CHANGED`, commits and returns `200 OK` with the threshold.
6. **Remove:** `DELETE` deletes the threshold; if its state was `LOW`, `LowStockResolved` (without `threshold`) is written; audit `LOW_STOCK_THRESHOLD_CHANGED`; `204 No Content`.

```mermaid
sequenceDiagram
    actor S as Seller
    participant INV as inventory-service
    participant DB as inventory DB
    S->>INV: PUT /api/v1/low-stock-thresholds/{productId} {threshold, version?}
    INV->>DB: lock product_stock, threshold
    INV->>INV: compare total available with threshold
    alt crosses into LOW
        INV->>DB: state LOW, outbox LowStockDetected
    else leaves LOW
        INV->>DB: state OK, outbox LowStockResolved
    end
    INV->>DB: audit LOW_STOCK_THRESHOLD_CHANGED
    INV-->>S: 200 OK
```

## Alternative flows

- **A1 — First threshold for a product:** created with `version = 0`; no `version` is sent.
- **A2 — Threshold raised above current available while `OK`:** `LowStockDetected` immediately.
- **A3 — Threshold lowered to ≤ available while `LOW`:** `LowStockResolved`.
- **A4 — Change that does not cross:** state unchanged, no stock event, audit only.
- **A5 — Admin list:** `GET` with optional `sellerId`.
- **A6 — No-change `PUT` (same `threshold` as stored):** `200 OK` with the current threshold; no write, no stock event, no audit, `version` unchanged (phase-4 decision TL-7).
- **A7 — Inactive product:** a threshold may be set, changed or removed like for an active product (TL-20).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Worker/Manager (any endpoint), Admin on `PUT`/`DELETE`:** `403 ACCESS_DENIED`.
- **E3 — Product unknown or of another seller:** `404 RESOURCE_NOT_FOUND`.
- **E4 — `DELETE` of a product without threshold:** `404 RESOURCE_NOT_FOUND`.
- **E5 — `threshold` missing, not an integer or < 1:** `422 VALIDATION_FAILED`.
- **E6 — Threshold exists and `version` missing or stale:** `409 CONCURRENT_MODIFICATION` (stale) / `422 VALIDATION_FAILED` (missing).

## Business rules

- **BR-1:** At most one threshold per product; it belongs to the product's seller.
- **BR-2:** The threshold is compared with the seller's total `available` of the product across all warehouses (never per warehouse).
- **BR-3:** An alert fires once per crossing: `LowStockDetected` on going below (`available < threshold`), `LowStockResolved` when back at or above, or when the threshold is lowered or removed while `LOW`.
- **BR-4:** Setting or raising a threshold above the current total fires `LowStockDetected` immediately.
- **BR-5:** Threshold changes are critical actions (audited).
- **BR-6:** Thresholds are allowed on inactive products (phase-4 decision TL-20).
- **BR-7:** The list is sorted by `createdAt,desc` by default; allowed sort fields: `createdAt`, `sku`, `alertState` (TL-13).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `threshold` | Required integer ≥ 1 | `422 VALIDATION_FAILED` |
| `version` | Required when a threshold already exists; must match | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `productId` (path) | Own product in read model | `404 RESOURCE_NOT_FOUND` |

## Data created or changed

- `low_stock_threshold`: insert/update (`threshold`, `alert_state`, `last_detected_at`/`last_resolved_at`, `version + 1`) or delete.
- `outbox_event`: `LowStockDetected` / `LowStockResolved` (topic `inventory.stock.events`, key `productId`), audit.

## Events published / consumed

- **Published `inventory.LowStockDetected.v1`:** `sellerId`, `productId`, `sku`, `totalAvailable`, `threshold`, `detectedAt`. Consumer: activity-service (seller notification).
- **Published `inventory.LowStockResolved.v1`:** `sellerId`, `productId`, `sku`, `totalAvailable`, `threshold` (absent on delete), `resolvedAt`. No consumer in v1.
- **Published `audit.AuditRecorded.v1`:** `LOW_STOCK_THRESHOLD_CHANGED`.

## Authorization

- `SELLER`: read/write own thresholds. `ADMIN`: read only. Worker/Manager: `403`.

## Audit and traceability

- Audit `LOW_STOCK_THRESHOLD_CHANGED`: actor = seller `sub`, `sellerId`, `resourceType` = `LOW_STOCK_THRESHOLD`, `resourceId` = product ID, `details` = `{ sku, oldThreshold, newThreshold }` (`newThreshold` absent on delete). No `warehouseId`. Seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-20 (thresholds allowed on inactive products).
- **OD-2:** `DELETE` without a `version` (no body) is assumed; confirm that optimistic locking is not required for delete.

## Acceptance criteria

- [ ] Setting threshold 5 for a product with total available 3 returns `200`, `alertState = LOW` and writes exactly one `LowStockDetected` with `totalAvailable = 3`, `threshold = 5`.
- [ ] Setting threshold 5 for a product with available 10 returns `alertState = OK` and writes no stock event.
- [ ] Lowering a `LOW` threshold to ≤ available writes `LowStockResolved`; deleting a `LOW` threshold writes `LowStockResolved` without `threshold`; deleting an `OK` threshold writes none.
- [ ] Every `PUT` that changes the threshold and every `DELETE` writes a `LOW_STOCK_THRESHOLD_CHANGED` audit event; a `PUT` with the unchanged value writes nothing and keeps `version`.
- [ ] A threshold can be set for an inactive product.
- [ ] `threshold = 0` returns `422 VALIDATION_FAILED`; a stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] Another seller's product returns `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
