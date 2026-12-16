# Create a return-to-seller order from a quarantine decision

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-007` |
| Service(s) | `fulfillment-service` (consumer of inventory-service events) |
| Actors | System (inventory-service event, caused by the seller's quarantine decision) |
| Goal | When a seller decides to get quarantined goods back, an order of type `RETURN_TO_SELLER` is created that is immediately ready for picking, so the warehouse picks, packs and ships it like any other order. |

## Preconditions

- The seller has decided `RETURN_TO_SELLER` for a quarantine lot in inventory-service (owned by the INVENTORY module; not described here).
- The lot's product exists in `product_summary`.

## Trigger

Event `inventory.QuarantineDispositionDecided.v1` (topic `inventory.quarantine-lot.events`, key `lotId`). Payload: `lotId`, `lotNumber`, `sellerId`, `warehouseId`, `locationId`, `locationCode`, `productId`, `sku`, `trackingMode`, `quantity`, `units[]` (`unitId`, `barcode`, `manufacturerSerial`, optional `reasonCode`), `sourceType`, `decision` (`DISPOSE`, `RETURN_TO_SELLER`), `returnRecipient` (`name`, `phone`, `email`, `address`; only for `RETURN_TO_SELLER`), `decidedByUserId`, `decidedAt`.

## Main flow

1. Inbox check; duplicates skipped.
2. `decision = RETURN_TO_SELLER` (otherwise A1).
3. The consumer loads `product_summary` for `productId` (for the product name snapshot).
4. In one transaction the consumer creates:
   - `fulfillment_order`: type `RETURN_TO_SELLER`, number `RS-` + 8 digits (shared sequence), `seller_id = sellerId`, `quarantine_lot_id = lotId`, `warehouse_id = warehouseId`, `status = READY_FOR_PICKING`, `ready_for_picking_at = now`, `created_by = NULL`, `updated_by = NULL` (system action), no external reference, no sales channel, no reservation;
   - `fulfillment_order_recipient` from `returnRecipient`;
   - one `fulfillment_order_line`: `productId`, `sku`, product name from `product_summary`, `trackingMode`, `quantity`;
   - one `pick_allocation` (`locationId`, `locationCode`, `quantity`) and, for SERIALIZED, one `pick_allocation_unit` per unit;
   - outbox: `FulfillmentOrderCreated`, `FulfillmentOrderReadyForPicking` and audit `RETURN_TO_SELLER_ORDER_CREATED`.
5. warehouse-service creates the `PICKING` task from `FulfillmentOrderReadyForPicking`. inventory-service ignores `FulfillmentOrderCreated` of type `RETURN_TO_SELLER` (no reservation needed).
6. Picking, packing and shipping follow UC-FULFILLMENT-010, -011, -012. When the order ships, inventory-service marks the lot `RETURNED`.

```mermaid
sequenceDiagram
    participant I as inventory-service
    participant K as Kafka
    participant F as fulfillment-service
    participant W as warehouse-service
    I--)K: QuarantineDispositionDecided (RETURN_TO_SELLER)
    K--)F: event
    F->>F: inbox, product_summary lookup
    F->>F: tx: RS- order READY_FOR_PICKING, recipient, line, allocation, units, outbox
    F--)K: FulfillmentOrderCreated, FulfillmentOrderReadyForPicking, AuditRecorded
    K--)W: create PICKING task
