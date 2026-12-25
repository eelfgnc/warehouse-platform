# Submit inbound shipment

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-003` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Seller |
| Goal | The seller declares the draft as sent ("on its way"); the shipment becomes `SUBMITTED`, its content is frozen and the warehouse is informed. |

## Preconditions

- The caller has role `SELLER` and a `seller_id` claim.
- The shipment exists, belongs to the seller, has status `DRAFT`; the client holds its `version`.

## Trigger

The seller clicks "Submit": `POST /api/v1/inbound-shipments/{shipmentId}/submit` with body `{ "version": n }`.

## Main flow

1. inbound-service loads the shipment (filtered by token `seller_id`), checks status `DRAFT` and `version`.
2. It checks completeness: at least one line, at least one package, `expectedArrivalDate` set.
3. It re-validates every line's product against the product read model (exists, same seller, active) and **refreshes and freezes** the SKU, name and tracking-mode snapshots.
4. It checks the assigned warehouse in the warehouse read model. If it is active, the shipment keeps it; `shipTo` is refreshed from its address and frozen.
5. In one transaction it sets status `SUBMITTED`, `submittedAt`, `submittedByUserId`, increments `version`, and writes to the outbox:
   - `inbound.InboundShipmentSubmitted.v1` (topic `inbound.inbound-shipment.events`, key `shipmentId`, `sellerid` set);
   - `audit.AuditRecorded.v1` with action `INBOUND_SHIPMENT_SUBMITTED` and `warehouseId`.
6. It returns `200 OK` with the seller view (status `SUBMITTED`, final `shipTo`).
7. Asynchronously: warehouse-service creates the RECEIVING task; catalog-service locks the tracking mode of the products (not part of this use case).

```mermaid
sequenceDiagram
    actor S as Seller
    participant IN as inbound-service
    participant DB as inbound DB
    participant K as Kafka
    S->>IN: POST /inbound-shipments/{id}/submit {version}
    IN->>DB: load, check DRAFT + version
    IN->>DB: check lines, packages, date; products active
    IN->>DB: check assigned warehouse active (else switch to default)
    IN->>DB: status SUBMITTED, freeze snapshots, outbox: Submitted + audit
    IN-->>S: 200 OK (SUBMITTED, shipTo)
    DB--)K: relay InboundShipmentSubmitted
    K--)K: consumers: warehouse (RECEIVING task), catalog (lock tracking mode)
