# Create inbound shipment draft

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-001` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Seller |
| Goal | The seller announces goods it will send to the warehouse as a `DRAFT` inbound shipment and learns the shipping address (`shipTo`) of the receiving warehouse. |

## Preconditions

- The caller is authenticated with role `SELLER` and the token carries a `seller_id` claim.
- The products to be sent exist in the catalog, belong to the seller and are active (known to inbound-service through its product read model, see UC-INBOUND-011).
- At least one active warehouse is marked default-for-inbound in inbound-service's warehouse read model.

## Trigger

The seller submits the "New inbound shipment" form: `POST /api/v1/inbound-shipments` with an `Idempotency-Key` header.

## Main flow

1. The seller enters lines (product + expected quantity, one line per product), packages (count; optional carrier and tracking number per package) and optionally an expected arrival date, and saves.
2. The frontend sends `POST /api/v1/inbound-shipments` with a client-generated `Idempotency-Key` (UUID).
3. The gateway validates the token and routes to inbound-service, which validates the token again and takes `seller_id` from it.
4. inbound-service checks the idempotency record (caller `sub` + key). New key: it records the key as `IN_PROGRESS`.
5. inbound-service validates the body (Validations) and each product against the product read model: exists, belongs to the seller, active.
6. inbound-service selects the receiving warehouse: among active warehouses with `defaultForInbound = true` in the read model, the one whose latest event `occurredAt` is newest (BR-4).
7. inbound-service creates the shipment in one transaction:
   - status `DRAFT`, `version = 0`, new shipment number `IN-` + 8 digits;
   - `warehouseId` = selected warehouse, `shipTo` = snapshot of its shipping address;
   - lines numbered 1..n with SKU, product name and tracking mode snapshots from the product read model;
   - packages numbered 1..n;
   - idempotency record set to `COMPLETED` with the response.
8. inbound-service returns `201 Created` with `Location: /api/v1/inbound-shipments/{shipmentId}` and the seller view of the shipment (no warehouse data, only `shipTo`).
9. The frontend shows the draft and the `shipTo` address.

```mermaid
sequenceDiagram
    actor S as Seller
    participant FE as Frontend
    participant G as Gateway
    participant IN as inbound-service
    participant DB as inbound DB
    S->>FE: Fill lines, packages, optional arrival date
    FE->>G: POST /api/v1/inbound-shipments [Idempotency-Key]
    G->>IN: forward (JWT)
    IN->>DB: idempotency record IN_PROGRESS
    IN->>DB: validate products (product_summary)
    IN->>DB: select default-for-inbound warehouse (warehouse_summary)
    IN->>DB: insert shipment DRAFT, lines, packages; idempotency COMPLETED
    IN-->>FE: 201 Created + Location + shipment (shipTo, no warehouse id)
    FE-->>S: Draft shown with shipping address
