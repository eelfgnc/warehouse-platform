# List and view products

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-CATALOG-002` |
| Service(s) | `catalog-service`, `frontend` |
| Actors | Seller (own products), Warehouse Worker, Warehouse Manager, Admin |
| Goal | Sellers browse and search their catalog; staff look up products of any seller. |

## Preconditions

- Caller has `SELLER` (with `seller_id`), `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` or `ADMIN`.

## Trigger

`GET /api/v1/products` (list) or `GET /api/v1/products/{productId}` (detail).

## Main flow

1. The SPA sends `GET /api/v1/products` with optional filters:
   - `q`: case-insensitive substring of SKU or name, or exact barcode;
   - `sku`: exact SKU, case-insensitive;
   - `active`: `true`/`false`;
   - `trackingMode` (repeatable, OR);
   - `sellerId`: staff only.
2. For a `SELLER` caller the service always adds `seller_id = token seller_id`; a `sellerId` query parameter is ignored.
3. Sort: `sku`, `name`, `createdAt`, `updatedAt`; default `createdAt,desc`; `id` is always the final tie-breaker.
4. Returns a page of products (all fields: `id`, `sellerId`, `sku`, `name`, `description`, `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `trackingMode`, `trackingModeLocked`, `barcode`, `active`, `createdAt`, `updatedAt`, `version`).
5. Detail: `GET /api/v1/products/{productId}` returns one product.

```mermaid
sequenceDiagram
    actor U as Seller or staff
    participant G as Gateway
    participant C as catalog-service
    U->>G: GET /api/v1/products?q=mug&active=true
    G->>C: forward
    C->>C: seller: add seller_id from token / staff: optional sellerId
    C-->>U: 200 page
    U->>G: GET /api/v1/products/{id}
    G->>C: forward
    C-->>U: 200 product, or 404 if another seller's
```

## Alternative flows

- **A1 — Staff without `sellerId`:** products of all sellers.
- **A2 — Inactive products:** included unless `active=true` is set.
- **A3 — Empty result:** `200` with `content: []`.

## Error flows

- **E1 — Product does not exist, or belongs to another seller (seller caller):** `404 RESOURCE_NOT_FOUND`.
- **E2 — Invalid query parameter** (unknown sort field, bad enum, `size` > 100): `400 VALIDATION_FAILED`.
- **E3 — Role-less user:** `403`; no token `401`.

## Business rules

- **BR-1:** A seller only ever sees own products; foreign IDs return `404` (never `403`).
- **BR-2:** Staff (any warehouse) see products of all sellers; products have no warehouse dimension.
- **BR-3:** One shared schema for sellers and staff; it contains no warehouse data.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `trackingMode` | `QUANTITY` / `SERIALIZED` | `400 VALIDATION_FAILED` |
| `active` | `true` / `false` | `400 VALIDATION_FAILED` |
| `sellerId` | UUID (staff); ignored for sellers | `400 VALIDATION_FAILED` |
| `sort` | `sku`, `name`, `createdAt`, `updatedAt` + `asc`/`desc` | `400 VALIDATION_FAILED` |
| `page`, `size` | api-conventions §6 | `400 VALIDATION_FAILED` |
| `productId` | UUID | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `SELLER`: own products. `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`: all products.

## Audit and traceability

- Not audited.

## Open decisions

- None.

## Acceptance criteria

- [ ] A seller's list contains only own products, even if `sellerId` of another seller is passed.
- [ ] A seller requesting another seller's product ID gets `404`.
- [ ] Staff can list all products and filter by `sellerId`.
- [ ] `q` matches SKU or name substrings case-insensitively and an exact barcode.
- [ ] `sku=abc-1` finds `ABC-1`.
- [ ] Default sort is `createdAt,desc`; all four sort fields work; paging is stable.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