```

## Alternative flows

- **A1 — Assigned warehouse became inactive:** the shipment is moved to the current default-for-inbound warehouse (selection rule BR-4 of UC-INBOUND-001); `warehouseId` and `shipTo` are replaced. The seller sees the new `shipTo` in the response. The event carries the new `warehouseId`.
- **A2 — Assigned warehouse active but no longer the default:** the shipment stays at its assigned warehouse (only an inactive warehouse triggers a switch).

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role is not `SELLER`:** `403 ACCESS_DENIED`.
- **E3 — Shipment not found / other seller:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Status is not `DRAFT`:** `409 INVALID_STATE_TRANSITION`.
- **E5 — `version` mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E6 — `expectedArrivalDate` missing:** `422 EXPECTED_ARRIVAL_DATE_REQUIRED`.
- **E7 — No lines or no packages:** `422 VALIDATION_FAILED` with a field error on `lines` / `packages`.
- **E7a — `expectedArrivalDate` in the past:** the date is before today in the time zone of the current default-for-inbound warehouse (e.g. a draft saved earlier whose date has passed): `422 VALIDATION_FAILED` with a field error on `expectedArrivalDate` (PO-6).
- **E8 — A product is no longer active:** `422 PRODUCT_INACTIVE` (field error on the line).
- **E9 — A product no longer exists in the read model:** `422 PRODUCT_NOT_FOUND`.
- **E9a — More than 5,000 serialized units over all lines** (a draft saved before the limit, or a product that is tracked by serial by now): `422 VALIDATION_FAILED` with a field error on `lines` (code `TOO_MANY_UNITS`).
- **E10 — Assigned warehouse inactive and no active default exists:** `422 NO_RECEIVING_WAREHOUSE` (seller-safe detail, no warehouse name).
- **E11 — Any error:** nothing changes, no event is written.

## Business rules

- **BR-1:** Submit is only possible from `DRAFT`.
- **BR-2:** At submit the shipment must have ≥ 1 line, ≥ 1 package and an `expectedArrivalDate` that is today or later in the time zone of the current default-for-inbound warehouse (PO-6).
- **BR-3:** All products must be active at submit time.
- **BR-4:** The tracking mode snapshot per line taken at submit is **authoritative** for the rest of the shipment's life (receiving, inspection, put away), even if catalog changes the product's mode before it processes the lock (catalog locks it asynchronously on `InboundShipmentSubmitted`).
- **BR-5:** If the assigned warehouse is inactive at submit, the shipment moves to the current default-for-inbound warehouse and `shipTo` is refreshed; otherwise the assigned warehouse is kept.
- **BR-6:** From `SUBMITTED` on, lines, packages, snapshots, `warehouseId` and `shipTo` are frozen.
- **BR-7:** The response and problem details never mention a warehouse or location (except `shipTo`).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required, equals stored version | `422 VALIDATION_FAILED` if missing; `409 CONCURRENT_MODIFICATION` on mismatch |
| `expectedArrivalDate` | Set | `422 EXPECTED_ARRIVAL_DATE_REQUIRED` |
| `expectedArrivalDate` | Today or later (default-for-inbound warehouse's time zone) | `422 VALIDATION_FAILED` |
| Lines | ≥ 1 | `422 VALIDATION_FAILED` |
| Packages | ≥ 1 | `422 VALIDATION_FAILED` |
| Products | Exist, own, active | `422 PRODUCT_NOT_FOUND` / `422 PRODUCT_INACTIVE` |
| Warehouse | Assigned active, or an active default exists | `422 NO_RECEIVING_WAREHOUSE` |

## Data created or changed

- `inbound_shipment`: `status = SUBMITTED`, `submitted_at`, `submitted_by_user_id`, possibly `warehouse_id` and `ship_to_*`, `version + 1`.
- `inbound_shipment_line`: `sku`, `product_name`, `tracking_mode` refreshed and frozen.
- `outbox_event`: `InboundShipmentSubmitted`, `AuditRecorded`.

## Events published / consumed

- **Published `inbound.InboundShipmentSubmitted.v1`:** payload `shipmentId`, `shipmentNumber`, `sellerId`, `warehouseId`, `expectedArrivalDate`, `lines[]` (`lineId`, `productId`, `sku`, `trackingMode`, `expectedQuantity`), `packageCount` (= number of packages), `packages[]` (`packageId`, `carrier`, `trackingNumber`), `submittedAt`. Consumers: warehouse-service (RECEIVING task), catalog-service (tracking-mode lock).
- **Published `audit.AuditRecorded.v1`:** action `INBOUND_SHIPMENT_SUBMITTED`.

## Authorization

- `SELLER` only, own shipments only. Others → `403` (role) or `404` (foreign shipment).

## Audit and traceability

- Audit action `INBOUND_SHIPMENT_SUBMITTED`: `actorId` = seller `sub`, `actorRoles` = `["SELLER"]`, `sellerId`, `resourceType` = `INBOUND_SHIPMENT`, `resourceId` = shipment ID, `warehouseId`, `details` = `{ shipmentNumber, lineCount, packageCount, expectedArrivalDate }`. Seller-visible (activity allowlist).
- The event's `traceparent` continues the request trace.

## Open decisions

- Resolved: see phase-4-decisions.md PO-6 (former OD-1, no past `expectedArrivalDate`) and TL-1 (former OD-3, missing lines/packages → `422 VALIDATION_FAILED`).
- **OD-2:** Should the seller be told explicitly that the shipping address changed at submit (A1), e.g. via a response flag or notification? Not specified; the new `shipTo` is simply returned. Recommendation: return a boolean `shipToChanged` in the submit response.

## Acceptance criteria

- [ ] Submitting a complete `DRAFT` returns `200`, status `SUBMITTED`, `submittedAt` set and `version` incremented.
- [ ] Exactly one `InboundShipmentSubmitted` event and one `INBOUND_SHIPMENT_SUBMITTED` audit event are written to the outbox in the same transaction, with the payload fields listed above and `packageCount` equal to the number of packages.
- [ ] Line tracking modes in the event equal the product read model at submit time, and later catalog changes do not alter them.
- [ ] A draft without `expectedArrivalDate` returns `422 EXPECTED_ARRIVAL_DATE_REQUIRED`; without lines or without packages returns `422 VALIDATION_FAILED`.
- [ ] A draft containing a product that was deactivated after creation returns `422 PRODUCT_INACTIVE`.
- [ ] A draft whose `expectedArrivalDate` is yesterday returns `422 VALIDATION_FAILED` and stays `DRAFT`.
- [ ] If the assigned warehouse is inactive in the read model, the shipment is moved to the current default; the response `shipTo` and the event `warehouseId` reflect the new warehouse.
- [ ] If the assigned warehouse is inactive and no active default exists, `422 NO_RECEIVING_WAREHOUSE` is returned and the shipment stays `DRAFT`.
- [ ] Submitting a non-`DRAFT` shipment returns `409 INVALID_STATE_TRANSITION`; a stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] After submit, `PUT` on the shipment returns `409 INVALID_STATE_TRANSITION`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
