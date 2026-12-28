# Adjust stock: count correction, lost, found

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-008` |
| Service(s) | `inventory-service`, `frontend` |
| Actors | Warehouse Manager |
| Goal | A manager corrects sellable stock at a location with a reason: `COUNT_CORRECTION` (QUANTITY products), `LOST` or `FOUND` (by unit barcodes for SERIALIZED products, by quantity for QUANTITY products). The seller sees the change in its totals with the reason. |

## Preconditions

- The caller has role `WAREHOUSE_MANAGER` and the location's warehouse is in `warehouse_ids`.
- The product exists in inventory's product read model; the location exists in the location read model.

## Trigger

`POST /api/v1/stock-adjustments` with `Idempotency-Key` and body `{ productId, locationId, reasonCode, quantityDelta?, unitBarcodes?, note, sellerNote? }`.

## Main flow

1. inventory-service handles the idempotency key and validates the body, the product (read model, tracking mode) and the location (active, `STORAGE`, in a warehouse of `warehouse_ids`).
2. It locks the product's stock row, then the stock item at the location (creating it with zero counters for `FOUND` if missing), then the units concerned.
3. It applies the reason:
   - **`COUNT_CORRECTION`** (QUANTITY only): `onHand += quantityDelta` (positive or negative).
   - **`LOST`**: QUANTITY: `onHand += quantityDelta` (negative). SERIALIZED: each barcode must be an `AVAILABLE` unit of the product at the location; units → `LOST`, location cleared; `onHand −= count`.
   - **`FOUND`**: QUANTITY: `onHand += quantityDelta` (positive). SERIALIZED: each barcode must be a `LOST` unit of the product whose last warehouse (`inventory_unit.warehouse_id`) is the location's warehouse; units → `AVAILABLE` at the location; `onHand += count`.
4. For any decrease it enforces: decrease ≤ `onHand` (else `NEGATIVE_STOCK_NOT_ALLOWED`) and decrease ≤ `available` (else `RESERVED_STOCK_PROTECTED`).
5. In one transaction it writes the adjustment (append-only, with units for SERIALIZED), updates stock item and product totals, writes ledger movements and unit history (cause `ADJUSTMENT`), runs the low-stock evaluation (UC-INVENTORY-018), writes `inventory.StockAdjusted.v1` and audit `STOCK_ADJUSTED`, and completes the idempotency record.
6. It returns `201 Created` with `Location: /api/v1/stock-adjustments/{adjustmentId}` and the adjustment.

```mermaid
sequenceDiagram
    actor M as Manager
    participant INV as inventory-service
    participant DB as inventory DB
    M->>INV: POST /api/v1/stock-adjustments [Idempotency-Key]
    INV->>DB: validate product, location (scope, STORAGE, active)
    INV->>DB: lock product_stock, stock_item, units
    INV->>INV: apply reason; check onHand / available limits
    INV->>DB: adjustment, counters, units, movements, low-stock check, outbox: StockAdjusted + audit
    INV-->>M: 201 Created + Location
```

## Alternative flows

- **A1 — `FOUND` at a location without a stock item:** the stock item is created.
- **A2 — Positive `COUNT_CORRECTION`:** increases stock (count found more than recorded).
- **A3 — Idempotent replay:** stored `201` response.
- **A4 — `DAMAGED`:** handled in UC-INVENTORY-009.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Worker, Seller, Admin:** `403 ACCESS_DENIED`.
- **E3 — Product unknown:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Location unknown, inactive, not `STORAGE`, or in a warehouse outside `warehouse_ids`:** `422 INVALID_LOCATION`.
- **E5 — `COUNT_CORRECTION` for a SERIALIZED product:** `422 COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED`.
- **E6 — Decrease larger than `onHand` at the location:** `422 NEGATIVE_STOCK_NOT_ALLOWED`.
- **E7 — Decrease would consume reserved stock (larger than `available`), or a barcode of a `RESERVED` unit:** `422 RESERVED_STOCK_PROTECTED`.
- **E8 — Barcode unknown, of another product, not at the location (`LOST`), or not `LOST` (`FOUND`):** `422 UNKNOWN_UNIT_BARCODE`.
- **E9 — Shape errors (delta 0, wrong sign for `LOST`/`FOUND`, delta given for SERIALIZED, barcodes given for QUANTITY, duplicate barcodes, unknown reason, `note` missing or blank, `note` > 1,000, `sellerNote` > 500):** `422 VALIDATION_FAILED`.
- **E10 — Idempotency problems:** missing key `400 VALIDATION_FAILED` (`errors[].field = "Idempotency-Key"`), reused key `422 IDEMPOTENCY_KEY_REUSED`, in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS` (phase-4 decisions TL-1, TL-2).
- **E11 — `FOUND` of a SERIALIZED unit at a location in another warehouse than the one where it was written off:** `422 UNIT_WAREHOUSE_MISMATCH`.
- **E12 — Malformed JSON or wrong types:** `400 MALFORMED_REQUEST`.

## Business rules

