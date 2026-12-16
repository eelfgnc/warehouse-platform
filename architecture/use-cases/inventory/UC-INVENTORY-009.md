# Record damaged stock (DAMAGED adjustment to quarantine)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-009` |
| Service(s) | `inventory-service`, `attachment-service` (sync validation), `frontend` |
| Actors | Warehouse Manager |
| Goal | A manager takes damaged goods found in storage out of sellable stock into a new quarantine lot at a `QUARANTINE` location, with a damage reason and optional photos, so the seller can decide dispose or return. |

## Preconditions

- Role `WAREHOUSE_MANAGER`, the location's warehouse in `warehouse_ids`.
- The goods are sellable stock (`AVAILABLE`) at an active `STORAGE` location.
- Photos, if any, were uploaded to attachment-service for the product's seller.
- An active location of type `QUARANTINE` exists in the same warehouse, and the damaged goods are physically taken there (TL-35).

## Trigger

`POST /api/v1/stock-adjustments` with `reasonCode = DAMAGED`, `Idempotency-Key` and body `{ productId, locationId, reasonCode: "DAMAGED", damageReasonCode, quantityDelta? , unitBarcodes?, note, sellerNote?, attachmentIds?, quarantineLocationId }` (`quarantineLocationId` **required**, TL-35).

## Main flow

1. inventory-service handles the idempotency key and validates product, location, damage reason and the **required** quarantine location (active `QUARANTINE` location in the same warehouse; else `422 QUARANTINE_LOCATION_REQUIRED`, TL-35).
2. If `attachmentIds` are present, it calls attachment-service `POST /internal/v1/attachment-validations` (forwarding the user token) with the product's `sellerId` **before** the transaction; all IDs must be valid.
3. It locks the product's stock row, the stock item and the units, and checks the decrease against `onHand` and `available`.
4. In one transaction:
   - adjustment record (`quantityDelta` negative, `damageReasonCode`, `quarantineLocationId`, staff-only `note`, `sellerNote`);
   - stock item and product `onHand` decreased; SERIALIZED units `AVAILABLE → QUARANTINED`;
   - new quarantine lot (`QL-` number, `sourceType = ADJUSTMENT`, status `AWAITING_DECISION`) at `quarantineLocationId` (never at the original `STORAGE` location, TL-35); one lot reason = `damageReasonCode` with the quantity and the `sellerNote` as its seller-visible note (never the staff `note`); photos stored on the lot; units linked to the lot;
   - product `quarantined` increased; ledger movements (`ADJUSTMENT`, `QUARANTINE_IN`); low-stock evaluation;
   - outbox `StockAdjusted` (with `quarantineLotId`, `attachmentIds`, `damageReasonCode`), `QuarantineLotCreated`, audits `STOCK_ADJUSTED` and `QUARANTINE_LOT_CREATED`.
5. It returns `201 Created` with the adjustment and the new lot ID.
6. Asynchronously activity-service notifies the seller ("decision needed"), attachment-service links the photos to the lot.

```mermaid
sequenceDiagram
    actor M as Manager
    participant INV as inventory-service
    participant AT as attachment-service
    participant DB as inventory DB
    M->>INV: POST /stock-adjustments {DAMAGED, damageReasonCode, ...} [Idempotency-Key]
    INV->>DB: validate product, locations
    opt attachmentIds
        INV->>AT: POST /internal/v1/attachment-validations {sellerId, ids}
        AT-->>INV: validity
    end
    INV->>DB: lock; onHand -=; new lot AWAITING_DECISION; quarantined +=; outbox: StockAdjusted, QuarantineLotCreated, audits
    INV-->>M: 201 Created (adjustment + lot)
```

## Alternative flows

- **A1 — No photos:** no attachment-service call.

## Error flows

- **E1 — Missing/invalid token:** `401`; **E2 — not Manager:** `403 ACCESS_DENIED`.
- **E3 — Product unknown:** `404 RESOURCE_NOT_FOUND`.
- **E4 — `damageReasonCode` missing:** `422 DAMAGE_REASON_REQUIRED`.
- **E5 — `damageReasonCode = OTHER` without a `sellerNote`:** `422 REJECTION_NOTE_REQUIRED` (the seller must learn what "other" means). A missing staff `note` is `422 VALIDATION_FAILED` as in UC-INVENTORY-008.
- **E6 — Storage location invalid:** `422 INVALID_LOCATION`.
- **E6a — `quarantineLocationId` missing, unknown, inactive, not of type `QUARANTINE`, or in another warehouse:** `422 QUARANTINE_LOCATION_REQUIRED`; nothing changes (TL-35).
- **E7 — Attachment invalid / other seller / deleted:** `422 INVALID_ATTACHMENT`. More than 10 `attachmentIds`: `422 VALIDATION_FAILED`. attachment-service unavailable: `503 SERVICE_UNAVAILABLE`, nothing stored.
- **E8 — Decrease > `onHand`:** `422 NEGATIVE_STOCK_NOT_ALLOWED`; touches reserved stock or a `RESERVED` unit: `422 RESERVED_STOCK_PROTECTED`.
- **E9 — Barcode unknown / other product / not at location / not `AVAILABLE`:** `422 UNKNOWN_UNIT_BARCODE`.
- **E10 — Shape errors (non-negative delta, `quarantineLocationId` or `damageReasonCode` with a non-`DAMAGED` reason, etc.):** `422 VALIDATION_FAILED`.
- **E11 — Idempotency problems:** as in UC-INVENTORY-008 (`400 VALIDATION_FAILED`, `422 IDEMPOTENCY_KEY_REUSED`, `409 IDEMPOTENCY_KEY_IN_PROGRESS`).

