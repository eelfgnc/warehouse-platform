# Record packing of an order

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-011` |
| Service(s) | `fulfillment-service`, `attachment-service` (synchronous photo validation), `frontend` (ops packing screen) |
| Actors | Warehouse Worker, Warehouse Manager |
| Goal | The worker records the parcel's weight and dimensions and optionally up to 10 packing photos; the order becomes `PACKED` and is ready to ship. |

## Preconditions

- The order is `PICKED` and its warehouse is in the caller's `warehouse_ids`.
- Packing photos, if any, were uploaded beforehand to attachment-service for the order's seller (UC-ATTACHMENT-001).

## Trigger

`POST /api/v1/ops/fulfillment-orders/{orderId}/pack`. Body: `version`, `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `attachmentIds[]` (optional). `Idempotency-Key` accepted, not required.

## Main flow

1. The worker uploads packing photos (optional), weighs and measures the parcel and submits the form.
2. The service loads the order within scope, checks status `PICKED` and `version`, and validates the body.
3. If `attachmentIds` is not empty, the service calls attachment-service `POST /internal/v1/attachment-validations` with the order's `sellerId` and the IDs (caller's token forwarded). All IDs are reported valid.
4. In one transaction the service:
   - stores parcel weight and dimensions, `packed_at`, `packed_by`, `status = PACKED`, `version + 1`;
   - stores one `parcel_attachment` row per ID (`position` = request order, 1-based);
   - writes `fulfillment.FulfillmentOrderPacked.v1` and audit `ORDER_PACKED` to the outbox.
5. The service returns `200` with the staff-view order.
6. inventory-service sets units `PACKED`; warehouse-service completes the `PACKING` task; attachment-service marks the photos linked (UC-ATTACHMENT-005).

```mermaid
sequenceDiagram
    actor W as Worker
    participant F as fulfillment-service
    participant AT as attachment-service
    participant K as Kafka
    W->>F: POST /ops/fulfillment-orders/{id}/pack {version, parcel, attachmentIds}
    F->>F: scope, status PICKED, version, field validation
    opt attachmentIds not empty
        F->>AT: POST /internal/v1/attachment-validations {sellerId, ids}
        AT-->>F: per-id valid
    end
    F->>F: tx: PACKED, parcel, parcel_attachment, outbox (Packed, audit)
    F-->>W: 200 order
    F--)K: FulfillmentOrderPacked (inventory, warehouse, attachment)
```

## Alternative flows

- **A1 — No photos:** attachment-service is not called.
- **A2 — Replay with the same `Idempotency-Key`:** stored response returned.

## Error flows

- **E1 — More than 10 attachment IDs:** `422` `TOO_MANY_ATTACHMENTS`; attachment-service is not called.
- **E2 — At least one attachment invalid** (unknown, deleted, or of another seller): `422` `INVALID_ATTACHMENT`, `errors[]` lists the invalid `attachmentIds[i]`; nothing stored.
- **E3 — attachment-service unavailable:** `503` `SERVICE_UNAVAILABLE`; nothing stored.
- **E4 — Status not `PICKED`:** `409` `INVALID_STATE_TRANSITION`.
- **E5 — `version` mismatch:** `409` `CONCURRENT_MODIFICATION`.
- **E6 — Missing or non-positive weight/dimension, weight above 1 000 000 g or a dimension above 3 000 mm, duplicate attachment IDs, missing `version`:** `422` `VALIDATION_FAILED`.
- **E9 — Same `Idempotency-Key` while the first request is still running:** `409` `IDEMPOTENCY_KEY_IN_PROGRESS`; reused with a different body: `422` `IDEMPOTENCY_KEY_REUSED`.
- **E7 — Order outside scope:** `404` `RESOURCE_NOT_FOUND`.
- **E8 — Missing/invalid token:** `401`. `SELLER`, `ADMIN`: `403`.

## Business rules

