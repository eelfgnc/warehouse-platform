# Record inspection of an inbound shipment

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-009` |
| Service(s) | `inbound-service`, `attachment-service` (sync validation), `frontend` |
| Actors | Warehouse Worker, Warehouse Manager |
| Goal | Staff record, per line, how many received units are accepted and rejected (with reasons, photos and a quarantine location). For SERIALIZED products a warehouse barcode is generated per unit and returned for label printing. Accepted goods proceed to put away; rejected goods go to quarantine. |

## Preconditions

- The caller has role `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` with the shipment's warehouse in `warehouse_ids`.
- The shipment has status `RECEIVED`; the client holds its `version`.
- Photos, if any, were uploaded beforehand to attachment-service for the shipment's seller (`POST /api/v1/attachments` with `sellerId`), yielding attachment IDs.
- If anything is rejected, an active location of type `QUARANTINE` exists in the shipment's warehouse.

## Trigger

`POST /api/v1/ops/inbound-shipments/{shipmentId}/inspect` with an `Idempotency-Key` header.

## Main flow

1. The worker inspects every received unit and enters per line: accepted quantity, rejected quantity, rejection reasons (code + quantity + note), photo attachment IDs; for SERIALIZED lines optional per-unit data (manufacturer serial, outcome, per-unit reason); and one quarantine location for the shipment if anything is rejected.
2. The frontend sends `{ version, quarantineLocationId?, lines: [{ lineId, acceptedQuantity, rejectedQuantity, rejections: [{ reasonCode, quantity, note? }], attachmentIds: [], units?: [{ outcome, manufacturerSerial?, reasonCode? }] }] }`. For SERIALIZED lines `units[]` is an **ordered** array with one entry per received unit, in the order the worker labels the units (TL-31): `outcome` (`ACCEPTED`/`REJECTED`), optional `manufacturerSerial`, optional `reasonCode` (rejected units only).
3. inbound-service handles the idempotency key, loads the shipment within scope with a row lock, checks status `RECEIVED` and `version`.
4. It validates quantities, reasons, units and the quarantine location against the location read model (Validations).
5. If any attachment IDs are present, it calls attachment-service `POST /internal/v1/attachment-validations` (forwarding the user token) with the shipment's `sellerId` and all IDs; every ID must be valid.
6. In one transaction it:
   - sets per line `acceptedQuantity`, `rejectedQuantity`, stores rejection rows and attachment links;
   - for every SERIALIZED line creates exactly `receivedQuantity` unit records **in `units[]` order** (`unit_index` = position), each with a new UUIDv7 `unitId` and a new barcode `IU` + 10 digits, outcome `ACCEPTED` or `REJECTED`, optional manufacturer serial and per-unit reason;
   - sets `quarantineLocationId` (if anything rejected), `inspectedAt`, `inspectedByUserId`;
   - sets status `INSPECTED` if at least one unit was accepted, otherwise `COMPLETED` (A2); `version + 1`;
   - writes `inbound.InboundShipmentInspected.v1` and audit `INSPECTION_COMPLETED` to the outbox (plus `InboundShipmentCompleted` in A2);
   - completes the idempotency record with the response (including all generated barcodes).
7. It returns `200 OK` with the staff view, including per SERIALIZED line the generated units (`index`, unit ID, barcode, outcome, manufacturer serial, reason code) for label printing, **in the same order as the request's `units[]`**: response unit `i` belongs to request unit `i` (TL-31).
8. Asynchronously: inventory-service creates one quarantine lot per line with rejected units (UC-INVENTORY-012); warehouse-service completes the INSPECTION task and creates the PUT_AWAY task; attachment-service links the photos.

```mermaid
sequenceDiagram
    actor W as Worker/Manager
    participant IN as inbound-service
    participant AT as attachment-service
    participant DB as inbound DB
    participant K as Kafka
    W->>IN: POST /ops/inbound-shipments/{id}/inspect [Idempotency-Key]
    IN->>DB: idempotency; load in scope FOR UPDATE; check RECEIVED + version
    IN->>IN: validate quantities, reasons, units, quarantine location
    opt attachment IDs present
        IN->>AT: POST /internal/v1/attachment-validations {sellerId, ids}
        AT-->>IN: validity per ID
    end
    IN->>DB: results, rejections, units + IU barcodes, status; outbox: Inspected + audit
    IN-->>W: 200 OK (generated unit barcodes for labels)
    DB--)K: InboundShipmentInspected (inventory: quarantine lots; warehouse: PUT_AWAY task; attachment: link)
