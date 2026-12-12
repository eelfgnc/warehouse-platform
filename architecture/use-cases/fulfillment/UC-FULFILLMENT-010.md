# Confirm picking of an order

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-010` |
| Service(s) | `fulfillment-service`, `frontend` (ops picking screen) |
| Actors | Warehouse Worker, Warehouse Manager |
| Goal | The worker confirms that exactly the reserved goods were taken from their locations. Physical stock then decreases in inventory-service and the packing task is created. |

## Preconditions

- The order is `READY_FOR_PICKING` or `PICKING` and has a pick list.
- The order's warehouse is in the caller's `warehouse_ids`.

## Trigger

`POST /api/v1/ops/fulfillment-orders/{orderId}/pick` with a required `Idempotency-Key` header. Body:

```json
{
  "version": 3,
  "allocations": [
    { "allocationId": "…", "quantity": 2, "barcodes": [] },
    { "allocationId": "…", "quantity": 2, "barcodes": ["IU0000012345", "IU0000012346"] }
  ]
}
```

## Main flow

1. The worker walks the pick list (UC-FULFILLMENT-009), scans barcodes of SERIALIZED units and confirms.
2. The service handles the idempotency key, loads the order within scope and checks status and `version`.
3. The service compares the request with the pick list (BR-2). Everything matches.
4. In one transaction the service:
   - sets `status = PICKED`, `picked_at = now`, `picked_by = caller sub`, `version + 1`;
   - writes `fulfillment.FulfillmentOrderPicked.v1` and audit `ORDER_PICKED` to the outbox;
   - completes the idempotency record.
5. The service returns `200` with the staff-view order.
6. inventory-service decreases `onHand` and `reserved` at the allocated locations and sets units `PICKED` (standard) or removes the goods from the quarantine lot location (return-to-seller). warehouse-service completes the `PICKING` task and creates the `PACKING` task.

```mermaid
sequenceDiagram
    actor W as Worker
    participant F as fulfillment-service
    participant K as Kafka
    participant I as inventory-service
    participant WH as warehouse-service
    W->>F: POST /ops/fulfillment-orders/{id}/pick [Idempotency-Key] {version, allocations}
    F->>F: scope, status, version, exact match with pick list
    alt match
        F->>F: tx: PICKED, outbox (Picked, audit)
        F-->>W: 200 order
        F--)K: FulfillmentOrderPicked
        K--)I: decrease onHand/reserved, units PICKED
        K--)WH: complete PICKING, create PACKING
    else mismatch
        F-->>W: 422 PICK_MISMATCH (nothing stored)
    end
