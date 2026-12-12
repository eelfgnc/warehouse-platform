# Record quarantine disposal

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-007` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager |
| Goal | Staff record that the goods of a lot the seller chose to dispose have been disposed; the lot becomes `DISPOSED` and leaves the seller's quarantined total. |

## Preconditions

- The caller is Worker/Manager with the lot's warehouse in `warehouse_ids`.
- The lot has status `DISPOSAL_REQUESTED`; the client holds its `version`.

## Trigger

`POST /api/v1/ops/quarantine-lots/{lotId}/record-disposal` with `Idempotency-Key` and body `{ version, note? }`.

## Main flow

1. inventory-service handles the idempotency key, loads the lot within scope, locks the product's stock row, then the lot; checks status `DISPOSAL_REQUESTED` and `version`.
2. In one transaction:
   - lot `status = DISPOSED`, `disposedAt`, `disposedBy`, optional `disposalNote`, `version + 1`;
   - SERIALIZED: each unit of the lot `QUARANTINED → DISPOSED`, location cleared, history entry (cause `DISPOSAL`);
   - product total `quarantined` decreased by the lot quantity;
   - ledger movement `QUARANTINE_DISPOSED`;
   - outbox `inventory.QuarantineLotDisposed.v1` and audit `QUARANTINE_DISPOSED`; idempotency record completed.
3. It returns `200 OK` with the staff view of the lot.
4. Asynchronously warehouse-service completes the DISPOSAL task and activity-service notifies the seller.

```mermaid
sequenceDiagram
    actor W as Worker/Manager
    participant INV as inventory-service
    participant DB as inventory DB
    W->>INV: POST /ops/quarantine-lots/{id}/record-disposal [Idempotency-Key] {version}
    INV->>DB: load in scope; lock product_stock, lot; check DISPOSAL_REQUESTED + version
    INV->>DB: lot DISPOSED, units DISPOSED, quarantined -= qty, movement, outbox: Disposed + audit
    INV-->>W: 200 OK
```

## Alternative flows

- **A1 — QUANTITY lot:** no units; only the lot and totals change.
- **A2 — Idempotent replay:** stored response returned.
- **A3 — With a note:** the optional staff-only `note` (e.g. how or where the goods were disposed) is stored as the lot's `disposalNote` (phase-4 decision TL-20).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Seller or Admin:** `403 ACCESS_DENIED`.
- **E3 — Lot unknown or outside scope:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Lot not `DISPOSAL_REQUESTED` (undecided, return requested, already disposed):** `409 LOT_NOT_AWAITING_DISPOSAL`.
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E6 — Idempotency problems:** as in UC-INVENTORY-006 (missing key `400 VALIDATION_FAILED`, reuse `422 IDEMPOTENCY_KEY_REUSED`, in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS`).
- **E7 — `note` longer than 500 characters, or `version` missing:** `422 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Disposal can only be recorded after the seller decided `DISPOSE`; staff never dispose undecided goods.
- **BR-2:** Disposal is recorded once for the whole lot (no partial disposal).
- **BR-3:** After disposal the lot no longer counts in the seller's `quarantined` total.
- **BR-4:** Any in-scope worker or manager may record it (task assignment is not a lock).
- **BR-5:** The disposal `note` is optional and staff-only: it is shown in the staff lot view only, never to sellers and not placed in events or audit `details`. No proof photo in v1.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required, equals stored | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `note` | Optional, max 500 | `422 VALIDATION_FAILED` |
| `Idempotency-Key` header | Required | `400 VALIDATION_FAILED` |
| Status | `DISPOSAL_REQUESTED` | `409 LOT_NOT_AWAITING_DISPOSAL` |

## Data created or changed

- `quarantine_lot` (incl. `disposal_note`), `inventory_unit` (+ `inventory_unit_history`), `product_stock.quarantined`, `stock_movement`, `outbox_event`, `idempotency_record`.

## Events published / consumed

- **Published `inventory.QuarantineLotDisposed.v1`:** common lot fields, `disposedByUserId`, `disposedAt`. Consumers: warehouse-service, activity-service.
- **Published `audit.AuditRecorded.v1`:** `QUARANTINE_DISPOSED`.

## Authorization

- Worker, Manager within `warehouse_ids`. Seller, Admin `403`.

## Audit and traceability

- Audit `QUARANTINE_DISPOSED`: actor = staff `sub`, `sellerId`, `warehouseId`, `details` = `{ lotNumber, sku, quantity }`. Seller-visible with role only.

## Open decisions

- None. (Resolved: see phase-4-decisions.md TL-20 for the optional disposal note, TL-5 for `409 LOT_NOT_AWAITING_DISPOSAL`.)

## Acceptance criteria

- [ ] Recording disposal of a `DISPOSAL_REQUESTED` lot of 3 units returns `200`, lot `DISPOSED`, all 3 units `DISPOSED` without location, and the seller's `quarantined` total decreases by 3.
- [ ] One `QuarantineLotDisposed` and one `QUARANTINE_DISPOSED` audit event are written in the same transaction.
- [ ] Recording disposal on an `AWAITING_DECISION` or `RETURN_REQUESTED` lot returns `409 LOT_NOT_AWAITING_DISPOSAL`.
- [ ] A manager outside the lot's warehouse gets `404`.
- [ ] A disposal with `note` stores it as `disposalNote`, visible in the staff lot view only; a note over 500 characters returns `422 VALIDATION_FAILED`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
