# Seller views the activity history of their own data

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-002` |
| Service(s) | `activity-service`, `frontend` (seller "History" panel on products, shipments, orders, lots) |
| Actors | Seller |
| Goal | A seller sees what happened to their products, shipments, stock and orders (e.g. received, inspected, shipped), with actor roles only and without warehouse data. |

## Preconditions

- Caller has role `SELLER` and a `seller_id` claim.

## Trigger

`GET /api/v1/audit-entries` with optional filters `resourceType`, `resourceId`, `action`, `occurredFrom`, `occurredTo`, and `page`, `size`, `sort`.

## Main flow

1. The seller opens the history of e.g. an order; the frontend calls `GET /api/v1/audit-entries?resourceType=FULFILLMENT_ORDER&resourceId=<orderId>`.
2. The service builds the query: `seller_id = <token seller_id> AND action = ANY(<seller-visible allowlist>)` plus the filters.
3. The service returns a page sorted by `occurredAt` descending (ties by entry ID), each entry with only: `id`, `action`, `resourceType`, `resourceId`, `occurredAt`, `actorRoles`.

```mermaid
sequenceDiagram
    actor S as Seller
    participant G as Gateway
    participant A as activity-service
    S->>G: GET /api/v1/audit-entries?resourceType=FULFILLMENT_ORDER&resourceId=...
    G->>A: forward (JWT)
    A->>A: WHERE seller_id = token AND action IN allowlist AND filters
    A-->>S: 200 page (id, action, resourceType, resourceId, occurredAt, actorRoles)
```

## Alternative flows

- **A1 — `action` filter not on the allowlist:** `200` with an empty page (no error, nothing revealed).
- **A2 — `sort=occurredAt,asc`:** oldest first.
- **A3 — No filters:** all allowlisted entries of the seller, newest first.

## Error flows

- **E1 — Invalid query parameter** (bad date, `size` > 100, sort field other than `occurredAt`): `400` `VALIDATION_FAILED`.
- **E2 — Missing/invalid token:** `401`. Any role other than `SELLER` (including `ADMIN`): `403` (staff use UC-ACTIVITY-003).

## Business rules

- **BR-1:** Sellers see only entries with their own `seller_id`, and only entries whose `action` is on the **seller-visible allowlist**.
- **BR-2:** The allowlist is application configuration (`activity.audit.seller-visible-actions`), changeable without code change (restart required) and applied at query time, so a change also applies to old entries. Initial list:
  - seller: `SELLER_PROFILE_UPDATED`;
  - catalog: `PRODUCT_CREATED`, `PRODUCT_UPDATED`, `PRODUCT_DEACTIVATED`, `PRODUCT_REACTIVATED`, `TRACKING_MODE_RESTORED`;
  - inbound: `INBOUND_SHIPMENT_SUBMITTED`, `INBOUND_SHIPMENT_CANCELLED`, `INBOUND_RECEIPT_RECORDED`, `INSPECTION_COMPLETED`, `PUT_AWAY_RECORDED`;
  - inventory: `STOCK_ADJUSTED`, `QUARANTINE_LOT_CREATED`, `QUARANTINE_DECISION_MADE`, `QUARANTINE_DISPOSED`, `QUARANTINE_RETURNED`, `LOW_STOCK_THRESHOLD_CHANGED`;
  - fulfillment: `FULFILLMENT_ORDER_CREATED`, `FULFILLMENT_ORDER_CANCELLED`, `FULFILLMENT_ORDER_PUT_ON_HOLD`, `RESERVATION_RETRIED`, `ORDER_PICKED`, `ORDER_PACKED`, `ORDER_SHIPPED`, `ORDER_TRACKING_CORRECTED`, `RETURN_TO_SELLER_ORDER_CREATED`;
  - attachment: `ATTACHMENT_UPLOADED`, `ATTACHMENT_DELETED` (audited only for seller uploads; staff uploads use `STAFF_ATTACHMENT_UPLOADED` / `STAFF_ATTACHMENT_DELETED`, which are not on the list, TL-37).
- **BR-3:** The seller view never returns `actorId`, `warehouseId`, `details`, `traceId` or event metadata. Actors appear only as roles; system actors as `SYSTEM`.
- **BR-4:** Internal actions (e.g. `INVENTORY_RESERVED`, `RESERVATION_FAILED`, `RESERVATION_RELEASED`, `STOCK_MOVED` (PO-9), `STAFF_ATTACHMENT_UPLOADED`, `STAFF_ATTACHMENT_DELETED` (TL-37), `TASK_REASSIGNED`, warehouse, location, staff and absence actions, `SELLER_APPLICATION_*`, `SELLER_PROVISIONING_FAILED`, `SELLER_PROVISIONING_RETRIED`) are never shown to sellers.
- **BR-5:** Sort is fixed to `occurredAt` (default descending); paginated (default 20, max 100); exact `totalElements`.
- **BR-6:** `occurredFrom` inclusive, `occurredTo` exclusive.
- **BR-7:** Reading audit entries is not audited.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `resourceType`, `action` | `UPPER_SNAKE_CASE` strings | `400` `VALIDATION_FAILED` |
| `resourceId` | String, max 100 | `400` `VALIDATION_FAILED` |
| `occurredFrom`, `occurredTo` | ISO-8601 instants | `400` `VALIDATION_FAILED` |
| `page`, `size`, `sort` | `size` 1–100; sort only `occurredAt` | `400` `VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `SELLER` only; seller ID from the token (a `sellerId` parameter is ignored).

## Audit and traceability

- Not audited.

## Open decisions

- None.

## Acceptance criteria

- [ ] A seller sees `ORDER_SHIPPED` for their order but never `INVENTORY_RESERVED` for the same order.
- [ ] Entries of another seller never appear.
- [ ] No response field contains `actorId`, `warehouseId`, `details` or `traceId`; a worker's action shows `actorRoles = ["WAREHOUSE_WORKER"]`, a system action `["SYSTEM"]`.
- [ ] Removing an action from the allowlist configuration and restarting hides existing entries with that action.
- [ ] `action=TASK_REASSIGNED` returns an empty page with `200`.
- [ ] An Admin or manager calling this endpoint gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
