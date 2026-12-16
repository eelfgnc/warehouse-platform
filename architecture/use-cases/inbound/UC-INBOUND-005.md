# Cancel submitted inbound shipment (staff)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-005` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Warehouse Manager, Admin |
| Goal | A manager or admin cancels a `SUBMITTED` shipment that will not arrive, so it no longer waits for receiving. |

## Preconditions

- The caller has role `WAREHOUSE_MANAGER` (with the shipment's warehouse in its `warehouse_ids` claim) or `ADMIN`.
- The shipment has status `SUBMITTED`; the client holds its `version`.

## Trigger

`POST /api/v1/ops/inbound-shipments/{shipmentId}/cancel` with body `{ "version": n, "reasonCode": "NOT_ARRIVED", "note": "..." }` (`note` optional; TL-33).

## Main flow

1. inbound-service loads the shipment; for a manager, filtered by `warehouse_id IN warehouse_ids` from the token.
2. It checks status `SUBMITTED` and the `version`.
3. In one transaction: status `CANCELLED`, `cancelledAt`, `cancelledByUserId` (staff `sub`), `cancelledFromStatus = SUBMITTED`, `cancelReasonCode` (seller-visible), `cancelNote` (staff-only, optional), `version + 1`; outbox `InboundShipmentCancelled` and audit `INBOUND_SHIPMENT_CANCELLED`.
4. It returns `200 OK` with the staff view.
5. Asynchronously warehouse-service cancels the RECEIVING task, and the seller sees the shipment as `CANCELLED` (activity-service may notify; not part of this use case).

```mermaid
sequenceDiagram
    actor M as Manager/Admin
    participant IN as inbound-service
    participant DB as inbound DB
    M->>IN: POST /ops/inbound-shipments/{id}/cancel {version, reasonCode, note?}
    IN->>DB: load (warehouse scope), check SUBMITTED + version
    IN->>DB: CANCELLED, outbox: Cancelled + audit
    IN-->>M: 200 OK (staff view)
```

## Alternative flows

- None.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `SELLER` or `WAREHOUSE_WORKER`:** `403 ACCESS_DENIED`.
- **E3 — Shipment not found, still `DRAFT` (drafts are invisible to staff, PO-8), or (manager) in a warehouse outside `warehouse_ids`, or `warehouse_ids` claim missing/empty:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Status other than `SUBMITTED` (`RECEIVED` or later, `CANCELLED`):** `409 INVALID_STATE_TRANSITION`.
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E6 — `reasonCode` missing or not one of `NOT_ARRIVED`, `SELLER_REQUEST`, `DAMAGED_IN_TRANSIT`, `OTHER`; `note` longer than 1,000 characters; a free-text `reason` sent (staff use `reasonCode` + `note`):** `422 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Staff may cancel only `SUBMITTED` shipments; drafts are the seller's business.
- **BR-2:** A manager acts only within its warehouses (token `warehouse_ids`); `ADMIN` is unrestricted.
- **BR-3:** After receipt (`RECEIVED` or later) no one can cancel.
- **BR-4:** A **`reasonCode`** is **required** for staff cancellations so the seller understands why (PO-4, TL-33): `NOT_ARRIVED`, `SELLER_REQUEST`, `DAMAGED_IN_TRANSIT` or `OTHER`. Only the code is seller-visible (the seller UI shows a fixed text per code), so no free staff text can carry warehouse data to the seller (ADR-0017 C). The optional `note` (max 1,000) is **staff-only**: it is stored, shown in staff views and audit `details`, never in seller views or in events.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required, equals stored version | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `reasonCode` | Required; `NOT_ARRIVED`, `SELLER_REQUEST`, `DAMAGED_IN_TRANSIT`, `OTHER` | `422 VALIDATION_FAILED` |
| `note` | Optional, max 1,000 characters; staff-only | `422 VALIDATION_FAILED` |
| Status | `SUBMITTED` | `409 INVALID_STATE_TRANSITION` |

## Data created or changed

- Same as UC-INBOUND-004, with `cancelled_by_user_id` = staff `sub`, `cancel_reason_code` set, `cancel_note` (optional) and `cancel_reason` (seller free text) `NULL`.

## Events published / consumed

- **Published `inbound.InboundShipmentCancelled.v1`** (`previousStatus = SUBMITTED`, `reasonCode`; no `reason`, the staff `note` is never published) and **`audit.AuditRecorded.v1`** (`INBOUND_SHIPMENT_CANCELLED`).

## Authorization

- `WAREHOUSE_MANAGER` (scoped by `warehouse_ids`), `ADMIN` (unrestricted). Worker and Seller → `403`.

## Audit and traceability

- Audit `INBOUND_SHIPMENT_CANCELLED`: actor = staff `sub`, roles from token, `sellerId`, `warehouseId`, `details` = `{ shipmentNumber, previousStatus, reasonCode, note? }` (`details` are never shown to sellers, UC-ACTIVITY-002 BR-3). Sellers see this entry with the actor's role only (activity-service rule).

## Open decisions

- Resolved: see phase-4-decisions.md PO-4 (former OD-1, reason required for staff cancellations) and PO-8 (drafts invisible to staff → `404`).
- Resolved: see phase-4-decisions.md TL-33 (former OD-2: seller-visible `reasonCode` enum plus optional staff-only `note`; PO-4 "required" applies to `reasonCode`).

## Acceptance criteria

- [ ] A manager whose `warehouse_ids` contains the shipment's warehouse cancels a `SUBMITTED` shipment: `200`, status `CANCELLED`, `cancelledFromStatus = SUBMITTED`.
- [ ] An Admin without `warehouse_ids` can cancel any `SUBMITTED` shipment.
- [ ] A manager outside the shipment's warehouse gets `404`; a manager with an empty `warehouse_ids` claim gets `404`.
- [ ] A worker gets `403`; a seller gets `403`.
- [ ] Cancelling a `DRAFT` shipment returns `404 RESOURCE_NOT_FOUND`; cancelling a `RECEIVED` shipment returns `409 INVALID_STATE_TRANSITION`.
- [ ] A cancel without `reasonCode`, or with an unknown code, returns `422 VALIDATION_FAILED`; nothing changes.
- [ ] A cancel with `reasonCode = NOT_ARRIVED` and a `note` stores both; the seller view (UC-INBOUND-006) shows `cancelReasonCode = NOT_ARRIVED` and no note; `InboundShipmentCancelled` carries `reasonCode` but not the note; the staff view and audit `details` show the note.
- [ ] Event and audit are written in the same transaction; the audit carries `warehouseId`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
