# Reserve stock for a fulfillment order

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-014` |
| Service(s) | `inventory-service` (consumer); producer fulfillment-service |
| Actors | system (`system:inventory-service`) |
| Goal | For a new or retried standard fulfillment order, inventory chooses **one warehouse that can ship the whole order**, reserves the stock atomically and allocates locations (and exact units for SERIALIZED), or reports the failure. Stock is never over-reserved. |

## Preconditions

- fulfillment-service published `fulfillment.FulfillmentOrderCreated.v1` with `orderType = STANDARD`, or `fulfillment.FulfillmentOrderReservationRetried.v1`.

## Trigger

Consumption of `FulfillmentOrderCreated` (type `STANDARD`) or `FulfillmentOrderReservationRetried` (topic `fulfillment.fulfillment-order.events`).

## Main flow

1. Inbox insert (duplicate → skip). If the event is `FulfillmentOrderCreated` with `orderType = RETURN_TO_SELLER`, stop here (no reservation; goods are already in the lot).
2. Take the order lock (shared with UC-INVENTORY-015). If the order was cancelled without a reservation (`order_cancellation`, A4) or a reservation already exists for the order ID, stop (an order is reserved at most once).
3. Check every line's product in the product read model: if any product is inactive → failure `PRODUCT_INACTIVE` (step 8).
4. Lock the product stock rows of all ordered products in ascending product ID.
5. Compute candidates under the lock: warehouses that are active and whose active `STORAGE` locations hold enough `available` stock for **every** line.
6. Choose the warehouse:
   1. prefer candidates whose address country equals the order's `recipientCountry`;
   2. among those (or among all candidates if none is in that country), take the one with the highest sum of available stock over the ordered products;
   3. final tie-breaker: lowest warehouse `code`.
7. Allocate per line within the chosen warehouse using **as few locations as possible**: lock the product's stock items in active `STORAGE` locations (ascending ID); if one location covers the quantity, take the one with the smallest sufficient `available`; otherwise fill from locations ordered by `available` descending, then location code. SERIALIZED: select that many `AVAILABLE` units at the chosen locations (ascending unit ID) and set them `RESERVED` with the reservation reference.
   - Increase `reserved` on the stock items and the product totals (guarded update `on_hand − reserved ≥ q`); write reservation, lines, allocations, allocation units, attempt (`SUCCEEDED`), ledger movements `RESERVE`, unit history (`RESERVED`); run the low-stock evaluation; write `inventory.InventoryReserved.v1` and audit `INVENTORY_RESERVED`. Commit.
8. **No candidate (or inactive product):** compute `shortages[]` with the rule of TL-32 (the same as the pre-check, UC-INVENTORY-011): one entry per short product with `productId`, `requested`, `availableTotal` (reservable available summed over all warehouses, no warehouse IDs) and `reason`: inactive product → `PRODUCT_INACTIVE`; `availableTotal < requested` → `INSUFFICIENT_STOCK`; if no line has either, every line's product → `NOT_IN_SINGLE_WAREHOUSE`. The top-level `reason` is `PRODUCT_INACTIVE` if any entry has it, otherwise `INSUFFICIENT_STOCK`. Write a `FAILED` attempt with reason and shortages; no stock changes; write `inventory.InventoryReservationFailed.v1` and audit `RESERVATION_FAILED`. Commit.

```mermaid
sequenceDiagram
    participant K as Kafka
    participant INV as inventory-service
    participant DB as inventory DB
    K--)INV: FulfillmentOrderCreated (STANDARD) / ReservationRetried
    INV->>DB: processed_event; order lock; cancelled or already reserved? -> skip
    INV->>DB: product_summary active?
    INV->>DB: lock product_stock rows (asc product_id)
    INV->>DB: candidate warehouses (active STORAGE, whole order)
    alt candidate found
        INV->>DB: choose warehouse, allocate locations/units, reserved +=
        INV->>DB: reservation ACTIVE, attempt SUCCEEDED, low-stock check, outbox: InventoryReserved + audit
    else none
        INV->>DB: attempt FAILED, outbox: InventoryReservationFailed + audit
    end
    INV->>DB: commit
