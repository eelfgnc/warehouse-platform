# Correct carrier and tracking number of a shipped order

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-014` |
| Service(s) | `fulfillment-service`, `frontend` (ops order detail) |
| Actors | Warehouse Manager, Admin |
| Goal | A carrier or tracking number that was entered wrongly when shipping (UC-FULFILLMENT-012) is corrected, so the seller sees the right values; the change is traceable in the audit log. |

## Preconditions

- The order exists, has type `STANDARD` and is `SHIPPED` (TL-29: return-to-seller orders cannot be corrected).
- Manager: the order's warehouse is in the caller's `warehouse_ids`. Admin: any order.

## Trigger

`POST /api/v1/ops/fulfillment-orders/{orderId}/correct-tracking`. Body: `version` (required), `carrier`, `trackingNumber`. `Idempotency-Key` accepted, not required.

## Main flow

1. The manager opens the shipped order in the ops view (UC-FULFILLMENT-009), enters the corrected carrier and/or tracking number and confirms.
2. The service handles the idempotency key (if sent), loads the order within scope, checks type `STANDARD` (else `409 INVALID_STATE_TRANSITION`), status `SHIPPED` and `version`, and validates the body.
3. The service compares the new values with the stored ones. At least one of `carrier`, `trackingNumber` differs.
4. In one transaction:
   - `carrier`, `tracking_number`, `updated_at`, `updated_by`, `version + 1`; `status`, `shipped_at` and `shipped_by` stay unchanged;
   - outbox: audit `ORDER_TRACKING_CORRECTED` with old and new values;
   - idempotency record completed (if a key was sent).
5. The service returns `200` with the staff-view order.
6. The seller sees the corrected values in the order detail (UC-FULFILLMENT-002). No business event is published and the seller is not notified in v1.

```mermaid
sequenceDiagram
    actor M as Manager / Admin
    participant G as Gateway
    participant F as fulfillment-service
    participant K as Kafka
    M->>G: POST /ops/fulfillment-orders/{id}/correct-tracking {version, carrier, trackingNumber}
    G->>F: forward (JWT)
    F->>F: scope, status SHIPPED, version, validation
    alt values changed
        F->>F: tx: carrier, tracking_number, version + 1, outbox (audit)
        F--)K: AuditRecorded (ORDER_TRACKING_CORRECTED)
    else same values
        F->>F: no write
    end
    F-->>M: 200 order
