# Change a staff member's warehouse membership

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-013` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin |
| Goal | The set of warehouses a staff member belongs to is replaced; task assignment and access follow immediately in warehouse-service and within 5 minutes elsewhere. |

## Preconditions

- Caller has `ADMIN`; the staff member exists; the Admin knows `version`.

## Trigger

`PUT /api/v1/staff-members/{staffMemberId}/warehouses` with `warehouseIds[]` and `version`.

## Main flow

1. Validate token, role, body.
2. Load the staff member (else `404`), compare `version` (else `409`).
3. Compute `added` and `removed` sets. Every **added** warehouse must exist (else `404 RESOURCE_NOT_FOUND`, TL-15) and be active (else `422 WAREHOUSE_INACTIVE`). Kept memberships of inactive warehouses are allowed.
4. In one transaction: delete removed `staff_membership` rows, insert added rows (`created_by = sub`), `staff_member.version + 1`, `keycloak_sync_job.desired_revision + 1` (status `PENDING`/kept `CREATE_PENDING`), audit `STAFF_MEMBERSHIP_CHANGED` (old and new sets).
5. After commit:
   - for each **removed** warehouse: the staff member's `ASSIGNED` tasks there are reassigned with the assignment rule (UC-WAREHOUSE-021, reason `MEMBERSHIP_CHANGED`), excluding this staff member;
   - for each **added** active warehouse: its `UNASSIGNED` tasks are retried (reason `WORKER_AVAILABLE`).
6. Return `200` with the staff member.
7. The sync worker writes the full `warehouse_ids` list to Keycloak (UC-WAREHOUSE-017).

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant DB as warehouse DB
    A->>W: PUT /staff-members/{id}/warehouses {warehouseIds, version}
    W->>DB: replace memberships; version+1; sync job desired_revision+1; audit
    W->>W: removed: reassign ASSIGNED tasks (MEMBERSHIP_CHANGED)
    W->>W: added: retry UNASSIGNED tasks (WORKER_AVAILABLE)
    W-->>A: 200
    Note over W: sync worker pushes warehouse_ids to Keycloak
```

## Alternative flows

- **A1 — No change in the set** (`version` matches): `200` with the staff member; no write, no audit, no sync job change, `version` unchanged (TL-7).
- **A2 — `IN_PROGRESS` tasks in a removed warehouse:** stay with the staff member (never moved automatically); a Manager may reassign them (UC-WAREHOUSE-027).
- **A3 — No candidate for a reassigned task:** it becomes `UNASSIGNED` and managers are notified (`TaskUnassigned`).

## Error flows

- **E1 — Unknown staff member:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Added warehouse inactive:** `422 WAREHOUSE_INACTIVE`.
- **E4 — Empty set / duplicates / invalid UUID:** `422 VALIDATION_FAILED`; malformed JSON `400 MALFORMED_REQUEST`.
- **E4a — Unknown added warehouse ID:** `404 RESOURCE_NOT_FOUND` (TL-15).
- **E5 — Manager or other role:** `403` (membership is Admin-only); no token `401`.

## Business rules

- **BR-1:** Only Admins change membership (product owner decision).
- **BR-2:** warehouse-service's membership table is the source of truth; Keycloak's `warehouse_ids` is a mirror written only by the sync job.
- **BR-3:** warehouse-service uses the new membership immediately (scope and assignment). Other services rely on the token claim, which can lag up to 5 minutes (accepted; no forced logout).
- **BR-4:** `PUT` replaces the whole set. The set must contain **at least one** warehouse (TL-16).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `warehouseIds` | Required, at least one entry; array of UUIDs, no duplicates | `422 VALIDATION_FAILED` |
| Added warehouses | Each existing | `404 RESOURCE_NOT_FOUND` |
| Added warehouses | Active | `422 WAREHOUSE_INACTIVE` |
| `version` | Required | `422 VALIDATION_FAILED` |

## Data created or changed

- `staff_membership`, `staff_member.version`, `keycloak_sync_job`, `task` + `task_assignment` (reassignments), `outbox_event` (task events, audit).

## Events published / consumed

- Published: `TaskAssigned` / `TaskUnassigned` for tasks moved by this change.

## Authorization

- `ADMIN` only.

## Audit and traceability

- `STAFF_MEMBERSHIP_CHANGED`: `details` = `previousWarehouseIds`, `newWarehouseIds`; `warehouseId` set when exactly one warehouse applies. Automatic reassignments are visible in task history/events.

## Open decisions

- Resolved: see phase-4-decisions.md TL-16 (at least one warehouse), TL-7 (no-change `PUT`), TL-15 (unknown `warehouseId` → `404`).

## Acceptance criteria

- [ ] Replacing {W1} with {W2} removes W1 access in warehouse-service immediately, increments `desired_revision` and writes `STAFF_MEMBERSHIP_CHANGED`.
- [ ] The worker's `ASSIGNED` W1 tasks are reassigned to another available W1 worker (`TaskAssigned`, reason `MEMBERSHIP_CHANGED`) or become `UNASSIGNED` (`TaskUnassigned`); `IN_PROGRESS` tasks stay.
- [ ] `UNASSIGNED` W2 tasks are retried and may be assigned to the worker (`WORKER_AVAILABLE`).
- [ ] Adding an inactive warehouse returns `422 WAREHOUSE_INACTIVE`; keeping one is allowed.
- [ ] An empty `warehouseIds` returns `422 VALIDATION_FAILED`; an unknown added warehouse returns `404 RESOURCE_NOT_FOUND`.
- [ ] Sending the current set returns `200` without audit, sync job change or `version` change.
- [ ] A Manager gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
