# View own serialized units (seller view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-002` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Seller, Admin |
| Goal | The seller finds its serialized units by barcode, product or status and sees each unit's status history, without location or warehouse. |

## Preconditions

- The caller has role `SELLER` or `ADMIN`.

## Trigger

- `GET /api/v1/inventory-units` (list).
- `GET /api/v1/inventory-units/{unitId}` (detail with history).

## Main flow

1. **List:** `GET /api/v1/inventory-units?productId=&status=&barcode=&page=&size=` returns the seller's units: `unitId`, `barcode`, `manufacturerSerial`, `productId`, `sku`, `status`, `updatedAt`.
2. **Detail:** `GET /api/v1/inventory-units/{unitId}` returns the same fields plus the status history: per entry `fromStatus`, `toStatus`, `cause` (`PUT_AWAY`, `INSPECTION_REJECTED`, `RESERVED`, `RELEASED`, `PICKED`, `PACKED`, `SHIPPED`, `ADJUSTMENT`, `DISPOSAL`, `RETURN_SHIPPED`), `occurredAt`. Entries with cause `MOVE` (a staff stock move, UC-INVENTORY-021; status unchanged) are omitted: moves are not visible to sellers (PO-9).

```mermaid
sequenceDiagram
    actor S as Seller
    participant INV as inventory-service
    S->>INV: GET /api/v1/inventory-units?barcode=IU0000012345
    INV-->>S: 200 page (status, no location)
    S->>INV: GET /api/v1/inventory-units/{unitId}
    INV-->>S: 200 unit + status history (no location, no actor)
```

## Alternative flows

- **A1 — Admin:** may filter by `sellerId`.
- **A2 — Barcode not found / foreign:** the list is empty (`200`).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Worker/Manager:** `403 ACCESS_DENIED` (staff use UC-INVENTORY-003).
- **E3 — Unit unknown or of another seller:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Invalid query parameter (e.g. unknown status):** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Units exist only for SERIALIZED products. Unit statuses: `AVAILABLE`, `RESERVED`, `PICKED`, `PACKED`, `SHIPPED`, `QUARANTINED`, `DISPOSED`, `RETURNED_TO_SELLER`, `LOST`.
- **BR-2:** The seller view never contains location, warehouse, staff actor, reservation allocation or order location data.
- **BR-3:** The history's cause ID (shipment, order, adjustment, lot) is not shown unless it is a seller-visible business reference (see Open decisions).
- **BR-4:** The list is sorted by `createdAt,desc` by default; allowed sort fields: `createdAt`, `updatedAt`, `barcode` (phase-4 decision TL-13).
- **BR-5:** The `barcode` filter is an exact, case-sensitive match after trimming (TL-14).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status` | One of the unit statuses | `400 VALIDATION_FAILED` |
| `barcode` | Max 20 characters | `400 VALIDATION_FAILED` |
| `productId` | UUID | `400 VALIDATION_FAILED` |
| `sort` | `createdAt`, `updatedAt`, `barcode` with `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `SELLER`: own units. `ADMIN`: all. Worker/Manager: `403`.

## Audit and traceability

- Reads are not audited.

## Open decisions

- **OD-1:** Should the seller history show which order/shipment/lot caused a change (e.g. `FO-` number)? The data model stores only a cause ID. Recommendation: show the cause type only in v1.

## Acceptance criteria

- [ ] A seller sees only its own units; filtering by another seller's barcode returns an empty page.
- [ ] No response field contains a location or warehouse.
- [ ] The detail history lists every status change of the unit in chronological order.
- [ ] After a staff stock move of the unit (UC-INVENTORY-021), the seller's history shows no new entry.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