```

## Alternative flows

- **A1 — Decision `DISPOSE`:** the event is ignored (inbox row recorded). Disposal is handled by inventory-service and warehouse-service.
- **A2 — Return order for this lot already exists** (redelivery after inbox purge): the unique constraint on `quarantine_lot_id` prevents a second order; the event is treated as processed.

## Error flows

- **E1 — Product missing in `product_summary`:** retryable error (ADR-0018 decision 11): retry with backoff, then DLT `inventory.quarantine-lot.events.dlt`; the read model is repaired by backfill (UC-FULFILLMENT-013) and the event is replayed manually.
- **E2 — `returnRecipient` missing or incomplete** (name, phone, e-mail or address line1/city/country missing): contract error, non-retryable: straight to the DLT `inventory.quarantine-lot.events.dlt`, logged at `ERROR` (TL-9). No order is created.
- **E3 — Unit count differs from `quantity` for SERIALIZED, or units present for QUANTITY:** contract error, non-retryable: straight to the DLT, `ERROR` log (TL-9).
- **E4 — Database or broker unavailable:** transient; retried 3 times, then DLT (TL-9).

## Business rules

- **BR-1:** A return-to-seller order is created only by the system from the seller's decision; there is no REST endpoint to create one.
- **BR-2:** It starts directly in `READY_FOR_PICKING`; it never passes `AWAITING_RESERVATION` or `ON_HOLD`.
- **BR-3:** The pick list is exactly the lot: its location and, for SERIALIZED products, its units. No substitution.
- **BR-4:** It **cannot be cancelled by anyone** (UC-FULFILLMENT-003 E1).
- **BR-5:** At most one return order exists per quarantine lot.
- **BR-6:** The recipient is the decision's return recipient; name, phone, e-mail and address are all mandatory, the same as for standard orders.
- **BR-7:** The product's `active` flag is not checked: a return order is created even for a deactivated product, because the goods belong to the seller and the decision is final (TL-20). The read model is used only for the name snapshot.
- **BR-8:** The order belongs to the lot's seller and appears in the seller's order list with type `RETURN_TO_SELLER`, without warehouse data.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `decision` | `RETURN_TO_SELLER` to act; `DISPOSE` ignored | — |
| `returnRecipient` | All of name, phone (E.164), e-mail, address (`line1`, `city`, `country`) present | No retry; DLT + `ERROR` log (TL-9) |
| `units[]` | Count equals `quantity` for SERIALIZED; empty for QUANTITY | No retry; DLT + `ERROR` log (TL-9) |
| `productId` | Present in `product_summary` | Retry 3 times, then DLT (read model missing, effectively transient) |

## Data created or changed

- `fulfillment_order`, `fulfillment_order_recipient`, `fulfillment_order_line`, `pick_allocation`, `pick_allocation_unit`: new rows.
- `processed_event`, `outbox_event`.

## Events published / consumed

- Consumed: `inventory.QuarantineDispositionDecided.v1`.
- Published: `fulfillment.FulfillmentOrderCreated.v1` (`orderType = RETURN_TO_SELLER`, `quarantineLotId`, `warehouseId`, no external reference or sales channel, `recipientCountry`); `fulfillment.FulfillmentOrderReadyForPicking.v1` (pick list = lot); `audit.AuditRecorded.v1` (`RETURN_TO_SELLER_ORDER_CREATED`).

## Authorization

- Not applicable (event consumer).

## Audit and traceability

- Audit action `RETURN_TO_SELLER_ORDER_CREATED`: `actorId = "system:fulfillment-service"`, `actorRoles = ["SYSTEM"]`, `sellerId`, `warehouseId`, resource `FULFILLMENT_ORDER` / `orderId`, `details`: `orderNumber`, `quarantineLotId`, `lotNumber`, `decidedByUserId` (context). No recipient data except country. Seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-20 (return-to-seller orders are still created for deactivated products).

## Acceptance criteria

- [ ] A `QuarantineDispositionDecided` with `RETURN_TO_SELLER` creates one order with number `^RS-[0-9]{8}$`, status `READY_FOR_PICKING`, the lot's warehouse, one line, a pick list equal to the lot's location and units, and the return recipient.
- [ ] `FulfillmentOrderCreated`, `FulfillmentOrderReadyForPicking` and an audit event with actor `system:fulfillment-service` are written in the same transaction.
- [ ] A `DISPOSE` decision creates nothing.
- [ ] Delivering the same `RETURN_TO_SELLER` event twice (also with a different event ID for the same lot) results in exactly one return order.
- [ ] A missing product read-model row causes retries and then the DLT; no partial order exists.
- [ ] An event without `returnRecipient.phone` goes to the DLT on the first attempt (no retries), is logged at `ERROR`, and creates no order.
- [ ] `FO-` and `RS-` numbers never collide (shared sequence).
- [ ] A `RETURN_TO_SELLER` decision for a deactivated product still creates the return order.
