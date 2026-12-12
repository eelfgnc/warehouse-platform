# Update a product

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-CATALOG-003` |
| Service(s) | `catalog-service`, `frontend` |
| Actors | Seller (own products) |
| Goal | The seller changes SKU, name, description, weight, dimensions, barcode and (while unlocked) the tracking mode, and consumers receive the new snapshot. |

## Preconditions

- Caller has `SELLER`; the product belongs to the caller's seller. The product may be active or inactive.
- The SPA loaded the product and knows its `version`.

## Trigger

The seller saves the product form → `PUT /api/v1/products/{productId}`.

## Main flow

1. The SPA sends all editable fields (`sku`, `name`, `description`, `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `trackingMode`, `barcode`) and `version`.
2. catalog-service validates token, role and body (same rules as UC-CATALOG-001), trims `sku`/`name`.
3. It loads the product with `seller_id` = token `seller_id` (else `404`) and compares `version` (else E2).
4. If `trackingMode` differs from the stored value and the product is locked → E3.
5. If `sku` changed (case-insensitive comparison against other products of the seller) and clashes → E4.
6. It computes `changedFields`. If nothing changed: no write, no event, `version` unchanged, return `200` with the product (A1).
7. Otherwise, in one transaction: update the row (`WHERE id AND version`), set `updated_by = sub`, `version + 1`; write `catalog.ProductUpdated.v1` (snapshot + `changedFields`) and audit `PRODUCT_UPDATED` (old and new values) to the outbox.
8. Return `200` with the updated product.

```mermaid
sequenceDiagram
    actor S as Seller
    participant C as catalog-service
    participant DB as catalog DB
    S->>C: PUT /api/v1/products/{id} {fields, version}
    C->>DB: load own product
    alt locked and trackingMode changed
        C-->>S: 422 TRACKING_MODE_LOCKED
    else version mismatch
        C-->>S: 409 CONCURRENT_MODIFICATION
    else changed
        C->>DB: UPDATE product; INSERT outbox (ProductUpdated, PRODUCT_UPDATED)
        C-->>S: 200 product (version+1)
    end
```

## Alternative flows

- **A1 — No change:** `200`, no event, no audit, `version` unchanged.
- **A2 — Inactive product:** editable exactly like an active one; `active` is not changed by `PUT`.
- **A3 — Locked product, same tracking mode sent:** allowed; other fields are updated.
- **A4 — SKU case-only change** (`abc-1` → `ABC-1`) of the same product: allowed (it does not clash with itself).

## Error flows

- **E1 — Product not found or another seller's:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION` (also when the tracking-mode lock was set meanwhile by UC-CATALOG-005).
- **E3 — Tracking mode change on a locked product:** `422 TRACKING_MODE_LOCKED`.
- **E4 — SKU clash:** `409 DUPLICATE_SKU`.
- **E5 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E6 — Not a seller:** Admin/staff `403`; no token `401`.

## Business rules

- **BR-1:** All fields except `trackingMode` remain editable forever, including `sku`, also on inactive and locked products.
- **BR-2:** `trackingMode` can be changed only while `trackingModeLocked = false`. The lock is one-way.
- **BR-3:** `sellerId`, `createdAt`, `createdBy`, `active`, `trackingModeLocked` are not changeable through `PUT`.
- **BR-4:** SKU uniqueness per seller, case-insensitive (as in UC-CATALOG-001).
- **BR-5:** `PUT` replaces the editable fields: omitted optional fields (`description`, `barcode`) are cleared.
- **BR-6:** The same `version` value is the API `version` and `ProductSnapshot.version`; consumers keep the snapshot with the highest version.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| All product fields | As in UC-CATALOG-001 | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |
| `trackingMode` vs lock | Must equal stored value when locked | `422 TRACKING_MODE_LOCKED` |
| `sku` uniqueness | Per seller, case-insensitive, excluding this product | `409 DUPLICATE_SKU` |

## Data created or changed

- `product`: changed fields, `updated_at`, `updated_by`, `version`. `outbox_event`: domain + audit (only if something changed).

## Events published / consumed

- Published: `catalog.ProductUpdated.v1` — `ProductSnapshot`, `changedFields` (field names), `occurredAt`. Consumers: inbound, inventory, fulfillment.

## Authorization

- `SELLER`, own products only. Admin cannot edit products (`403`).

## Audit and traceability

- `PRODUCT_UPDATED`: actor = seller, `sellerId`, `resourceType = PRODUCT`, `details` = old and new values of the changed fields. Seller-visible.

## Open decisions

- None.

## Acceptance criteria

- [ ] Changing name and SKU with the current `version` returns `200`, `version + 1`, one `ProductUpdated` with `changedFields = ["sku","name"]` and one audit entry.
- [ ] A `PUT` without any change returns `200`, writes no event and keeps `version`.
- [ ] An inactive product can be updated and stays inactive.
- [ ] Changing `trackingMode` on a locked product returns `422 TRACKING_MODE_LOCKED`; sending the same mode succeeds.
- [ ] Changing the SKU to another product's SKU (any case) returns `409 DUPLICATE_SKU`.
- [ ] A stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] A seller updating another seller's product gets `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