```

## Alternative flows

- **A1 — No expected arrival date:** the draft is created without `expectedArrivalDate`; it becomes mandatory at submit (UC-INBOUND-003).
- **A2 — Empty draft:** a draft with no lines and/or no packages may be saved; at least one line and one package are required at submit (UC-INBOUND-003).
- **A3 — Idempotent replay:** the same `Idempotency-Key` with the same body within 24 hours returns the originally stored `201` response (same `shipmentId`, same `Location`) without creating a second shipment.

## Error flows

- **E1 — Missing or invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role is not `SELLER`:** `403 ACCESS_DENIED` (staff and Admin cannot create shipments).
- **E3 — Missing `Idempotency-Key` header:** `400 VALIDATION_FAILED` with a field error on `Idempotency-Key` (TL-1); nothing is created.
- **E4 — Malformed JSON / wrong types:** `400 MALFORMED_REQUEST`.
- **E5 — Field validation fails:** `422 VALIDATION_FAILED` with one `errors[]` entry per field.
- **E6 — Product unknown or belongs to another seller:** `422 PRODUCT_NOT_FOUND` (field error on `lines[i].productId`); the detail never reveals that the product belongs to someone else.
- **E7 — Product inactive:** `422 PRODUCT_INACTIVE`.
- **E8 — Same product on two lines:** `422 DUPLICATE_PRODUCT_LINE`.
- **E9 — SERIALIZED line with more than 2,000 units:** `422 TOO_MANY_UNITS`.
- **E9a — More than 5,000 serialized units over all lines:** `422 VALIDATION_FAILED` with a field error on `lines` (code `TOO_MANY_UNITS`).
- **E10 — No active default-for-inbound warehouse:** `422 NO_RECEIVING_WAREHOUSE`; the detail is seller-safe ("No receiving address is currently available; please try again later") and names no warehouse.
- **E11 — Same `Idempotency-Key`, different body:** `422 IDEMPOTENCY_KEY_REUSED`.
- **E12 — Same `Idempotency-Key` while the first request is still running:** `409 IDEMPOTENCY_KEY_IN_PROGRESS` (TL-2). A record `IN_PROGRESS` for more than 60 seconds is treated as abandoned and taken over.
- **E13 — Any 4xx/5xx:** the idempotency record is deleted, so the seller can correct the request and retry with the same key.

## Business rules

- **BR-1:** The seller ID is taken only from the token. A seller cannot create a shipment for another seller; no `sellerId` field exists in the request.
- **BR-2:** One line per product per shipment.
- **BR-3:** The seller never chooses a warehouse; the request has no warehouse field.
- **BR-4:** Receiving warehouse selection (v1): active warehouses with `defaultForInbound = true` in the read model, ordered by the read model's `sourceOccurredAt` descending; the first one is used. The read model may briefly show two defaults while the flag moves; this rule picks the most recently flagged one. None → `NO_RECEIVING_WAREHOUSE`.
- **BR-5:** `shipTo` is a snapshot of the warehouse's shipping address (`line1`, `line2`, `city`, `postalCode`, `region`, `country`). While `DRAFT` it is refreshed on every edit (UC-INBOUND-002) and at submit; afterwards it is frozen.
- **BR-6:** SKU, product name and tracking mode are snapshotted on each line from the product read model; they are refreshed on edit and at submit and frozen from `SUBMITTED` on.
- **BR-7:** A SERIALIZED line holds at most 2,000 units (ADR-0018), all SERIALIZED lines of a shipment together at most 5,000 (TL-12a). QUANTITY lines do not count.
- **BR-8:** The shipment number is `IN-` followed by 8 zero-padded digits from a global sequence, never reused.
- **BR-9:** The seller response contains no warehouse ID, code or name and no location; the only warehouse-related data is `shipTo` (ADR-0017 C).
- **BR-10:** `expectedArrivalDate`, if given, must be today or later, where "today" is the current date in the time zone of the default-for-inbound warehouse selected in BR-4 (PO-6).
- **BR-11:** Size limits (TL-12): at most 100 lines and 50 packages per shipment; `expectedQuantity` 1–100 000 per line (SERIALIZED lines additionally ≤ 2,000, BR-7).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `Idempotency-Key` header | Required; UUID string, max 64 characters | `400 VALIDATION_FAILED` |
| `lines` | Array; may be empty in a draft; max 100 entries | `422 VALIDATION_FAILED` (`400 MALFORMED_REQUEST` if not an array) |
| `lines[i].productId` | Required UUID; exists in product read model and belongs to the caller's seller | `422 PRODUCT_NOT_FOUND` |
| `lines[i].productId` | Product active | `422 PRODUCT_INACTIVE` |
| `lines[*].productId` | Unique within the request | `422 DUPLICATE_PRODUCT_LINE` |
| `lines[i].expectedQuantity` | Required integer, 1–100 000 | `422 VALIDATION_FAILED` |
| `lines[i].expectedQuantity` (SERIALIZED product) | ≤ 2,000 | `422 TOO_MANY_UNITS` |
| `lines` (sum of the SERIALIZED quantities) | ≤ 5,000 | `422 VALIDATION_FAILED`, field `lines`, code `TOO_MANY_UNITS` |
| `packages` | Array; may be empty in a draft; max 50 entries | `422 VALIDATION_FAILED` (`400 MALFORMED_REQUEST` if not an array) |
| `packages[i].carrier` | Optional, max 100 characters | `422 VALIDATION_FAILED` |
| `packages[i].trackingNumber` | Optional, max 100 characters | `422 VALIDATION_FAILED` |
| `expectedArrivalDate` | Optional ISO-8601 calendar date (`YYYY-MM-DD`), interpreted in the receiving warehouse's local calendar | `400 MALFORMED_REQUEST` if not a date |
| `expectedArrivalDate` | Today or later in the time zone of the default-for-inbound warehouse (PO-6) | `422 VALIDATION_FAILED` |
| `sellerId` in body | Not part of the schema; ignored | — |

## Data created or changed

- `inbound_shipment`: new row, status `DRAFT`, `warehouse_id`, `ship_to_*` snapshot, `expected_arrival_date` (nullable), `created_by_user_id` = caller `sub`, `version = 0`.
- `inbound_shipment_line`: one row per line (`line_no`, `product_id`, `sku`, `product_name`, `tracking_mode`, `expected_quantity`, `put_away_quantity = 0`).
- `inbound_package`: one row per package (`package_no`, `carrier`, `tracking_number`, `receipt_flags = {}`).
- `idempotency_record`: `IN_PROGRESS` → `COMPLETED` with the response (24 h).

## Events published / consumed

- None. (A draft is not visible to other services; `InboundShipmentSubmitted` is published at submit.)

## Authorization

- `SELLER` only. Worker, Manager and Admin receive `403`.
- The shipment is owned by the seller of the token.

## Audit and traceability

- Not a critical action: no audit event (draft creation is not on the service's audit list).
- The response carries `X-Correlation-Id`; every log line contains the trace ID.

## Open decisions

- Resolved: see phase-4-decisions.md TL-1 and TL-2 (OD-1, idempotency header errors), PO-6 (OD-2, no past `expectedArrivalDate`), TL-12 (OD-3, max 100 lines, 50 packages, quantity 1–100 000) and TL-5 (OD-4, business-rule violations → `422`).

## Acceptance criteria

- [ ] A seller posting two valid lines and one package receives `201`, a `Location` header, status `DRAFT`, `version = 0`, a `shipmentNumber` matching `^IN-[0-9]{8}$` and a `shipTo` address equal to the default-for-inbound warehouse's address.
- [ ] The response body contains no `warehouseId`, warehouse code/name or location field.
- [ ] Each line in the response shows the product's current SKU, name and tracking mode.
- [ ] A draft without `expectedArrivalDate` is accepted; an `expectedArrivalDate` before today (default-for-inbound warehouse's time zone) returns `422 VALIDATION_FAILED`, today is accepted.
- [ ] 101 lines, 51 packages or `expectedQuantity = 100001` return `422 VALIDATION_FAILED`.
- [ ] A missing `Idempotency-Key` returns `400 VALIDATION_FAILED`; the same key while the first request is still running returns `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- [ ] Repeating the request with the same `Idempotency-Key` and body returns the same `shipmentId` and creates no second row; a different body with the same key returns `422 IDEMPOTENCY_KEY_REUSED`.
- [ ] Two lines with the same `productId` return `422 DUPLICATE_PRODUCT_LINE`.
- [ ] A product of another seller returns `422 PRODUCT_NOT_FOUND`; an inactive own product returns `422 PRODUCT_INACTIVE`.
- [ ] A SERIALIZED line with `expectedQuantity = 2001` returns `422 TOO_MANY_UNITS`; `2000` is accepted.
- [ ] SERIALIZED lines of 2,000 + 2,000 + 1,001 units return `422 VALIDATION_FAILED` on `lines`; 2,000 + 2,000 + 1,000 are accepted.
- [ ] With no active default-for-inbound warehouse in the read model, the request returns `422 NO_RECEIVING_WAREHOUSE` and nothing is stored.
- [ ] When the read model briefly holds two active defaults, the one with the newest `sourceOccurredAt` is assigned.
- [ ] No event and no audit entry is written to the outbox.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
