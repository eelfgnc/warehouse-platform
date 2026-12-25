# Record put away of accepted items

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-010` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager |
| Goal | Staff record that accepted items were placed into storage locations, possibly in several parts. Each put away makes the placed goods available stock (via inventory-service); when all accepted items are placed, the shipment is `COMPLETED`. |

## Preconditions

- The caller has role `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` with the shipment's warehouse in `warehouse_ids`.
- The shipment has status `INSPECTED` (at least one accepted unit not yet placed).
- Active `STORAGE` locations exist in the shipment's warehouse.

## Trigger

`POST /api/v1/ops/inbound-shipments/{shipmentId}/put-aways` with an `Idempotency-Key` header.

## Main flow

1. The worker places goods and enters the placements: for QUANTITY lines `lineId`, `locationId`, `quantity`; for SERIALIZED lines `lineId`, `locationId` and the scanned unit barcodes.
2. The frontend sends `{ items: [{ lineId, locationId, quantity? , unitBarcodes?: [] }] }` (no `version`).
3. inbound-service handles the idempotency key, loads the shipment within scope and takes a row lock (`SELECT ... FOR UPDATE`), which serializes concurrent put aways.
4. It checks status `INSPECTED` and validates every item (Validations): location active `STORAGE` in the shipment's warehouse; quantity within the line's remaining accepted quantity; barcodes belong to accepted, not yet placed units of that line.
5. In one transaction it:
   - creates a put-away record (`putAwayId`, recorded by, recorded at, warehouse) and one item per (line, location);
   - marks each placed unit with its put-away item;
   - increases each line's `putAwayQuantity`;
   - increments `version`;
   - writes `inbound.InboundPutAwayRecorded.v1` and audit `PUT_AWAY_RECORDED` to the outbox;
   - if now every line's `putAwayQuantity` equals its `acceptedQuantity`: sets status `COMPLETED`, `completedAt`, `completedByUserId` (this caller) and writes `inbound.InboundShipmentCompleted.v1`.
6. It returns `200 OK` with the updated staff view (remaining quantities per line).
7. Asynchronously inventory-service increases stock and creates `AVAILABLE` units (UC-INVENTORY-013); on completion warehouse-service completes the PUT_AWAY task and activity-service notifies the seller.

```mermaid
sequenceDiagram
    actor W as Worker/Manager
    participant IN as inbound-service
    participant DB as inbound DB
    participant K as Kafka
    W->>IN: POST /ops/inbound-shipments/{id}/put-aways [Idempotency-Key] {items}
    IN->>DB: idempotency; load in scope FOR UPDATE; check INSPECTED
    IN->>IN: validate locations, remaining quantities, unit barcodes
    IN->>DB: put-away + items, units placed, line counters, outbox: PutAwayRecorded + audit
    alt all accepted items placed
        IN->>DB: COMPLETED, outbox: InboundShipmentCompleted
    end
    IN-->>W: 200 OK (remaining per line)
    DB--)K: InboundPutAwayRecorded (inventory: stock up), InboundShipmentCompleted (warehouse, activity)
```

## Alternative flows

- **A1 — Partial put away:** only part of the accepted quantity is placed; the shipment stays `INSPECTED` and further put aways follow.
- **A2 — One line split across locations:** several items with the same `lineId` and different `locationId` in one request.
- **A3 — Parallel workers:** two workers record put aways for the same shipment at the same time; the row lock serializes them, no client `version` is needed, and neither gets `409` unless their combined quantities exceed the accepted quantity (then the later one gets `PUT_AWAY_EXCEEDS_ACCEPTED`).
- **A4 — Lines with `acceptedQuantity = 0`:** need no put away and do not block completion.
- **A5 — Idempotent replay:** same key and body return the stored response; nothing is placed twice.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `SELLER` or `ADMIN`:** `403 ACCESS_DENIED`.
- **E3 — Shipment not found, still `DRAFT` (PO-8) or outside scope:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Status not `INSPECTED` (e.g. `RECEIVED`, `COMPLETED`):** `409 INVALID_STATE_TRANSITION`.
- **E5 — Idempotency problems:** missing key `400 VALIDATION_FAILED` (TL-1), reused with other body `422 IDEMPOTENCY_KEY_REUSED`, in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS` (TL-2).
- **E5a — Optional `version` sent and not equal to the stored version:** `409 CONCURRENT_MODIFICATION` (TL-6).
- **E6 — Quantity exceeds the line's remaining accepted quantity (across all items of the request plus earlier put aways):** `422 PUT_AWAY_EXCEEDS_ACCEPTED`.
- **E7 — Location unknown, inactive, not `STORAGE`, or in another warehouse:** `422 INVALID_LOCATION`.
- **E8 — Barcode unknown, not of this shipment/line, of a rejected unit, or already placed:** `422 UNKNOWN_UNIT_BARCODE`.
- **E9 — Empty `items`, unknown `lineId`, `quantity` ≤ 0, QUANTITY line with barcodes, SERIALIZED line without barcodes or with a `quantity` different from the barcode count, same barcode twice, same (line, location) twice in one request:** `422 VALIDATION_FAILED`.
- **E10 — Any error:** the whole request is rejected; nothing is placed.

## Business rules

