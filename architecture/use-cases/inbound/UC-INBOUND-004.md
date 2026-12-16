# Cancel inbound shipment (seller)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-004` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Seller |
| Goal | The seller cancels its own shipment before the warehouse has received it. |

## Preconditions

- The caller has role `SELLER` and a `seller_id` claim.
- The shipment belongs to the seller and has status `DRAFT` or `SUBMITTED`; the client holds its `version`.

## Trigger

`POST /api/v1/inbound-shipments/{shipmentId}/cancel` with body `{ "version": n, "reason": "..." }`.

## Main flow

1. inbound-service loads the shipment filtered by token `seller_id`; checks status `DRAFT` or `SUBMITTED` and the `version`.
2. In one transaction it sets status `CANCELLED`, `cancelledAt`, `cancelledByUserId`, `cancelledFromStatus` (the previous status), `cancelReason`, increments `version`, and writes to the outbox:
   - `inbound.InboundShipmentCancelled.v1`;
   - `audit.AuditRecorded.v1` with action `INBOUND_SHIPMENT_CANCELLED`.
3. It returns `200 OK` with the updated seller view.
4. Asynchronously, warehouse-service cancels the open RECEIVING task of a `SUBMITTED` shipment (not part of this use case).

```mermaid
sequenceDiagram
    actor S as Seller
    participant IN as inbound-service
    participant DB as inbound DB
    participant K as Kafka
    S->>IN: POST /inbound-shipments/{id}/cancel {version, reason}
    IN->>DB: load (seller filter), check DRAFT/SUBMITTED + version
    IN->>DB: status CANCELLED, outbox: Cancelled + audit
    IN-->>S: 200 OK (CANCELLED)
    DB--)K: InboundShipmentCancelled (consumer: warehouse cancels task)
```

## Alternative flows

- **A1 — Cancel a `DRAFT`:** the same flow; `previousStatus = DRAFT`. The event is still published (warehouse has no task for it and ignores it).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role is not `SELLER`:** `403 ACCESS_DENIED` (staff use UC-INBOUND-005).
- **E3 — Not found / other seller:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Status `RECEIVED`, `INSPECTED`, `COMPLETED` or `CANCELLED`:** `409 INVALID_STATE_TRANSITION`.
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION` (e.g. the warehouse recorded the receipt meanwhile; after reload the cancel is no longer possible).
- **E6 — `reason` too long:** `422 VALIDATION_FAILED`.

## Business rules

- **BR-1:** A seller can cancel only while `DRAFT` or `SUBMITTED` ("before receiving").
- **BR-2:** `CANCELLED` is terminal; a cancelled shipment is never deleted and stays visible in lists.
- **BR-3:** The previous status is recorded (`DRAFT` or `SUBMITTED`).
- **BR-4:** Receive, cancel and other commands on the same shipment are serialized by `version`; whichever commits first wins.
- **BR-5:** The cancellation `reason` is optional free text for sellers (PO-4); sellers send no `reasonCode` (the code list of TL-33 is for staff cancellations).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required, equals stored version | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `reason` | Optional free text, max 1,000 characters | `422 VALIDATION_FAILED` |
| Status | `DRAFT` or `SUBMITTED` | `409 INVALID_STATE_TRANSITION` |

## Data created or changed

- `inbound_shipment`: `status = CANCELLED`, `cancelled_at`, `cancelled_by_user_id`, `cancelled_from_status`, `cancel_reason`, `version + 1`.
- `outbox_event`: `InboundShipmentCancelled`, `AuditRecorded`.

## Events published / consumed

- **Published `inbound.InboundShipmentCancelled.v1`:** `shipmentId`, `shipmentNumber`, `sellerId`, `warehouseId`, `previousStatus`, `reason` (optional seller text), `cancelledByUserId`, `cancelledAt`; `reasonCode` is absent for seller cancellations (TL-33). Consumer: warehouse-service.
- **Published `audit.AuditRecorded.v1`:** action `INBOUND_SHIPMENT_CANCELLED`.

## Authorization

- `SELLER`, own shipments only.

## Audit and traceability

- Audit `INBOUND_SHIPMENT_CANCELLED`: actor = seller `sub`, roles `["SELLER"]`, `sellerId`, `warehouseId`, `details` = `{ shipmentNumber, previousStatus, reason }`. Seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md PO-4 (reason optional for seller cancellations).

## Acceptance criteria

- [ ] Cancelling a `DRAFT` or `SUBMITTED` shipment with the current `version` returns `200`, status `CANCELLED`, and `previousStatus` recorded.
- [ ] One `InboundShipmentCancelled` event and one `INBOUND_SHIPMENT_CANCELLED` audit event are written in the same transaction.
- [ ] Cancelling a `RECEIVED` (or later) shipment returns `409 INVALID_STATE_TRANSITION` and nothing changes.
- [ ] A stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] A `reason` longer than 1,000 characters returns `422 VALIDATION_FAILED`; a cancel without `reason` succeeds.
- [ ] Another seller's shipment returns `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
