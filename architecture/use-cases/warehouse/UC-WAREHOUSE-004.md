# Deactivate or reactivate a warehouse

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-004` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin |
| Goal | A warehouse is taken out of operation (no new locations, members or task assignments) or put back into operation, keeping all existing data. |

## Preconditions

- Caller has `ADMIN`; the warehouse exists.
- Deactivate: the warehouse is active and **not** the default for inbound.

## Trigger

`POST /api/v1/warehouses/{warehouseId}/deactivate` or `.../reactivate`, optional body `{version}`.

## Main flow

Deactivate:

1. Validate token and role; load the warehouse (else `404`).
2. If inactive → E2. If `defaultForInbound = true` → E3.
3. In one transaction: `active = false`, `deactivated_at`, `deactivated_by = sub`, `version + 1`; write `warehouse.WarehouseDeactivated.v1` (snapshot, `active=false`) and audit `WAREHOUSE_DEACTIVATED`.
4. Return `200`.

Reactivate:

1. If active → E2.
2. In one transaction: `active = true`, clear deactivation fields, `version + 1`; write `WarehouseUpdated` (snapshot, `active=true`) and audit `WAREHOUSE_REACTIVATED`.
3. Then retry all `UNASSIGNED` tasks of this warehouse with the assignment rule (UC-WAREHOUSE-021, reason `WORKER_AVAILABLE`), each task in its own short transaction.
4. Return `200`.

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant K as Kafka
    A->>W: POST /warehouses/{id}/deactivate
    alt default for inbound
        W-->>A: 422 DEFAULT_WAREHOUSE_REQUIRED
    else
        W->>W: active=false; outbox WarehouseDeactivated + audit
        W-->>A: 200
        W--)K: WarehouseDeactivated -> inbound, inventory
    end
    A->>W: POST /warehouses/{id}/reactivate
    W->>W: active=true; outbox WarehouseUpdated + audit
    W->>W: retry UNASSIGNED tasks (WORKER_AVAILABLE)
    W-->>A: 200
```

## Alternative flows

- **A1 — Idempotent replay** with the same key: stored `200`.

## Error flows

- **E1 — Unknown warehouse:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Wrong state:** `409 INVALID_STATE_TRANSITION`.
- **E2a — `version` sent and stale:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Deactivating the default-for-inbound warehouse:** `422 DEFAULT_WAREHOUSE_REQUIRED` (make another warehouse the default first, UC-WAREHOUSE-005).
- **E4 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** A deactivated warehouse:
  - accepts no new locations (UC-WAREHOUSE-006) and no location reactivation;
  - accepts no new staff memberships (UC-WAREHOUSE-010, UC-WAREHOUSE-013);
  - gets no task assignments, automatic or manual; tasks created there from events stay `UNASSIGNED`;
  - is skipped by the start-of-day job;
  - keeps all existing data: locations, memberships, tasks (existing `ASSIGNED`/`IN_PROGRESS` assignments are not changed by the deactivation).
- **BR-2:** Tasks of an inactive warehouse are still created, completed and cancelled by events.
- **BR-3:** The default-for-inbound warehouse cannot be deactivated (it must always be active).
- **BR-4:** Reactivation retries the warehouse's `UNASSIGNED` tasks immediately.
- **BR-5:** Effects in other services (inbound's warehouse choice, inventory's reservable warehouses) follow from the events in those modules.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| State | Deactivate: active and not default; reactivate: inactive | `409 INVALID_STATE_TRANSITION` / `422 DEFAULT_WAREHOUSE_REQUIRED` |
| `version` | Optional; if sent, equals current | `409 CONCURRENT_MODIFICATION` |

## Data created or changed

- `warehouse`; `outbox_event`; on reactivation also `task` and `task_assignment` for newly assigned tasks.

## Events published / consumed

- Published: `WarehouseDeactivated` / `WarehouseUpdated` (reactivation); `TaskAssigned` per task assigned on reactivation.

## Authorization

- `ADMIN` only.

## Audit and traceability

- `WAREHOUSE_DEACTIVATED` / `WAREHOUSE_REACTIVATED`: actor = Admin, `warehouseId`, `resourceType = WAREHOUSE`. Automatic assignments are visible in task history and events, not audited individually.

## Open decisions

- Resolved: see phase-4-decisions.md TL-5 — `DEFAULT_WAREHOUSE_REQUIRED` is `422`; TL-6 — `version` optional, mismatch `409`.

## Acceptance criteria

- [ ] Deactivating a non-default active warehouse returns `200`, `active = false`, publishes `WarehouseDeactivated`.
- [ ] Deactivating the default warehouse returns `422 DEFAULT_WAREHOUSE_REQUIRED`.
- [ ] Deactivating an inactive warehouse or reactivating an active one returns `409 INVALID_STATE_TRANSITION`.
- [ ] A stale `version`, if sent, returns `409 CONCURRENT_MODIFICATION`.
- [ ] After deactivation: creating a location, adding a member, or assigning a task in it fails with `WAREHOUSE_INACTIVE`; a new task from an event stays `UNASSIGNED`.
- [ ] Reactivation publishes `WarehouseUpdated` with `active = true` and assigns the warehouse's `UNASSIGNED` tasks to available workers (`TaskAssigned` reason `WORKER_AVAILABLE`).
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
