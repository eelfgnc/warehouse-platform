# Create a standard fulfillment order

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-001` |
| Service(s) | `fulfillment-service` (owner), `inventory-service` (synchronous availability pre-check), `frontend` (seller order form) |
| Actors | Seller |
| Goal | After a sale on an external marketplace, the seller creates a shipping request. The order is accepted only if one warehouse can ship it completely; it is then queued for reservation by inventory-service. |

## Preconditions

- The caller is authenticated with role `SELLER` and has a `seller_id` claim.
- The products in the order exist in fulfillment-service's product read model (`product_summary`, fed by catalog events, see UC-FULFILLMENT-013), belong to the caller's seller and are active.
- inventory-service's `POST /internal/v1/availability-checks` is reachable.

## Trigger

The seller submits the order form: `POST /api/v1/fulfillment-orders` with a required `Idempotency-Key` header.

## Main flow

1. The seller sends the request body:
   - `externalOrderReference` (optional): marketplace order reference;
   - `salesChannel` (optional): free text, e.g. "Etsy";
   - `recipient`: `name`, `phone`, `email`, `address` (`line1`, `line2`, `city`, `postalCode`, `region`, `country`);
   - `lines[]`: `productId`, `quantity`.
   The request has **no warehouse field**.
2. The service checks the `Idempotency-Key` (BR-9). If the same key and body were already completed, the stored `201` response is returned without a second execution.
3. The service validates the body (see Validations) and each line against `product_summary`: the product exists, belongs to the caller's seller, and is active; each product appears in only one line.
4. The service commits an `IN_PROGRESS` idempotency record in its own short transaction (no transaction stays open during the HTTP call).
5. The service calls `POST /internal/v1/availability-checks` on inventory-service, forwarding the seller's token, with the seller ID, the recipient country and the lines (product + quantity).
6. inventory-service answers `fulfillable = true`.
7. In **one transaction** the service:
   - generates the order ID (UUIDv7) and the order number `FO-` + 8 digits from the sequence shared with `RS-` numbers;
   - stores the order with type `STANDARD`, status `AWAITING_RESERVATION`, `reservation_attempts = 1`, `created_by` = caller `sub`;
   - stores the recipient and the lines with a snapshot of `sku`, product name and tracking mode from `product_summary` (`line_no` = 1-based request order);
   - writes `fulfillment.FulfillmentOrderCreated.v1` and the audit event `FULFILLMENT_ORDER_CREATED` to the outbox;
   - marks the idempotency record `COMPLETED` with the response.
8. The service returns `201 Created` with a `Location: /api/v1/fulfillment-orders/{orderId}` header and the seller-view order (see UC-FULFILLMENT-002).
9. Asynchronously, inventory-service reserves stock and answers with `InventoryReserved` or `InventoryReservationFailed` (UC-FULFILLMENT-005, UC-FULFILLMENT-006).

```mermaid
sequenceDiagram
    actor S as Seller
    participant G as Gateway
    participant F as fulfillment-service
    participant I as inventory-service
    participant K as Kafka
    S->>G: POST /api/v1/fulfillment-orders [Idempotency-Key]
    G->>F: forward (JWT)
    F->>F: idempotency lookup, validate body and lines (product_summary)
    F->>F: commit idempotency record IN_PROGRESS
    F->>I: POST /internal/v1/availability-checks (seller token)
    alt fulfillable
        I-->>F: fulfillable = true
        F->>F: tx: order AWAITING_RESERVATION, recipient, lines, outbox (Created + audit), idempotency COMPLETED
        F-->>S: 201 Created + Location
        F--)K: FulfillmentOrderCreated (relay)
    else not fulfillable
        I-->>F: fulfillable = false + shortages
        F->>F: delete idempotency record
        F-->>S: 422 INSUFFICIENT_STOCK
    end
