# Create a product

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-CATALOG-001` |
| Service(s) | `catalog-service`, `frontend` |
| Actors | Seller |
| Goal | A new active product of the seller exists with a unique SKU, physical attributes and a tracking mode, and other services learn about it. |

## Preconditions

- Caller has role `SELLER` and a `seller_id` claim.

## Trigger

The seller fills in "New product" → `POST /api/v1/products` (optional `Idempotency-Key`).

## Main flow

1. The SPA sends `sku`, `name`, `description` (optional), `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `trackingMode`, `barcode` (optional).
2. catalog-service validates token and role, trims `sku` and `name`, and validates the body.
3. It checks that no product of this seller has the same SKU, ignoring case (else E2).
4. In one transaction it inserts `product`: new UUIDv7 `id`, `seller_id` = token `seller_id`, the fields, `active = true`, `tracking_mode_locked = false`, `created_by = sub`, `version = 0`; writes `catalog.ProductCreated.v1` and audit `PRODUCT_CREATED` to the outbox; completes the idempotency record if a key was sent.
5. Returns `201 Created`, `Location: /api/v1/products/{productId}`, body = product.

```mermaid
sequenceDiagram
    actor S as Seller
    participant G as Gateway
    participant C as catalog-service
    participant DB as catalog DB
    participant K as Kafka
    S->>G: POST /api/v1/products
    G->>C: forward (token)
    C->>C: validate, trim, seller_id from token
    C->>DB: BEGIN; INSERT product (unique seller_id + lower(sku))
    C->>DB: INSERT outbox (ProductCreated, audit PRODUCT_CREATED)
    C->>DB: COMMIT
    C-->>S: 201 Created + Location
    C--)K: catalog.ProductCreated.v1 (consumers: inbound, inventory, fulfillment)
```

## Alternative flows

- **A1 — Idempotent replay:** same key and body within 24 h → stored `201` response; no second product.
- **A2 — Same barcode as another product:** allowed (barcode is not unique, even within one seller).

## Error flows

- **E1 — Validation failed:** `422 VALIDATION_FAILED` with `errors[]`; invalid JSON or wrong types `400 MALFORMED_REQUEST`.
- **E2 — Duplicate SKU** for this seller (case-insensitive), including a race caught by the unique index → `409 DUPLICATE_SKU`.
- **E3 — `sellerId` in the body differing from the token** → `422 VALIDATION_FAILED` (api-conventions §10).
- **E4 — Idempotency:** different body with same key `422 IDEMPOTENCY_KEY_REUSED`; in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- **E5 — Not a seller:** Admin, Manager, Worker → `403 ACCESS_DENIED`; no token `401`.

## Business rules

- **BR-1:** A product belongs to exactly one seller, taken from the token; it never changes.
- **BR-2:** SKU is unique per seller, case-insensitive (`abc-1` and `ABC-1` clash); different sellers may use the same SKU. It is stored as entered (after trimming).
- **BR-3:** Weight and all three dimensions are **required** positive integers (grams, millimetres).
- **BR-4:** Tracking mode is `QUANTITY` or `SERIALIZED`; it stays editable until the product appears in a submitted inbound shipment (UC-CATALOG-005).
- **BR-5:** Barcode (GTIN/EAN) is optional and not unique.
- **BR-6:** A new product is active and unlocked.
- **BR-7:** Products are never deleted (only deactivated, UC-CATALOG-004).
- **BR-8:** Products have no warehouse dimension; the same schema serves sellers and staff.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `sku` | Required; trimmed; 1–64 characters | `422 VALIDATION_FAILED` |
| `name` | Required; trimmed; 1–200 characters | `422 VALIDATION_FAILED` |
| `description` | Optional; max 4000 | `422 VALIDATION_FAILED` |
| `weightGrams` | Required integer > 0 | `422 VALIDATION_FAILED` |
| `lengthMm`, `widthMm`, `heightMm` | Required integers > 0 | `422 VALIDATION_FAILED` |
| `trackingMode` | Required; `QUANTITY` or `SERIALIZED` | `422 VALIDATION_FAILED` |
| `barcode` | Optional; digits only, length 8, 12, 13 or 14; valid GTIN check digit | `422 VALIDATION_FAILED` |
| `sku` uniqueness | Per seller, case-insensitive | `409 DUPLICATE_SKU` |

## Data created or changed

- `product`: new row. `outbox_event`: domain + audit. `idempotency_record` if a key was sent.

## Events published / consumed

- Published: `catalog.ProductCreated.v1` (topic `catalog.product.events`, key `productId`, `sellerid` set) — payload `ProductSnapshot` (`productId`, `sellerId`, `sku`, `name`, `barcode`, `trackingMode`, `active`, `trackingModeLocked`, `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `version`) + `occurredAt`. Consumers: inbound, inventory, fulfillment (product read models).
- Consumed: none.

## Authorization

- `SELLER` only. Admin and staff cannot create products (`403`).

## Audit and traceability

- `PRODUCT_CREATED`: actor = seller `sub`, `actorRoles = ["SELLER"]`, `sellerId`, `resourceType = PRODUCT`, `resourceId = productId`, `details` = `sku`, `name`, `trackingMode`; no `warehouseId`. Seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-8 (`events.md` wins: `ProductSnapshot` includes the optional `barcode`; the catalog data model is aligned).

## Acceptance criteria

- [ ] A valid request returns `201` with `Location`, `active = true`, `trackingModeLocked = false`, `version = 0`, and `sellerId` = token `seller_id`.
- [ ] `ProductCreated` (with `sellerid` extension and full `ProductSnapshot`) and audit `PRODUCT_CREATED` are written in the same transaction.
- [ ] Creating `abc-1` when `ABC-1` exists for the same seller returns `409 DUPLICATE_SKU`; another seller can create `ABC-1`.
- [ ] Leading/trailing spaces in `sku` are trimmed before the uniqueness check and storage.
- [ ] Missing weight or any dimension, or a value ≤ 0, returns `422 VALIDATION_FAILED`.
- [ ] A barcode with a wrong check digit or length returns `422`; two products may share a valid barcode.
- [ ] Idempotent replay returns the same product and creates no duplicate.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
