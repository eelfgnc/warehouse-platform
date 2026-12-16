# Check availability for a fulfillment order (internal pre-check)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-011` |
| Service(s) | `inventory-service` (provider); caller fulfillment-service |
| Actors | system (fulfillment-service, acting with the forwarded user token or its own `SERVICE` token) |
| Goal | Before creating (or retrying) a fulfillment order, fulfillment-service learns synchronously and without side effects whether **one single warehouse** can currently ship all lines, and if not, which products are short, without any warehouse data. |

## Preconditions

- The call comes from fulfillment-service on `/internal/v1/availability-checks` (not routed by the gateway) with the user's forwarded token (seller creating an order, or seller/Admin retrying one) or a client-credentials token with realm role `SERVICE` (TL-32).

## Trigger

`POST /internal/v1/availability-checks` with `{ sellerId, recipientCountry?, lines: [{ productId, quantity }] }`. `recipientCountry` is accepted but does not change the answer (it only influences which warehouse is chosen at reservation, UC-INVENTORY-014).

## Main flow

1. inventory-service validates the token and the body. For a `SELLER` token, the seller ID is the token's `seller_id` (`sellerId` in the body is optional; a differing value is rejected). For an `ADMIN` or `SERVICE` token, `sellerId` is **required** in the body (TL-32); every product of the lines must belong to that seller (product read model).
2. Without taking locks, it computes per warehouse and product the sum of `available` over stock items in **active `STORAGE` locations of active warehouses** for the seller's products.
3. A warehouse is a candidate if it covers every line's quantity.
4. It returns `200 OK` with `{ fulfillable: true|false, shortages: [{ productId, requested, availableTotal, reason }] }`, with exactly the semantics of `InventoryReservationFailed.shortages[]` (TL-32):
   - `availableTotal` = the seller's reservable available stock of the product summed over **all** warehouses (active `STORAGE` locations of active warehouses); no warehouse IDs or per-warehouse numbers;
   - entries: an inactive product → `PRODUCT_INACTIVE`; an active product with `availableTotal < requested` → `INSUFFICIENT_STOCK`; if neither applies to any line but no single warehouse can ship all lines, **every** line's product gets one entry with `NOT_IN_SINGLE_WAREHOUSE`. When a line has `PRODUCT_INACTIVE` or `INSUFFICIENT_STOCK`, products that are only blocked by the single-warehouse rule are not listed;
   - `fulfillable = true` ⇔ `shortages` is empty.
5. fulfillment-service refuses the order with `422 INSUFFICIENT_STOCK` if `fulfillable = false` (its own use case).

```mermaid
sequenceDiagram
    participant FUL as fulfillment-service
    participant INV as inventory-service
    participant DB as inventory DB
    FUL->>INV: POST /internal/v1/availability-checks {sellerId, lines} (user token)
    INV->>DB: per-warehouse available (active STORAGE, active warehouses), no locks
    INV-->>FUL: 200 {fulfillable, shortages[] (product-level only)}
```

## Alternative flows

- **A1 — Enough in total but not in one warehouse:** `fulfillable = false`; every line's product is listed with `reason = NOT_IN_SINGLE_WAREHOUSE`; the caller shows the generic message "cannot be shipped together" without naming warehouses.
- **A2 — Product with no stock at all:** treated as available 0 (`INSUFFICIENT_STOCK`, `availableTotal = 0`).
- **A3 — Inactive product:** listed with `PRODUCT_INACTIVE` (fulfillment-service normally rejects inactive products before calling).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Caller role not allowed (none of `SELLER`, `ADMIN`, `SERVICE`; e.g. `WAREHOUSE_WORKER`):** `403 ACCESS_DENIED`.
- **E3 — `sellerId` differs from a seller token's `seller_id`:** `422 VALIDATION_FAILED`.
- **E4 — Empty lines, more than 100 lines, quantity outside 1–100 000, duplicate product:** `422 VALIDATION_FAILED`; malformed JSON or wrong types: `400 MALFORMED_REQUEST`.
- **E5 — `sellerId` missing for an `ADMIN` or `SERVICE` token:** `422 VALIDATION_FAILED`.
- **E6 — A product unknown to the read model or belonging to another seller:** `422 VALIDATION_FAILED` (`errors[].field = "lines[i].productId"`).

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
| `sellerId` | UUID; required for `ADMIN` and `SERVICE` tokens; optional for seller tokens and then equal to the token's `seller_id` | `422 VALIDATION_FAILED` |
| `lines[i].productId` | Known product of `sellerId` | `422 VALIDATION_FAILED` |
| `recipientCountry` | Optional ISO 3166-1 alpha-2 | `422 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Internal endpoint, called only by fulfillment-service: forwarded `SELLER` token (body `sellerId` optional, equal to the token's `seller_id`), forwarded `ADMIN` token (Admin-initiated retry) or `SERVICE` token, both with body `sellerId` required (TL-4, TL-32). Other roles get `403`.

## Audit and traceability

- Not audited; logs carry the trace ID of the user's request.

## Open decisions

- Resolved: see phase-4-decisions.md TL-4 (OD-1: forwarded `SELLER` or `ADMIN` token, `sellerId` in the body) and TL-12 (max 100 lines, quantity 1–100 000).
- Resolved: see phase-4-decisions.md TL-32 (former OD-2/OD-3: `shortages[]` shape and reasons, including `NOT_IN_SINGLE_WAREHOUSE` and `PRODUCT_INACTIVE`; explicit `sellerId` for `ADMIN`/`SERVICE` callers).

## Acceptance criteria

- [ ] With 5 available units of product P in warehouse A, a check for 5 returns `fulfillable = true` and empty `shortages`; for 6 returns `false` with `{productId: P, requested: 6, availableTotal: 5, reason: INSUFFICIENT_STOCK}`.
- [ ] With 3 units of P in A and 3 in B, a check for 5 returns `fulfillable = false` with `{P, 5, 6, NOT_IN_SINGLE_WAREHOUSE}` and no warehouse data.
- [ ] With P only in A and Q only in B (each enough), a check for P and Q returns one `NOT_IN_SINGLE_WAREHOUSE` entry for each of P and Q.
- [ ] With P short in total and Q only blocked by the single-warehouse rule, only P is listed (`INSUFFICIENT_STOCK`).
- [ ] An inactive product is listed with `PRODUCT_INACTIVE`.
- [ ] A `SERVICE` or `ADMIN` token without `sellerId` returns `422 VALIDATION_FAILED`; with `sellerId` it returns the same answer as the seller's own token.
- [ ] Stock in an inactive location, in a non-`STORAGE` location, in an inactive warehouse or in quarantine is not counted.
- [ ] The call takes no locks and writes nothing (no outbox rows).
- [ ] A seller token with a different `sellerId` in the body returns `422`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
