# Make an order ready for picking after a successful reservation

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-005` |
| Service(s) | `fulfillment-service` (consumer of inventory-service events) |
| Actors | System (inventory-service event) |
| Goal | When inventory-service has reserved stock and chosen the warehouse, the order gets its warehouse and pick list and is released for picking. |

## Preconditions

- The order exists (created by UC-FULFILLMENT-001 or retried by UC-FULFILLMENT-004).
- fulfillment-service consumes topic `inventory.reservation.events`.

## Trigger

Event `inventory.InventoryReserved.v1` (key `fulfillmentOrderId`). Payload: `reservationId`, `fulfillmentOrderId`, `sellerId`, `warehouseId`, `allocations[]` (`productId`, `sku`, `locationId`, `locationCode`, `quantity`, `units[]` (`unitId`, `barcode`, `manufacturerSerial`)), `reservedAt`.

## Main flow

1. The consumer inserts the event ID into `processed_event` (`ON CONFLICT DO NOTHING`); a duplicate is skipped.
2. The consumer loads the order by `fulfillmentOrderId`.
3. The order is `AWAITING_RESERVATION`.
4. The consumer validates the allocation invariants (BR-3).
5. In the same transaction the consumer:
   - sets `warehouse_id`, `reservation_id`, `ready_for_picking_at = reservedAt`, `status = READY_FOR_PICKING`, `updated_by = NULL` (system), `version + 1`;
   - writes one `pick_allocation` row per allocation, linked to the line with the same `productId`;
   - writes one `pick_allocation_unit` row per unit (SERIALIZED only);
   - writes `fulfillment.FulfillmentOrderReadyForPicking.v1` to the outbox.
6. warehouse-service consumes `FulfillmentOrderReadyForPicking` and creates the `PICKING` task.

```mermaid
sequenceDiagram
    participant I as inventory-service
    participant K as Kafka
    participant F as fulfillment-service
    participant W as warehouse-service
    I--)K: InventoryReserved
    K--)F: InventoryReserved
    F->>F: inbox check, load order
    alt status AWAITING_RESERVATION
        F->>F: tx: warehouse, pick list, READY_FOR_PICKING, outbox
        F--)K: FulfillmentOrderReadyForPicking
        K--)W: create PICKING task
    else any other status (e.g. CANCELLED)
        F->>F: record inbox row, ignore
    end
```

## Alternative flows

- **A1 — Order already cancelled:** the order is `CANCELLED` (cancel won the race). The event is ignored (inbox row recorded); the order stays cancelled. inventory-service releases the reservation on `FulfillmentOrderCancelled`.
- **A2 — Order in any other status than `AWAITING_RESERVATION`:** ignored (inbox row recorded).
- **A3 — Duplicate delivery:** skipped by the inbox.

## Error flows

- **E1 — Allocation invariant violated** (BR-3): contract error, **non-retryable**: the event goes straight to `inventory.reservation.events.dlt` without retries and is logged at `ERROR` for manual inspection. The order is unchanged (TL-9).
- **E2 — Order unknown, or `sellerId` differs from the order's:** impossible state (a reservation result can only follow an order event of this service), non-retryable: straight to the DLT, `ERROR` log, nothing changed (TL-9).
- **E3 — Optimistic lock conflict with a concurrent command (e.g. cancel):** transient; the handler retries and re-evaluates the status (then usually A1).
- **E4 — Database or broker unavailable:** transient; retried 3 times, then DLT (TL-9).

## Business rules

- **BR-1:** Only an order in `AWAITING_RESERVATION` moves to `READY_FOR_PICKING`; late results never change orders in other statuses.
- **BR-2:** The pick list is written once and never modified afterwards.
- **BR-3:** Invariants: the sum of allocation quantities per line equals the line quantity; every allocated `productId` is a line of the order; for SERIALIZED lines the number of units per allocation equals its quantity; QUANTITY lines have no units; (`productId`, `locationId`) is unique per order; a `unitId` and a `barcode` appear only once per order.
- **BR-4:** `warehouseId`, location and unit data are stored for the staff view only and never exposed in the seller view (UC-FULFILLMENT-002).
- **BR-5:** This is a system action; no audit event is written by fulfillment-service (inventory-service audits `INVENTORY_RESERVED`).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Event envelope | Valid CloudEvent, parseable payload | No retry; DLT + `ERROR` log (TL-9) |
| Allocations | Invariants of BR-3 | No retry; DLT + `ERROR` log (TL-9) |
| Order | Exists | No retry; DLT + `ERROR` log (TL-9) |
| `sellerId` | Equals the order's `seller_id` | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `fulfillment_order`: `warehouse_id`, `reservation_id`, `ready_for_picking_at`, `status`, `updated_at`, `updated_by = NULL`, `version`.
- `pick_allocation`, `pick_allocation_unit`: new rows.
- `processed_event`: new row (also for ignored events).
- `outbox_event`: `FulfillmentOrderReadyForPicking`.

## Events published / consumed

- Consumed: `inventory.InventoryReserved.v1`.
- Published: `fulfillment.FulfillmentOrderReadyForPicking.v1`: common fields (`warehouseId` set), `pickList[]` (`productId`, `sku`, `locationId`, `locationCode`, `quantity`, `units[]`), `readyAt`. Consumer: warehouse-service (creates `PICKING` task).

## Authorization

- Not applicable (event consumer). The Kafka consumer uses the service's own credentials.

## Audit and traceability

- No audit event. The `traceparent` of the consumed event is propagated into the published event.

## Open decisions

- None.

## Acceptance criteria

- [ ] An `InventoryReserved` for an `AWAITING_RESERVATION` order sets status `READY_FOR_PICKING`, `warehouseId`, `reservationId`, stores all allocations and units, and writes `FulfillmentOrderReadyForPicking` with a `pickList` equal to the allocations.
- [ ] The same event delivered twice changes the order only once and publishes only one `FulfillmentOrderReadyForPicking`.
- [ ] An `InventoryReserved` for a `CANCELLED` order leaves the order `CANCELLED`, writes no pick list and publishes nothing, but records the inbox row.
- [ ] An event whose allocation quantities do not sum to the line quantity is not applied, goes to the DLT on the first attempt (no retries) and is logged at `ERROR`.
- [ ] An `InventoryReserved` for an unknown order ID goes to the DLT without retries; nothing is written.
- [ ] After processing, the seller view of the order still contains no warehouse or location data.
