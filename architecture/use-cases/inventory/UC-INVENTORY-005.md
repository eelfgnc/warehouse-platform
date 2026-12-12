# View quarantine lots (seller and staff views)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-005` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Seller, Warehouse Worker, Warehouse Manager, Admin |
| Goal | Sellers see their quarantined goods (rejected at inspection or damaged later) with reasons, photos and status so they can decide; staff see the lots of their warehouses with locations, e.g. lots awaiting a decision or awaiting disposal. |

## Preconditions

- Seller: role `SELLER`. Staff: Worker/Manager with `warehouse_ids`, or Admin.

## Trigger

- Seller view: `GET /api/v1/quarantine-lots`, `GET /api/v1/quarantine-lots/{lotId}`.
- Staff view: `GET /api/v1/ops/quarantine-lots`, `GET /api/v1/ops/quarantine-lots/{lotId}`.

## Main flow

1. **Seller list:** `GET /api/v1/quarantine-lots?status=&productId=` returns own lots: `lotId`, `lotNumber` (`QL-`), `productId`, `sku`, `trackingMode`, `quantity`, `status`, `sourceType` (`INSPECTION`/`ADJUSTMENT`), `sourceShipmentNumber` (inspection only), `createdAt`, `version`.
2. **Seller detail:** adds reasons (`reasonCode`, `quantity`, `note`; for `ADJUSTMENT` lots the `note` is the adjustment's `sellerNote`, never the manager's staff-only note), photo attachment IDs, units (`unitId`, `barcode`, `manufacturerSerial`, `reasonCode`, status) for SERIALIZED lots, `decision`, `decidedAt`, return recipient (for `RETURN_TO_SELLER`), `returnedAt`, return carrier and tracking number, `disposedAt`.
3. **Staff list:** `GET /api/v1/ops/quarantine-lots?status=&warehouseId=&sellerId=` returns lots of the caller's warehouses with `warehouseId`, `locationId`, `locationCode`, `sellerId`.
4. **Staff detail:** everything of the seller detail plus warehouse, location, `sourceShipmentId`, `sourceAdjustmentId`, `returnOrderId`, `returnPickedAt`, decided-by and disposed-by user IDs, and the staff-only `disposalNote` (UC-INVENTORY-007).

```mermaid
sequenceDiagram
    actor S as Seller
    actor M as Manager
    participant INV as inventory-service
    S->>INV: GET /api/v1/quarantine-lots?status=AWAITING_DECISION
    INV-->>S: 200 own lots (no location)
    M->>INV: GET /api/v1/ops/quarantine-lots?status=AWAITING_DECISION
    INV-->>M: 200 lots in warehouse_ids (with location)
```

## Alternative flows

- **A1 — Admin:** seller view with `sellerId` filter; staff view unrestricted.
- **A2 — Managers monitor undecided lots:** `status=AWAITING_DECISION` on the staff list (undecided lots are never acted on automatically).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Seller view called by Worker/Manager, or staff view called by Seller:** `403 ACCESS_DENIED`.
- **E3 — Lot of another seller (seller view) or outside `warehouse_ids` (staff view), or unknown:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Invalid query parameter:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Lot statuses: `AWAITING_DECISION`, `DISPOSAL_REQUESTED`, `RETURN_REQUESTED`, `DISPOSED`, `RETURNED`.
- **BR-2:** A lot holds rejected or damaged goods of one product in one warehouse; it is never available or reservable and its quantity is not part of `onHand`.
- **BR-3:** The seller view contains no warehouse, location or staff actor data.
- **BR-4:** The return recipient (personal data) is returned only to the owning seller and to in-scope staff, and never logged.
- **BR-5:** The only adjustment text a seller sees on a lot is the `sellerNote` written by the manager; the adjustment's staff-only `note` and the `disposalNote` are never in the seller view (phase-4 decision PO-1).
- **BR-6:** Both lists are sorted by `createdAt,desc` by default; allowed sort field: `createdAt` (TL-13).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status` | Lot status value, repeatable | `400 VALIDATION_FAILED` |
| ID filters | UUID | `400 VALIDATION_FAILED` |
| `sort` | `createdAt` with `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Seller view: `SELLER` (own), `ADMIN`. Staff view: Worker, Manager (scoped), `ADMIN`.

## Audit and traceability

- Reads are not audited.

## Open decisions

- None. (Resolved: see phase-4-decisions.md PO-1: the lot reason note of an adjustment lot is the adjustment's `sellerNote`.)

## Acceptance criteria

- [ ] A seller sees only its own lots; the response has no location or warehouse fields.
- [ ] A lot created from inspection shows the source shipment number; a lot from an adjustment shows `sourceType = ADJUSTMENT` and no shipment number.
- [ ] A scoped manager sees only lots of its warehouses, with location codes.
- [ ] For a lot created by a `DAMAGED` adjustment, the seller detail shows the adjustment's `sellerNote` as the reason note and never the staff-only `note`.
- [ ] The return recipient is present only after a `RETURN_TO_SELLER` decision and only for the owner and in-scope staff.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
