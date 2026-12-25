# inbound-service

Runs the inbound shipment from the seller's announcement through **Receiving -> Inspection -> Put Away** (always in this order), and assigns the receiving warehouse.

| Item | Value |
|---|---|
| Base package | `com.wfp.inbound` |
| Host port (IDE) | 8083 |
| Database / roles | `inbound`; roles `inbound_owner` (migrations) and `inbound_app` (runtime) (ADR-0018) |
| Public path prefixes | `/api/v1/inbound-shipments` (seller view), `/api/v1/ops/inbound-shipments` (staff view) |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`. Staff access is limited to shipments of warehouses in the caller's `warehouse_ids` (ADR-0017).

## Responsibilities

- **Creating and submitting:**
  - The seller creates a shipment as a draft with expected lines and packages (count, optional carrier and tracking number).
  - **One line per product per shipment.** SERIALIZED lines hold at most 2,000 units (ADR-0018).
  - `expectedArrivalDate` may be empty in a draft and is **required at submit**; it must be today or later.
  - Staff never see `DRAFT` shipments; staff lists and actions cover `SUBMITTED` and later only.
  - The seller can edit the draft, submit it (= "on its way"), or cancel it before receiving.
  - Business number prefix `IN-` (ADR-0018).
- **Receiving warehouse:**
  - Assigned at creation: v1 uses the warehouse marked default-for-inbound in the warehouse read model.
  - The seller sees only its shipping address (`shipTo`).
  - If a draft's warehouse has become inactive, the shipment is moved to the current default warehouse at submit, and the seller sees the new `shipTo`.
- **Receiving:**
  - Staff record the real count per line, the number of packages that arrived, and optional per-package flags (e.g. not arrived, damaged packaging).
  - Only **quantity differences per line** count as a discrepancy; it is kept and shown to the seller. The flow continues with the real count.
  - Products that arrive without a line are not recorded in v1.
- **Inspection:**
  - Every received unit is inspected.
  - Per line, staff record the accepted and rejected quantity, rejection reasons, optional photos (attachment IDs) and the quarantine location for rejected items.
  - Rejection reasons use the shared codes `DAMAGED`, `DEFECTIVE`, `WRONG_ITEM`, `EXPIRED`, `MISSING_PARTS`, `NOT_LABELED`, `OTHER` ([`events.md`](events.md#rejection-reason-codes-single-definition)); a note is required for `OTHER`. Rejected SERIALIZED units may carry their own reason code.
  - For SERIALIZED products a **warehouse barcode is generated per unit** (accepted and rejected, prefix `IU`, ADR-0018); a manufacturer serial number may be recorded.
- **Put away:**
  - Staff place accepted items in storage locations, possibly in several parts.
  - Concurrent put aways are serialized with a row lock on the shipment, so the client `version` is not required.
  - The shipment is completed when all accepted items are placed.
- Validate products (active, belongs to the seller, tracking mode) and locations (active, in the shipment's warehouse, right type) against read models.
- **Limits** (phase-4 decision TL-12; `422 VALIDATION_FAILED`): max **100 lines** per shipment; max **50 packages** per shipment; quantity per line **1–100 000** (SERIALIZED lines additionally at most 2,000 units, `TOO_MANY_UNITS`); max **5,000 serialized units** per shipment over all lines, checked on create, edit, submit and receive (`errors[].field = "lines"`, code `TOO_MANY_UNITS`) but not on inspection and put away; max **5,000 items** per put-away request; max **10 photos** per inspection line.

## Not responsible for

- Stock after put away, quarantined stock, quarantine decisions (inventory).
- Task creation and assignment (warehouse; it reacts to this service's events).
- Storing files (attachment).
- Returns from buyers (deferred; would later extend this service).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Inbound shipment | Number, seller, assigned warehouse, status (`DRAFT`, `SUBMITTED`, `RECEIVED`, `INSPECTED`, `COMPLETED`, `CANCELLED`), expected lines, packages, receipt (counts, who, when), inspection result per line (accepted/rejected, reasons, attachment IDs, generated unit barcodes with optional manufacturer serials), put-away records (location, quantity or units, who, when). |

## REST API

Seller view: the schema contains no warehouse data, only `shipTo` (plain address).

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/inbound-shipments` | List own shipments, filter `status`, `q` (number), `createdFrom/To` | Seller, Admin (read, `sellerId` filter) |
| POST | `/api/v1/inbound-shipments` | Create draft (lines, one per product; packages; optional expected arrival date). **Idempotency-Key required** | Seller |
| GET | `/api/v1/inbound-shipments/{shipmentId}` | Details: `shipTo`, lines with expected/received/accepted/rejected/stored quantities, rejection reasons, photos, unit barcodes | Seller, Admin |
| PUT | `/api/v1/inbound-shipments/{shipmentId}` | Replace lines/packages while `DRAFT` (with `version`) | Seller |
| POST | `/api/v1/inbound-shipments/{shipmentId}/submit` | Mark as sent to the warehouse. Validates that products are active, `expectedArrivalDate` is set, and the warehouse is active (otherwise it switches to the default). Snapshots the tracking mode per line; this snapshot is authoritative | Seller |
| POST | `/api/v1/inbound-shipments/{shipmentId}/cancel` | Cancel while `DRAFT` or `SUBMITTED` (`reason` optional) | Seller |