```

## Alternative flows

- **A1 — Nothing rejected:** `quarantineLocationId` may be omitted; no quarantine lot will be created.
- **A2 — Nothing accepted (all lines `acceptedQuantity = 0`):** status goes directly to `COMPLETED`, `completed_at` and `completed_by_user_id` (= inspector) are stored, and `InboundShipmentCompleted` is written in the same transaction after `InboundShipmentInspected`, **without** `completedByUserId` (events.md, TL-8). No put away follows.
- **A3 — Line with `receivedQuantity = 0`:** accepted = rejected = 0; no reasons, no units.
- **A4 — SERIALIZED line without `units[]`:** the service generates `acceptedQuantity` units with outcome `ACCEPTED` followed by `rejectedQuantity` units with outcome `REJECTED`, without serials or per-unit reasons, and returns them in that order (TL-31).
- **A5 — Idempotent replay:** the same key and body return the stored response with the **same** barcodes; no new barcodes are generated.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `SELLER` or `ADMIN`:** `403 ACCESS_DENIED`.
- **E3 — Shipment not found, still `DRAFT` (PO-8) or outside scope:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Status not `RECEIVED`:** `409 INVALID_STATE_TRANSITION`.
- **No shipment-wide unit limit here (TL-12a):** the 5,000 serialized units are checked before and at receipt; a shipment received before the limit is inspected as a whole.
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E6 — Idempotency problems:** missing key `400 VALIDATION_FAILED` (TL-1), reused with other body `422 IDEMPOTENCY_KEY_REUSED`, in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS` (TL-2).
- **E7 — accepted + rejected ≠ received for a line:** `422 INSPECTION_QUANTITY_MISMATCH`.
- **E8 — Sum of rejection quantities ≠ rejected quantity, rejected > 0 without reasons, duplicate reason code on a line, unknown reason code:** `422 VALIDATION_FAILED`.
- **E9 — Reason `OTHER` without a non-blank note:** `422 REJECTION_NOTE_REQUIRED`.
- **E10 — Something rejected but no `quarantineLocationId`, or the location is unknown, inactive, not of type `QUARANTINE`, or in another warehouse:** `422 INVALID_LOCATION`.
- **E11 — An attachment ID does not exist, belongs to another seller or is deleted:** `422 INVALID_ATTACHMENT` (field error on the line's `attachmentIds[j]`).
- **E12 — attachment-service unavailable or times out:** `503 SERVICE_UNAVAILABLE`; nothing is recorded; the client may retry with the same key.
- **E13 — Per-unit data inconsistent (number of units ≠ received, outcome counts ≠ accepted/rejected, per-unit reason on an accepted unit, per-unit reason not among the line's rejection codes, per-unit reasons of one code exceed that code's quantity, duplicate manufacturer serial within a line, units given for a QUANTITY line):** `422 VALIDATION_FAILED`.
- **E14 — Missing line / unknown `lineId` / duplicate line:** `422 VALIDATION_FAILED`.
- **E15 — More than 10 attachment IDs on a line, or a duplicate ID on a line:** `422 VALIDATION_FAILED`; attachment-service is not called (TL-12).

## Business rules

- **BR-1:** Inspection is recorded once, only from `RECEIVED`. Every received unit is inspected: per line `acceptedQuantity + rejectedQuantity = receivedQuantity`.
- **BR-2:** Rejection reasons use the shared codes `DAMAGED`, `DEFECTIVE`, `WRONG_ITEM`, `EXPIRED`, `MISSING_PARTS`, `NOT_LABELED`, `OTHER`; each code at most once per line with a quantity > 0; the quantities sum to the rejected quantity; a note (max 1,000 characters) is required for `OTHER` and optional otherwise.
- **BR-3:** One quarantine location (active, type `QUARANTINE`, in the shipment's warehouse) for the whole shipment is required if anything is rejected.
- **BR-4:** Photos are optional, at most **10 per line** (TL-12), referenced by attachment IDs that must exist, belong to the shipment's seller and not be deleted (validated synchronously with attachment-service; one call per request at most).
- **BR-5:** For SERIALIZED lines a warehouse barcode is generated **per unit, for accepted and rejected units**: format `IU` + 10 zero-padded digits from a global sequence (e.g. `IU0000012345`), globally unique, never reused. The unit's UUIDv7 `unitId` and barcode are adopted by inventory-service as the unit identity.
- **BR-6:** A manufacturer serial (max 100 characters) may be recorded per unit; it must be unique within the line.
- **BR-7:** A rejected SERIALIZED unit may carry its own reason code, which must be one of the line's rejection codes; the number of units per code may not exceed that code's quantity.
- **BR-8:** The generated barcodes are returned in the response for label printing; a replay returns the same barcodes.
- **BR-9:** If nothing is accepted on any line, the shipment completes at inspection (no put away).
- **BR-10:** Only accepted items will enter sellable inventory (through put away); rejected items go to quarantine (inventory-service), never into available stock.
- **BR-11:** Any in-scope worker or manager may inspect (assignment is not a lock).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required, equals stored | `422 VALIDATION_FAILED` / `409 CONCURRENT_MODIFICATION` |
| `lines` | One entry per shipment line | `422 VALIDATION_FAILED` |
| `acceptedQuantity`, `rejectedQuantity` | Integers ≥ 0, sum = `receivedQuantity` | `422 INSPECTION_QUANTITY_MISMATCH` |
| `rejections[]` | Required when rejected > 0; codes from the shared list, unique per line; quantities > 0 summing to rejected | `422 VALIDATION_FAILED` |
| `rejections[].note` | Required non-blank for `OTHER`; max 1,000 chars | `422 REJECTION_NOTE_REQUIRED` / `422 VALIDATION_FAILED` |
| `quarantineLocationId` | Required if any rejected > 0; active `QUARANTINE` location in the shipment's warehouse | `422 INVALID_LOCATION` |
| `attachmentIds[]` | Max 10 per line, no duplicates | `422 VALIDATION_FAILED` |
| `attachmentIds[]` | UUIDs; valid per attachment-service for the shipment's seller | `422 INVALID_ATTACHMENT` |
| `units[]` (SERIALIZED only) | Optional ordered array; if present: count = received; outcome counts = accepted/rejected; each `outcome` `ACCEPTED` or `REJECTED` | `422 VALIDATION_FAILED` |
| `units[].manufacturerSerial` | Optional, max 100, unique within the line | `422 VALIDATION_FAILED` |
| `units[].reasonCode` | Only on `REJECTED` units; one of the line's rejection codes; per-code count ≤ code quantity | `422 VALIDATION_FAILED` |

## Data created or changed

- `inbound_shipment`: `status` (`INSPECTED` or `COMPLETED`), `inspected_at`, `inspected_by_user_id`, `quarantine_location_id`, (A2) `completed_at`, `completed_by_user_id`, `version + 1`.
- `inbound_shipment_line`: `accepted_quantity`, `rejected_quantity`.
- `inbound_line_rejection`, `inbound_line_attachment`: new rows.
- `inbound_unit`: one row per unit of each SERIALIZED line (barcode from `inbound_unit_barcode_seq`, `unit_index` = request position).
- `outbox_event`: `InboundShipmentInspected`, (A2) `InboundShipmentCompleted`, `AuditRecorded`. `idempotency_record` (response with barcodes).

## Events published / consumed

- **Published `inbound.InboundShipmentInspected.v1`:** common fields; `lines[]` with `lineId`, `productId`, `sku`, `trackingMode`, `acceptedQuantity`, `rejectedQuantity`, `acceptedUnits[]` (`unitId`, `barcode`, `manufacturerSerial`), `rejectedUnits[]` (+ optional `reasonCode`), `rejections[]` (`reasonCode`, `quantity`, `note`), `attachmentIds[]`; `quarantineLocationId` (if anything rejected), `inspectedByUserId`, `inspectedAt`. Consumers: inventory-service (quarantine lots), warehouse-service (tasks), attachment-service (links).
- **Published `inbound.InboundShipmentCompleted.v1`** (A2 only): `lines[]` with all quantities and `putAwayQuantity = 0`, `completedAt`; `completedByUserId` is **absent** because nothing was put away (events.md, TL-8).
- **Published `audit.AuditRecorded.v1`:** `INSPECTION_COMPLETED`.

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` within `warehouse_ids`. Seller, Admin → `403`.

## Audit and traceability

- Audit `INSPECTION_COMPLETED`: actor = staff `sub`, `sellerId`, `warehouseId`, `details` = `{ shipmentNumber, lines: [{ sku, acceptedQuantity, rejectedQuantity, rejections: [{ reasonCode, quantity }] }] }` (no location in details, since sellers see this action). Seller-visible with role only.

## Open decisions

- Resolved: see phase-4-decisions.md TL-31 (former OD-1: ordered `units[]` per SERIALIZED line; barcodes returned in the same order; without `units[]` accepted units first, then rejected).
- Resolved: see phase-4-decisions.md TL-12 (former OD-2, max 10 photos per line, `422 VALIDATION_FAILED`), TL-8 (former OD-3, `completedByUserId` absent in A2 as events.md defines) and TL-1/TL-2 (idempotency header errors).
- **OD-4:** Can photos be attached per unit (SERIALIZED) or only per line? Documents only define per-line attachment IDs; this use case assumes per line.

## Acceptance criteria

- [ ] Inspecting a `RECEIVED` shipment with valid data returns `200`; status becomes `INSPECTED` when something was accepted, `COMPLETED` when nothing was accepted.
- [ ] For a SERIALIZED line with 5 received units (3 accepted, 2 rejected), exactly 5 unit records with distinct barcodes matching `^IU[0-9]{10}$` are created and returned, 3 `ACCEPTED` and 2 `REJECTED`.
- [ ] A replay with the same `Idempotency-Key` returns identical barcodes in the same order and creates no new units.
- [ ] With `units = [{ACCEPTED, serial "S1"}, {REJECTED, reasonCode DAMAGED}, {ACCEPTED, serial "S2"}]`, the response lists three units in that order: unit 0 `ACCEPTED` with `S1`, unit 1 `REJECTED` with `DAMAGED`, unit 2 `ACCEPTED` with `S2`, each with its generated barcode.
- [ ] `units[]` with 4 entries for a line with `receivedQuantity = 3`, or with 2 `ACCEPTED` entries when `acceptedQuantity = 1`, returns `422 VALIDATION_FAILED`.
- [ ] A `reasonCode` on an `ACCEPTED` unit, or a code that is not among the line's `rejections`, returns `422 VALIDATION_FAILED`.
- [ ] Without `units[]`, a line with 2 accepted and 1 rejected returns two `ACCEPTED` units followed by one `REJECTED` unit.
- [ ] accepted + rejected ≠ received returns `422 INSPECTION_QUANTITY_MISMATCH`.
- [ ] Reason `OTHER` without a note returns `422 REJECTION_NOTE_REQUIRED`.
- [ ] Rejections without a quarantine location, or with a `STORAGE` location, an inactive location or a location of another warehouse, return `422 INVALID_LOCATION`.
- [ ] An attachment ID of another seller returns `422 INVALID_ATTACHMENT`; when attachment-service is down the request returns `503` and nothing is stored.
- [ ] No attachment-service call is made when the request contains no attachment IDs.
- [ ] 11 attachment IDs on one line return `422 VALIDATION_FAILED` without calling attachment-service.
- [ ] In the nothing-accepted case, `InboundShipmentCompleted` has no `completedByUserId`, while the shipment stores the inspector as `completed_by_user_id`.
- [ ] `InboundShipmentInspected` and the `INSPECTION_COMPLETED` audit event are written in the same transaction; in the nothing-accepted case `InboundShipmentCompleted` is written as well.
- [ ] Inspecting a shipment that is not `RECEIVED` returns `409 INVALID_STATE_TRANSITION`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
