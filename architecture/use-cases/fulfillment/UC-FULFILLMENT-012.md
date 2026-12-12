# Ship an order with carrier and tracking number

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-012` |
| Service(s) | `fulfillment-service`, `frontend` (ops "orders to ship" list) |
| Actors | Warehouse Worker, Warehouse Manager |
| Goal | The parcel is handed to the carrier; the order becomes `SHIPPED` with the manually entered carrier and tracking number, which the seller then sees. |

## Preconditions

- The order is `PACKED` and its warehouse is in the caller's `warehouse_ids`.

## Trigger

`POST /api/v1/ops/fulfillment-orders/{orderId}/ship` with a required `Idempotency-Key`. Body: `version`, `carrier`, `trackingNumber`.

## Main flow

1. The worker opens the list of `PACKED` orders of their warehouse (UC-FULFILLMENT-009), enters carrier and tracking number and confirms.
2. The service handles the idempotency key, loads the order within scope, checks status `PACKED` and `version`, validates the body.
3. In one transaction:
   - `carrier`, `tracking_number`, `shipped_at`, `shipped_by`, `status = SHIPPED`, `version + 1`;
   - outbox: `fulfillment.FulfillmentOrderShipped.v1` and audit `ORDER_SHIPPED`;
   - idempotency record completed.
4. The service returns `200` with the staff-view order.
5. inventory-service sets units `SHIPPED` (standard) or `RETURNED_TO_SELLER` and marks the quarantine lot `RETURNED` (return-to-seller). activity-service notifies the seller with carrier and tracking number (UC-ACTIVITY-004).

```mermaid
sequenceDiagram
    actor W as Worker
    participant F as fulfillment-service
    participant K as Kafka
    participant I as inventory-service
    participant A as activity-service
    W->>F: POST /ops/fulfillment-orders/{id}/ship [Idempotency-Key] {version, carrier, trackingNumber}
    F->>F: scope, status PACKED, version, validation
    F->>F: tx: SHIPPED, outbox (Shipped, audit)
    F-->>W: 200 order
    F--)K: FulfillmentOrderShipped
    K--)I: units SHIPPED / lot RETURNED
    K--)A: notify seller (carrier, tracking)
```

## Alternative flows

- **A1 — Replay with the same key and body:** stored response; no second event.
- **A2 — Return-to-seller order:** same flow; the seller is notified with the tracking number of the return parcel.

## Error flows

- **E1 — `trackingNumber` missing or blank:** `422` `TRACKING_NUMBER_REQUIRED`.
- **E2 — `carrier` missing or blank, or a field longer than 100:** `422` `VALIDATION_FAILED`.
- **E3 — Status not `PACKED`:** `409` `INVALID_STATE_TRANSITION`.
- **E4 — `version` mismatch:** `409` `CONCURRENT_MODIFICATION`.
- **E5 — Missing `Idempotency-Key`:** `400` `VALIDATION_FAILED` (TL-1); reuse with other body `422 IDEMPOTENCY_KEY_REUSED`; in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS` (TL-2).
- **E6 — Order outside scope:** `404` `RESOURCE_NOT_FOUND`.
- **E7 — Missing/invalid token:** `401`. `SELLER`, `ADMIN`: `403`.

## Business rules

- **BR-1:** Shipping is its own step after packing and has **no task type**.
- **BR-2:** Carrier and tracking number are entered manually as free text; there is no carrier integration or label purchase in v1.
- **BR-3:** One carrier + one tracking number per order.
- **BR-4:** `SHIPPED` is final for the status. A wrongly entered carrier or tracking number can be corrected afterwards only by a Manager of the order's warehouse or an Admin (UC-FULFILLMENT-014, PO-3); workers cannot change them after shipping.
- **BR-5:** `Idempotency-Key` is required.
- **BR-6:** Tracking numbers are not searchable in v1.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `Idempotency-Key` | Required | `400` `VALIDATION_FAILED` |
| `version` | Required, equals current | `422` `VALIDATION_FAILED` / `409` `CONCURRENT_MODIFICATION` |
| `carrier` | Required, not blank, max 100 | `422` `VALIDATION_FAILED` |
| `trackingNumber` | Required, not blank | `422` `TRACKING_NUMBER_REQUIRED` |
| `trackingNumber` | Max 100 | `422` `VALIDATION_FAILED` |
| Status | `PACKED` | `409` `INVALID_STATE_TRANSITION` |

## Data created or changed

- `fulfillment_order`: `carrier`, `tracking_number`, `shipped_at`, `shipped_by`, `status`, `updated_*`, `version`.
- `outbox_event`, `idempotency_record`.

## Events published / consumed

- Published: `fulfillment.FulfillmentOrderShipped.v1`: common fields, `carrier`, `trackingNumber`, `unitIds[]`, `lines[]` (`productId`, `quantity`), `shippedByUserId`, `shippedAt`. Consumers: inventory-service, activity-service.
- Published: `audit.AuditRecorded.v1` (`ORDER_SHIPPED`).

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` within scope. Others `403`.

## Audit and traceability

- Audit action `ORDER_SHIPPED`: actor = caller, `sellerId`, `warehouseId`, resource `FULFILLMENT_ORDER` / `orderId`, `details`: `orderNumber`, `carrier`, `trackingNumber`. Seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-5 (`TRACKING_NUMBER_REQUIRED` is a business-rule violation → `422`) and PO-3 (correction after `SHIPPED` via UC-FULFILLMENT-014).

## Acceptance criteria

- [ ] Shipping a `PACKED` order with carrier and tracking number returns `200`, status `SHIPPED`, and writes `FulfillmentOrderShipped` (with unit IDs and lines) and an `ORDER_SHIPPED` audit event.
- [ ] The seller view of the order then shows `carrier` and `trackingNumber`.
- [ ] A blank tracking number returns `422 TRACKING_NUMBER_REQUIRED`; a missing carrier returns `422 VALIDATION_FAILED`.
- [ ] Shipping a `PICKED` order returns `409 INVALID_STATE_TRANSITION`.
- [ ] A repeat with the same `Idempotency-Key` returns the same response and writes no second event.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
