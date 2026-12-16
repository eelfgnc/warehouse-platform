# View own fulfillment orders (seller view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-002` |
| Service(s) | `fulfillment-service`, `frontend` (seller order list and order detail) |
| Actors | Seller, Admin (read-only support) |
| Goal | The seller follows the status of their orders (standard and return-to-seller), including hold reasons, cancellation and the tracking number after shipping, without seeing any warehouse data. |

## Preconditions

- The caller is authenticated with role `SELLER` (with `seller_id` claim) or `ADMIN`.

## Trigger

- `GET /api/v1/fulfillment-orders` (list) or `GET /api/v1/fulfillment-orders/{orderId}` (detail).

## Main flow

1. The seller opens the order list. The frontend calls `GET /api/v1/fulfillment-orders` with optional filters `status` (repeatable = OR), `type` (`STANDARD`, `RETURN_TO_SELLER`), `q`, `createdFrom`, `createdTo`, and `page`, `size`, `sort`.
2. The service restricts the query to `seller_id = <token seller_id>` and applies the filters.
3. The service returns a page of order summaries (newest first by default): `id`, `orderNumber`, `type`, `status`, `externalOrderReference`, `salesChannel`, recipient `name` and `country`, line count, `createdAt`, `updatedAt`, `version`.
4. The seller opens an order. The frontend calls `GET /api/v1/fulfillment-orders/{orderId}`.
5. The service loads the order with `id = orderId AND seller_id = <token seller_id>` and returns the seller-view detail:
   - `id`, `orderNumber`, `type`, `status`, `externalOrderReference`, `salesChannel`, `version`, `createdAt`, `updatedAt`;
   - `recipient` (name, phone, e-mail, address);
   - `lines[]` (`lineId`, `productId`, `sku`, `productName`, `trackingMode`, `quantity`);
   - while `ON_HOLD`: `holdReason` (`INSUFFICIENT_STOCK`, `PRODUCT_INACTIVE`), `holdShortages[]` (`productId`, `sku`, `requested`, `availableTotal`, `reason`: `INSUFFICIENT_STOCK`, `NOT_IN_SINGLE_WAREHOUSE`, `PRODUCT_INACTIVE`; TL-32), `heldAt`, and `reservationAttempts`;
   - step timestamps: `readyForPickingAt`, `pickingStartedAt`, `pickedAt`, `packedAt`, `shippedAt`;
   - once packed: `packingAttachmentIds[]` (packing photo IDs; the seller downloads them from attachment-service, UC-ATTACHMENT-002);
   - once `SHIPPED`: `carrier`, `trackingNumber` (the current values, including a correction made with UC-FULFILLMENT-014);
   - once `CANCELLED`: `cancelledAt`, `cancelledFromStatus`, `cancellationReason` (seller's own text), `cancellationReasonCode` (staff cancellations: `ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER`; TL-33, TL-36; the UI shows a fixed seller text per code; the staff-only note is never shown), `cancelledByRole` (`SELLER`, `WAREHOUSE_MANAGER`, `ADMIN`).

```mermaid
sequenceDiagram
    actor S as Seller
    participant G as Gateway
    participant F as fulfillment-service
    S->>G: GET /api/v1/fulfillment-orders?status=ON_HOLD
    G->>F: forward (JWT)
    F->>F: WHERE seller_id = token seller_id AND filters
    F-->>S: 200 page of order summaries (no warehouse data)
    S->>G: GET /api/v1/fulfillment-orders/{orderId}
    G->>F: forward (JWT)
    F-->>S: 200 seller-view detail
```

## Alternative flows

- **A1 — Admin support view:** an `ADMIN` caller sees orders of all sellers and may filter with `sellerId`. The schema is the same seller-safe schema (staff details are in UC-FULFILLMENT-009).
- **A2 — Search with `q`:** `q` matches the order number exactly (normalised to upper case, e.g. `fo-00000123` matches `FO-00000123`) **or** the external order reference exactly. No partial search in v1.
- **A3 — Empty result:** `200` with `content: []`.

## Error flows

- **E1 — Order does not exist or belongs to another seller:** `404` `RESOURCE_NOT_FOUND` (existence is not revealed).
- **E2 — Invalid query parameter** (unknown `status`/`type` value, bad date format, `size` > 100, unsupported sort field): `400` `VALIDATION_FAILED`.
- **E3 — Missing/invalid token:** `401` `UNAUTHENTICATED`. `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER`: `403` `ACCESS_DENIED` (staff use UC-FULFILLMENT-009).

## Business rules

- **BR-1:** The seller view contains **no warehouse data**: no `warehouseId`, location, pick list, unit barcodes, picking task, staff user IDs or reservation ID. This also applies to problem details.
- **BR-2:** A `SELLER` caller sees only orders with their own `seller_id` (from the token). A `sellerId` query parameter sent by a seller is ignored.
- **BR-3:** Return-to-seller (`RS-`) orders of the seller are included and can be filtered with `type`.
- **BR-4:** Carrier and tracking number are shown only once the order is `SHIPPED`.
- **BR-5:** Who cancelled is shown only as a role (`cancelledByRole`), never as a user ID.
- **BR-6:** Collections are paginated (`page` default 0, `size` default 20, max 100). Default sort `createdAt,desc`.
- **BR-7:** `createdFrom` is inclusive and `createdTo` exclusive.
- **BR-8:** Recipient personal data is returned only to the owning seller (and Admin); it is never logged.
- **BR-9:** Packing photos are seller-visible (PO-2): the detail exposes `packingAttachmentIds` (empty `[]` until packed or if no photo was taken). Parcel weight and dimensions stay staff-only.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status` | Values of the order status enum | `400` `VALIDATION_FAILED` |
| `type` | `STANDARD` or `RETURN_TO_SELLER` | `400` `VALIDATION_FAILED` |
| `createdFrom`, `createdTo` | ISO-8601 instants | `400` `VALIDATION_FAILED` |
| `page`, `size` | `page >= 0`, `1 <= size <= 100` | `400` `VALIDATION_FAILED` |
| `sort` | Allowed field `createdAt` with `asc`/`desc` | `400` `VALIDATION_FAILED` |
| `sellerId` | UUID; used only for `ADMIN` callers | `400` `VALIDATION_FAILED` |
| `orderId` (path) | UUID | `400` `VALIDATION_FAILED` |

## Data created or changed

- None (read-only).

## Events published / consumed

- None.

## Authorization

- `SELLER`: own orders only.
- `ADMIN`: all orders, read-only in this view, optional `sellerId` filter.
- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`: `403`.

## Audit and traceability

- Reads are not audited. `X-Correlation-Id` is returned.

## Open decisions

- Resolved: see phase-4-decisions.md TL-13 (allowed sort field `createdAt`, default `createdAt,desc`) and PO-2 (`packingAttachmentIds` in the seller detail).
- The exact field set of the list summary is not fixed in the design documents; the list above is a proposal (it deliberately omits recipient phone, e-mail and address).

## Acceptance criteria

- [ ] A seller sees only their own orders in the list; orders of another seller never appear, even with a `sellerId` parameter.
- [ ] `GET` on another seller's order returns `404 RESOURCE_NOT_FOUND`.
- [ ] Neither the list nor the detail response contains `warehouseId`, location codes, unit barcodes, pick list, reservation ID or staff user IDs, in any order status (verified by schema test of the seller OpenAPI).
- [ ] An `ON_HOLD` order shows `holdReason` and `holdShortages` with SKU, `requested`, `availableTotal` and per-product `reason`, and no warehouse data.
- [ ] A `SHIPPED` order shows `carrier` and `trackingNumber`; an order not yet shipped shows neither.
- [ ] A packed order with photos shows their IDs in `packingAttachmentIds`; an order not yet packed returns `packingAttachmentIds: []`.
- [ ] A cancelled order shows `cancelledByRole` but no canceller user ID.
- [ ] `q=fo-00000123` finds order `FO-00000123`; `q` equal to an external reference finds all orders of the caller with that reference.
- [ ] Filtering by `status=ON_HOLD&status=AWAITING_RESERVATION` returns orders in either status.
- [ ] An Admin can list orders of any seller and filter by `sellerId`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
