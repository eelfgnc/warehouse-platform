# Create a location

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-006` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Manager (own warehouses), Admin |
| Goal | A new active location (zone or bin) with a type exists in a warehouse, and inbound/inventory can use it. |

## Preconditions

- Caller has `WAREHOUSE_MANAGER` (member of the warehouse) or `ADMIN`.
- The warehouse exists and is active.

## Trigger

`POST /api/v1/locations` with `warehouseId`, `code`, `type` (optional `Idempotency-Key`).

## Main flow

1. Validate token, role and body; convert `code` to upper case.
2. Load the warehouse; it must exist and be in the caller's scope (own membership data; Admin unrestricted) (else E1) and be active (else E2).
3. In one transaction: check `(warehouseId, code)` is unused (else E3); insert `location` (UUIDv7, `active = true`, `created_by = sub`, `version = 0`); write `warehouse.LocationCreated.v1` and audit `LOCATION_CREATED`.
4. Return `201 Created`, `Location: /api/v1/locations/{locationId}`, body = location (`id`, `warehouseId`, `code`, `type`, `active`, `createdAt`, `updatedAt`, `version`).

```mermaid
sequenceDiagram
    actor M as Manager or Admin
    participant W as warehouse-service
    participant K as Kafka
    M->>W: POST /api/v1/locations {warehouseId, code, type}
    W->>W: scope check, warehouse active, code unique in warehouse
    W->>W: INSERT location; outbox LocationCreated + audit
    W-->>M: 201 Created + Location
    W--)K: LocationCreated -> inbound, inventory
```

## Alternative flows

- **A1 — Same code in another warehouse:** allowed (codes are unique per warehouse).
- **A2 — Idempotent replay:** stored `201`; same key with a different body `422 IDEMPOTENCY_KEY_REUSED`; key still in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS`.

## Error flows

- **E1 — Warehouse unknown or outside the Manager's scope:** `404 RESOURCE_NOT_FOUND` (an unknown `warehouseId` in the body is `404`, TL-15).
- **E2 — Warehouse inactive:** `422 WAREHOUSE_INACTIVE`.
- **E3 — Code already used in this warehouse** (active or inactive location): `409 DUPLICATE_LOCATION_CODE`.
- **E4 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E5 — Worker or Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** Locations are flat: one addressable place (zone or bin) per row; hierarchy is expressed in the code (e.g. `A-01-03`).
- **BR-2:** Types: `RECEIVING`, `STORAGE`, `QUARANTINE`, `PACKING`, `SHIPPING`. Only active `STORAGE` locations are reservable and `QUARANTINE` locations hold rejected goods (enforced in inventory/inbound modules).
- **BR-3:** A location's warehouse never changes.
- **BR-4:** Codes are stored in upper case and are unique per warehouse.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `warehouseId` | Required UUID | `422 VALIDATION_FAILED` |
| `code` | Required; after upper-casing matches `^[A-Z0-9][A-Z0-9_.-]{0,63}$` (1–64) | `422 VALIDATION_FAILED` |
| `type` | Required; one of the five types | `422 VALIDATION_FAILED` |
| Uniqueness | `(warehouseId, code)` | `409 DUPLICATE_LOCATION_CODE` |

## Data created or changed

- `location`; `outbox_event`; `idempotency_record`.

## Events published / consumed

- Published: `warehouse.LocationCreated.v1` (topic `warehouse.location.events`, key `locationId`) — `locationId`, `warehouseId`, `code`, `type`, `active`, `version`, `occurredAt`. Consumers: inbound, inventory.

## Authorization

- `WAREHOUSE_MANAGER` for warehouses they belong to; `ADMIN` any. `WAREHOUSE_WORKER`, `SELLER` → `403`.

## Audit and traceability

- `LOCATION_CREATED`: actor, `warehouseId`, `resourceType = LOCATION`, `details` = `code`, `type`.

## Open decisions

- Resolved: see phase-4-decisions.md TL-15 (unknown `warehouseId` in a body → `404`).

## Acceptance criteria

- [ ] A Manager creates a location in their warehouse: `201`, `LocationCreated` + audit written atomically, code upper-cased.
- [ ] A Manager creating a location in a warehouse they do not belong to gets `404`.
- [ ] Duplicate code in the same warehouse returns `409 DUPLICATE_LOCATION_CODE`; the same code in another warehouse succeeds.
- [ ] Creating in an inactive warehouse returns `422 WAREHOUSE_INACTIVE`.
- [ ] A Worker gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
