# Change the default inbound warehouse

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-005` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin |
| Goal | Another active warehouse becomes the one that receives new inbound shipments (v1 rule); the previous default loses the flag. |

## Preconditions

- Caller has `ADMIN`; the target warehouse exists and is active.

## Trigger

`POST /api/v1/warehouses/{warehouseId}/make-default-for-inbound`, optional body `{version}`.

## Main flow

1. Validate token and role; load the target (else `404`); check active (else E2).
2. In one transaction: lock the current default and the target; set the old default `default_for_inbound = false` and **flush**; then set the target `true` (the partial unique index is not deferrable). Both rows `version + 1`.
3. Write two `WarehouseUpdated` events (old and new default) and audit `DEFAULT_INBOUND_WAREHOUSE_CHANGED`.
4. Return `200` with the target warehouse.
5. inbound-service uses the new default for shipments from now on (inbound module).

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant DB as warehouse DB
    participant K as Kafka
    A->>W: POST /warehouses/{id}/make-default-for-inbound
    W->>DB: BEGIN; lock old default + target
    W->>DB: old.default=false; flush; target.default=true
    W->>DB: outbox 2x WarehouseUpdated + audit
    W->>DB: COMMIT
    W-->>A: 200
    W--)K: WarehouseUpdated (old), WarehouseUpdated (new)
```

## Alternative flows

- **A1 — Target already the default:** `200` with the warehouse; no change, no event, no audit (TL-15).

## Error flows

- **E1 — Unknown warehouse:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Target inactive:** `422 WAREHOUSE_INACTIVE`.
- **E2a — `version` sent and stale:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** At most one warehouse has `defaultForInbound = true`, and it must be active; after this action exactly one has it.
- **BR-2:** Both events are published in the same transaction so consumers never see zero or two defaults for long.
- **BR-3:** Existing shipments keep their warehouse; only new assignments change (inbound module).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Target | Active | `422 WAREHOUSE_INACTIVE` |
| `version` | Optional; if sent, equals the target's current version | `409 CONCURRENT_MODIFICATION` |

## Data created or changed

- `warehouse` ×2 (`default_for_inbound`, `version`); `outbox_event` ×3.

## Events published / consumed

- Published: `warehouse.WarehouseUpdated.v1` for the old and the new default. Consumers: inbound, inventory.

## Authorization

- `ADMIN` only.

## Audit and traceability

- `DEFAULT_INBOUND_WAREHOUSE_CHANGED`: actor = Admin, `warehouseId` = new default, `details` = `previousWarehouseId`, `newWarehouseId`.

## Open decisions

- Resolved: see phase-4-decisions.md TL-15 — already default is a `200` no-op; TL-5 — `WAREHOUSE_INACTIVE` is `422`; TL-6 — optional `version`.

## Acceptance criteria

- [ ] After the call the target has `defaultForInbound = true` and the previous default `false`; two `WarehouseUpdated` events and one audit entry are written atomically.
- [ ] An inactive target returns `422 WAREHOUSE_INACTIVE` and nothing changes.
- [ ] The database never holds two defaults (concurrent calls).
- [ ] Calling it for the current default returns `200` and writes no event and no audit.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
