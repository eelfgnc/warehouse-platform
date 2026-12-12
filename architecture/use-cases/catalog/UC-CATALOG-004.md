# Deactivate or reactivate a product

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-CATALOG-004` |
| Service(s) | `catalog-service`, `frontend` |
| Actors | Seller (own products), Admin |
| Goal | A product is taken out of use (no new inbound shipments or orders) or put back into use, without touching existing stock. |

## Preconditions

- Caller has `SELLER` (own product) or `ADMIN`.
- Deactivate: product is active. Reactivate: product is inactive.

## Trigger

`POST /api/v1/products/{productId}/deactivate` or `POST /api/v1/products/{productId}/reactivate` (optional `Idempotency-Key`; optional body `{ "version": <n> }`).

## Main flow

Deactivate:

1. catalog-service validates token and role and loads the product (seller: only own, else `404`).
2. If already inactive → E2.
3. In one transaction: `active = false`, `deactivated_at = now`, `deactivated_by = sub`, `updated_by = sub`, `version + 1`; write `catalog.ProductDeactivated.v1` and audit `PRODUCT_DEACTIVATED`.
4. Return `200` with the product.

Reactivate:

1. Same checks; if already active → E2.
2. In one transaction: `active = true`, clear `deactivated_at`/`deactivated_by`, `version + 1`; write `catalog.ProductReactivated.v1` and audit `PRODUCT_REACTIVATED`.
3. Return `200`.

```mermaid
sequenceDiagram
    actor U as Seller or Admin
    participant C as catalog-service
    participant K as Kafka
    U->>C: POST /api/v1/products/{id}/deactivate
    C->>C: own product? active?
    C->>C: active=false; outbox ProductDeactivated + audit
    C-->>U: 200 product (active=false)
    C--)K: ProductDeactivated -> inbound, inventory, fulfillment read models
```

## Alternative flows

- **A1 — Idempotent replay** with the same key: stored `200`.

## Error flows

- **E1 — Not found / another seller's (seller caller):** `404 RESOURCE_NOT_FOUND`.
- **E2 — Wrong state** (deactivate inactive, reactivate active): `409 INVALID_STATE_TRANSITION`.
- **E3 — Idempotency:** `422 IDEMPOTENCY_KEY_REUSED` / `409 IDEMPOTENCY_KEY_IN_PROGRESS` in progress.
- **E5 — `version` sent and different from the current value:** `409 CONCURRENT_MODIFICATION`.
- **E4 — Worker or Manager:** `403`; no token `401`.

## Business rules

- **BR-1:** Deactivation blocks **new** inbound shipments and **new** fulfillment orders for the product. inbound-service and fulfillment-service enforce this from their product read models (their modules).
- **BR-2:** Existing stock, reservations, open shipments and open orders are not affected by catalog.
- **BR-3:** Inactive products remain fully editable (UC-CATALOG-003) and visible in lists.
- **BR-4:** There is no "delete product".
- **BR-5:** `version` is optional on these actions (the state check guards them); if it is sent and does not match, the request fails with `409 CONCURRENT_MODIFICATION` (TL-6).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Current state | Deactivate requires `active = true`; reactivate requires `active = false` | `409 INVALID_STATE_TRANSITION` |
| `version` | Optional integer; equals the current value if sent | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `productId` | UUID | `400 VALIDATION_FAILED` |

## Data created or changed

- `product`: `active`, `deactivated_at`, `deactivated_by`, `updated_*`, `version`. `outbox_event`. `idempotency_record`.

## Events published / consumed

- Published: `catalog.ProductDeactivated.v1` (`ProductSnapshot` with `active=false`, `occurredAt`) / `catalog.ProductReactivated.v1` (`active=true`). Consumers: inbound, inventory, fulfillment.

## Authorization

- `SELLER` (own products) and `ADMIN` (any product). Workers and Managers `403`.

## Audit and traceability

- `PRODUCT_DEACTIVATED` / `PRODUCT_REACTIVATED`: actor = seller or Admin, `sellerId` = product's seller, `resourceType = PRODUCT`. Seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-6 (optional `version`; a mismatch returns `409 CONCURRENT_MODIFICATION`).

## Acceptance criteria

- [ ] Deactivating an active own product returns `200` with `active = false`; `ProductDeactivated` and audit are written atomically.
- [ ] Deactivating an inactive product returns `409 INVALID_STATE_TRANSITION`; reactivating an active one likewise.
- [ ] Reactivation clears `deactivatedAt`.
- [ ] A request with a stale `version` returns `409 CONCURRENT_MODIFICATION`; a request without `version` is accepted.
- [ ] An Admin can deactivate/reactivate any seller's product; a Manager or Worker gets `403`.
- [ ] A seller acting on another seller's product gets `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