```

## Alternative flows

- **A1 — Pick confirmed before the task was started:** allowed from `READY_FOR_PICKING`; a later `TaskStarted` is ignored (UC-FULFILLMENT-008).
- **A2 — A different worker or a manager confirms:** allowed (assignment is not a lock); the audit records who did it.
- **A3 — Replay with the same key and body:** the stored `200` response is returned; no second event.
- **A4 — Return-to-seller order:** same flow; the pick list is the lot's location and units.

## Error flows

- **E1 — Mismatch with the pick list** (missing or extra allocation, quantity differs, missing/extra/unknown barcode, barcodes on a QUANTITY allocation, duplicate allocation or barcode): `422` `PICK_MISMATCH`; `errors[]` names the offending `allocations[i]` fields; nothing is stored. Short picks must be resolved by a manager (cancel, UC-FULFILLMENT-003).
- **E2 — Status not `READY_FOR_PICKING` / `PICKING`** (e.g. `CANCELLED`, already `PICKED`): `409` `INVALID_STATE_TRANSITION`.
- **E3 — `version` mismatch:** `409` `CONCURRENT_MODIFICATION`.
- **E4 — Missing `Idempotency-Key`:** `400` `VALIDATION_FAILED` (TL-1). Key reuse with another body: `422` `IDEMPOTENCY_KEY_REUSED`; in progress: `409` `IDEMPOTENCY_KEY_IN_PROGRESS` (TL-2).
- **E5 — Order outside scope or without warehouse:** `404` `RESOURCE_NOT_FOUND`.
- **E6 — Malformed body:** `400` `MALFORMED_REQUEST`; missing `version`/`allocations`: `422` `VALIDATION_FAILED`.
- **E7 — Missing/invalid token:** `401`. `SELLER` or `ADMIN`: `403` `ACCESS_DENIED`.

## Business rules

- **BR-1:** Picks are confirmed for the whole order at once; **no partial picks** in v1.
- **BR-2:** Exact match is required: every allocation of the pick list appears exactly once with exactly the allocated quantity; for SERIALIZED allocations the set of scanned barcodes equals the set of allocated barcodes (order irrelevant). **No substitution of units** in v1.
- **BR-3:** Because a successful pick equals the pick list, no per-allocation pick data is stored; `picked_at`/`picked_by` on the order are the record.
- **BR-4:** Only workers and managers whose `warehouse_ids` contain the order's warehouse may pick. Admins do not perform warehouse work.
- **BR-5:** Physical stock decreases only after picking (inventory-service reacts to the event).
- **BR-6:** `Idempotency-Key` is required (stock-changing action).
- **BR-7:** Barcodes are compared exactly after trimming leading/trailing whitespace; the comparison is case-sensitive (TL-14).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `Idempotency-Key` | Required | `400` `VALIDATION_FAILED` |
| `version` | Required, equals current | `422` `VALIDATION_FAILED` / `409` `CONCURRENT_MODIFICATION` |
| `allocations` | Required, non-empty | `422` `VALIDATION_FAILED` |
| `allocations[i].allocationId` | Belongs to this order; unique in request; all allocations covered | `422` `PICK_MISMATCH` |
| `allocations[i].quantity` | Integer equal to allocated quantity | `422` `PICK_MISMATCH` |
| `allocations[i].barcodes` | SERIALIZED: same set as allocated units (exact, case-sensitive after trimming), no duplicates; QUANTITY: empty or absent | `422` `PICK_MISMATCH` |
| Status | `READY_FOR_PICKING` or `PICKING` | `409` `INVALID_STATE_TRANSITION` |

## Data created or changed

- `fulfillment_order`: `status`, `picked_at`, `picked_by`, `updated_at`, `updated_by`, `version`.
- `outbox_event`, `idempotency_record`.

## Events published / consumed

- Published: `fulfillment.FulfillmentOrderPicked.v1`: common fields, `picked[]` (`productId`, `locationId`, `quantity`, `unitIds[]`), `pickedByUserId`, `pickedAt`. Consumers: inventory-service, warehouse-service.
- Published: `audit.AuditRecorded.v1` (`ORDER_PICKED`).

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` within scope. `SELLER`, `ADMIN`: `403`.

## Audit and traceability

- Audit action `ORDER_PICKED`: actor = caller, `sellerId`, `warehouseId`, resource `FULFILLMENT_ORDER` / `orderId`, `details`: `orderNumber`, line count, total quantity. Seller-visible (role only).

## Open decisions

- Resolved: see phase-4-decisions.md TL-5 (`PICK_MISMATCH` is a business-rule violation → `422`), TL-14 (exact, case-sensitive barcode match after trimming), TL-1/TL-2 (idempotency header errors).

## Acceptance criteria

- [ ] A pick that exactly matches the pick list returns `200`, status `PICKED`, and writes `FulfillmentOrderPicked` with all unit IDs and an `ORDER_PICKED` audit event.
- [ ] A pick with one barcode replaced by another valid barcode of the same product returns `422 PICK_MISMATCH` and the order stays unchanged.
- [ ] A pick with a lower quantity on one allocation returns `422 PICK_MISMATCH`.
- [ ] A scanned barcode with surrounding whitespace matches; the same barcode in different letter case returns `422 PICK_MISMATCH`.
- [ ] A pick on a `READY_FOR_PICKING` order (task not started) is accepted.
- [ ] A pick on a `CANCELLED` order returns `409 INVALID_STATE_TRANSITION`.
- [ ] Repeating the request with the same `Idempotency-Key` returns the same response and writes no second event.
- [ ] A worker of another warehouse gets `404`; an Admin gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