- **BR-1:** One order = one parcel in v1.
- **BR-2:** Weight (grams) and length, width, height (millimetres) are required positive integers; weight at most 1 000 kg (`1 000 000` g), each dimension at most 300 cm (`3 000` mm) (TL-12).
- **BR-3:** Packing photos are optional, at most **10** per order, each ID at most once.
- **BR-4:** Photos must belong to the order's seller; attachment-service validates this (staff upload photos with the seller's ID).
- **BR-5:** Only IDs are stored; the meaning "packing photo" lives in fulfillment-service.
- **BR-6:** Each request makes at most one synchronous call (attachment validation).
- **BR-7:** Assignment is not a lock: any in-scope worker or manager may pack.
- **BR-8:** Packing photos are visible to the seller (PO-2): the seller order detail exposes them as `packingAttachmentIds` (UC-FULFILLMENT-002) and the seller may download them (UC-ATTACHMENT-002). Weight and dimensions stay staff-only.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required, equals current | `422` `VALIDATION_FAILED` / `409` `CONCURRENT_MODIFICATION` |
| `weightGrams` | Required integer, 1–1 000 000 | `422` `VALIDATION_FAILED` |
| `lengthMm`, `widthMm`, `heightMm` | Required integers, 1–3 000 | `422` `VALIDATION_FAILED` |
| `attachmentIds` | Optional; max 10 | `422` `TOO_MANY_ATTACHMENTS` |
| `attachmentIds` | UUIDs, no duplicates | `422` `VALIDATION_FAILED` |
| `attachmentIds` | All valid for the order's seller | `422` `INVALID_ATTACHMENT` |
| Status | `PICKED` | `409` `INVALID_STATE_TRANSITION` |

## Data created or changed

- `fulfillment_order`: parcel columns, `packed_at`, `packed_by`, `status`, `updated_*`, `version`.
- `parcel_attachment`: 0–10 rows.
- `outbox_event`; `idempotency_record` if a key was sent.
- attachment-service: `last_validated_at` of the validated attachments (its own data).

## Events published / consumed

- Published: `fulfillment.FulfillmentOrderPacked.v1`: common fields, `unitIds[]` (all units of the order), `parcel` (`weightGrams`, `lengthMm`, `widthMm`, `heightMm`), `attachmentIds[]`, `packedByUserId`, `packedAt`. Consumers: inventory-service, warehouse-service, attachment-service.
- Published: `audit.AuditRecorded.v1` (`ORDER_PACKED`).

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` within scope. Others `403`.

## Audit and traceability

- Audit action `ORDER_PACKED`: actor = caller, `sellerId`, `warehouseId`, resource `FULFILLMENT_ORDER` / `orderId`, `details`: `orderNumber`, parcel weight and dimensions, photo count. Seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-12 (weight ≤ 1 000 kg, dimensions ≤ 300 cm, max 10 photos), TL-5 (`INVALID_ATTACHMENT` is a business-rule violation → `422`) and PO-2 (sellers see packing photos).

## Acceptance criteria

- [ ] Packing a `PICKED` order with valid parcel data and 2 valid photos returns `200`, status `PACKED`, stores both attachment IDs in order, and writes `FulfillmentOrderPacked` with `attachmentIds` and an `ORDER_PACKED` audit event.
- [ ] 11 attachment IDs return `422 TOO_MANY_ATTACHMENTS` without calling attachment-service.
- [ ] An attachment of another seller returns `422 INVALID_ATTACHMENT` and nothing is stored.
- [ ] Packing without photos does not call attachment-service.
- [ ] attachment-service down returns `503` and the order stays `PICKED`.
- [ ] Packing a `PICKING` order returns `409 INVALID_STATE_TRANSITION`.
- [ ] `weightGrams = 0`, `weightGrams = 1000001` or `lengthMm = 3001` returns `422 VALIDATION_FAILED`.
- [ ] After packing, the seller order detail lists the photo IDs in `packingAttachmentIds`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