## Business rules

- **BR-1:** `DAMAGED` moves goods from sellable stock into a new quarantine lot (one lot per adjustment); it never touches reserved stock.
- **BR-2:** `damageReasonCode` is required and uses the shared rejection reason codes (`DAMAGED`, `DEFECTIVE`, `WRONG_ITEM`, `EXPIRED`, `MISSING_PARTS`, `NOT_LABELED`, `OTHER`); `OTHER` needs a `sellerNote`.
- **BR-3:** Photos are optional and validated synchronously (exist, same seller as the product, not deleted). The availability check never calls attachment-service; this command is the only place inventory does.
- **BR-4:** The lot follows the normal quarantine life cycle: seller decides (UC-INVENTORY-006), disposal (UC-INVENTORY-007) or return (UC-INVENTORY-016/017).
- **BR-5:** Lot numbers are `QL-` + 8 digits, global, never reused.
- **BR-6:** The staff `note` is required (PO-4) and never shown to sellers; the optional `sellerNote` (max 500) is what the seller sees on the lot and in the notification (PO-1).
- **BR-7:** At most 10 photos per adjustment (TL-12).
- **BR-8:** A damaged lot never stays in a `STORAGE` location (TL-35): quarantined goods are not mixed with sellable stock in a pick bin, and a lot (which is never moved, TL-34) cannot block a storage location from being deactivated or retyped (PO-5, TL-26).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `damageReasonCode` | Required for `DAMAGED`; shared code | `422 DAMAGE_REASON_REQUIRED` / `422 VALIDATION_FAILED` |
| `note` | Required, not blank, max 1,000; staff-only | `422 VALIDATION_FAILED` |
| `sellerNote` | Optional, max 500; required non-blank if `damageReasonCode = OTHER` | `422 VALIDATION_FAILED` / `422 REJECTION_NOTE_REQUIRED` |
| `quarantineLocationId` | Required; active `QUARANTINE` location in the same warehouse | `422 QUARANTINE_LOCATION_REQUIRED` |
| `attachmentIds` | Optional, max 10 UUIDs; valid in attachment-service | `422 VALIDATION_FAILED` / `422 INVALID_ATTACHMENT` |
| `quantityDelta` / `unitBarcodes` | As in UC-INVENTORY-008; delta negative | `422 VALIDATION_FAILED` |

## Data created or changed

- As UC-INVENTORY-008, plus `quarantine_lot`, `quarantine_lot_reason`, `quarantine_lot_attachment`, `inventory_unit.quarantine_lot_id`/`quarantine_reason_code`, `product_stock.quarantined`.

## Events published / consumed

- **Published `inventory.StockAdjusted.v1`** (`reasonCode = DAMAGED`, `damageReasonCode`, `sellerNote`, `attachmentIds`, `quarantineLotId`; no staff `note`).
- **Published `inventory.QuarantineLotCreated.v1`:** common lot fields (`sourceType = ADJUSTMENT`, `sourceAdjustmentId`), `reasons[]`, `attachmentIds[]`, `createdAt`. Consumers: activity-service (notification, 14-day reminder), attachment-service (links photos with reference type `QUARANTINE_LOT`).
- Possibly low-stock events (UC-INVENTORY-018); audits `STOCK_ADJUSTED`, `QUARANTINE_LOT_CREATED`.

## Authorization

- `WAREHOUSE_MANAGER` within `warehouse_ids`.

## Audit and traceability

- `STOCK_ADJUSTED` (`details` = `{ sku, quantityDelta, reasonCode: DAMAGED, damageReasonCode, lotNumber }`) and `QUARANTINE_LOT_CREATED` (`details` = `{ lotNumber, sku, quantity, sourceType }`), both with `warehouseId`.

## Open decisions

- Resolved: see phase-4-decisions.md PO-1 (`sellerNote` becomes the lot reason note), PO-4 (`note` required), TL-12 (max 10 photos), TL-35 (quarantine location required).
- **OD-3:** Can damaged goods at a non-`STORAGE` location (e.g. packing) be recorded? Only `STORAGE` locations hold sellable stock, so no; confirm.

## Acceptance criteria

- [ ] A `DAMAGED` adjustment of 2 QUANTITY units with `damageReasonCode = DEFECTIVE` returns `201`; `onHand −2`, `quarantined +2`, a new `AWAITING_DECISION` lot with quantity 2 and reason `DEFECTIVE`.
- [ ] For SERIALIZED, the given units become `QUARANTINED` and belong to the new lot.
- [ ] With a valid `quarantineLocationId` the lot's location is that quarantine location.
- [ ] Without `quarantineLocationId`, or with a `STORAGE` location, an inactive location or a `QUARANTINE` location of another warehouse, the request returns `422 QUARANTINE_LOCATION_REQUIRED` and nothing changes.
- [ ] Missing `damageReasonCode` returns `422 DAMAGE_REASON_REQUIRED`; `OTHER` without `sellerNote` returns `422 REJECTION_NOTE_REQUIRED`.
- [ ] The lot's reason note equals the adjustment's `sellerNote`; the staff `note` appears in neither the seller lot view nor `StockAdjusted`.
- [ ] 11 `attachmentIds` return `422 VALIDATION_FAILED`.
- [ ] An attachment of another seller returns `422 INVALID_ATTACHMENT`; attachment-service down returns `503` and no data changes.
- [ ] `StockAdjusted`, `QuarantineLotCreated` and both audit events are written in one transaction.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
