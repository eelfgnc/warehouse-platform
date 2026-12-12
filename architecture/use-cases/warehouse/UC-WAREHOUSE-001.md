# Create a warehouse

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-001` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin |
| Goal | A new active warehouse exists with code, name, shipping address, time zone and start-of-day time; the first warehouse ever created becomes the default for inbound. |

## Preconditions

- Caller has role `ADMIN`.

## Trigger

The Admin fills in "New warehouse" → `POST /api/v1/warehouses` (optional `Idempotency-Key`).

## Main flow

1. The SPA sends `code`, `name`, `address` (`line1`, `line2`, `city`, `postalCode`, `region`, `country`), `timeZone`, `dayStartTime` (optional, `HH:mm`).
2. warehouse-service validates token, role and body; converts `code` to upper case.
3. In one transaction it:
   1. checks the code is unused (else E2);
   2. locks the current default (`SELECT ... WHERE default_for_inbound FOR UPDATE`); if none exists, the new warehouse gets `default_for_inbound = true` (A1), otherwise `false`;
   3. inserts `warehouse`: UUIDv7 `id`, fields, `day_start_time` (default `06:00`), `active = true`, `created_by = sub`, `version = 0`;
   4. writes `warehouse.WarehouseCreated.v1` and audit `WAREHOUSE_CREATED` to the outbox;
   5. completes the idempotency record if a key was sent.
4. Returns `201 Created`, `Location: /api/v1/warehouses/{warehouseId}`, body = warehouse (`id`, `code`, `name`, `address`, `timeZone`, `dayStartTime`, `defaultForInbound`, `active`, `createdAt`, `updatedAt`, `version`).
5. inbound-service and inventory-service update their warehouse read models from the event.

```mermaid
sequenceDiagram
    actor A as Admin
    participant G as Gateway
    participant W as warehouse-service
    participant DB as warehouse DB
    participant K as Kafka
    A->>G: POST /api/v1/warehouses
    G->>W: forward
    W->>W: validate, upper-case code
    W->>DB: BEGIN; check code; lock current default
    W->>DB: INSERT warehouse (default if none exists)
    W->>DB: INSERT outbox (WarehouseCreated, audit)
    W->>DB: COMMIT
    W-->>A: 201 Created + Location
    W--)K: WarehouseCreated -> inbound, inventory
```

## Alternative flows

- **A1 — First warehouse:** no warehouse has the default flag → the new one gets `defaultForInbound = true`. Two concurrent "first" creations: the partial unique index lets only one succeed as default; the other transaction fails with a retryable conflict; when retried it finds the existing default and is created as non-default.
- **A2 — Idempotent replay:** same key and body → stored `201`.

## Error flows

- **E1 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E2 — Code already used** (any warehouse, active or not, case-insensitive): `409 DUPLICATE_WAREHOUSE_CODE`.
- **E3 — Idempotency:** `422 IDEMPOTENCY_KEY_REUSED` / `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- **E4 — Not Admin:** Worker/Manager `403`; Seller `403`; no token `401`.

## Business rules

- **BR-1:** Warehouse codes are unique, stored in upper case and **immutable** after creation.
- **BR-2:** Exactly one active warehouse is the default for inbound once any warehouse exists; the first warehouse created gets the flag automatically. Afterwards only UC-WAREHOUSE-005 moves it.
- **BR-3:** `dayStartTime` defaults to `06:00` warehouse-local time, minute precision.
- **BR-4:** `timeZone` is an IANA zone ID; all warehouse-local dates (absences, start-of-day job) use it.
- **BR-5:** The address is the shipping address shown to sellers on inbound shipments (as a plain address, without warehouse identifiers; inbound module). The address country is used by inventory to prefer warehouses in the recipient's country.
- **BR-6:** Warehouses are invisible to sellers: sellers have no access to this endpoint.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `code` | Required; after upper-casing matches `^[A-Z0-9][A-Z0-9_-]{0,31}$` (1–32 chars) | `422 VALIDATION_FAILED` |
| `name` | Required, not blank, max 200 | `422 VALIDATION_FAILED` |
| `address.line1` / `city` | Required, max 200 / 100 | `422 VALIDATION_FAILED` |
| `address.line2` / `postalCode` / `region` | Optional, max 200 / 20 / 100 | `422 VALIDATION_FAILED` |
| `address.country` | Required, valid ISO 3166-1 alpha-2, upper case | `422 VALIDATION_FAILED` |
| `timeZone` | Required, valid IANA zone ID | `422 VALIDATION_FAILED` |
| `dayStartTime` | Optional, `HH:mm`, 00:00–23:59 | `422 VALIDATION_FAILED` |
| `code` uniqueness | Unique across all warehouses | `409 DUPLICATE_WAREHOUSE_CODE` |

## Data created or changed

- `warehouse`: new row. `outbox_event`: domain + audit. `idempotency_record`.

## Events published / consumed

- Published: `warehouse.WarehouseCreated.v1` (topic `warehouse.warehouse.events`, key `warehouseId`) — `warehouseId`, `code`, `name`, `address`, `timeZone`, `defaultForInbound`, `active`, `version`, `occurredAt`. Consumers: inbound, inventory.

## Authorization

- `ADMIN` only.

## Audit and traceability

- `WAREHOUSE_CREATED`: actor = Admin, `warehouseId` = new ID, `resourceType = WAREHOUSE`, `details` = `code`, `name`, `defaultForInbound`. Not seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-5 — `DUPLICATE_WAREHOUSE_CODE` is `409`.

## Acceptance criteria

- [ ] Creating the first warehouse returns `201` with `defaultForInbound = true`; the second gets `false`.
- [ ] `code` `ist-1` is stored as `IST-1`; creating `IST-1` again returns `409 DUPLICATE_WAREHOUSE_CODE`.
- [ ] Omitting `dayStartTime` stores `06:00`.
- [ ] An invalid time zone or country returns `422 VALIDATION_FAILED`.
- [ ] `WarehouseCreated` and audit `WAREHOUSE_CREATED` are written atomically.
- [ ] Concurrent creation of two "first" warehouses results in exactly one default.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
