# Retry the reservation of an on-hold order

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-004` |
| Service(s) | `fulfillment-service`, `inventory-service` (synchronous pre-check, asynchronous reservation), `frontend` (seller order detail "Try again") |
| Actors | Seller, Admin |
| Goal | An order that went `ON_HOLD` because the reservation lost a race is sent to inventory-service again once stock is available. |

## Preconditions

- The order exists, has status `ON_HOLD` (therefore type `STANDARD`, no warehouse yet).
- Caller is the owning `SELLER` or an `ADMIN`.

## Trigger

`POST /api/v1/fulfillment-orders/{orderId}/retry-reservation` with body `{ "version": <int> }`. `Idempotency-Key` is accepted but not required.

## Main flow

1. The caller clicks "Try again" on an `ON_HOLD` order.
2. The service loads the order (seller: own `seller_id`; Admin: any) and checks status `ON_HOLD` and `version`.
3. The service re-validates the lines against `product_summary`: every product is still active.
4. The service calls inventory-service `POST /internal/v1/availability-checks` with the order's seller ID (always sent explicitly; required for an Admin caller, TL-32), recipient country and lines (caller's token forwarded).
5. inventory-service answers `fulfillable = true`.
6. In one transaction the service:
   - sets `status = AWAITING_RESERVATION`;
   - increments `reservation_attempts`;
   - clears `hold_reason`, `hold_shortages`, `held_at`;
   - writes `fulfillment.FulfillmentOrderReservationRetried.v1` and audit `RESERVATION_RETRIED` to the outbox;
   - increments `version`.
7. The service returns `200` with the updated seller-view order.
8. inventory-service consumes the event and publishes `InventoryReserved` or `InventoryReservationFailed` (UC-FULFILLMENT-005/006).

```mermaid
sequenceDiagram
    actor U as Seller / Admin
    participant F as fulfillment-service
    participant I as inventory-service
    participant K as Kafka
    U->>F: POST /fulfillment-orders/{id}/retry-reservation {version}
    F->>F: status ON_HOLD? version? products active?
    F->>I: POST /internal/v1/availability-checks
    alt fulfillable
        I-->>F: fulfillable = true
        F->>F: tx: AWAITING_RESERVATION, attempts+1, clear hold, outbox
        F-->>U: 200 order
        F--)K: FulfillmentOrderReservationRetried
        K--)I: reserve again
    else not fulfillable
        I-->>F: fulfillable = false + shortages
        F-->>U: 422 INSUFFICIENT_STOCK (order stays ON_HOLD)
    end
```

## Alternative flows

- **A1 — Admin retries on behalf of the seller:** same flow; the event's `retriedByUserId` and the audit actor are the Admin.
- **A2 — Replay with the same `Idempotency-Key`:** the stored `200` response is returned; no second attempt.

## Error flows

- **E1 — Order is not `ON_HOLD`** (any other status, including all return-to-seller orders): `409` `ORDER_NOT_ON_HOLD`.
- **E2 — Pre-check says not fulfillable:** `422` `INSUFFICIENT_STOCK` with `errors` built from the pre-check's `shortages[]` as in UC-FULFILLMENT-001 E10 (product-level only, TL-32); the order stays `ON_HOLD` with its previous hold data; no event.
- **E3 — A product became inactive:** `422` `PRODUCT_INACTIVE` (`errors[].field = "lines[i].productId"`); order unchanged; inventory not called.
- **E4 — inventory-service unavailable:** `503` `SERVICE_UNAVAILABLE`; order unchanged.
- **E5 — `version` mismatch:** `409` `CONCURRENT_MODIFICATION`.
- **E6 — `version` missing:** `422` `VALIDATION_FAILED`.
- **E7 — Order of another seller:** `404` `RESOURCE_NOT_FOUND`.
- **E8 — Missing/invalid token:** `401`. `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`: `403` (a manager cannot retry: an on-hold order has no warehouse).

## Business rules

- **BR-1:** Retry is allowed only from `ON_HOLD`; it moves the order back to `AWAITING_RESERVATION`.
- **BR-2:** There is **no automatic retry** in v1; only the seller or an Admin triggers it.
- **BR-3:** The pre-check is repeated; if it fails, the order stays `ON_HOLD` and nothing is published.
- **BR-4:** Lines are not changed by a retry; the same lines are reserved again.
- **BR-5:** `reservation_attempts` starts at 1 and increases by 1 per successful retry; it is sent as `attempt` in the event.
- **BR-6:** The seller view never shows warehouse data, also not in the shortage detail.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required integer, equal to current | `422` `VALIDATION_FAILED` / `409` `CONCURRENT_MODIFICATION` |
| Status | `ON_HOLD` | `409` `ORDER_NOT_ON_HOLD` |
| Lines | All products active in `product_summary` | `422` `PRODUCT_INACTIVE` |
| Pre-check | `fulfillable = true` | `422` `INSUFFICIENT_STOCK` |

## Data created or changed

- `fulfillment_order`: `status`, `reservation_attempts + 1`, hold columns cleared, `updated_at`, `updated_by`, `version + 1`.
- `outbox_event`: `FulfillmentOrderReservationRetried`, audit event.
- `idempotency_record` if a key was sent.

## Events published / consumed

- Published: `fulfillment.FulfillmentOrderReservationRetried.v1`: same fields as `FulfillmentOrderCreated` (common fields, `externalOrderReference`, `salesChannel`, `lines[]`, `recipientCountry`, `createdAt`) plus `attempt`, `retriedByUserId`, `retriedAt`. Consumer: inventory-service.
- Published: `audit.AuditRecorded.v1` (`RESERVATION_RETRIED`).

## Authorization

- `SELLER` (own orders), `ADMIN` (all). Others `403`.

## Audit and traceability

- Audit action `RESERVATION_RETRIED`: actor = caller, `sellerId`, no `warehouseId`, resource `FULFILLMENT_ORDER` / `orderId`, `details`: `orderNumber`, `attempt`. Seller-visible.

## Open decisions

- None.

## Acceptance criteria

- [ ] Retrying an own `ON_HOLD` order with stock available returns `200`, status `AWAITING_RESERVATION`, hold fields absent, and `FulfillmentOrderReservationRetried` with `attempt = 2` in the outbox.
- [ ] Retrying when the pre-check fails returns `422 INSUFFICIENT_STOCK`; the order is still `ON_HOLD` with unchanged `version` and no event is written.
- [ ] Retrying a `READY_FOR_PICKING` or `RETURN_TO_SELLER` order returns `409 ORDER_NOT_ON_HOLD`.
- [ ] Retrying with a now inactive product returns `422 PRODUCT_INACTIVE` without calling inventory-service.
- [ ] An Admin can retry any seller's on-hold order; a manager gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