```

## Alternative flows

- **A1 — Retry after failure:** `FulfillmentOrderReservationRetried` runs the same algorithm as a new attempt with `attempt_no` = the event's `attempt`.
- **A2 — Lines split across locations:** a line may take stock from several locations of the chosen warehouse.
- **A3 — Low stock:** reserving reduces `available`; crossing below the threshold writes `LowStockDetected`.
- **A4 — Order cancelled before its reservation** (for example a dead-lettered event replayed after the cancellation): acknowledged and ignored (TL-9), before the product check: no reservation, no attempt, no event.

## Error flows

- **E1 — Product missing from the product read model:** retryable error (effectively transient, TL-9); the transaction rolls back; retries with backoff (3 attempts) then dead-letter topic. The order stays awaiting reservation until the read model is repaired and the event is replayed.
- **E2 — Lock wait or deadlock:** retried by the consumer error handler.
- **E3 — Guarded update affects zero rows (impossible under the lock):** the transaction is rolled back; non-retryable, the event goes to the DLT and is logged at `ERROR` (TL-9).
- **E4 — Unparseable payload or missing required field:** non-retryable, straight to the DLT, `ERROR` log (TL-9).

## Business rules

- **BR-1:** Only inventory-service reserves, inside one local transaction per order, under per-product locks; stock is never over-reserved and `available` never becomes negative.
- **BR-2:** The whole order is reserved from **one** warehouse; there are no split shipments.
- **BR-3:** Only active `STORAGE` locations of active warehouses are reservable; quarantined goods never are.
- **BR-4:** Warehouse selection: recipient country first, then most available stock of the ordered products (sum over lines), then lowest warehouse code.
- **BR-5:** Allocation uses as few locations as possible within the chosen warehouse.
- **BR-6:** Reservation is idempotent per fulfillment order ID; a retry after failure is a new attempt; every attempt is recorded.
- **BR-7:** `InventoryReservationFailed` contains no warehouse data (seller-safe); shortages are product-level only, with totals across all warehouses (TL-32).
- **BR-8:** `RETURN_TO_SELLER` orders are never reserved.
- **BR-9:** Lock order: order → product stock rows ascending product ID → stock items ascending ID → units ascending ID → threshold rows.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `lines[].productId` | Known in product read model | Retry then DLT |
| Product active | All active | Failure `PRODUCT_INACTIVE` |

## Data created or changed

- Read: `order_cancellation`.
- `reservation`, `reservation_line`, `reservation_allocation`, `reservation_allocation_unit`, `reservation_attempt`, `stock_item.reserved`, `product_stock.reserved`, `inventory_unit` (+ history), `stock_movement`, `low_stock_threshold`, `outbox_event`, `processed_event`.

## Events published / consumed

- **Consumed:** `fulfillment.FulfillmentOrderCreated.v1` (STANDARD; RETURN_TO_SELLER ignored), `fulfillment.FulfillmentOrderReservationRetried.v1`.
- **Published `inventory.InventoryReserved.v1`** (topic `inventory.reservation.events`, key fulfillment order ID): `reservationId`, `fulfillmentOrderId`, `sellerId`, `warehouseId`, `allocations[]` (`productId`, `sku`, `locationId`, `locationCode`, `quantity`, `units[]`), `reservedAt`. Consumer: fulfillment-service.
- **Published `inventory.InventoryReservationFailed.v1`:** `fulfillmentOrderId`, `sellerId`, `reason` (`INSUFFICIENT_STOCK`, `PRODUCT_INACTIVE`), `shortages[]` (one entry per short product: `productId`, `requested`, `availableTotal`, `reason` ∈ `INSUFFICIENT_STOCK`, `NOT_IN_SINGLE_WAREHOUSE`, `PRODUCT_INACTIVE`; TL-32), `failedAt`. Consumer: fulfillment-service (order `ON_HOLD`).
- Possibly `inventory.LowStockDetected.v1`; audits `INVENTORY_RESERVED` / `RESERVATION_FAILED`.

## Authorization

- No user; system action.

## Audit and traceability

- `INVENTORY_RESERVED` / `RESERVATION_FAILED`: `actorId = system:inventory-service`, `actorRoles = ["SYSTEM"]`, `sellerId`, `warehouseId` (reserved only), `resourceType = RESERVATION` / `FULFILLMENT_ORDER`, `details` = `{ fulfillmentOrderId, attemptNo, reason? }`. Not seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-32 (former OD-1: content of `shortages[]`).
- **OD-2:** Audit `resourceType`/`resourceId` for a failed attempt (no reservation row exists) is not specified. Recommendation: `FULFILLMENT_ORDER` + order ID for both actions.

## Acceptance criteria

- [ ] An order for 5 units of P with 5 available in warehouse A reserves all 5 in A: stock item and total `reserved +5`, `available −5`, one `InventoryReserved` with allocations and location codes.
- [ ] With A (country DE, 10 units) and B (country FR, 20 units) both able to ship, an order to `FR` is reserved in B, an order to `US` is reserved in B (more stock), and with equal stock the lower warehouse code wins.
- [ ] With 3 units in A and 3 in B, an order for 5 fails with top-level `reason = INSUFFICIENT_STOCK` and `shortages = [{P, requested 5, availableTotal 6, NOT_IN_SINGLE_WAREHOUSE}]`, and changes no stock.
- [ ] With 2 units in total, an order for 5 fails with `shortages = [{P, 5, 2, INSUFFICIENT_STOCK}]`.
- [ ] A location of 5 and one of 8 units: an order for 5 takes the 5-unit location only.
- [ ] SERIALIZED: exactly the allocated units become `RESERVED` and are listed in the event.
- [ ] Two concurrent orders for the last 5 units: exactly one is reserved, the other fails; `reserved` never exceeds `onHand`.
- [ ] Reprocessing the same event or receiving a retry after success creates no second reservation.
- [ ] A created or retry event of an order that was cancelled before its reservation, also when both are processed at the same time, leaves no reservation and no reserved stock.
- [ ] An order with an inactive product fails with top-level `PRODUCT_INACTIVE` and a `PRODUCT_INACTIVE` shortage entry for that product.
- [ ] A `RETURN_TO_SELLER` `FulfillmentOrderCreated` creates no reservation and no event.
- [ ] Event, attempt, counters and audit are written in one transaction.
