# Consume stock on picking

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-016` |
| Service(s) | `inventory-service` (consumer); producer fulfillment-service |
| Actors | system (`system:inventory-service`) |
| Goal | When picking is confirmed, physical stock leaves the storage location: for standard orders the reservation is consumed and `onHand`/`reserved` decrease; for return-to-seller orders the goods leave the quarantine lot's location. |

## Preconditions

- fulfillment-service published `fulfillment.FulfillmentOrderPicked.v1` (it has validated the pick against the pick list).

## Trigger

Consumption of `fulfillment.FulfillmentOrderPicked.v1`.

## Main flow

### Standard order

1. Inbox insert (duplicate → skip).
2. Load the order's reservation; it must be `ACTIVE`.
3. Lock product stock rows, stock items, units.
4. Check that `picked[]` (product, location, quantity, unit IDs) equals the reservation's allocations.
5. Per allocation: `onHand −= q` and `reserved −= q` on the stock item and the product total (available unchanged); SERIALIZED units `RESERVED → PICKED`, location cleared, `outboundOrderId` set, history (`PICKED`); ledger movement `PICK`.
6. Reservation `status = CONSUMED`, `consumedAt`. Commit. (No low-stock evaluation: available does not change.)

### Return-to-seller order

1. Inbox insert.
2. Load the lot by `quarantineLotId`; it must be `RETURN_REQUESTED`.
3. Set the lot's `returnOrderId` and `returnPickedAt`; SERIALIZED units `QUARANTINED → PICKED`, location cleared, `outboundOrderId` set, history. The lot stays `RETURN_REQUESTED` and its quantity stays in `quarantined` until shipped (UC-INVENTORY-017). Commit.

```mermaid
sequenceDiagram
    participant K as Kafka
    participant INV as inventory-service
    participant DB as inventory DB
    K--)INV: FulfillmentOrderPicked
    alt STANDARD
        INV->>DB: reservation ACTIVE; picked == allocations?
        INV->>DB: onHand -= q, reserved -= q; units PICKED; CONSUMED; movements
    else RETURN_TO_SELLER
        INV->>DB: lot RETURN_REQUESTED: returnOrderId, returnPickedAt; units PICKED
    end
    INV->>DB: commit
```

## Alternative flows

- **A1 — QUANTITY products:** only counters change.

## Error flows

- **E1 — `picked[]` differs from the allocations:** non-retryable error → dead-letter topic (fulfillment validated it; a mismatch is a bug).
- **E2 — No `ACTIVE` reservation for a standard order, or lot not `RETURN_REQUESTED`:** non-retryable → dead-letter topic, logged at `ERROR`, nothing changed; resolved manually (phase-4 decision TL-9).
- **E3 — Lock wait/deadlock:** retried.

## Business rules

- **BR-1:** Physical stock decreases after picking, not at reservation.
- **BR-2:** Picked goods leave `onHand`; they are not counted in any seller total afterwards (units remain visible with status).
- **BR-3:** Picking a standard order consumes the whole reservation in one step.
- **BR-4:** Return-to-seller picking does not touch sellable stock.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `picked[]` vs allocations | Equal | DLT |
| `quarantineLotId` (return) | Lot exists, `RETURN_REQUESTED` | DLT |

## Data created or changed

- `reservation`, `stock_item`, `product_stock`, `inventory_unit` (+ history), `stock_movement`, `quarantine_lot` (return), `processed_event`.

## Events published / consumed

- **Consumed:** `fulfillment.FulfillmentOrderPicked.v1`.
- **Published:** none (fulfillment audits `ORDER_PICKED`).

## Authorization

- No user; system action.

## Audit and traceability

- No audit event in inventory (not in the service's critical-action list).

## Open decisions

- None. (Resolved: see phase-4-decisions.md TL-9: not retried, dead-letter topic + `ERROR` log.)

## Acceptance criteria

- [ ] Picking a standard order with 5 reserved units decreases `onHand` and `reserved` by 5 and leaves `available` unchanged; the reservation is `CONSUMED`.
- [ ] SERIALIZED units become `PICKED` without location.
- [ ] A pick that differs from the allocations ends in the DLT and changes nothing.
- [ ] Picking a return-to-seller order sets the lot's `returnOrderId` and `returnPickedAt`, units `PICKED`, and the seller's `quarantined` total is unchanged.
- [ ] Duplicate delivery changes nothing.
