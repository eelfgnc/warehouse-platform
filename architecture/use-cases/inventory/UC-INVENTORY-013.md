# Add stock on put away

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-013` |
| Service(s) | `inventory-service` (consumer); producer inbound-service |
| Actors | system (`system:inventory-service`) |
| Goal | Goods placed by a put away become sellable stock at their storage locations; SERIALIZED units become `AVAILABLE`. |

## Preconditions

- inbound-service has published `inbound.InboundPutAwayRecorded.v1` (UC-INBOUND-010).

## Trigger

Consumption of `inbound.InboundPutAwayRecorded.v1`.

## Main flow

1. Inbox insert (duplicate → skip).
2. Lock the product stock rows of all products in `items[]` (ascending product ID), creating missing rows with zeros.
3. For each item:
   1. upsert and lock the stock item for (`locationId`, `productId`) with `warehouseId` and `trackingMode`;
   2. `onHand += quantity` on the stock item and the product total;
   3. SERIALIZED: create one inventory unit per `units[]` entry (adopted `unitId`, `barcode`, `manufacturerSerial`), status `AVAILABLE`, location, source shipment; history (cause `PUT_AWAY`);
   4. ledger movement `PUT_AWAY` (source = inbound shipment).
4. Run the low-stock evaluation for each product (UC-INVENTORY-018).
5. Commit.

```mermaid
sequenceDiagram
    participant K as Kafka
    participant INV as inventory-service
    participant DB as inventory DB
    K--)INV: InboundPutAwayRecorded
    INV->>DB: processed_event; lock product_stock (asc)
    loop items
        INV->>DB: upsert stock_item; onHand += qty; SERIALIZED: units AVAILABLE; movement
    end
    INV->>DB: low-stock evaluation (may write LowStockResolved)
    INV->>DB: commit
```

## Alternative flows

- **A1 — Several items for the same product at different locations:** each location's stock item is updated separately; the product total once per item.
- **A2 — Low stock resolved:** if the product was `LOW` and the total available is now ≥ threshold, `LowStockResolved` is written.

## Error flows

- **E1 — Location missing in the read model:** retryable, then DLT (backfill + replay).
- **E2 — A unit ID or barcode already exists (inconsistent payload):** non-retryable, DLT.

## Business rules

- **BR-1:** Sellable stock enters only through put away or adjustments.
- **BR-2:** Stock items exist for both tracking modes; for SERIALIZED, `onHand` = number of `AVAILABLE` + `RESERVED` units at the location.
- **BR-3:** No audit here (inbound audits `PUT_AWAY_RECORDED`).
- **BR-4:** Lock order: product stock rows (ascending product ID), then stock items (ascending ID), then units.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `items[].quantity` | > 0; SERIALIZED: equals `units` count | DLT |
| `locationId` | Known in read model | Retry then DLT |

## Data created or changed

- `product_stock`, `stock_item`, `inventory_unit` (+ history), `stock_movement`, `low_stock_threshold`, `outbox_event` (low-stock events only), `processed_event`.

## Events published / consumed

- **Consumed:** `inbound.InboundPutAwayRecorded.v1`.
- **Published:** possibly `inventory.LowStockResolved.v1` (UC-INVENTORY-018).

## Authorization

- No user; system action.

## Audit and traceability

- No audit event. Logs carry the event `traceparent`.

## Open decisions

- None.

## Acceptance criteria

- [ ] A put away of 10 QUANTITY units at location L increases L's stock item and the product total `onHand` and `available` by 10.
- [ ] A put away of 3 SERIALIZED units creates 3 `AVAILABLE` units with the barcodes from the event at L, and the stock item `onHand` increases by 3.
- [ ] Reprocessing the same event changes nothing.
- [ ] A product in state `LOW` whose total available reaches the threshold produces exactly one `LowStockResolved`.
- [ ] No audit event is written by inventory for put aways.
