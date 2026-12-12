# View inbound shipments (staff view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-007` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager, Admin |
| Goal | Staff find shipments expected or in progress in their warehouses and see the full detail (warehouse, quarantine location, put-away history) needed to receive, inspect and put away. |

## Preconditions

- The caller has role `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` with a non-empty `warehouse_ids` claim, or `ADMIN`.

## Trigger

- `GET /api/v1/ops/inbound-shipments` (list).
- `GET /api/v1/ops/inbound-shipments/{shipmentId}` (detail).

## Main flow

1. **List:** `GET /api/v1/ops/inbound-shipments?status=&warehouseId=&sellerId=&q=&expectedArrivalFrom=&expectedArrivalTo=&page=&size=&sort=`.
2. inbound-service intersects the result with the caller's `warehouse_ids` (Admin: no restriction) and applies the filters. Each item: `id`, `shipmentNumber`, `sellerId`, `warehouseId` (+ code), `status`, `expectedArrivalDate`, line count, total expected quantity, `hasDiscrepancy`, `version`.
3. **Detail:** returns everything of the seller view (UC-INBOUND-006) plus `warehouseId`, warehouse code/name, `quarantineLocationId` and its current code, received/inspected/completed/cancelled actor user IDs, put-away history (per put away: `putAwayId`, recorded by, recorded at, items with line, location ID + current code, quantity, unit barcodes), remaining quantity to put away per line, and per unit whether it is placed and where.

```mermaid
sequenceDiagram
    actor W as Worker/Manager/Admin
    participant IN as inbound-service
    W->>IN: GET /api/v1/ops/inbound-shipments?status=SUBMITTED&expectedArrivalTo=...
    IN-->>W: 200 page (only warehouses in warehouse_ids)
    W->>IN: GET /api/v1/ops/inbound-shipments/{id}
    IN-->>W: 200 detail (warehouse, quarantine location, put-away history)
```

## Alternative flows

- **A1 — `warehouseId` filter outside the caller's scope:** `200` with an empty page (nothing revealed).
- **A2 — Admin:** unrestricted; may filter by any `warehouseId` / `sellerId`.
- **A3 — Draft shipments:** `DRAFT` shipments are never shown to staff (PO-8): the list contains only `SUBMITTED` and later statuses (`status=DRAFT` returns an empty page with `200`), and the detail of a draft returns `404 RESOURCE_NOT_FOUND`.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `SELLER`:** `403 ACCESS_DENIED`.
- **E3 — Detail of a shipment outside the caller's warehouses, a `DRAFT` shipment, unknown ID, or empty `warehouse_ids` claim:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Invalid query parameter:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Worker and Manager see only shipments whose `warehouseId` is in the token's `warehouse_ids`; a missing or empty claim means no access (empty list, `404` on detail). `ADMIN` is unrestricted and wins over other roles.
- **BR-2:** Location codes are joined from the location read model at read time (current code).
- **BR-3:** Default sort `expectedArrivalDate,asc`; allowed sort fields `createdAt`, `expectedArrivalDate`, `shipmentNumber` (TL-13); `expectedArrivalFrom` inclusive, `expectedArrivalTo` exclusive; `status` repeatable.
- **BR-4:** Task assignment does not restrict what a worker may view here; only the warehouse boundary is enforced.
- **BR-5:** Staff (including Admin) never see `DRAFT` shipments; they appear only from `SUBMITTED` on (PO-8).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status` | Valid shipment status values | `400 VALIDATION_FAILED` |
| `warehouseId`, `sellerId` | UUID | `400 VALIDATION_FAILED` |
| `expectedArrivalFrom/To` | ISO-8601 dates | `400 VALIDATION_FAILED` |
| `size` | 1..100 | `400 VALIDATION_FAILED` |
| `sort` | `createdAt`, `expectedArrivalDate`, `shipmentNumber` with `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Worker, Manager: scoped by `warehouse_ids`. Admin: unrestricted. Seller: `403`.

## Audit and traceability

- Reads are not audited.

## Open decisions

- Resolved: see phase-4-decisions.md PO-8 (former OD-1, staff never see drafts) and TL-13 (former OD-2, default sort `expectedArrivalDate asc`, sort fields as in BR-3).

## Acceptance criteria

- [ ] A worker with `warehouse_ids = [A]` sees only shipments of warehouse A; `warehouseId=B` returns an empty page with `200`.
- [ ] A worker with an empty `warehouse_ids` claim gets an empty list and `404` on any detail.
- [ ] Admin sees shipments of all warehouses.
- [ ] The detail contains `warehouseId`, the quarantine location (if any) and the put-away history with location codes and unit barcodes.
- [ ] A seller calling the ops endpoints gets `403`.
- [ ] A `DRAFT` shipment in the caller's warehouse is not in the list (also with `status=DRAFT`) and its detail returns `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
