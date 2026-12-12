# Check availability for a fulfillment order (internal pre-check)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-011` |
| Service(s) | `inventory-service` (provider); caller fulfillment-service |
| Actors | system (fulfillment-service, acting with the forwarded user token) |
| Goal | Before creating (or retrying) a fulfillment order, fulfillment-service learns synchronously and without side effects whether **one single warehouse** can currently ship all lines, and if not, which products are short, without any warehouse data. |

## Preconditions

- The call comes from fulfillment-service on `/internal/v1/availability-checks` (not routed by the gateway) with the user's forwarded token (seller creating an order, or seller/Admin retrying one).

## Trigger

`POST /internal/v1/availability-checks` with `{ sellerId, lines: [{ productId, quantity }] }`.

## Main flow

1. inventory-service validates the token and the body. For a `SELLER` token, the seller ID is the token's `seller_id` (a differing `sellerId` in the body is rejected).
2. Without taking locks, it computes per warehouse and product the sum of `available` over stock items in **active `STORAGE` locations of active warehouses** for the seller's products.
3. A warehouse is a candidate if it covers every line's quantity.
4. It returns `200 OK` with `{ fulfillable: true|false, shortfalls: [{ productId, requestedQuantity, totalAvailable }] }`; `shortfalls` lists products whose requested quantity exceeds the seller's total available stock (all warehouses). No warehouse ID or per-warehouse numbers are returned.
5. fulfillment-service refuses the order with `422 INSUFFICIENT_STOCK` if `fulfillable = false` (its own use case).

```mermaid
sequenceDiagram
    participant FUL as fulfillment-service
    participant INV as inventory-service
    participant DB as inventory DB
    FUL->>INV: POST /internal/v1/availability-checks {sellerId, lines} (user token)
    INV->>DB: per-warehouse available (active STORAGE, active warehouses), no locks
    INV-->>FUL: 200 {fulfillable, shortfalls[] (product-level only)}
```

## Alternative flows

- **A1 — Enough in total but not in one warehouse:** `fulfillable = false`; `shortfalls` may be empty because no product is short in total; the caller shows the generic message "cannot be shipped together" without naming warehouses.
- **A2 — Product with no stock at all:** treated as available 0.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Caller role not allowed (neither `SELLER` nor `ADMIN` on the forwarded token):** `403 ACCESS_DENIED`.
- **E3 — `sellerId` differs from a seller token's `seller_id`:** `422 VALIDATION_FAILED`.
- **E4 — Empty lines, more than 100 lines, quantity outside 1–100 000, duplicate product:** `422 VALIDATION_FAILED`; malformed JSON or wrong types: `400 MALFORMED_REQUEST`.
- **E5 — `sellerId` missing for an `ADMIN` token:** `422 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Read-only: no locks, no reservation, no events, no audit.
- **BR-2:** Only stock in active `STORAGE` locations of active warehouses counts; quarantined goods never count.
- **BR-3:** The whole order must be shippable from one warehouse (no split shipments).
- **BR-4:** The answer never reveals which warehouse holds what (ADR-0017 C).
- **BR-5:** The check is a hint: the real reservation (UC-INVENTORY-014) can still fail because of concurrent orders.
- **BR-6:** This endpoint never calls another service (keeps the one-hop rule).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `lines` | Non-empty, max 100; unique `productId` | `422 VALIDATION_FAILED` |
| `lines[i].quantity` | Integer 1–100 000 | `422 VALIDATION_FAILED` |
| `sellerId` | UUID; required for `ADMIN` tokens; equals token `seller_id` for seller tokens | `422 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Internal endpoint, called only by fulfillment-service with the forwarded user token: `SELLER` (body `sellerId` must equal the token's `seller_id`) or `ADMIN` (Admin-initiated retry; body `sellerId` required). Other roles, including `SERVICE`, get `403` (phase-4 decision TL-4).

## Audit and traceability

- Not audited; logs carry the trace ID of the user's request.

## Open decisions

- Resolved: see phase-4-decisions.md TL-4 (OD-1: forwarded `SELLER` or `ADMIN` token, `sellerId` in the body) and TL-12 (max 100 lines, quantity 1–100 000).
- **OD-2:** Exact content of `shortfalls` when the total suffices but no single warehouse can ship (A1) is not specified. Recommendation: add a field `reason` = `INSUFFICIENT_STOCK` or `CANNOT_SHIP_TOGETHER`.
- **OD-3:** Should inactive products be reported here (fulfillment validates them itself)? Recommendation: no.

## Acceptance criteria

- [ ] With 5 available units of product P in warehouse A, a check for 5 returns `fulfillable = true`; for 6 returns `false` with a shortfall `{P, 6, 5}`.
- [ ] With 3 units in A and 3 in B, a check for 5 returns `fulfillable = false` and no warehouse data.
- [ ] Stock in an inactive location, in a non-`STORAGE` location, in an inactive warehouse or in quarantine is not counted.
- [ ] The call takes no locks and writes nothing (no outbox rows).
- [ ] A seller token with a different `sellerId` in the body returns `422`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
