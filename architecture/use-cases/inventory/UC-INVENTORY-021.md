# Move stock between locations

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-021` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager (own warehouses), Admin |
| Goal | Staff move sellable stock of one product from one location to another active `STORAGE` location of the same warehouse (for example to empty a location before deactivating it or changing its type). The total stock does not change and the seller sees nothing (phase-4 decision PO-9). |

## Preconditions

- The caller has role `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` and the source location's warehouse is in `warehouse_ids`, or role `ADMIN`.
- The product exists in inventory's product read model; both locations exist in the location read model.

## Trigger

`POST /api/v1/stock-moves` with `Idempotency-Key` and body `{ productId, fromLocationId, toLocationId, quantity?, unitBarcodes?, note? }`.

Read side (same roles and scope, staff only, part of this use case): `GET /api/v1/stock-moves` (filters `warehouseId`, `productId`, `locationId` (source or target), `createdFrom`/`createdTo`; default sort `createdAt desc`, TL-13) and `GET /api/v1/stock-moves/{moveId}`; a move outside the caller's scope returns `404`.

## Main flow

1. inventory-service handles the idempotency key and validates the body, the product (read model, tracking mode) and both locations:
   - `fromLocationId`: a location of a warehouse in the caller's scope; it may be inactive and of any type (stock can be there after a put away that raced with a deactivation or type change);
   - `toLocationId`: an **active `STORAGE`** location of the **same warehouse**, different from `fromLocationId`.
2. It locks the product's `product_stock` row, then the source and target `stock_item` rows in ascending `id` (creating the target stock item with zero counters if missing), then the units concerned in ascending `id` (lock order of the inventory data model, 3.3).
3. It moves the stock:
   - **QUANTITY:** `quantity` must be ≤ the source stock item's `available` (`onHand − reserved`). Source `onHand −= quantity`, target `onHand += quantity`.
   - **SERIALIZED:** each barcode must be an `AVAILABLE` unit of the product at the source location. Units' `location_id` := target; source `onHand −= count`, target `onHand += count`. A unit history row with cause `MOVE` is written per unit (status unchanged, staff view only).
4. In one transaction it writes the move record (`stock_move`, append-only, with `stock_move_unit` rows for SERIALIZED), the two stock item counter changes, two ledger rows (`stock_movement` `MOVE_OUT` / `MOVE_IN`, source `STOCK_MOVE`), the unit changes, the audit event `STOCK_MOVED`, and completes the idempotency record. `product_stock` is locked but unchanged.
5. It returns `201 Created` with `Location: /api/v1/stock-moves/{moveId}` and the move.

```mermaid
sequenceDiagram
    actor S as Worker / Manager / Admin
    participant INV as inventory-service
    participant DB as inventory DB
    S->>INV: POST /api/v1/stock-moves [Idempotency-Key]
    INV->>DB: validate product, from (scope), to (active STORAGE, same warehouse)
    INV->>DB: lock product_stock, stock_items (asc id), units
    INV->>INV: check quantity <= available at source / units AVAILABLE at source
    INV->>DB: stock_move, counters, units + history, movements, outbox: audit STOCK_MOVED
    INV-->>S: 201 Created + Location
```

## Alternative flows

- **A1 — Target location has no stock item for the product:** it is created with zero counters, then increased.
- **A2 — Source location inactive or not `STORAGE`** (stock left there by a racing put away, UC-WAREHOUSE-009 BR-2a, UC-WAREHOUSE-008 BR-3): allowed as the source.
- **A3 — Inactive product:** allowed (the stock exists physically).
- **A4 — Idempotent replay** (same key and body): the stored `201` response; nothing is moved again.
- **A5 — Source stock is partly reserved:** only the unreserved part can move; the reserved part stays until the order is picked or cancelled (TL-34).
- **A6 — Move the whole available quantity:** the source stock item may end with `onHand = 0` and counts as empty for the occupancy check (UC-INVENTORY-020).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Seller:** `403 ACCESS_DENIED`.
- **E3 — Product unknown:** `404 RESOURCE_NOT_FOUND`.
- **E4 — `fromLocationId` unknown or in a warehouse outside `warehouse_ids`; `toLocationId` unknown, inactive, not `STORAGE`, or in another warehouse than the source:** `422 INVALID_LOCATION`.
- **E5 — `quantity` larger than the source `onHand`:** `422 NEGATIVE_STOCK_NOT_ALLOWED`.
- **E6 — `quantity` larger than the source `available` (would move reserved stock), or a barcode of a `RESERVED` unit:** `422 RESERVED_STOCK_PROTECTED`.
- **E7 — Barcode unknown, of another product, not at the source location, or not `AVAILABLE` (e.g. `QUARANTINED`, `LOST`, `PICKED`):** `422 UNKNOWN_UNIT_BARCODE`.
- **E8 — Shape errors** (`fromLocationId` = `toLocationId`; `quantity` missing, ≤ 0 or > 100,000 for QUANTITY; `quantity` given for SERIALIZED; `unitBarcodes` missing, empty, with duplicates or more than 100 for SERIALIZED, or given for QUANTITY; `note` > 1,000): `422 VALIDATION_FAILED`.
- **E9 — Idempotency problems:** missing key `400 VALIDATION_FAILED` (`errors[].field = "Idempotency-Key"`), reused key with another body `422 IDEMPOTENCY_KEY_REUSED`, in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS` (TL-1, TL-2).
- **E10 — Malformed JSON or wrong types:** `400 MALFORMED_REQUEST`.

## Business rules

