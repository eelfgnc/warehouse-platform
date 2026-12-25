# Edit inbound shipment draft

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-002` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Seller |
| Goal | The seller changes the lines, packages and expected arrival date of its own `DRAFT` shipment. |

## Preconditions

- The caller has role `SELLER` and a `seller_id` claim.
- The shipment exists, belongs to the caller's seller and has status `DRAFT` (created by UC-INBOUND-001).
- The client holds the shipment's current `version`.

## Trigger

The seller saves the edited draft: `PUT /api/v1/inbound-shipments/{shipmentId}`.

## Main flow

1. The frontend sends the complete editable state: `lines`, `packages`, `expectedArrivalDate` (optional) and the `version` it was based on.
2. inbound-service loads the shipment filtered by `seller_id` from the token.
3. It checks the status is `DRAFT` and the `version` matches.
4. It validates the body exactly as on create (UC-INBOUND-001 validations) and every product against the product read model.
5. It **replaces** all lines and packages (old rows deleted, new rows inserted with new IDs and numbers 1..n), refreshes SKU/name/tracking-mode snapshots and refreshes `shipTo` from the read-model address of the shipment's assigned warehouse.
6. It increments `version` and returns `200 OK` with the seller view.

```mermaid
sequenceDiagram
    actor S as Seller
    participant FE as Frontend
    participant IN as inbound-service
    participant DB as inbound DB
    S->>FE: Edit draft
    FE->>IN: PUT /api/v1/inbound-shipments/{id} (lines, packages, date, version)
    IN->>DB: load shipment (seller_id from token)
    IN->>IN: check DRAFT + version, validate products
    IN->>DB: replace lines/packages, refresh snapshots and shipTo, version+1
    IN-->>FE: 200 OK (seller view)
```

## Alternative flows

- **A1 — Assigned warehouse became inactive:** the shipment keeps its `warehouseId` during the edit (the switch to the current default happens only at submit, UC-INBOUND-003); `shipTo` is refreshed from the assigned warehouse's read-model address.
- **A2 — `expectedArrivalDate` removed:** allowed while `DRAFT`.
- **A3 — No-change `PUT`:** lines (product and quantity, in order), packages (carrier and tracking number, in order) and `expectedArrivalDate` equal the stored values: `200` with the current shipment; no write, line/package IDs and `version` unchanged, snapshots not refreshed (TL-7; they are refreshed at submit anyway).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role is not `SELLER`:** `403 ACCESS_DENIED`.
- **E3 — Shipment not found or owned by another seller:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Status is not `DRAFT`:** `409 INVALID_STATE_TRANSITION`; nothing changes.
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION`; the client must reload.
- **E6 — Malformed body:** `400 MALFORMED_REQUEST`.
- **E7 — Validation errors:** as in UC-INBOUND-001 (`422 VALIDATION_FAILED`, `PRODUCT_NOT_FOUND`, `PRODUCT_INACTIVE`, `DUPLICATE_PRODUCT_LINE`, `TOO_MANY_UNITS`), including the 5,000 serialized units per shipment (E9a there).

## Business rules

- **BR-1:** Only `DRAFT` shipments can be edited; from `SUBMITTED` on, lines and packages are frozen.
- **BR-2:** `PUT` replaces the editable fields completely (lines, packages, expected arrival date). Line and package IDs may change while `DRAFT`.
- **BR-3:** One line per product; SERIALIZED lines ≤ 2,000 units, together ≤ 5,000 (TL-12a); products must exist, belong to the seller and be active.
- **BR-4:** The warehouse is not editable and not part of the schema.
- **BR-5:** Snapshots (SKU, name, tracking mode, `shipTo`) are refreshed on every edit.
- **BR-6:** Every successful edit that changes something increments `version` (optimistic locking, api-conventions section 7); a no-change `PUT` does not (TL-7).
- **BR-7:** Same limits as on create (TL-12): max 100 lines, 50 packages, `expectedQuantity` 1–100 000. `expectedArrivalDate`, if given, must be today or later in the time zone of the current default-for-inbound warehouse (PO-6).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required integer, equal to the stored version | `422 VALIDATION_FAILED` if missing; `409 CONCURRENT_MODIFICATION` on mismatch |
| `lines`, `packages`, `expectedArrivalDate` | Same rules as UC-INBOUND-001 | Same errors as UC-INBOUND-001 |
| Status | `DRAFT` | `409 INVALID_STATE_TRANSITION` |

## Data created or changed

- `inbound_shipment`: `expected_arrival_date`, `ship_to_*`, `updated_at`, `updated_by_user_id`, `version + 1`.
- `inbound_shipment_line`, `inbound_package`: all rows of the shipment deleted and re-inserted.

## Events published / consumed

- None.

## Authorization

- `SELLER` only, own shipments only (others → `404`). Staff and Admin → `403`.

## Audit and traceability

- Not a critical action; no audit event. Correlation ID in response and logs.

## Open decisions

- Resolved: see phase-4-decisions.md PO-6 (no past `expectedArrivalDate`), TL-12 (size limits) and TL-7 (no-change `PUT`).

## Acceptance criteria

- [ ] Editing a `DRAFT` with the current `version` returns `200`, the new lines/packages, and `version` incremented by 1.
- [ ] After the edit, the old line and package IDs no longer exist and line numbers are 1..n.
- [ ] Snapshots reflect the product read model at edit time (a product renamed in catalog shows the new name after the edit).
- [ ] Editing with a stale `version` returns `409 CONCURRENT_MODIFICATION` and leaves the shipment unchanged.
- [ ] A `PUT` with unchanged content returns `200` with the same `version` and the same line and package IDs.
- [ ] An `expectedArrivalDate` in the past returns `422 VALIDATION_FAILED`.
- [ ] Editing a `SUBMITTED`, `RECEIVED` or `CANCELLED` shipment returns `409 INVALID_STATE_TRANSITION`.
- [ ] Editing another seller's shipment returns `404 RESOURCE_NOT_FOUND`.
- [ ] The response contains no warehouse ID or location data.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
