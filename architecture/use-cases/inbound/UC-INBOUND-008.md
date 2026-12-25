# Record receipt of an inbound shipment

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-008` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager |
| Goal | Staff record what physically arrived: the real count per line, the number of packages that arrived and optional per-package flags. The shipment becomes `RECEIVED` and quantity discrepancies are recorded for the seller. |

## Preconditions

- The caller has role `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` and the shipment's warehouse is in its `warehouse_ids` claim.
- The shipment has status `SUBMITTED`; the client holds its `version`.

## Trigger

`POST /api/v1/ops/inbound-shipments/{shipmentId}/receive` with an `Idempotency-Key` header.

## Main flow

1. The worker opens the shipment (UC-INBOUND-007), counts the goods and enters for every line the received quantity, the number of packages that arrived and optional flags per package.
2. The frontend sends `{ version, lines: [{ lineId, receivedQuantity }], packagesReceivedCount, packageFlags: [{ packageId, flags: [...] }] }`.
3. inbound-service handles the idempotency key, loads the shipment within the caller's warehouse scope and takes a row lock (`SELECT ... FOR UPDATE`).
4. It checks status `SUBMITTED`, `version`, and validates the body.
5. It sets per line `receivedQuantity`, stores package flags, sets `packagesReceivedCount`, computes `hasDiscrepancy` (true if any line's received ≠ expected), sets `receivedAt`, `receivedByUserId`, status `RECEIVED`, `version + 1`.
6. In the same transaction it writes `inbound.InboundShipmentReceived.v1` and audit `INBOUND_RECEIPT_RECORDED` to the outbox and completes the idempotency record.
7. It returns `200 OK` with the staff view.
8. Asynchronously warehouse-service completes the RECEIVING task and creates the INSPECTION task; activity-service notifies the seller (not part of this use case).

```mermaid
sequenceDiagram
    actor W as Worker/Manager
    participant IN as inbound-service
    participant DB as inbound DB
    participant K as Kafka
    W->>IN: POST /ops/inbound-shipments/{id}/receive [Idempotency-Key] {version, lines, packagesReceivedCount, packageFlags}
    IN->>DB: idempotency IN_PROGRESS; load in scope FOR UPDATE
    IN->>IN: check SUBMITTED + version, validate
    IN->>DB: received quantities, flags, hasDiscrepancy, RECEIVED; outbox: Received + audit
    IN-->>W: 200 OK
    DB--)K: InboundShipmentReceived (warehouse: next task; activity: notify seller)
```

## Alternative flows

- **A1 — Discrepancy:** a line's received quantity differs from expected (more or less, including 0). It is accepted, `hasDiscrepancy = true`, and the flow continues with the real count.
- **A2 — Fewer packages arrived:** `packagesReceivedCount` lower than announced, optionally with `NOT_ARRIVED` flags; informational only, not a discrepancy.
- **A3 — Nothing arrived for a line:** `receivedQuantity = 0` is valid.
- **A4 — Idempotent replay:** same key and body returns the stored `200` response; nothing is recorded twice.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `SELLER` or `ADMIN`:** `403 ACCESS_DENIED` (Admin may view and cancel but not receive).
- **E3 — Shipment not found, still `DRAFT` (invisible to staff, PO-8) or outside `warehouse_ids`:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Status not `SUBMITTED`:** `409 INVALID_STATE_TRANSITION` (e.g. already received or cancelled by the seller).
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E6 — Missing `Idempotency-Key`:** `400 VALIDATION_FAILED` (TL-1); key reused with another body: `422 IDEMPOTENCY_KEY_REUSED`; key in progress: `409 IDEMPOTENCY_KEY_IN_PROGRESS` (TL-2).
- **E7 — A line is missing, appears twice, or a `lineId` does not belong to the shipment:** `422 VALIDATION_FAILED`.
- **E8 — Negative quantity, quantity above 100 000, or negative package count:** `422 VALIDATION_FAILED`.
- **E9 — SERIALIZED line with received quantity > 2,000:** `422 TOO_MANY_UNITS`.
- **E9a — More than 5,000 received units over all SERIALIZED lines:** `422 VALIDATION_FAILED` with a field error on `lines` (code `TOO_MANY_UNITS`); nothing is recorded. This holds even if the announced quantities were within the limit.
- **E10 — Unknown `packageId` or unknown flag value:** `422 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Receipt can be recorded once, only from `SUBMITTED`. Receiving is always followed by inspection (UC-INBOUND-009) before any stock is created.
- **BR-2:** Every line of the shipment must get a received quantity ≥ 0. Over- and under-delivery are allowed.
- **BR-3:** Only quantity differences per line count as a discrepancy (`hasDiscrepancy`); the discrepancy is kept and shown to the seller. Package count and flags are informational.
- **BR-4:** Products that arrive without a line are **not recorded** in v1.
- **BR-5:** SERIALIZED lines: received quantity ≤ 2,000 per line (ADR-0018) and ≤ 5,000 over all lines (TL-12a).
- **BR-6:** Package flags are a closed list in v1: `NOT_ARRIVED`, `DAMAGED_PACKAGING`; a package may carry several or none.
- **BR-7:** Any in-scope worker or manager may receive; task assignment is **not a lock**. The audit log records who did it.
- **BR-8:** Concurrent receive attempts are serialized by the row lock and `version`; the second one fails with `409`.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `Idempotency-Key` | Required | `400 VALIDATION_FAILED` |
| `version` | Required, equals stored version | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `lines` | Exactly one entry per shipment line, no unknown `lineId` | `422 VALIDATION_FAILED` |
| `lines[i].receivedQuantity` | Integer 0–100 000 (TL-12) | `422 VALIDATION_FAILED` |
| `lines[i].receivedQuantity` (SERIALIZED) | ≤ 2,000 | `422 TOO_MANY_UNITS` |
| `lines` (sum of the SERIALIZED quantities) | ≤ 5,000 | `422 VALIDATION_FAILED`, field `lines`, code `TOO_MANY_UNITS` |
| `packagesReceivedCount` | Required integer ≥ 0 | `422 VALIDATION_FAILED` |
| `packageFlags[i].packageId` | Package of this shipment, at most one entry per package | `422 VALIDATION_FAILED` |
| `packageFlags[i].flags[]` | Each in `NOT_ARRIVED`, `DAMAGED_PACKAGING`, no duplicates | `422 VALIDATION_FAILED` |

