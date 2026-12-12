# Track packing and shipping of units; complete return to seller

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-017` |
| Service(s) | `inventory-service` (consumer); producer fulfillment-service |
| Actors | system (`system:inventory-service`) |
| Goal | Serialized units follow the outbound flow (`PACKED`, then `SHIPPED` or `RETURNED_TO_SELLER`), and a quarantine lot is closed as `RETURNED` when its return-to-seller order ships. |

## Preconditions

- fulfillment-service published `fulfillment.FulfillmentOrderPacked.v1` or `fulfillment.FulfillmentOrderShipped.v1`.

## Trigger

Consumption of `FulfillmentOrderPacked` or `FulfillmentOrderShipped`.

## Main flow

1. Inbox insert (duplicate → skip).
2. **Packed:** units in `unitIds[]` `PICKED → PACKED`, history (`PACKED`). QUANTITY products: nothing to do.
3. **Shipped, standard order:** units in `unitIds[]` `PACKED → SHIPPED`, history (`SHIPPED`).
4. **Shipped, return-to-seller order:** lock the product stock row and the lot (`quarantineLotId`); units `PACKED → RETURNED_TO_SELLER`, history (`RETURN_SHIPPED`); lot `status = RETURNED`, `returnedAt`, return carrier and tracking number; product `quarantined −= lot quantity`; ledger movement `QUARANTINE_RETURNED`; outbox `inventory.QuarantineLotReturned.v1` and audit `QUARANTINE_RETURNED`.
5. Commit.

```mermaid
sequenceDiagram
    participant K as Kafka
    participant INV as inventory-service
    participant DB as inventory DB
    K--)INV: FulfillmentOrderPacked
    INV->>DB: units PICKED -> PACKED
    K--)INV: FulfillmentOrderShipped
    alt STANDARD
        INV->>DB: units PACKED -> SHIPPED
    else RETURN_TO_SELLER
        INV->>DB: units -> RETURNED_TO_SELLER; lot RETURNED; quarantined -= qty; outbox: QuarantineLotReturned + audit
    end
```

## Alternative flows

- **A1 — Order with only QUANTITY products:** standard: nothing changes; return-to-seller: the lot is still closed and totals updated.

## Error flows

- **E1 — Unit not found or not in the expected status:** non-retryable → dead-letter topic, logged at `ERROR`, no partial update (phase-4 decision TL-9).
- **E2 — Lot not `RETURN_REQUESTED` on a return shipment:** non-retryable → DLT.

## Business rules

- **BR-1:** Unit status flow: `PICKED → PACKED → SHIPPED` (standard) or `→ RETURNED_TO_SELLER` (return).
- **BR-2:** A returned lot leaves the seller's `quarantined` total; `RETURNED` is terminal.
- **BR-3:** Sellable stock (`onHand`) is not affected by packing or shipping (it left at picking).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Unit status | `PICKED` before pack, `PACKED` before ship | DLT |

## Data created or changed

- `inventory_unit` (+ history), `quarantine_lot`, `product_stock.quarantined`, `stock_movement`, `outbox_event`, `processed_event`.

## Events published / consumed

- **Consumed:** `fulfillment.FulfillmentOrderPacked.v1`, `fulfillment.FulfillmentOrderShipped.v1`.
- **Published `inventory.QuarantineLotReturned.v1`:** common lot fields, `returnOrderId`, `carrier`, `trackingNumber`, `returnedAt` (no consumer in v1); audit `QUARANTINE_RETURNED`.

## Authorization

- No user; system action.

## Audit and traceability

- Audit `QUARANTINE_RETURNED`: actor `system:inventory-service`, `sellerId`, `warehouseId`, `details` = `{ lotNumber, returnOrderId, carrier, trackingNumber }`. Seller-visible (role `SYSTEM`).

## Open decisions

- None. (Resolved: see phase-4-decisions.md TL-9.)

## Acceptance criteria

- [ ] After `FulfillmentOrderPacked`, the listed units are `PACKED`; after `FulfillmentOrderShipped` (standard) they are `SHIPPED`.
- [ ] After `FulfillmentOrderShipped` for a return order of a 2-unit lot, the units are `RETURNED_TO_SELLER`, the lot is `RETURNED` with carrier and tracking number, the seller's `quarantined` total decreases by 2, and one `QuarantineLotReturned` plus one `QUARANTINE_RETURNED` audit event are written.
- [ ] Duplicate deliveries change nothing.