```

## Alternative flows

- **A1 — Replay with the same key and body:** the stored `201` response (same order ID, same `Location`) is returned; no second order, no event.
- **A2 — Duplicate external reference:** another order of the same seller already has the same `externalOrderReference`. The order is created anyway (duplicates are allowed).
- **A3 — Retry after a business error:** after a `4xx` (e.g. `INSUFFICIENT_STOCK`) the idempotency record is deleted, so the seller may resend with the same key once the cause is fixed.

## Error flows

- **E1 — Missing `Idempotency-Key`:** `400` `VALIDATION_FAILED` (`errors[].field = "Idempotency-Key"`); nothing is stored (TL-1).
- **E2 — Same key, different body:** `422` `IDEMPOTENCY_KEY_REUSED`.
- **E3 — Same key while the first request is still running:** `409` `IDEMPOTENCY_KEY_IN_PROGRESS`. An `IN_PROGRESS` record older than 60 seconds is treated as abandoned and taken over.
- **E4 — Malformed JSON or wrong types:** `400` `MALFORMED_REQUEST`.
- **E5 — Field validation fails:** `422` `VALIDATION_FAILED` with one `errors` entry per field (see Validations).
- **E6 — Unknown product or product of another seller:** `422` `PRODUCT_NOT_FOUND` (`errors[].field = "lines[i].productId"`). The response does not reveal whether the product exists for another seller.
- **E7 — Inactive product:** `422` `PRODUCT_INACTIVE` (`errors[].field = "lines[i].productId"`).
- **E8 — Same product in two lines:** `422` `DUPLICATE_PRODUCT_LINE`.
- **E9 — `sellerId` in the body differs from the token:** `422` `VALIDATION_FAILED` (api-conventions section 10).
- **E10 — No single warehouse can ship the whole order:** `422` `INSUFFICIENT_STOCK`. `errors` has one entry per `shortages[]` entry of the pre-check (TL-32), `field = "lines[i].quantity"`, with `code` = the entry's `reason` (`INSUFFICIENT_STOCK` or `NOT_IN_SINGLE_WAREHOUSE`) and a message stating `requested` and `availableTotal`. If all entries are `NOT_IN_SINGLE_WAREHOUSE`, the `detail` says the items "cannot be shipped together". No warehouse is named. No order is created; the idempotency record is deleted.
- **E11 — inventory-service unavailable or times out:** `503` `SERVICE_UNAVAILABLE`; no order is created; the idempotency record is deleted.
- **E12 — Missing/invalid token:** `401` `UNAUTHENTICATED`. Role other than `SELLER` (including `ADMIN`): `403` `ACCESS_DENIED`.

## Business rules

- **BR-1:** Only sellers create standard orders. The seller ID is taken only from the token.
- **BR-2:** The seller never chooses or sees a warehouse. inventory-service chooses the warehouse later, at reservation time.
- **BR-3:** The recipient's name, phone, e-mail and address are all **required**. The buyer is not an entity; recipient data is part of the order.
- **BR-4:** One line per product. A product may appear in at most one line.
- **BR-5:** Products must belong to the caller's seller and be active. Inactive products cannot be ordered.
- **BR-6:** The order is refused immediately (`422 INSUFFICIENT_STOCK`) if the pre-check says no single warehouse can ship all lines. One order = one warehouse, one parcel, one carrier + tracking number; there are no partial shipments in v1.
- **BR-7:** The pre-check is read-only and reserves nothing. Stock is reserved only by inventory-service when it consumes `FulfillmentOrderCreated`; if stock disappears in between, the order goes `ON_HOLD` (UC-FULFILLMENT-006).
- **BR-8:** `externalOrderReference` is optional and **not unique**; `salesChannel` is optional free text without a value list.
- **BR-9:** `Idempotency-Key` is **required**. The key is scoped to caller `sub` + key and kept 24 hours. Only `2xx` responses are stored; on any `4xx`/`5xx` the record is deleted. The stored response contains buyer personal data and is deleted after 24 hours.
- **BR-10:** Order numbers are `FO-` + 8 digits, from the sequence `fulfillment_order_number_seq` shared with `RS-` numbers; numbers are global and never reused.
- **BR-11:** Lines are immutable after creation (there is no edit endpoint in v1). The line keeps a snapshot of SKU, product name and tracking mode taken at creation.
- **BR-12:** Recipient personal data (name, phone, e-mail, address lines, city, postal code, region) is never written to logs, problem details, audit `details` or event payloads; events carry only `recipientCountry`.
- **BR-13:** Each request makes at most one synchronous call (the pre-check).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `Idempotency-Key` header | Required; at most 64 characters (UUID expected) | `400` `VALIDATION_FAILED` |
| `recipient.name` | Required, not blank, max 200 | `422` `VALIDATION_FAILED` |
| `recipient.phone` | Required, E.164 (`^\+[1-9][0-9]{1,14}$`), max 16 | `422` `VALIDATION_FAILED` |
| `recipient.email` | Required, RFC 5322 address, max 254 | `422` `VALIDATION_FAILED` |
| `recipient.address.line1` | Required, not blank, max 200 | `422` `VALIDATION_FAILED` |
| `recipient.address.line2` | Optional, max 200 | `422` `VALIDATION_FAILED` |
| `recipient.address.city` | Required, not blank, max 100 | `422` `VALIDATION_FAILED` |
| `recipient.address.postalCode` | Optional (some countries have none), max 20 | `422` `VALIDATION_FAILED` |
| `recipient.address.region` | Optional, max 100 | `422` `VALIDATION_FAILED` |
| `recipient.address.country` | Required, ISO 3166-1 alpha-2, upper case (`^[A-Z]{2}$`) | `422` `VALIDATION_FAILED` |
| `externalOrderReference` | Optional, max 100 | `422` `VALIDATION_FAILED` |
| `salesChannel` | Optional, max 100 | `422` `VALIDATION_FAILED` |
| `lines` | Required, 1–100 entries | `422` `VALIDATION_FAILED` |
| `lines[i].productId` | Required UUID; exists in `product_summary` with the caller's `seller_id` | `422` `PRODUCT_NOT_FOUND` |
| `lines[i].productId` | Product active | `422` `PRODUCT_INACTIVE` |
| `lines[*].productId` | Unique within the order | `422` `DUPLICATE_PRODUCT_LINE` |
| `lines[i].quantity` | Required integer, 1–100 000 | `422` `VALIDATION_FAILED` |
| `sellerId` (if sent) | Must equal the token's `seller_id` | `422` `VALIDATION_FAILED` |
| Whole order | Pre-check `fulfillable = true` | `422` `INSUFFICIENT_STOCK` |

## Data created or changed

- `fulfillment_order`: new row (`STANDARD`, `AWAITING_RESERVATION`, `reservation_attempts = 1`, `created_by`, `version = 0`).
- `fulfillment_order_recipient`: new row (PII).
- `fulfillment_order_line`: one row per line.
- `outbox_event`: `fulfillment.FulfillmentOrderCreated.v1` and `audit.AuditRecorded.v1`.
- `idempotency_record`: `IN_PROGRESS` → `COMPLETED` (deleted on error; purged after 24 h).

## Events published / consumed

- Published: `fulfillment.FulfillmentOrderCreated.v1` (topic `fulfillment.fulfillment-order.events`, key `orderId`, `sellerid` set). Payload: `orderId`, `orderNumber`, `sellerId`, `orderType = STANDARD`, `externalOrderReference`, `salesChannel`, `lines[]` (`lineId`, `productId`, `sku`, `trackingMode`, `quantity`), `recipientCountry`, `createdAt`. Consumer: inventory-service (reserves stock).
- Published: `audit.AuditRecorded.v1` (`FULFILLMENT_ORDER_CREATED`).
- Consumed: none.

## Authorization

- `SELLER` only. The seller ID comes from the token.
- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`: `403`.

