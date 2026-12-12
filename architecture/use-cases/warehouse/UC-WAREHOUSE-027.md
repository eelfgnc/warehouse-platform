# Manually assign or reassign a task

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-027` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Manager (own warehouses), Admin |
| Goal | A manager gives a task to a specific active staff member of the task's warehouse (worker or manager, including themself), at any time. |

## Preconditions

- Caller is a Manager of the task's warehouse, or Admin; caller knows the task's `version`.

## Trigger

`POST /api/v1/tasks/{taskId}/assign` with `assigneeStaffMemberId` and `version`.

## Main flow

1. Validate token, role, body.
2. Load the task in scope (else `404`); compare `version` (else `409`).
3. Check: status `UNASSIGNED`, `ASSIGNED` or `IN_PROGRESS` (else `409 INVALID_STATE_TRANSITION`); task's warehouse active (else `422 WAREHOUSE_INACTIVE`); target staff member `ACTIVE` (else `422 ASSIGNEE_INACTIVE`) and member of the task's warehouse (else `422 ASSIGNEE_NOT_IN_WAREHOUSE`).
4. In one transaction: set assignee and `assigned_at`; `UNASSIGNED` → `ASSIGNED`; `IN_PROGRESS` **stays `IN_PROGRESS`** with `started_*` kept; `version + 1`; insert `task_assignment` (reason `MANUAL`, `changed_by_user_id = sub`); write `TaskAssigned` (`reason = MANUAL`, `assignedByUserId = sub`) and audit `TASK_REASSIGNED`.
5. Return `200` with the task.

```mermaid
sequenceDiagram
    actor M as Manager
    participant W as warehouse-service
    participant K as Kafka
    M->>W: POST /tasks/{id}/assign {assigneeStaffMemberId, version}
    W->>W: scope, version, state, warehouse active, target active + member
    W->>W: update task; history MANUAL; outbox TaskAssigned + audit
    W-->>M: 200 task
    W--)K: TaskAssigned -> activity notifies new assignee
```

## Alternative flows

- **A1 — Self-assignment by a Manager:** allowed.
- **A2 — Target is absent today:** allowed (absence only affects automatic assignment).
- **A3 — Target equals current assignee** (`version` matches): `200` with the task; no change, no history row, no event, no audit (TL-15).

## Error flows

- **E1 — Task unknown or outside scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Task `COMPLETED`/`CANCELLED`:** `409 INVALID_STATE_TRANSITION`.
- **E4 — Warehouse inactive:** `422 WAREHOUSE_INACTIVE`.
- **E5 — Target inactive or `PROVISIONING`:** `422 ASSIGNEE_INACTIVE`.
- **E6 — Target not a member of the task's warehouse, or unknown:** `422 ASSIGNEE_NOT_IN_WAREHOUSE`.
- **E7 — `assigneeStaffMemberId`/`version` missing:** `422 VALIDATION_FAILED`.
- **E8 — Worker or Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** Managers may assign to any active staff member (worker or manager) of the task's warehouse; automatic assignment uses workers only.
- **BR-2:** A reassigned `IN_PROGRESS` task stays `IN_PROGRESS`.
- **BR-3:** There is no manual "unassign".
- **BR-4:** `version` is required (service document; TL-6).
- **BR-5:** Only the new assignee is notified; the previous assignee is **not** notified in v1 (TL-20).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `assigneeStaffMemberId` | Required UUID | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |
| Target | Active, member of task warehouse | `422 ASSIGNEE_INACTIVE` / `422 ASSIGNEE_NOT_IN_WAREHOUSE` |

## Data created or changed

- `task`, `task_assignment`, `outbox_event`.

## Events published / consumed

- Published: `warehouse.TaskAssigned.v1` (`previousAssigneeUserId`, `assignedByUserId`, `reason = MANUAL`, `assignedAt`; `status` unchanged for `IN_PROGRESS`). Consumer: activity (notifies the new assignee only; the previous assignee is not notified in v1, TL-20).

## Authorization

- Manager (own warehouses), Admin.

## Audit and traceability

- `TASK_REASSIGNED`: actor, `warehouseId`, `sellerId` (task's seller), `resourceType = TASK`, `details` = `previousAssigneeStaffMemberId`, `newAssigneeStaffMemberId`. Not seller-visible.

## Open decisions

- Resolved: see phase-4-decisions.md TL-15 (assign to current assignee is a `200` no-op), TL-5 (`ASSIGNEE_*` and `WAREHOUSE_INACTIVE` are `422`), TL-20 (previous assignee not notified).

## Acceptance criteria

- [ ] A Manager assigns an `UNASSIGNED` task to a worker of the warehouse: `200`, `ASSIGNED`, `TaskAssigned` (`MANUAL`), audit `TASK_REASSIGNED`.
- [ ] Reassigning an `IN_PROGRESS` task keeps `IN_PROGRESS` and `startedAt`.
- [ ] Assigning to an inactive member returns `422 ASSIGNEE_INACTIVE`; to a non-member `422 ASSIGNEE_NOT_IN_WAREHOUSE`.
- [ ] Assigning a task of an inactive warehouse returns `422 WAREHOUSE_INACTIVE`; a completed task `409 INVALID_STATE_TRANSITION`.
- [ ] Stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] Assigning to the current assignee returns `200` and writes no history row, event or audit.
- [ ] A Worker gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