- **BR-1:** A move never changes the seller's totals (`onHand`, `reserved`, `available`, `quarantined` in `product_stock`), so it triggers no low-stock evaluation and no `StockAdjusted`.
- **BR-2:** A move is **not visible to sellers**: no business event, no notification, the audit action `STOCK_MOVED` is not on the seller-visible allowlist (UC-ACTIVITY-002), and the seller unit history omits entries with cause `MOVE`.
- **BR-3:** Only **unreserved** stock moves (TL-34). Reservations are location-bound: `reservation_allocation` rows name the stock item, and fulfillment's pick list (`pick_allocation`, from `InventoryReserved.allocations[]`) names the location. Moving reserved stock would make pick lists stale, so it is refused; reserved stock leaves a location only by picking or is released by cancellation.
- **BR-4:** Quarantine lots are not moved by this use case; they leave their location by disposal or return to seller (TL-34).
- **BR-5:** Source and target are in the same warehouse; moves between warehouses are out of scope.
- **BR-6:** The target must be an active `STORAGE` location (only those hold reservable stock); the source may be inactive or of another type so that misplaced stock can always be moved out.
- **BR-7:** The `note` is optional and staff-only.
- **BR-8:** `unitBarcodes` are matched exactly (case-sensitive) after trimming (TL-14). One move covers one product; several products need several moves.
- **BR-9:** Moves are append-only records; a wrong move is corrected by a move back.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `productId` | Required UUID, in product read model | `404 RESOURCE_NOT_FOUND` |
| `fromLocationId` | Required UUID; known location in scope (any type, active or not) | `422 INVALID_LOCATION` |
| `toLocationId` | Required UUID; active `STORAGE` location in the source's warehouse; ≠ `fromLocationId` | `422 INVALID_LOCATION` / `422 VALIDATION_FAILED` (same location) |
| `quantity` (QUANTITY) | Required integer 1–100,000; ≤ source `onHand`; ≤ source `available` | `422 VALIDATION_FAILED` / `422 NEGATIVE_STOCK_NOT_ALLOWED` / `422 RESERVED_STOCK_PROTECTED` |
| `unitBarcodes` (SERIALIZED) | Required, 1–100, unique; each an `AVAILABLE` unit of the product at the source | `422 VALIDATION_FAILED` / `422 UNKNOWN_UNIT_BARCODE` / `422 RESERVED_STOCK_PROTECTED` |
| `note` | Optional, max 1,000; staff-only | `422 VALIDATION_FAILED` |
| `Idempotency-Key` header | Required | `400 VALIDATION_FAILED` |

## Data created or changed

- `stock_move`, `stock_move_unit` (append-only), `stock_item` (target created if missing), `inventory_unit` (`location_id`) + `inventory_unit_history` (cause `MOVE`), `stock_movement` (`MOVE_OUT`, `MOVE_IN`), `product_stock` (locked, unchanged), `outbox_event`, `idempotency_record`.

## Events published / consumed

- No business event: no other service keeps data that a move of unreserved stock makes stale (fulfillment pick lists refer only to reserved stock, which cannot move; inbound put-away records are history; warehouse task line summaries refer to orders and lots, which do not move).
- **Published `audit.AuditRecorded.v1`:** `STOCK_MOVED`.

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`: source location's warehouse in `warehouse_ids` (an inactive staff member has no scope, TL-11). `ADMIN`: any warehouse. `SELLER`: `403`.

## Audit and traceability

- Audit `STOCK_MOVED` (staff-only): actor = caller `sub`, `sellerId`, `warehouseId`, `resourceType` = `STOCK_MOVE`, `resourceId` = `moveId`, `details` = `{ sku, fromLocationCode, toLocationCode, quantity, unitBarcodes? }`. Not on the seller-visible allowlist.

## Open decisions

- Resolved: see phase-4-decisions.md PO-9 (stock moves within a warehouse), TL-34 (only unreserved stock moves; quarantine lots do not move).

## Acceptance criteria

- [ ] A Worker moves 4 of a QUANTITY stock item with `onHand = 10`, `reserved = 3` at A-01 to active `STORAGE` B-02 of the same warehouse: `201`; A-01 `onHand = 6`, `reserved = 3`; B-02 `onHand += 4`; the seller's `product_stock` totals are unchanged.
- [ ] Moving 8 from the same stock item returns `422 RESERVED_STOCK_PROTECTED`; moving 11 returns `422 NEGATIVE_STOCK_NOT_ALLOWED`; nothing changes.
- [ ] Moving two `AVAILABLE` SERIALIZED units sets their location to the target, changes the counters of both stock items by 2, and writes unit history with cause `MOVE`; the seller's unit history does not show it.
- [ ] A barcode of a `RESERVED` unit returns `422 RESERVED_STOCK_PROTECTED`; a barcode at another location returns `422 UNKNOWN_UNIT_BARCODE`.
- [ ] A target location that is inactive, of type `QUARANTINE` or `PACKING`, or in another warehouse returns `422 INVALID_LOCATION`; `fromLocationId = toLocationId` returns `422 VALIDATION_FAILED`.
- [ ] Moving stock out of an inactive location to an active `STORAGE` location succeeds; afterwards the occupancy check (UC-INVENTORY-020) reports the source as not occupied if nothing else is there.
- [ ] A move writes no `StockAdjusted`, no `LowStock*` event and no seller notification; the audit entry `STOCK_MOVED` is visible to staff (UC-ACTIVITY-003) and not to the seller (UC-ACTIVITY-002).
- [ ] A Worker whose `warehouse_ids` does not contain the source location's warehouse gets `422 INVALID_LOCATION`; a Seller gets `403`.
- [ ] Replaying the same `Idempotency-Key` and body returns the stored `201` and moves nothing again; the same key with another body returns `422 IDEMPOTENCY_KEY_REUSED`; the same key while the first request is still running returns `409 IDEMPOTENCY_KEY_IN_PROGRESS`; a missing key returns `400 VALIDATION_FAILED`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