## Audit and traceability

- Audit action `FULFILLMENT_ORDER_CREATED`: actor = seller `sub`, roles from token, `sellerId`, `resourceType = FULFILLMENT_ORDER`, `resourceId = orderId`, no `warehouseId` (not known yet). `details`: `orderNumber`, line count, `recipientCountry` (no other recipient data). Seller-visible (allowlist).
- `traceparent` is forwarded to inventory-service and written into the CloudEvent; `X-Correlation-Id` is returned.

## Open decisions

- Resolved: see phase-4-decisions.md TL-1 (missing `Idempotency-Key` → `400 VALIDATION_FAILED`), TL-2 (`409 IDEMPOTENCY_KEY_IN_PROGRESS`) and TL-12 (max 100 lines, quantity 1–100 000).
- Resolved: see phase-4-decisions.md TL-32 (pre-check response `{fulfillable, shortages[{productId, requested, availableTotal, reason}]}`, UC-INVENTORY-011).

## Acceptance criteria

- [ ] A valid request by a seller with available stock returns `201`, a `Location` header, status `AWAITING_RESERVATION`, an order number matching `^FO-[0-9]{8}$`, and no warehouse field in the body.
- [ ] `FulfillmentOrderCreated` and an `AuditRecorded` (`FULFILLMENT_ORDER_CREATED`) are written to the outbox in the same transaction as the order; the event contains `recipientCountry` but no other recipient field.
- [ ] Repeating the request with the same `Idempotency-Key` and body returns the identical `201` response and creates no second order or event.
- [ ] The same key with a different body returns `422 IDEMPOTENCY_KEY_REUSED`.
- [ ] When the pre-check returns `fulfillable = false`, the response is `422 INSUFFICIENT_STOCK`, no order row exists, the problem detail names no warehouse, and a retry with the same key is executed again.
- [ ] When the pre-check reports `{P, requested 5, availableTotal 6, NOT_IN_SINGLE_WAREHOUSE}`, the response is `422 INSUFFICIENT_STOCK` with `errors[0] = {field: "lines[0].quantity", code: "NOT_IN_SINGLE_WAREHOUSE"}` and the "cannot be shipped together" detail.
- [ ] When inventory-service is down, the response is `503 SERVICE_UNAVAILABLE` and no order row exists.
- [ ] A product of another seller returns `422 PRODUCT_NOT_FOUND`; an inactive product returns `422 PRODUCT_INACTIVE`; the same product twice returns `422 DUPLICATE_PRODUCT_LINE`; in each case inventory-service is not called.
- [ ] Missing recipient phone or e-mail returns `422 VALIDATION_FAILED` with the field path; more than 100 lines or a quantity above 100 000 returns `422 VALIDATION_FAILED`.
- [ ] A missing `Idempotency-Key` returns `400 VALIDATION_FAILED`; the same key while the first request is still running returns `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- [ ] Two orders with the same `externalOrderReference` are both accepted.
- [ ] No log line written during the request contains the recipient's name, phone, e-mail or address.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
