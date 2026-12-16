# Cancel a standard fulfillment order

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-003` |
| Service(s) | `fulfillment-service`, `frontend` (seller order detail, ops order detail) |
| Actors | Seller, Warehouse Manager, Admin |
| Goal | A standard order that should not be shipped is cancelled before goods leave the shelf; inventory-service releases the reservation and warehouse-service cancels open tasks. |

## Preconditions

- The order exists and is of type `STANDARD`.
- Seller path: caller has role `SELLER` and owns the order.
- Ops path: caller has role `WAREHOUSE_MANAGER` (order's warehouse in the caller's `warehouse_ids`) or `ADMIN`.

## Trigger

- Seller: `POST /api/v1/fulfillment-orders/{orderId}/cancel`.
- Manager / Admin: `POST /api/v1/ops/fulfillment-orders/{orderId}/cancel`.

Request body:

- Seller path: `version` (required, integer), `reason` (optional free text, max 1000; PO-4).
- Ops path: `version` (required, integer), `reasonCode` (**required**, seller-visible: `ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER`), `note` (optional, staff-only, max 1000) (PO-4, TL-33).

## Main flow

1. The caller sends the cancel request with the `version` they last saw.
2. The service loads the order within the caller's visibility (seller: own `seller_id`; manager: `warehouse_id` in `warehouse_ids`; admin: any).
3. The service checks that the order type is `STANDARD` and the status allows cancellation by the caller's role (BR-2, BR-3).
4. The service checks `version` (optimistic lock).
5. In one transaction the service:
   - sets `status = CANCELLED`, `cancelled_from_status` = previous status, `cancellation_reason` (seller path) or `cancellation_reason_code` + `cancellation_note` (ops path), `cancelled_at`, `cancelled_by` = caller `sub`, `cancelled_by_role` (`SELLER`, `WAREHOUSE_MANAGER` or `ADMIN`; `ADMIN` wins if the caller has several roles);
   - clears the hold data (`hold_reason`, `hold_shortages`, `held_at`) if the order was `ON_HOLD`, because hold data exists only while `ON_HOLD`;
   - writes `fulfillment.FulfillmentOrderCancelled.v1` and audit `FULFILLMENT_ORDER_CANCELLED` to the outbox;
   - increments `version`.
6. The service returns `200 OK` with the updated order in the schema of the path used (seller view or staff view).
7. Asynchronously: inventory-service releases an active reservation (`InventoryReservationReleased`); warehouse-service cancels open tasks of the order (`TaskCancelled`).

```mermaid
sequenceDiagram
    actor U as Seller / Manager / Admin
    participant G as Gateway
    participant F as fulfillment-service
    participant K as Kafka
    participant I as inventory-service
    participant W as warehouse-service
    U->>G: POST .../fulfillment-orders/{id}/cancel {version, reason}
    G->>F: forward (JWT)
    F->>F: load in scope, check type, status, role, version
    F->>F: tx: CANCELLED + outbox (Cancelled, audit)
    F-->>U: 200 updated order
    F--)K: FulfillmentOrderCancelled
    K--)I: release active reservation
    K--)W: cancel open PICKING/PACKING tasks
