# View inbound shipments (seller view)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INBOUND-006` |
| Service(s) | `inbound-service`, `frontend` |
| Actors | Seller, Admin |
| Goal | A seller lists and opens its own inbound shipments and sees progress (expected/received/accepted/rejected/stored quantities, discrepancies, rejection reasons, photos, unit barcodes) without any warehouse data. |

## Preconditions

- The caller has role `SELLER` (with `seller_id`) or `ADMIN`.

## Trigger

- `GET /api/v1/inbound-shipments` (list).
- `GET /api/v1/inbound-shipments/{shipmentId}` (detail).

## Main flow

1. **List:** the frontend calls `GET /api/v1/inbound-shipments?status=&q=&createdFrom=&createdTo=&page=&size=&sort=`.
2. inbound-service filters by `seller_id` from the token (Admin: optional `sellerId` filter, otherwise all sellers), applies the filters and returns a page (api-conventions section 6) of summaries: `id`, `shipmentNumber`, `status`, `expectedArrivalDate`, line count, total expected quantity, `hasDiscrepancy`, `createdAt`, `submittedAt`, `completedAt`, `version`.
3. **Detail:** the frontend calls `GET /api/v1/inbound-shipments/{shipmentId}`; inbound-service loads the shipment filtered by seller and returns:
   - header: number, status, `expectedArrivalDate`, `shipTo`, timestamps (`submittedAt`, `receivedAt`, `inspectedAt`, `completedAt`, `cancelledAt`), `cancelReason` (seller's own text, seller cancellations), `cancelReasonCode` (staff cancellations: `NOT_ARRIVED`, `SELLER_REQUEST`, `DAMAGED_IN_TRANSIT`, `OTHER`; TL-33; the staff-only note is never shown), `hasDiscrepancy`, `packagesReceivedCount`, `version`;
   - packages: number, carrier, tracking number, receipt flags;
   - lines: product ID, SKU, name, tracking mode, `expectedQuantity`, `receivedQuantity`, `acceptedQuantity`, `rejectedQuantity`, stored quantity (`putAwayQuantity`), rejection reasons (code, quantity, note), photo attachment IDs, units (barcode, manufacturer serial, outcome, per-unit reason) for SERIALIZED lines.

```mermaid
sequenceDiagram
    actor S as Seller
    participant FE as Frontend
    participant IN as inbound-service
    S->>FE: Open "Inbound shipments"
    FE->>IN: GET /api/v1/inbound-shipments?status=SUBMITTED
    IN-->>FE: 200 page (own shipments only)
    S->>FE: Open shipment
    FE->>IN: GET /api/v1/inbound-shipments/{id}
    IN-->>FE: 200 detail (shipTo, quantities, reasons, photos, barcodes; no warehouse data)
```

## Alternative flows

- **A1 — Admin without `sellerId`:** returns shipments of all sellers, still in the seller-view schema.
- **A2 — `q` filter:** matches shipment numbers by prefix (e.g. `IN-0001`).
- **A3 — Empty result:** `200` with `content: []`.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Role `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER`:** `403 ACCESS_DENIED` (staff use UC-INBOUND-007).
- **E3 — Detail of a shipment of another seller or unknown ID:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Invalid query parameter (unknown `status` value, bad date, `size` > 100, unsupported sort field):** `400 VALIDATION_FAILED` (api-conventions section 4: invalid query parameters are `400`).

## Business rules

- **BR-1:** A seller sees only shipments with its own `seller_id`; `sellerId` in the query is ignored for sellers.
- **BR-2:** No warehouse ID, code, name, location (put-away or quarantine), staff user ID or per-warehouse data is ever returned; `shipTo` is the only warehouse-related value (ADR-0017 C).
- **BR-3:** Quantity discrepancy (`hasDiscrepancy`, expected vs received per line) is shown to the seller; package count and flags are informational.
- **BR-4:** Default sort `createdAt,desc`; allowed sort fields `createdAt`, `expectedArrivalDate`, `shipmentNumber` (TL-13).
- **BR-5:** Pagination: `page` default 0, `size` default 20, max 100.
- **BR-6:** `createdFrom` inclusive, `createdTo` exclusive; `status` repeatable (OR).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status` | Values from `DRAFT`, `SUBMITTED`, `RECEIVED`, `INSPECTED`, `COMPLETED`, `CANCELLED` | `400 VALIDATION_FAILED` |
| `createdFrom`, `createdTo` | ISO-8601 instants | `400 VALIDATION_FAILED` |
| `size` | 1..100 | `400 VALIDATION_FAILED` |
| `sort` | `createdAt`, `expectedArrivalDate`, `shipmentNumber` with `asc`/`desc` | `400 VALIDATION_FAILED` |
| `sellerId` | UUID; honoured only for `ADMIN` | `400 VALIDATION_FAILED` if not a UUID |

## Data created or changed

- None (read only).

## Events published / consumed

- None.

## Authorization

- `SELLER`: own shipments. `ADMIN`: all, optional `sellerId` filter. Worker/Manager: `403`.

## Audit and traceability

- Reads are not audited. Correlation ID in responses.

## Open decisions

- **OD-1:** Should staff-recorded package receipt flags (`NOT_ARRIVED`, `DAMAGED_PACKAGING`) be shown to the seller? They contain no warehouse data; the data model lists packages in the seller detail. Recommendation: show them.
- Resolved: see phase-4-decisions.md TL-13 (former OD-2, sort fields as listed in BR-4, default `createdAt desc`).

## Acceptance criteria

- [ ] A seller's list contains only its own shipments, also when another `sellerId` is passed in the query.
- [ ] An Admin can filter by `sellerId` and sees all sellers without it.
- [ ] Neither list nor detail JSON contains the keys `warehouseId`, `quarantineLocationId`, `locationId`, location codes or staff user IDs (checked by a schema test against the seller OpenAPI schema).
- [ ] The detail of a completed shipment shows per line expected, received, accepted, rejected and stored quantities, rejection reasons with notes, attachment IDs and, for SERIALIZED lines, unit barcodes with outcome.
- [ ] `q=IN-0000` returns shipments whose number starts with that prefix.
- [ ] `size=101` returns `400`.
- [ ] Another seller's shipment ID returns `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