```

## Alternative flows

- **A1 — Same values as stored:** `carrier` and `trackingNumber` equal the current values (after trimming). `200` with the current order; no write, no audit, `version` unchanged (TL-7).
- **A2 — Replay with the same `Idempotency-Key` and body:** the stored response is returned; no second audit entry.
- **A3 — Repeated correction:** a shipped order may be corrected more than once; each change is audited.

## Error flows

- **E1 — `trackingNumber` missing or blank:** `422` `TRACKING_NUMBER_REQUIRED`.
- **E2 — `carrier` missing or blank, a field longer than 100, or `version` missing:** `422` `VALIDATION_FAILED`.
- **E3 — Status not `SHIPPED`:** `409` `INVALID_STATE_TRANSITION` (before shipping, the values are entered with UC-FULFILLMENT-012).
- **E3a — Order type `RETURN_TO_SELLER`** (any status): `409` `INVALID_STATE_TRANSITION`; nothing changes (TL-29). inventory-service copies the return carrier and tracking number onto the quarantine lot and into `QuarantineLotReturned`, so a correction here would leave two different seller-visible values.
- **E4 — `version` mismatch:** `409` `CONCURRENT_MODIFICATION`.
- **E5 — Idempotency problems (key sent):** reused with another body `422` `IDEMPOTENCY_KEY_REUSED`; in progress `409` `IDEMPOTENCY_KEY_IN_PROGRESS`.
- **E6 — Order outside the manager's scope:** `404` `RESOURCE_NOT_FOUND`.
- **E7 — Malformed JSON or wrong types:** `400` `MALFORMED_REQUEST`.
- **E8 — Missing/invalid token:** `401` `UNAUTHENTICATED`. `WAREHOUSE_WORKER`, `SELLER`: `403` `ACCESS_DENIED`.

## Business rules

- **BR-1:** Only carrier and tracking number can be corrected; the status stays `SHIPPED` and shipping time and actor are not changed.
- **BR-2:** Only a Manager of the order's warehouse or an Admin may correct; workers cannot change shipping data after shipping (PO-3).
- **BR-3:** Field rules are the same as for shipping (UC-FULFILLMENT-012): both values required, free text, max 100 characters, trimmed.
- **BR-4:** `version` is required (optimistic locking, TL-6).
- **BR-5:** No business event is published in v1; inventory and activity-service are not involved. The seller learns the new values from the order detail.
- **BR-6:** A no-change request writes nothing (TL-7).
- **BR-7:** Only `STANDARD` orders can be corrected (TL-29). For `RETURN_TO_SELLER` orders the shipped values are final in v1, because they are also stored on the quarantine lot (UC-INVENTORY-017) and shown to the seller there.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required, equals current | `422` `VALIDATION_FAILED` / `409` `CONCURRENT_MODIFICATION` |
| `carrier` | Required, not blank, max 100 | `422` `VALIDATION_FAILED` |
| `trackingNumber` | Required, not blank | `422` `TRACKING_NUMBER_REQUIRED` |
| `trackingNumber` | Max 100 | `422` `VALIDATION_FAILED` |
| `Idempotency-Key` | Optional, max 64 | `422` `IDEMPOTENCY_KEY_REUSED` / `409` `IDEMPOTENCY_KEY_IN_PROGRESS` |
| Status | `SHIPPED` | `409` `INVALID_STATE_TRANSITION` |
| Order type | `STANDARD` | `409` `INVALID_STATE_TRANSITION` |

## Data created or changed

- `fulfillment_order`: `carrier`, `tracking_number`, `updated_at`, `updated_by`, `version` (no new column).
- `outbox_event` (audit only); `idempotency_record` if a key was sent.

## Events published / consumed

- Published: `audit.AuditRecorded.v1` (`ORDER_TRACKING_CORRECTED`).
- No business event in v1.

## Authorization

- `WAREHOUSE_MANAGER`: orders whose warehouse is in `warehouse_ids` (else `404`).
- `ADMIN`: all orders.
- `WAREHOUSE_WORKER`, `SELLER`: `403`.

## Audit and traceability

- Audit action `ORDER_TRACKING_CORRECTED`: actor = caller `sub` and roles, `sellerId`, `warehouseId`, resource `FULFILLMENT_ORDER` / `orderId`, `details`: `orderNumber`, `oldCarrier`, `newCarrier`, `oldTrackingNumber`, `newTrackingNumber` (no recipient or warehouse data). Seller-visible (sellers see the actor role only).

## Open decisions

- Resolved: see phase-4-decisions.md PO-3 (correction allowed), TL-29 (only `STANDARD` orders).

## Acceptance criteria

- [ ] A manager in scope corrects the tracking number of a `SHIPPED` order with the correct `version`: `200`, new values stored, `version + 1`, status still `SHIPPED`, and an `ORDER_TRACKING_CORRECTED` audit event with old and new values in the outbox.
- [ ] No business event is published and no seller notification is created.
- [ ] The seller view of the order then shows the corrected `carrier` and `trackingNumber`.
- [ ] A request with the current values returns `200` with no write, no audit and unchanged `version`.
- [ ] Correcting a `PACKED` order returns `409 INVALID_STATE_TRANSITION`.
- [ ] Correcting a `SHIPPED` `RETURN_TO_SELLER` order returns `409 INVALID_STATE_TRANSITION`; the order, its `version` and the outbox are unchanged.
- [ ] A stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] A blank tracking number returns `422 TRACKING_NUMBER_REQUIRED`; a blank carrier returns `422 VALIDATION_FAILED`.
- [ ] A replay with the same `Idempotency-Key` and body returns the stored `200` and writes no second audit entry; the same key with another body returns `422 IDEMPOTENCY_KEY_REUSED`.
- [ ] A manager of another warehouse gets `404`; a worker gets `403`; an Admin can correct any order.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