```

## Alternative flows

- **A1 — Cancel before reservation:** order is `AWAITING_RESERVATION` or `ON_HOLD` (no warehouse yet). The seller (seller path) or an Admin (ops path) may cancel. The event has no `warehouseId`. If a reservation result arrives later, it is ignored (UC-FULFILLMENT-005/006) and inventory-service releases on the cancel event.
- **A2 — Manager cancels during picking:** order is `PICKING`. A manager in scope or an Admin may cancel (e.g. short pick, since partial picks are not supported; `reasonCode = ITEM_NOT_FOUND`, TL-36). warehouse-service cancels the started task; the worker sees it cancelled.
- **A3 — Race with picking start:** the seller cancels while `TaskStarted` is in flight. Whichever transaction commits first wins (optimistic lock). If the cancel wins, the later `TaskStarted` is ignored and the task is cancelled by warehouse-service. This is accepted behaviour.

## Error flows

- **E1 — Return-to-seller order (any caller, any status):** `409` `CANCELLATION_NOT_ALLOWED`.
- **E2 — Seller path, status `PICKING`, `PICKED`, `PACKED`, `SHIPPED` or `CANCELLED`:** `409` `CANCELLATION_NOT_ALLOWED`.
- **E3 — Ops path, status `PICKED`, `PACKED`, `SHIPPED` or `CANCELLED`:** `409` `CANCELLATION_NOT_ALLOWED`.
- **E4 — `version` does not match:** `409` `CONCURRENT_MODIFICATION`; nothing changes.
- **E5 — Order not visible to the caller** (other seller; manager and order outside `warehouse_ids`; manager and order without a warehouse, i.e. `AWAITING_RESERVATION` / `ON_HOLD`): `404` `RESOURCE_NOT_FOUND`.
- **E6 — `version` missing; seller path: `reason` longer than 1000 characters; ops path: `reasonCode` missing or not in the list, `note` longer than 1000 characters, or a free-text `reason` sent:** `422` `VALIDATION_FAILED`.
- **E7 — Malformed JSON:** `400` `MALFORMED_REQUEST`.
- **E8 — Missing/invalid token:** `401`. Seller path with a non-`SELLER` role, or ops path with `SELLER` or `WAREHOUSE_WORKER`: `403` `ACCESS_DENIED`.

## Business rules

- **BR-1:** Only `STANDARD` orders can be cancelled. Return-to-seller orders can **never** be cancelled by anyone (the seller's quarantine decision is final).
- **BR-2:** The seller may cancel while the status is `AWAITING_RESERVATION`, `ON_HOLD` or `READY_FOR_PICKING` (until picking has started).
- **BR-3:** Managers (within their warehouse scope) and Admins may cancel until the order is picked: statuses `READY_FOR_PICKING` and `PICKING`; Admins additionally `AWAITING_RESERVATION` and `ON_HOLD` (orders without a warehouse are visible in `/ops` to Admins only).
- **BR-4:** Nothing can be cancelled once it is `PICKED` or later. There is no partial cancellation.
- **BR-5:** "Picking started" is learned from `TaskStarted` by event; a seller cancel in the same second as the start may still be accepted (accepted race).
- **BR-6:** Seller cancellations take an **optional** free-text `reason` (max 1000), the seller's own words. Manager/Admin cancellations take a **required** `reasonCode` (`ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER`) so the seller learns why (PO-4, TL-33). This list is fulfillment's own (TL-36): `ITEM_NOT_FOUND` covers a short pick or stock that cannot be found, `ITEM_DAMAGED` goods found damaged during picking, `ADDRESS_ISSUE` an unusable recipient address; inbound cancellations use a different list. Only the code is seller-visible, so no free staff text can carry warehouse data to the seller (ADR-0017 C). The optional staff `note` (max 1000) is staff-only: staff view and audit `details`, never the seller view or events.
- **BR-7:** The canceller is stored with `sub` and role; the seller view shows only the role.
- **BR-8:** Optimistic locking: the request carries `version`; mismatch → `409 CONCURRENT_MODIFICATION`.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required integer, equal to the current order version | `422` `VALIDATION_FAILED` / `409` `CONCURRENT_MODIFICATION` |
| `reason` (seller path) | Optional, max 1000 | `422` `VALIDATION_FAILED` |
| `reasonCode` (ops path) | Required; `ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER` | `422` `VALIDATION_FAILED` |
| `note` (ops path) | Optional, max 1000; staff-only | `422` `VALIDATION_FAILED` |
| Order type | `STANDARD` | `409` `CANCELLATION_NOT_ALLOWED` |
| Status (seller) | `AWAITING_RESERVATION`, `ON_HOLD`, `READY_FOR_PICKING` | `409` `CANCELLATION_NOT_ALLOWED` |
| Status (manager) | `READY_FOR_PICKING`, `PICKING` | `409` `CANCELLATION_NOT_ALLOWED` |
| Status (admin) | `AWAITING_RESERVATION`, `ON_HOLD`, `READY_FOR_PICKING`, `PICKING` | `409` `CANCELLATION_NOT_ALLOWED` |

## Data created or changed

- `fulfillment_order`: `status`, `cancelled_from_status`, `cancellation_reason` (seller) or `cancellation_reason_code` + `cancellation_note` (ops), `cancelled_at`, `cancelled_by`, `cancelled_by_role`, hold columns cleared (if `ON_HOLD`), `updated_at`, `updated_by`, `version + 1`.
- `outbox_event`: `FulfillmentOrderCancelled`, audit event.

## Events published / consumed

- Published: `fulfillment.FulfillmentOrderCancelled.v1`. Payload: common fields (`orderId`, `orderNumber`, `sellerId`, `orderType`, `warehouseId` if known), `previousStatus`, `reason` (seller cancellations, optional), `reasonCode` (ops cancellations), `cancelledByUserId`, `cancelledAt`; the staff `note` is never published (TL-33). Consumers: inventory-service (release reservation), warehouse-service (cancel tasks).
- Published: `audit.AuditRecorded.v1` (`FULFILLMENT_ORDER_CANCELLED`).

## Authorization

| Path | Roles | Scope |
|---|---|---|
| `POST /api/v1/fulfillment-orders/{id}/cancel` | `SELLER` | Own orders |
| `POST /api/v1/ops/fulfillment-orders/{id}/cancel` | `WAREHOUSE_MANAGER`, `ADMIN` | Manager: `warehouse_id` in `warehouse_ids`; Admin: all |

`WAREHOUSE_WORKER` cannot cancel (`403`).

## Audit and traceability

- Audit action `FULFILLMENT_ORDER_CANCELLED`: actor = caller `sub` and roles, `sellerId`, `warehouseId` if known, `resourceType = FULFILLMENT_ORDER`, `resourceId = orderId`. `details`: `orderNumber`, `previousStatus`, `reason` or `reasonCode` + `note` (no recipient data; `details` are never shown to sellers). Seller-visible (allowlist; sellers see the actor role only).

## Open decisions

- Resolved: see phase-4-decisions.md PO-4 (reason required for staff cancellations, optional for sellers) and TL-33 (staff reason is a seller-visible `reasonCode` plus optional staff-only `note`), TL-36 (fulfillment's own code list).

## Acceptance criteria

- [ ] A seller cancels an own `READY_FOR_PICKING` order with the correct `version`: `200`, status `CANCELLED`, `cancelledByRole = SELLER`, `FulfillmentOrderCancelled` with `previousStatus = READY_FOR_PICKING` in the outbox.
- [ ] A seller cancelling a `PICKING` order gets `409 CANCELLATION_NOT_ALLOWED` and the order is unchanged.
- [ ] A manager in scope cancels a `PICKING` order: `200`; a manager out of scope gets `404`.
- [ ] A manager gets `404` for an `ON_HOLD` order; an Admin can cancel it via the ops path.
- [ ] Any cancel of a `RETURN_TO_SELLER` order returns `409 CANCELLATION_NOT_ALLOWED`, for seller, manager and Admin.
- [ ] Cancel of a `PICKED` order returns `409 CANCELLATION_NOT_ALLOWED` on both paths.
- [ ] A stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] Cancelling an `ON_HOLD` order clears `holdReason` and `holdShortages`.
- [ ] A `WAREHOUSE_WORKER` calling the ops cancel gets `403`.
- [ ] An ops cancel without `reasonCode`, with an unknown code or with an inbound-only code such as `NOT_ARRIVED`, returns `422 VALIDATION_FAILED`; a seller cancel without `reason` succeeds.
- [ ] A manager cancels a `PICKING` order after a short pick with `reasonCode = ITEM_NOT_FOUND`: `200`; the seller view shows `cancellationReasonCode = ITEM_NOT_FOUND`.
- [ ] An ops cancel with `reasonCode = SELLER_REQUEST` and a `note` stores both; the seller view shows `cancellationReasonCode = SELLER_REQUEST` and no note; `FulfillmentOrderCancelled` carries `reasonCode` but not the note; the staff view shows the note.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
