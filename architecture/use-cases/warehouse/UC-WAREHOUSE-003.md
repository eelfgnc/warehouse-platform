# Update a warehouse

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-003` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin |
| Goal | The Admin corrects name, shipping address, time zone or start-of-day time of a warehouse. |

## Preconditions

- Caller has `ADMIN`; the warehouse exists; the Admin knows its `version`.

## Trigger

`PUT /api/v1/warehouses/{warehouseId}` with `name`, `address`, `timeZone`, `dayStartTime`, `version`.

## Main flow

1. warehouse-service validates token, role and body (same field rules as UC-WAREHOUSE-001; `code` is not part of the body).
2. In one transaction: load the warehouse (else `404`), compare `version` (else `409`), replace the editable fields, `updated_by = sub`, `version + 1`; write `warehouse.WarehouseUpdated.v1` (full snapshot) and audit `WAREHOUSE_UPDATED`.
3. Return `200` with the warehouse.

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant K as Kafka
    A->>W: PUT /api/v1/warehouses/{id} {name, address, timeZone, dayStartTime, version}
    W->>W: validate, check version, update, outbox
    W-->>A: 200 warehouse
    W--)K: WarehouseUpdated -> inbound, inventory
```

## Alternative flows

- **A1 — Inactive warehouse:** can be updated as well.
- **A2 — `dayStartTime` or `timeZone` changed after today's start-of-day run:** the job does not run again today (UC-WAREHOUSE-028); the new values apply from the next local day.
- **A3 — Address change of the default warehouse:** inbound shows the new address on shipments from its updated read model (inbound module).
- **A4 — No change** (all editable fields equal the stored values, `version` matches): `200` with the current warehouse; no write, no event, no audit, `version` unchanged (TL-7).

## Error flows

- **E1 — Unknown warehouse:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E4 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** `code`, `active` and `defaultForInbound` are not changed by `PUT` (dedicated actions exist).
- **BR-2:** Field rules as in UC-WAREHOUSE-001; omitted optional fields are cleared (PUT replaces).
- **BR-3:** `dayStartTime` is minute precision; `dayStartTime` omitted → see Open decisions.
- **BR-4:** A `PUT` that changes nothing writes nothing (TL-7).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `name`, `address`, `timeZone`, `dayStartTime` | As in UC-WAREHOUSE-001 | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |

## Data created or changed

- `warehouse` (fields, `updated_*`, `version`); `outbox_event`.

## Events published / consumed

- Published: `warehouse.WarehouseUpdated.v1` (full snapshot incl. `version`). Consumers: inbound, inventory.

## Authorization

- `ADMIN` only.

## Audit and traceability

- `WAREHOUSE_UPDATED`: actor = Admin, `warehouseId`, `resourceType = WAREHOUSE`, `details` = old/new values of changed fields.

## Open decisions

- **`dayStartTime` omitted in `PUT`:** reset to `06:00` or required? Recommendation: required in `PUT`.
- Resolved: see phase-4-decisions.md TL-7 (no-change `PUT`).
- `WarehouseUpdated` payload does not include `dayStartTime` (events.md); fine since no consumer needs it — noted only.

## Acceptance criteria

- [ ] An Admin can change name, address, time zone and start time; `200`, `version + 1`, `WarehouseUpdated` and audit written atomically.
- [ ] A `code` in the body does not change the code.
- [ ] A stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] An invalid time zone returns `422 VALIDATION_FAILED`.
- [ ] A `PUT` with unchanged values returns `200`, writes no event and no audit, and leaves `version` unchanged.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