- **BR-1:** Only managers adjust stock, only in their warehouses, always with a reason and a **required** `note` (every adjustment type, phase-4 decision PO-4).
- **BR-2:** Available stock never becomes negative; reserved stock is never touched by an adjustment.
- **BR-3:** `COUNT_CORRECTION` is for QUANTITY products only. SERIALIZED products use `LOST`/`FOUND` with barcodes.
- **BR-4:** `LOST` always decreases, `FOUND` always increases; `quantityDelta` ≠ 0.
- **BR-5:** Adjustments are append-only; a wrong adjustment is corrected by another adjustment.
- **BR-6:** The seller sees the adjustment as a change of its product total with reason and time (UC-INVENTORY-001), never location, warehouse, actor or the staff-only `note`. The optional `sellerNote` is the only adjustment text sellers see (in the notification, UC-ACTIVITY-004; for `DAMAGED` also on the lot) (PO-1).
- **BR-8:** A `LOST` SERIALIZED unit can be `FOUND` only in the warehouse where it was written off (PO-7).
- **BR-9:** `unitBarcodes` are matched exactly (case-sensitive) after trimming (TL-14).
- **BR-7:** Every adjustment is a critical action (audited) and triggers the low-stock evaluation.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `productId` | Required UUID, in product read model | `404 RESOURCE_NOT_FOUND` |
| `locationId` | Active `STORAGE` location in scope | `422 INVALID_LOCATION` |
| `reasonCode` | `COUNT_CORRECTION`, `LOST`, `FOUND` (or `DAMAGED`, UC-INVENTORY-009) | `422 VALIDATION_FAILED` |
| `reasonCode` vs tracking mode | `COUNT_CORRECTION` only for QUANTITY | `422 COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED` |
| `quantityDelta` (QUANTITY) | Required integer ≠ 0; `< 0` for `LOST`, `> 0` for `FOUND`; absolute value 1–100 000 (TL-12) | `422 VALIDATION_FAILED` |
| `unitBarcodes` (SERIALIZED) | Required, non-empty, unique, 1–2 000 entries (the limit of a SERIALIZED shipment line, ADR-0018); exact match after trimming | `422 VALIDATION_FAILED` / `422 UNKNOWN_UNIT_BARCODE` |
| `unitBarcodes` (`FOUND`) | Unit's last warehouse = location's warehouse | `422 UNIT_WAREHOUSE_MISMATCH` |
| `note` | Required, not blank, max 1,000; staff-only | `422 VALIDATION_FAILED` |
| `sellerNote` | Optional, max 500; shown to the seller | `422 VALIDATION_FAILED` |
| `Idempotency-Key` header | Required | `400 VALIDATION_FAILED` |

## Data created or changed

- `stock_adjustment` (incl. `note`, `seller_note`), `stock_adjustment_unit` (append-only), `stock_item` (created for `FOUND`), `product_stock`, `inventory_unit` + `inventory_unit_history`, `stock_movement`, `low_stock_threshold`, `outbox_event`, `idempotency_record`.

## Events published / consumed

- **Published `inventory.StockAdjusted.v1`** (topic `inventory.stock.events`, key `productId`): `adjustmentId`, `sellerId`, `productId`, `sku`, `warehouseId`, `locationId`, `quantityDelta`, `units[]`, `reasonCode`, `sellerNote` (optional), `adjustedByUserId`, `adjustedAt`. The staff-only `note` is **not** in the event (PO-1). Consumer: activity-service (seller notification without warehouse data; shows `sellerNote` if present).
- Possibly `inventory.LowStockDetected.v1` / `LowStockResolved.v1` (UC-INVENTORY-018).
- **Published `audit.AuditRecorded.v1`:** `STOCK_ADJUSTED`.

## Authorization

- `WAREHOUSE_MANAGER` within `warehouse_ids` only.

## Audit and traceability

- Audit `STOCK_ADJUSTED`: actor = manager `sub`, `sellerId`, `warehouseId`, `resourceType` = `STOCK_ADJUSTMENT`, `details` = `{ sku, quantityDelta, reasonCode }`. Seller-visible with role only (no location or note in `details`).

## Open decisions

- Resolved: see phase-4-decisions.md PO-4 (`note` required for every adjustment), PO-7 (`FOUND` only in the same warehouse, `422 UNIT_WAREHOUSE_MISMATCH`), PO-1 (staff-only `note`, `sellerNote` in `StockAdjusted`), TL-1/TL-2 (idempotency errors).
- Resolved (former OD-3): stock at a deactivated location cannot be adjusted (only active `STORAGE` locations are valid). Such stock can exist only after a put away raced with the deactivation (UC-WAREHOUSE-009 BR-2a); it is moved to an active `STORAGE` location with UC-INVENTORY-021 (an inactive location may be the source of a move, PO-9) and can be adjusted there.
- **OD-4:** May managers adjust stock of an inactive product? Not specified. Recommendation: yes (stock still exists physically).

## Acceptance criteria

- [ ] A `COUNT_CORRECTION` of −2 on a QUANTITY stock item with `onHand = 10`, `reserved = 3` returns `201`; `onHand = 8`, `available = 5`; the seller's total `onHand` decreases by 2.
- [ ] A `COUNT_CORRECTION` of −8 on the same item returns `422 RESERVED_STOCK_PROTECTED`; −11 returns `422 NEGATIVE_STOCK_NOT_ALLOWED`.
- [ ] `COUNT_CORRECTION` for a SERIALIZED product returns `422 COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED`.
- [ ] `LOST` with two `AVAILABLE` barcodes sets both units `LOST`, `onHand −2`; a `RESERVED` barcode returns `422 RESERVED_STOCK_PROTECTED`.
- [ ] `FOUND` with a `LOST` barcode sets it `AVAILABLE` at the given location; an `AVAILABLE` barcode returns `422 UNKNOWN_UNIT_BARCODE`.
- [ ] A location outside the manager's warehouses or of type `QUARANTINE` returns `422 INVALID_LOCATION`.
- [ ] An adjustment without `note` (any reason) returns `422 VALIDATION_FAILED`.
- [ ] `FOUND` of a unit lost in warehouse A at a location in warehouse B returns `422 UNIT_WAREHOUSE_MISMATCH`.
- [ ] `StockAdjusted` carries `sellerNote` when given and never the staff `note`.
- [ ] `StockAdjusted`, `STOCK_ADJUSTED` audit and any low-stock event are written in the same transaction.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
