# Put an order on hold after a failed reservation

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-006` |
| Service(s) | `fulfillment-service` (consumer); `activity-service` notifies the seller (UC-ACTIVITY-004) |
| Actors | System (inventory-service event) |
| Goal | When stock disappeared between the pre-check and the reservation, the order goes `ON_HOLD` with a seller-safe reason so the seller can cancel or retry. |

## Preconditions

- The order exists and is `AWAITING_RESERVATION`.

## Trigger

Event `inventory.InventoryReservationFailed.v1`. Payload: `fulfillmentOrderId`, `sellerId`, `reason` (`INSUFFICIENT_STOCK`, `PRODUCT_INACTIVE`), `shortages[]` (one entry per short product: `productId`, `requested`, `availableTotal`, `reason` ∈ `INSUFFICIENT_STOCK`, `NOT_IN_SINGLE_WAREHOUSE`, `PRODUCT_INACTIVE`; TL-32), `failedAt`. It contains no warehouse data (`availableTotal` is summed over all warehouses).

## Main flow

1. Inbox check (`processed_event`); duplicates are skipped.
2. The consumer loads the order; it is `AWAITING_RESERVATION`.
3. In one transaction the consumer:
   - sets `status = ON_HOLD`, `hold_reason = reason`, `held_at = failedAt`;
   - sets `hold_shortages` to the shortages (`productId`, `requested`, `availableTotal`, `reason`), each enriched with the `sku` of the matching order line;
   - sets `updated_by = NULL` (system), increments `version`;
   - writes `fulfillment.FulfillmentOrderPutOnHold.v1` and audit `FULFILLMENT_ORDER_PUT_ON_HOLD` (system actor) to the outbox.
4. activity-service notifies the seller (UC-ACTIVITY-004).
5. The seller can now cancel (UC-FULFILLMENT-003) or retry (UC-FULFILLMENT-004).

```mermaid
sequenceDiagram
    participant I as inventory-service
    participant K as Kafka
    participant F as fulfillment-service
    participant A as activity-service
    I--)K: InventoryReservationFailed
    K--)F: InventoryReservationFailed
    F->>F: inbox, order AWAITING_RESERVATION?
    F->>F: tx: ON_HOLD + hold data, outbox (PutOnHold, audit)
    F--)K: FulfillmentOrderPutOnHold
    K--)A: notify seller
```

## Alternative flows

- **A1 — Order not `AWAITING_RESERVATION`** (typically `CANCELLED`): event ignored, inbox row recorded.
- **A2 — Duplicate delivery:** skipped.

## Error flows

- **E1 — Order unknown, `sellerId` mismatch, or a `shortages[].productId` that is not a line of the order:** impossible state, non-retryable: straight to the DLT `inventory.reservation.events.dlt`, logged at `ERROR`; the order is unchanged (TL-9).
- **E2 — Optimistic lock conflict:** transient; retried; status re-evaluated.
- **E3 — Unknown `reason` value** (top-level or in `shortages[]`; a future enum value fulfillment-service does not know): not retried; the event is sent to the DLT `inventory.reservation.events.dlt` and logged at `ERROR`; the order is unchanged (TL-9).

## Business rules

- **BR-1:** Only `AWAITING_RESERVATION` moves to `ON_HOLD`.
- **BR-2:** Hold data (`hold_reason`, `hold_shortages`, `held_at`) exists exactly while the order is `ON_HOLD`; it is cleared by retry or cancel.
- **BR-3:** Hold data is seller-safe (product, SKU, requested quantity, the seller's total available across all warehouses, per-product reason); it never contains warehouse data.
- **BR-4:** There is no automatic retry in v1.
- **BR-5:** The order has no warehouse while `ON_HOLD`; in `/ops` lists it is visible to Admins only.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `reason` | `INSUFFICIENT_STOCK` or `PRODUCT_INACTIVE` | Unknown value: no retry, DLT + `ERROR` log (TL-9) |
| `shortages[]` | Non-empty | No retry, DLT + `ERROR` log (TL-9) |
| `shortages[].reason` | `INSUFFICIENT_STOCK`, `NOT_IN_SINGLE_WAREHOUSE`, `PRODUCT_INACTIVE` | Unknown value: no retry, DLT + `ERROR` log (TL-9) |
| `shortages[].productId` | Is a line of the order | No retry, DLT + `ERROR` log (TL-9) |

## Data created or changed

- `fulfillment_order`: `status`, `hold_reason`, `hold_shortages`, `held_at`, `updated_at`, `updated_by = NULL`, `version`.
- `processed_event`, `outbox_event`.

## Events published / consumed

- Consumed: `inventory.InventoryReservationFailed.v1`.
- Published: `fulfillment.FulfillmentOrderPutOnHold.v1`: common fields, `reason`, `shortages[]` (`productId`, `sku`, `requested`, `availableTotal`, `reason`), `heldAt`. Consumer: activity-service (seller notification).
- Published: `audit.AuditRecorded.v1` (`FULFILLMENT_ORDER_PUT_ON_HOLD`).

## Authorization

- Not applicable (event consumer).

## Audit and traceability

- Audit action `FULFILLMENT_ORDER_PUT_ON_HOLD`: `actorId = "system:fulfillment-service"`, `actorRoles = ["SYSTEM"]`, `sellerId`, no `warehouseId`, resource `FULFILLMENT_ORDER` / `orderId`, `details`: `orderNumber`, `reason`. Seller-visible (shown with role `SYSTEM`).

## Open decisions

- Resolved: see phase-4-decisions.md TL-9 (unknown `reason` → DLT and `ERROR` log, no retry; impossible states → DLT without retry), TL-32 (`shortages[]` content).

## Acceptance criteria

- [ ] An `InventoryReservationFailed` for an `AWAITING_RESERVATION` order sets `ON_HOLD` with reason, shortages (with SKU) and `heldAt`, and writes `FulfillmentOrderPutOnHold` plus an audit event with actor `system:fulfillment-service` and role `SYSTEM`.
- [ ] The same event for a `CANCELLED` order changes nothing and publishes nothing.
- [ ] A duplicate delivery publishes only one `FulfillmentOrderPutOnHold`.
- [ ] The seller view of the on-hold order shows the reason and shortages (`requested`, `availableTotal`, per-product `reason`) without warehouse data.
- [ ] A failure with `shortages = [{P, 5, 6, NOT_IN_SINGLE_WAREHOUSE}]` is stored in `hold_shortages` with P's SKU and the same values.
- [ ] An event for an unknown order ID goes to the DLT on the first attempt (no retries) and is logged at `ERROR`.
- [ ] An event with an unknown `reason` is sent to the DLT without retries, logged at `ERROR`, and the order stays `AWAITING_RESERVATION`.
