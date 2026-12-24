# Release reservation on order cancellation

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-015` |
| Service(s) | `inventory-service` (consumer); producer fulfillment-service |
| Actors | system (`system:inventory-service`) |
| Goal | When a standard fulfillment order is cancelled, its active reservation is released and the stock becomes available again. |

## Preconditions

- fulfillment-service published `fulfillment.FulfillmentOrderCancelled.v1` (only standard orders are ever cancelled; before picking is confirmed).

## Trigger

Consumption of `fulfillment.FulfillmentOrderCancelled.v1`.

## Main flow

1. Inbox insert (duplicate → skip).
2. Take the order lock (shared with UC-INVENTORY-014) and load the reservation of the order. If none exists (the order was never reserved, A1), record the cancellation in `order_cancellation`, log at `INFO` and stop. If it is already `RELEASED` (late duplicate, A3), log at `INFO` and stop (no-op, documented late case per TL-9). If it is `CONSUMED`, see E1.
3. Lock the product stock rows (ascending product ID), stock items and units of the allocations.
4. For each allocation: `stock_item.reserved −= quantity`, product total `reserved −= quantity`; SERIALIZED units `RESERVED → AVAILABLE` (reservation reference cleared), history (`RELEASED`); ledger movement `RELEASE`.
5. Reservation `status = RELEASED`, `releasedAt`, `releaseReason = ORDER_CANCELLED`.
6. Low-stock evaluation (available increased; may write `LowStockResolved`).
7. Write `inventory.InventoryReservationReleased.v1` and audit `RESERVATION_RELEASED`. Commit.

```mermaid
sequenceDiagram
    participant K as Kafka
    participant INV as inventory-service
    participant DB as inventory DB
    K--)INV: FulfillmentOrderCancelled
    INV->>DB: processed_event; order lock; reservation ACTIVE?
    alt active
        INV->>DB: lock; reserved -= per allocation; units AVAILABLE; RELEASED
        INV->>DB: low-stock check; outbox: InventoryReservationReleased + audit
    else none
        INV->>DB: order_cancellation (never reserve this order)
    else not active
        INV->>INV: log, no-op
    end
```

## Alternative flows

- **A1 — Order cancelled before any reservation** (`ON_HOLD`, or still awaiting reservation): nothing to release; the cancellation is recorded, so that UC-INVENTORY-014 never reserves the order (A4 there).
- **A2 — Allocated location deactivated meanwhile:** the release still restores the counters at that location (stock there is simply not reservable again until reactivated; it can be moved out with UC-INVENTORY-021).
- **A3 — Reservation already `RELEASED`** (redelivery after the inbox row was purged): documented late/superseded case; acknowledged and ignored, not dead-lettered (TL-9).

## Error flows

- **E1 — Reservation already `CONSUMED` (picked):** impossible state (fulfillment forbids cancelling after picking, and both events share the order key, so they arrive in order): non-retryable, straight to the DLT `fulfillment.fulfillment-order.events.dlt`, logged at `ERROR`, nothing changed (TL-9; same rule as the inventory data model, section 6).
- **E2 — Lock wait/deadlock:** transient; retried 3 times, then DLT.

## Business rules

- **BR-1:** Release restores exactly the allocated quantities/units; `reserved` never becomes negative.
- **BR-2:** Release is idempotent (inbox + status check).
- **BR-3:** Releasing makes stock available again for other orders; on-hold orders are **not** retried automatically (retry is a seller/admin action in fulfillment).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Reservation status | `ACTIVE` | None: record the cancellation; `RELEASED`: no-op; `CONSUMED`: no retry, DLT + `ERROR` log (TL-9) |

## Data created or changed

- `order_cancellation` (only without a reservation), `reservation`, `stock_item`, `product_stock`, `inventory_unit` (+ history), `stock_movement`, `low_stock_threshold`, `outbox_event`, `processed_event`.

## Events published / consumed

- **Consumed:** `fulfillment.FulfillmentOrderCancelled.v1`.
- **Published `inventory.InventoryReservationReleased.v1`:** `reservationId`, `fulfillmentOrderId`, `sellerId`, `warehouseId`, `reason` (`ORDER_CANCELLED`), `releasedAt`. No consumer in v1.
- Possibly `inventory.LowStockResolved.v1`; audit `RESERVATION_RELEASED`.

## Authorization

- No user; system action.

## Audit and traceability

- Audit `RESERVATION_RELEASED`: actor `system:inventory-service`, `sellerId`, `warehouseId`, `details` = `{ fulfillmentOrderId, reason }`. Not seller-visible.

## Open decisions

- None.

## Acceptance criteria

- [ ] Cancelling an order with an active reservation of 5 units returns `reserved −5`, `available +5` on stock items and product total; the reservation is `RELEASED`.
- [ ] SERIALIZED units of the reservation return to `AVAILABLE`.
- [ ] A cancellation for an order without reservation writes nothing but the inbox row and the `order_cancellation` row.
- [ ] Duplicate delivery releases only once; a redelivered cancel for a `RELEASED` reservation writes nothing but the inbox row.
- [ ] A cancel for a `CONSUMED` reservation goes to the DLT on the first attempt (no retries), is logged at `ERROR`, and changes no counters.
- [ ] A product in state `LOW` that is back at its threshold produces `LowStockResolved`.
