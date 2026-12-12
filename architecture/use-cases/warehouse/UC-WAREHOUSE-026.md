# Start a task

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-026` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Worker or Warehouse Manager who is the task's assignee |
| Goal | The assignee marks an `ASSIGNED` task as started; it is never moved automatically afterwards, and fulfillment learns that picking has started. |

## Preconditions

- The caller is the current assignee; the task is `ASSIGNED`; its warehouse is in the caller's scope.

## Trigger

The worker taps "Start" → `POST /api/v1/tasks/{taskId}/start`, optional body `{version}`.

## Main flow

1. Validate token and role; resolve the caller's staff member (`keycloak_user_id = sub`).
2. Load the task in scope (Worker: only own tasks, else `404`).
3. Check: caller is the assignee (else E2); status is `ASSIGNED` (else E3/E4).
4. In one transaction: `status = IN_PROGRESS`, `started_at = now`, `started_by_staff_member_id` = caller, `updated_by = sub`, `version + 1`; write `TaskStarted` (`startedByUserId`, `startedAt`).
5. Return `200` with the task.
6. For a `PICKING` task, fulfillment-service consumes `TaskStarted` and moves the order to `PICKING` (seller can no longer cancel; fulfillment module).

```mermaid
sequenceDiagram
    actor U as Assignee
    participant W as warehouse-service
    participant K as Kafka
    participant F as fulfillment-service
    U->>W: POST /api/v1/tasks/{id}/start
    W->>W: assignee == caller, status ASSIGNED
    W->>W: IN_PROGRESS; outbox TaskStarted
    W-->>U: 200 task
    W--)K: TaskStarted
    K--)F: PICKING task -> order PICKING
```

## Alternative flows

- **A1 — Manager starts a task they assigned to themself:** allowed (same rules).

## Error flows

- **E1 — Task unknown / outside scope / (Worker) not own:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Caller is not the assignee** (a Manager of the task's warehouse, or task `UNASSIGNED`): `422 TASK_NOT_ASSIGNED_TO_CALLER`. A Worker who is not the assignee never sees the task and gets `404` (E1) (TL-5).
- **E3 — Already started (`IN_PROGRESS`):** `409 TASK_ALREADY_STARTED`.
- **E4 — `COMPLETED` / `CANCELLED`:** `409 INVALID_STATE_TRANSITION`.
- **E5 — Version mismatch (if sent):** `409 CONCURRENT_MODIFICATION`.
- **E6 — Admin or Seller:** `403` (Admins are not staff members); no token `401`.

## Business rules

- **BR-1:** Only the current assignee can start a task, and only from `ASSIGNED`.
- **BR-2:** `IN_PROGRESS` tasks are never moved by automatic triggers; only a manager can reassign them (UC-WAREHOUSE-027).
- **BR-3:** Starting is optional for the business flow: a result event completes a task even if never started (assignment is not a lock).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Caller | Assignee | `422 TASK_NOT_ASSIGNED_TO_CALLER` |
| State | `ASSIGNED` | `409 TASK_ALREADY_STARTED` / `409 INVALID_STATE_TRANSITION` |
| `version` | Optional; if sent, equals current | `409 CONCURRENT_MODIFICATION` |

## Data created or changed

- `task`; `outbox_event`.

## Events published / consumed

- Published: `warehouse.TaskStarted.v1` (`startedByUserId`, `startedAt`). Consumer: fulfillment (for `PICKING`).

## Authorization

- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` being the assignee.

## Audit and traceability

- Not a critical action (not audited); visible on the task and in the event.

## Open decisions

- **Starting a task in an inactive warehouse** (assigned before deactivation): not specified; recommendation: allowed.
- Resolved: see phase-4-decisions.md TL-5 (`TASK_NOT_ASSIGNED_TO_CALLER` is `422`; a non-assignee Worker gets `404`), TL-6 (`version` optional).

## Acceptance criteria

- [ ] The assignee starts an `ASSIGNED` task: `200`, `IN_PROGRESS`, `TaskStarted` published.
- [ ] A second start returns `409 TASK_ALREADY_STARTED`.
- [ ] A stale `version`, if sent, returns `409 CONCURRENT_MODIFICATION`.
- [ ] A Manager starting a task assigned to someone else gets `422 TASK_NOT_ASSIGNED_TO_CALLER`; a Worker gets `404`.
- [ ] After start, absence/deactivation/start-of-day no longer move the task.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