## Data created or changed

- `inbound_shipment`: `status = RECEIVED`, `received_at`, `received_by_user_id`, `packages_received_count`, `has_discrepancy`, `version + 1`.
- `inbound_shipment_line.received_quantity` for every line.
- `inbound_package.receipt_flags` for flagged packages.
- `outbox_event`: `InboundShipmentReceived`, `AuditRecorded`. `idempotency_record`.

## Events published / consumed

- **Published `inbound.InboundShipmentReceived.v1`:** common fields (`shipmentId`, `shipmentNumber`, `sellerId`, `warehouseId`), `lines[]` (`lineId`, `productId`, `sku`, `expectedQuantity`, `receivedQuantity`), `hasDiscrepancy`, `packagesReceivedCount`, `packageFlags[]` (`packageId`, `flags[]`), `receivedByUserId`, `receivedAt`. Consumers: warehouse-service, activity-service.
- **Published `audit.AuditRecorded.v1`:** `INBOUND_RECEIPT_RECORDED`.

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` within `warehouse_ids`. Seller and Admin → `403`.

## Audit and traceability

- Audit `INBOUND_RECEIPT_RECORDED`: actor = staff `sub`, roles, `sellerId`, `warehouseId`, `details` = `{ shipmentNumber, hasDiscrepancy, packagesReceivedCount, lines: [{ sku, expectedQuantity, receivedQuantity }] }`. Seller-visible with actor role only.

## Open decisions

- **OD-1:** Must `packagesReceivedCount` be consistent with `NOT_ARRIVED` flags (e.g. announced − flagged-not-arrived)? Not specified. Recommendation: no cross-check (informational).
- **OD-2:** If every line has `receivedQuantity = 0`, the shipment still goes to `RECEIVED` and inspection completes it with nothing accepted (UC-INBOUND-009 A2). Should a "nothing arrived" shipment instead be cancelled by a manager? Not specified.

## Acceptance criteria

- [ ] A worker in scope records counts for all lines of a `SUBMITTED` shipment: `200`, status `RECEIVED`, `receivedAt` and `receivedByUserId` set, `version` incremented.
- [ ] `hasDiscrepancy` is true if and only if at least one line's received quantity differs from its expected quantity; a differing package count alone leaves it false.
- [ ] One `InboundShipmentReceived` event and one `INBOUND_RECEIPT_RECORDED` audit event (with `warehouseId`) are written in the same transaction.
- [ ] Omitting a line, adding an unknown `lineId`, or a negative quantity returns `422 VALIDATION_FAILED`.
- [ ] A SERIALIZED line with 2,001 received units returns `422 TOO_MANY_UNITS`.
- [ ] 5,001 received units over several SERIALIZED lines return `422 VALIDATION_FAILED` on `lines`; 5,000 are accepted.
- [ ] A flag other than `NOT_ARRIVED`/`DAMAGED_PACKAGING` returns `422 VALIDATION_FAILED`.
- [ ] Receiving a `CANCELLED` or already `RECEIVED` shipment returns `409 INVALID_STATE_TRANSITION`; receiving a `DRAFT` returns `404 RESOURCE_NOT_FOUND`.
- [ ] Two concurrent receive requests with the same `version`: exactly one succeeds, the other returns `409`.
- [ ] A replay with the same `Idempotency-Key` returns the original response and writes no second event.
- [ ] A worker who is not the RECEIVING task's assignee but is in scope can receive.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
