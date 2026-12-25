# View stock totals and correction history (seller view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-001` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Seller, Admin |
| Goal | The seller sees, per product, its stock totals across all warehouses (`onHand`, `available`, `reserved`, `quarantined`), the low-stock state and the manager corrections that changed its totals, without any warehouse or location data. |

## Preconditions

- The caller has role `SELLER` (with `seller_id`) or `ADMIN`.

## Trigger

- `GET /api/v1/stock-summaries` (list).
- `GET /api/v1/stock-summaries/{productId}` (one product).
- `GET /api/v1/stock-summaries/{productId}/adjustments` (correction history of one product).

## Main flow

1. **List:** `GET /api/v1/stock-summaries?productId=&lowStock=&q=&page=&size=&sort=`. inventory-service returns one entry per product of the seller (from the product read model, joined with the product totals and the threshold): `productId`, `sku`, `name`, `trackingMode`, `active`, `onHand`, `available`, `reserved`, `quarantined`, `threshold` and `thresholdVersion` (both only if a threshold is set; the version is the one `PUT /api/v1/low-stock-thresholds/{productId}` expects), `lowStock` (true if the threshold's alert state is `LOW`).
2. **One product:** `GET /api/v1/stock-summaries/{productId}` returns the same fields for one product.
3. **Corrections:** `GET /api/v1/stock-summaries/{productId}/adjustments?page=&size=` returns the product's stock adjustments as changes to the product total: `adjustmentId`, `quantityDelta`, `reasonCode` (`COUNT_CORRECTION`, `LOST`, `FOUND`, `DAMAGED`), `damageReasonCode` (for `DAMAGED`), `adjustedAt`; newest first.

```mermaid
sequenceDiagram
    actor S as Seller
    participant INV as inventory-service
    S->>INV: GET /api/v1/stock-summaries?lowStock=true
    INV-->>S: 200 page of per-product totals (no warehouse data)
    S->>INV: GET /api/v1/stock-summaries/{productId}/adjustments
    INV-->>S: 200 page of corrections (delta, reason, time)
```

## Alternative flows

- **A1 — Product without stock:** totals are all `0` (a product known from the catalog read model is listed even if no stock was ever received).
- **A2 — Admin:** may pass `sellerId`; without it, products of all sellers are listed.
- **A3 — `q`:** free-text search on SKU and name (trigram).
- **A4 — Inactive product:** listed like any other product, with `active = false` (it may still hold stock).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `WAREHOUSE_WORKER` / `WAREHOUSE_MANAGER`:** `403 ACCESS_DENIED` (staff use UC-INVENTORY-003).
- **E3 — Product unknown or of another seller (single product / adjustments):** `404 RESOURCE_NOT_FOUND`.
- **E4 — Invalid query parameter:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Totals are aggregated over all warehouses; no per-warehouse breakdown, warehouse ID, location or staff actor is returned (ADR-0017 C).
- **BR-2:** `onHand` = sellable stock: excludes quarantined goods and goods already picked. `reserved` = stock held for active reservations. `available` = `onHand − reserved`. `quarantined` = quantity in quarantine lots not yet disposed or returned.
- **BR-3:** Stock enters only through put away or adjustments; it leaves `onHand` at picking, on `LOST`, `DAMAGED` and negative `COUNT_CORRECTION`.
- **BR-4:** Corrections show delta, reason and time only; the manager's staff-only `note`, location, warehouse and actor are not shown to sellers.
- **BR-5:** Seller callers are always filtered by the token's `seller_id`; `sellerId` in the query is ignored for them.
- **BR-6:** Inactive products are included in the summaries (phase-4 decision TL-20).
- **BR-7:** The summary list is sorted by `createdAt,desc` by default (the time inventory first knew the product, `product_stock.created_at`); allowed sort fields: `createdAt`, `sku`, `name`, `available`. The corrections list is always newest first (TL-13).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `productId` | UUID | `400 VALIDATION_FAILED` |
| `lowStock` | Boolean | `400 VALIDATION_FAILED` |
| `q` | Max 200 characters | `400 VALIDATION_FAILED` |
| `size` | 1..100 | `400 VALIDATION_FAILED` |
| `sort` | `createdAt`, `sku`, `name`, `available` with `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `SELLER`: own products. `ADMIN`: all, `sellerId` filter. Worker/Manager: `403`.

## Audit and traceability

- Reads are not audited.

## Open decisions

- None. (Resolved: see phase-4-decisions.md TL-20 for inactive products, TL-13 for sorting.)

## Acceptance criteria

- [ ] After a put away of 10 units and a reservation of 3, the summary shows `onHand = 10`, `reserved = 3`, `available = 7`.
- [ ] Quarantined units appear only in `quarantined`, never in `onHand` or `available`.
- [ ] With stock in two warehouses, the seller sees one entry per product with summed values and no warehouse field.
- [ ] `lowStock=true` returns only products whose threshold state is `LOW`.
- [ ] An inactive product with stock is listed with `active = false`.
- [ ] Without `sort` the list is ordered by `createdAt` descending; an unsupported sort field returns `400 VALIDATION_FAILED`.
- [ ] The corrections endpoint returns delta, reason and time, and no note, location, warehouse or actor.
- [ ] A seller requesting another seller's product gets `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
