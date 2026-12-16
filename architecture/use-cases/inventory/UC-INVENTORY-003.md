# View stock items and inventory units (staff view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-003` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager, Admin |
| Goal | Staff see stock per product and location and find serialized units with their location, within their warehouses. |

## Preconditions

- Worker/Manager with non-empty `warehouse_ids`, or Admin.

## Trigger

- `GET /api/v1/stock-items`.
- `GET /api/v1/ops/inventory-units`, `GET /api/v1/ops/inventory-units/{unitId}`.

## Main flow

1. **Stock items:** `GET /api/v1/stock-items?warehouseId=&locationId=&productId=&sellerId=&page=&size=` returns per product and location: `stockItemId`, `productId`, `sku`, `sellerId`, `trackingMode`, `warehouseId`, `locationId`, `locationCode`, `onHand`, `reserved`, `available`, `lastMovementAt`. Items with `onHand = 0` and `reserved = 0` are hidden by default.
2. **Units:** `GET /api/v1/ops/inventory-units?barcode=&productId=&status=&warehouseId=&locationId=&sellerId=` returns units with `warehouseId`, `locationId`, `locationCode`, status, barcode, serial, product, seller.
3. **Unit detail:** `GET /api/v1/ops/inventory-units/{unitId}` adds the full history incl. location per entry, cause (including `MOVE` for stock moves, UC-INVENTORY-021) and cause ID, and the acting user for staff actions; plus the current reservation ID and quarantine lot ID if any.

```mermaid
sequenceDiagram
    actor W as Staff
    participant INV as inventory-service
    W->>INV: GET /api/v1/stock-items?locationId=...
    INV-->>W: 200 page (scoped to warehouse_ids)
    W->>INV: GET /api/v1/ops/inventory-units?barcode=IU...
    INV-->>W: 200 page (with location)
```

## Alternative flows

- **A1 — `warehouseId` filter outside scope:** empty page, `200`.
- **A2 — Admin:** unrestricted.
- **A3 — SERIALIZED products in stock items:** listed with counts per location (kept consistent with units).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `SELLER`:** `403 ACCESS_DENIED`.
- **E3 — Unit outside scope or unknown:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Invalid query parameter:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Worker/Manager results are intersected with `warehouse_ids` from the token; missing/empty claim = no access. Admin unrestricted.
- **BR-2:** Stock items exist for both tracking modes. For SERIALIZED products a stock item's `onHand` counts units `AVAILABLE` or `RESERVED` at that location and `reserved` counts units `RESERVED`.
- **BR-3:** Quarantined goods are not in stock items (they are in quarantine lots, UC-INVENTORY-005).
- **BR-4:** Picked units have no location (`locationId` empty) until shipped.
- **BR-5:** Both lists are sorted by `createdAt,desc` by default. Allowed sort fields: stock items `createdAt`, `lastMovementAt`, `sku`; units `createdAt`, `updatedAt`, `barcode` (phase-4 decision TL-13).
- **BR-6:** The `barcode` filter is an exact, case-sensitive match after trimming (TL-14).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| ID filters | UUID | `400 VALIDATION_FAILED` |
| `status` | Unit status value | `400 VALIDATION_FAILED` |
| `size` | 1..100 | `400 VALIDATION_FAILED` |
| `sort` | Fields of BR-5 with `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Worker, Manager (scoped), Admin. Seller `403`.

## Audit and traceability

- Reads are not audited.

## Open decisions

- **OD-1:** The query parameter to include empty stock items (hidden by default per the data model) is not named. Recommendation: `includeEmpty=true`.

## Acceptance criteria

- [ ] A worker with `warehouse_ids = [A]` sees only stock items and units in warehouse A; `warehouseId=B` yields an empty page.
- [ ] Stock items with zero on-hand and zero reserved are hidden by default.
- [ ] For a SERIALIZED product, the stock item's `onHand` equals the number of `AVAILABLE` + `RESERVED` units at that location.
- [ ] A unit in another warehouse returns `404` to a scoped manager.
- [ ] Sellers get `403` on all three endpoints.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