- **BR-1:** Put away is possible only from `INSPECTED` and follows inspection; only accepted items are put away.
- **BR-2:** Goods are placed only in active `STORAGE` locations of the shipment's warehouse.
- **BR-3:** Per line, the total placed quantity never exceeds the accepted quantity.
- **BR-4:** SERIALIZED items are placed by unit barcode; each accepted unit is placed exactly once; the item quantity equals the number of barcodes.
- **BR-5:** Put aways may be partial and repeated. Concurrent put aways are serialized by a row lock on the shipment; the client `version` is **not** required. If a client sends it anyway, a mismatch returns `409 CONCURRENT_MODIFICATION` (TL-6); the frontend does not send it.
- **BR-6:** The shipment is `COMPLETED` when all accepted items are placed; the completing caller is recorded as `completedByUserId`.
- **BR-7:** Put-away records are append-only; a wrong placement is not corrected here. Staff correct it in inventory-service by moving the stock (UC-INVENTORY-021, PO-9); the put-away record stays as history.
- **BR-8:** Any in-scope worker or manager may put away (assignment is not a lock).
- **BR-9:** Unit barcodes are matched exactly after trimming leading/trailing whitespace, case-sensitive (TL-14).
- **BR-10:** The same (line, location) pair may appear only once per request; duplicates are rejected, not merged (TL-20).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `items` | Non-empty array | `422 VALIDATION_FAILED` |
| `items` | At most 5,000 entries (TL-12a) | `422 VALIDATION_FAILED` |
| `items[i].lineId` | Line of this shipment | `422 VALIDATION_FAILED` |
| `items[i].locationId` | Active `STORAGE` location in the shipment's warehouse (location read model) | `422 INVALID_LOCATION` |
| `items[i].quantity` (QUANTITY line) | Integer > 0; sum per line ≤ accepted − already placed | `422 VALIDATION_FAILED` / `422 PUT_AWAY_EXCEEDS_ACCEPTED` |
| `items[i].unitBarcodes` (SERIALIZED line) | Non-empty, unique; each an accepted, unplaced unit of this line (exact, case-sensitive match after trimming) | `422 UNKNOWN_UNIT_BARCODE` |
| `version` | Optional; if sent, equals stored version | `409 CONCURRENT_MODIFICATION` |
| (line, location) pairs | Unique within the request | `422 VALIDATION_FAILED` |

## Data created or changed

- `inbound_put_away` (append-only): new row.
- `inbound_put_away_item` (append-only): one row per (line, location).
- `inbound_unit.put_away_item_id`: set for placed units (only if not yet set).
- `inbound_shipment_line.put_away_quantity`: increased.
- `inbound_shipment`: `version + 1`; on completion `status = COMPLETED`, `completed_at`, `completed_by_user_id`.
- `outbox_event`: `InboundPutAwayRecorded`, `AuditRecorded`, optionally `InboundShipmentCompleted`. `idempotency_record`.

## Events published / consumed

- **Published `inbound.InboundPutAwayRecorded.v1`:** common fields, `putAwayId`, `items[]` (`productId`, `trackingMode`, `locationId`, `quantity`, `units[]` (`unitId`, `barcode`, `manufacturerSerial`)), `recordedByUserId`, `recordedAt`. Consumer: inventory-service.
- **Published `inbound.InboundShipmentCompleted.v1`** (last put away): `lines[]` (`productId`, `sku`, `expectedQuantity`, `receivedQuantity`, `acceptedQuantity`, `rejectedQuantity`, `putAwayQuantity`), `completedByUserId`, `completedAt`. Consumers: warehouse-service, activity-service.
- **Published `audit.AuditRecorded.v1`:** `PUT_AWAY_RECORDED`.

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` within `warehouse_ids`. Seller, Admin → `403`.

## Audit and traceability

- Audit `PUT_AWAY_RECORDED` per put away: actor = staff `sub`, `sellerId`, `warehouseId`, `details` = `{ shipmentNumber, putAwayId, items: [{ sku, quantity }] }` (locations omitted because sellers see this action). Seller-visible with role only.

## Open decisions

- Resolved: see phase-4-decisions.md TL-20 (former OD-1, duplicate line + location in one request is rejected), TL-6 (optional `version`), TL-14 (barcode matching) and TL-1/TL-2 (idempotency header errors).
- **OD-2:** If a SERIALIZED item carries both `quantity` and `unitBarcodes`, should `quantity` be forbidden or must it equal the count? This use case accepts it only if equal.

## Acceptance criteria

- [ ] A partial put away of 4 of 10 accepted units returns `200`, the shipment stays `INSPECTED`, the line's stored quantity is 4, and one `InboundPutAwayRecorded` + one `PUT_AWAY_RECORDED` audit event are written.
- [ ] Placing the remaining 6 returns `200`, status `COMPLETED`, `completedByUserId` = caller, and `InboundShipmentCompleted` is written in the same transaction.
- [ ] Placing more than the remaining accepted quantity returns `422 PUT_AWAY_EXCEEDS_ACCEPTED`.
- [ ] Two concurrent put aways whose sum exceeds the accepted quantity: one succeeds, the other returns `422 PUT_AWAY_EXCEEDS_ACCEPTED`; two concurrent put aways within the limit both succeed without `409`.
- [ ] A `QUARANTINE` or inactive location, or a location of another warehouse, returns `422 INVALID_LOCATION`.
- [ ] A barcode of a rejected unit, of another shipment, or already placed returns `422 UNKNOWN_UNIT_BARCODE`; a barcode with surrounding whitespace matches, a different letter case does not.
- [ ] The same (line, location) twice in one request returns `422 VALIDATION_FAILED`.
- [ ] A request with 5,001 items returns `422 VALIDATION_FAILED` on `items`; larger put aways are done in several requests.
- [ ] The event `items[].units[]` lists exactly the barcodes placed in that put away.
- [ ] A put away on a `RECEIVED` or `COMPLETED` shipment returns `409 INVALID_STATE_TRANSITION`.
- [ ] A replay with the same `Idempotency-Key` creates no second put-away record.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
