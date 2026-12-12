# View stock adjustments (staff view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-010` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Warehouse Manager, Admin |
| Goal | Managers and admins review stock adjustments of their warehouses with full detail. |

## Preconditions

- Manager with `warehouse_ids`, or Admin.

## Trigger

`GET /api/v1/stock-adjustments`, `GET /api/v1/stock-adjustments/{adjustmentId}`.

## Main flow

1. **List:** `GET /api/v1/stock-adjustments?warehouseId=&productId=&sellerId=&reason=&createdFrom=&createdTo=&page=&size=` returns adjustments (newest first): `adjustmentId`, `productId`, `sku`, `sellerId`, `warehouseId`, `locationId`, `locationCode`, `quantityDelta`, `reasonCode`, `damageReasonCode`, `quarantineLotId`, `adjustedByUserId`, `adjustedAt`.
2. **Detail:** adds the staff-only `note`, the `sellerNote`, unit barcodes with from/to status, `quarantineLocationId`, attachment IDs (for `DAMAGED`).

```mermaid
sequenceDiagram
    actor M as Manager
    participant INV as inventory-service
    M->>INV: GET /api/v1/stock-adjustments?reason=LOST&createdFrom=...
    INV-->>M: 200 page (scoped)
```

## Alternative flows

- **A1 — Out-of-scope `warehouseId`:** empty page. **A2 — Admin:** unrestricted.

## Error flows

- **E1 — Missing/invalid token:** `401`.
- **E2 — Worker or Seller:** `403 ACCESS_DENIED`.
- **E3 — Adjustment outside scope or unknown:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Invalid query parameter:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Results intersected with the manager's `warehouse_ids`.
- **BR-2:** Adjustments are append-only; there is no update or delete API.
- **BR-3:** Default sort `createdAt,desc`; allowed sort field: `createdAt` (phase-4 decision TL-13).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `reason` | `COUNT_CORRECTION`, `LOST`, `FOUND`, `DAMAGED` | `400 VALIDATION_FAILED` |
| `createdFrom/To` | ISO-8601 instants (from inclusive, to exclusive) | `400 VALIDATION_FAILED` |
| `sort` | `createdAt` with `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Manager (scoped), Admin. Worker and Seller `403`.

## Audit and traceability

- Reads are not audited.

## Open decisions

- None.

## Acceptance criteria

- [ ] A manager sees only adjustments of its warehouses; filters `reason`, `productId`, `createdFrom/To` work as specified.
- [ ] The detail of a `DAMAGED` adjustment shows the damage reason, lot ID, quarantine location and attachment IDs.
- [ ] Workers get `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
