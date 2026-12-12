# Detect low stock on stock changes

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-018` |
| Service(s) | `inventory-service` |
| Actors | system (`system:inventory-service`) |
| Goal | The seller is alerted exactly once when its total available stock of a product falls below its threshold, and the alert is cleared when stock recovers. |

## Preconditions

- The seller has set a threshold for the product (UC-INVENTORY-004).

## Trigger

Any transaction that changes the product's total `available`: reservation (UC-INVENTORY-014), release (UC-INVENTORY-015), put away (UC-INVENTORY-013), stock adjustment (UC-INVENTORY-008/009). Threshold changes are handled in UC-INVENTORY-004 with the same rule.

## Main flow

1. After updating the product total in the business transaction, read the product's threshold row `FOR UPDATE` (lock order: after stock rows).
2. If state `OK` and `available < threshold`: set `LOW`, `lastDetectedAt`, write `inventory.LowStockDetected.v1`.
3. If state `LOW` and `available >= threshold`: set `OK`, `lastResolvedAt`, write `inventory.LowStockResolved.v1`.
4. Otherwise nothing changes. All in the same transaction as the stock change.

```mermaid
sequenceDiagram
    participant TX as Stock transaction
    participant DB as inventory DB
    TX->>DB: update product_stock
    TX->>DB: lock low_stock_threshold
    alt OK and available < threshold
        TX->>DB: LOW, outbox LowStockDetected
    else LOW and available >= threshold
        TX->>DB: OK, outbox LowStockResolved
    end
```

## Alternative flows

- **A1 — No threshold:** nothing happens.
- **A2 — Picking:** does not change available, so no evaluation.

## Error flows

- None of its own; failures roll back the surrounding transaction.

## Business rules

- **BR-1:** Compared value: the seller's total `available` of the product across all warehouses.
- **BR-2:** Detected when `available < threshold`; resolved when `available >= threshold`.
- **BR-3:** The stored alert state guarantees one event per crossing (no repeated alerts while staying low).
- **BR-4:** Events contain no warehouse data.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| — | — | — |

## Data created or changed

- `low_stock_threshold` (`alert_state`, `last_detected_at`, `last_resolved_at`; `updated_by` = NULL for system), `outbox_event`.

## Events published / consumed

- **Published `inventory.LowStockDetected.v1`** (`sellerId`, `productId`, `sku`, `totalAvailable`, `threshold`, `detectedAt`; consumer activity-service) and **`inventory.LowStockResolved.v1`** (`sellerId`, `productId`, `sku`, `totalAvailable`, `threshold`, `resolvedAt`; no consumer in v1). Topic `inventory.stock.events`, key `productId`.

## Authorization

- No user; system action.

## Audit and traceability

- No audit for alert transitions (only threshold changes are audited).

## Open decisions

- None.

## Acceptance criteria

- [ ] Threshold 5, available 6, a reservation of 2 → exactly one `LowStockDetected` with `totalAvailable = 4`.
- [ ] A further reservation while `LOW` writes no second `LowStockDetected`.
- [ ] A put away bringing available to 5 writes exactly one `LowStockResolved`.
- [ ] The event is written in the same transaction as the stock change; on rollback neither exists.