Staff view (full schema incl. warehouse and locations):

| Method | Path | Description | Roles |
|---|---|---|---|
| GET | `/api/v1/ops/inbound-shipments` | List, filter `status`, `warehouseId`, `sellerId`, `q`, `expectedArrivalFrom/To` | Worker, Manager, Admin |
| GET | `/api/v1/ops/inbound-shipments/{shipmentId}` | Details incl. warehouse, quarantine and put-away locations | Worker, Manager, Admin |
| POST | `/api/v1/ops/inbound-shipments/{shipmentId}/receive` | Record the receipt: received count per line, number of packages arrived, optional per-package flags. Only from `SUBMITTED`. **Idempotency-Key required** | Worker, Manager |
| POST | `/api/v1/ops/inbound-shipments/{shipmentId}/inspect` | Record the inspection: per line accepted/rejected, reason codes (+ note for `OTHER`), attachment IDs (max 10 per line); quarantine location. For SERIALIZED lines an optional **ordered** `units[]` (one entry per received unit: `outcome`, optional `manufacturerSerial`, optional rejection `reasonCode`); the generated barcodes come back in the same order (phase-4 decision TL-31). accepted + rejected must equal received. Returns generated unit barcodes for label printing. Only from `RECEIVED`. **Idempotency-Key required** | Worker, Manager |
| POST | `/api/v1/ops/inbound-shipments/{shipmentId}/put-aways` | Record a (partial) put away: location per quantity or per unit barcode. Only from `INSPECTED`. No `version` needed (row lock). **Idempotency-Key required** | Worker, Manager |
| POST | `/api/v1/ops/inbound-shipments/{shipmentId}/cancel` | Cancel a submitted shipment that will not arrive: `reasonCode` **required** (`NOT_ARRIVED`, `SELLER_REQUEST`, `DAMAGED_IN_TRANSIT`, `OTHER`; seller-visible) plus optional staff-only `note` (max 1,000; never in seller views or events) (phase-4 decisions PO-4, TL-33) | Manager, Admin |

Task assignment is **not a lock** (product owner decision): any in-scope worker or manager may receive, inspect and put away; only the warehouse boundary is enforced, and the audit log records who did the work.

## Events

Published (topic `inbound.inbound-shipment.events`, key `shipmentId`):

| Event | When |
|---|---|
| `InboundShipmentSubmitted` | Seller submits |
| `InboundShipmentCancelled` | Seller or manager cancels |
| `InboundShipmentReceived` | Receipt recorded |
| `InboundShipmentInspected` | Inspection recorded |
| `InboundPutAwayRecorded` | Each (partial) put away |
| `InboundShipmentCompleted` | All accepted items placed, or inspection accepted nothing |

Consumed:

| Event | From | Reaction |
|---|---|---|
| `ProductCreated/Updated/Deactivated/Reactivated` | catalog | Product read model |
| `WarehouseCreated/Updated/Deactivated` | warehouse | Warehouse read model (address, default-for-inbound, active) |
| `LocationCreated/Updated/Deactivated` | warehouse | Location read model |

## Dependencies

| Type | Target | Purpose |
|---|---|---|
| Sync | attachment-service `POST /internal/v1/attachment-validations` | On inspect: attachment IDs exist and belong to the shipment's seller |
| Async | catalog, warehouse | Read models |
| Async consumers | warehouse (tasks), inventory (stock, quarantine), catalog (tracking-mode lock), attachment (link), activity (notifications) | — |

Read models: product summary (catalog), warehouse summary and location summary (warehouse). Backfill via `/internal/v1/products`, `/internal/v1/warehouses`, `/internal/v1/locations`.

## Critical actions (audit)

`INBOUND_SHIPMENT_SUBMITTED`, `INBOUND_SHIPMENT_CANCELLED`, `INBOUND_RECEIPT_RECORDED`, `INSPECTION_COMPLETED`, `PUT_AWAY_RECORDED`. Audit events carry `warehouseId`.

## Domain error codes

`PRODUCT_INACTIVE`, `PRODUCT_NOT_FOUND`, `DUPLICATE_PRODUCT_LINE`, `EXPECTED_ARRIVAL_DATE_REQUIRED`, `TOO_MANY_UNITS` (over 2,000 per SERIALIZED line), `REJECTION_NOTE_REQUIRED`, `NO_RECEIVING_WAREHOUSE` (`422`; no active default-for-inbound warehouse is configured), `INSPECTION_QUANTITY_MISMATCH`, `PUT_AWAY_EXCEEDS_ACCEPTED`, `INVALID_LOCATION`, `INVALID_ATTACHMENT`, `UNKNOWN_UNIT_BARCODE`.

Problem details for sellers never mention warehouses or locations.
