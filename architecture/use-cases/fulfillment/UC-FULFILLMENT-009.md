# View fulfillment orders of my warehouses (staff view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-009` |
| Service(s) | `fulfillment-service`, `frontend` (ops order lists: to pick, to pack, to ship; ops order detail) |
| Actors | Warehouse Worker, Warehouse Manager, Admin |
| Goal | Staff find the orders they have to work on in their warehouses and see everything needed to pick, pack and ship: pick list with location codes and unit barcodes, recipient, parcel. |

## Preconditions

- Caller has role `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` with a non-empty `warehouse_ids` claim, or `ADMIN`.

## Trigger

- `GET /api/v1/ops/fulfillment-orders` (list) or `GET /api/v1/ops/fulfillment-orders/{orderId}` (detail).

## Main flow

1. The worker opens e.g. "Orders to ship". The frontend calls `GET /api/v1/ops/fulfillment-orders?status=PACKED`.
2. Filters: `status` (repeatable), `type`, `warehouseId`, `sellerId`, `q`, plus `page`, `size`, `sort`.
3. For workers and managers the service always adds `warehouse_id = ANY(<token warehouse_ids>)`; a `warehouseId` filter is intersected with it.
4. The service returns a page of summaries: `id`, `orderNumber`, `type`, `status`, `sellerId`, `warehouseId`, `externalOrderReference`, line count, total quantity, recipient `country`, `createdAt`, `readyForPickingAt`, `updatedAt`, `version`.
5. The worker opens an order: `GET /api/v1/ops/fulfillment-orders/{orderId}`. The service returns the staff-view detail:
   - all seller-view fields (UC-FULFILLMENT-002) including the full recipient;
   - `warehouseId`, `reservationId`, `quarantineLotId` (return orders);
   - `pickList[]`: `allocationId`, `productId`, `sku`, `locationId`, `locationCode`, `quantity`, `units[]` (`unitId`, `barcode`, `manufacturerSerial`);
   - parcel: `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `attachmentIds[]` (in position order);
   - step actors: `pickingTaskId`, `pickingStartedBy`, `pickedBy`, `packedBy`, `shippedBy`, `cancelledBy` (user IDs) with timestamps; `carrier`, `trackingNumber`.

```mermaid
sequenceDiagram
    actor W as Worker
    participant G as Gateway
    participant F as fulfillment-service
    W->>G: GET /api/v1/ops/fulfillment-orders?status=READY_FOR_PICKING
    G->>F: forward (JWT with warehouse_ids)
    F->>F: WHERE warehouse_id = ANY(warehouse_ids) AND filters
    F-->>W: 200 page
    W->>G: GET /api/v1/ops/fulfillment-orders/{id}
    G->>F: forward
    F-->>W: 200 detail with pick list, locations, barcodes
```

## Alternative flows

- **A1 — Admin:** no warehouse restriction. Orders without a warehouse (`AWAITING_RESERVATION`, `ON_HOLD`, and orders cancelled before reservation) are included **for Admins only**.
- **A2 — `warehouseId` filter outside the caller's scope:** `200` with an empty page (no error).
- **A3 — Empty or missing `warehouse_ids` claim (worker/manager):** `200` with an empty page; detail requests return `404`.
- **A4 — Search `q`:** exact order number (case-insensitive) or exact external reference.

## Error flows

- **E1 — Order in a warehouse outside the caller's scope, or without a warehouse (non-Admin):** `404` `RESOURCE_NOT_FOUND`.
- **E2 — Invalid query parameter:** `400` `VALIDATION_FAILED`.
- **E3 — Missing/invalid token:** `401`. `SELLER`: `403` `ACCESS_DENIED`.

## Business rules

- **BR-1:** Staff see only orders whose warehouse is in their `warehouse_ids` (taken only from the token, never from query/path/body). `ADMIN` is unrestricted; `ADMIN` wins if a user holds several roles.
- **BR-2:** Workers see all orders of their warehouses, not only those of tasks assigned to them (assignment is not a lock).
- **BR-3:** Shipping has no task; staff work from the list of `PACKED` orders of their warehouse.
- **BR-4:** Recipient personal data is returned to in-scope staff (they need it for the label) but never logged. The list returns only the recipient country.
- **BR-5:** Paginated (default size 20, max 100), default sort `createdAt,desc`.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status`, `type` | Enum values | `400` `VALIDATION_FAILED` |
| `warehouseId`, `sellerId` | UUID | `400` `VALIDATION_FAILED` |
| `page`, `size`, `sort` | As in api-conventions section 6; sort field `createdAt` | `400` `VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`: scoped by `warehouse_ids`.
- `ADMIN`: all orders.
- `SELLER`: `403`.

## Audit and traceability

- Reads are not audited.

## Open decisions

- The list summary fields are not fixed in the design documents; the set above is a proposal.
- Resolved: see phase-4-decisions.md TL-13 (allowed sort field `createdAt`, default `createdAt,desc`).
- The detail shows staff user IDs only; showing staff names would need a call or read model of warehouse-service staff (not designed). Frontend may resolve names via warehouse-service if needed.

## Acceptance criteria

- [ ] A worker with `warehouse_ids = [A]` sees orders of warehouse A only; an order of warehouse B returns `404` on detail.
- [ ] `warehouseId=B` for that worker returns an empty page with `200`.
- [ ] A worker with an empty claim gets an empty list.
- [ ] An `ON_HOLD` order appears in the ops list for an Admin but not for a manager.
- [ ] The detail contains the pick list with location codes and barcodes, the recipient and, after packing, the parcel data and attachment IDs.
- [ ] `status=PACKED` returns exactly the orders ready to ship within scope.
- [ ] A seller calling any `/ops` endpoint gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
