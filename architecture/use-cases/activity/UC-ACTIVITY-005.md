# Notify staff about task assignments and unassigned tasks

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-005` |
| Service(s) | `activity-service` (consumer); producer: warehouse-service |
| Actors | System |
| Goal | A worker learns that a task was assigned to them; the managers of a warehouse learn that a task has no worker. |

## Preconditions

- activity-service consumes `warehouse.task.events`.

## Trigger

| Event | Condition | Type | Audience | Link |
|---|---|---|---|---|
| `warehouse.TaskCreated.v1` | `assigneeUserId` set | `TASK_ASSIGNED` | `USER` `assigneeUserId` | `TASK` / `taskId` |
| `warehouse.TaskCreated.v1` | `status = UNASSIGNED` | `TASK_WITHOUT_WORKER` | `WAREHOUSE_ROLE` (`warehouseId`, `WAREHOUSE_MANAGER`) | `TASK` / `taskId` |
| `warehouse.TaskAssigned.v1` | always (new assignee) | `TASK_ASSIGNED` | `USER` `assigneeUserId` | `TASK` / `taskId` |
| `warehouse.TaskUnassigned.v1` | always | `TASK_WITHOUT_WORKER` | `WAREHOUSE_ROLE` (`warehouseId`, `WAREHOUSE_MANAGER`) | `TASK` / `taskId` |

`TaskStarted`, `TaskCompleted` and `TaskCancelled` are ignored without an inbox row.

## Main flow

1. Inbox check (same transaction as the insert); duplicates skipped.
2. The consumer selects the notification type and audience from the table.
3. It renders title and body from the template. Content: task type (e.g. Picking), source number (`sourceNumber`, e.g. `FO-00000123`, `IN-00000045`, `QL-00000007`); for `TASK_WITHOUT_WORKER` also that no worker is available.
4. It inserts the `notification` (`dedup_key = <eventId>:<type>`, `ON CONFLICT DO NOTHING`).

```mermaid
sequenceDiagram
    participant WH as warehouse-service
    participant K as Kafka
    participant A as activity-service
    actor W as Worker
    actor M as Managers of warehouse
    WH--)K: TaskCreated / TaskAssigned / TaskUnassigned
    K--)A: event
    alt assignee set
        A->>A: INSERT notification USER assignee (TASK_ASSIGNED)
        W->>A: GET /api/v1/notifications
    else unassigned
        A->>A: INSERT notification WAREHOUSE_ROLE manager (TASK_WITHOUT_WORKER)
        M->>A: GET /api/v1/notifications
    end
```

## Alternative flows

- **A1 — Manager assigns a task to themselves:** `TaskAssigned` notifies the manager as the new assignee (no special case).
- **A2 — Manual reassignment of a started task:** `TaskAssigned` notifies the new assignee.

## Error flows

- **E1 — `TaskCreated` with neither `assigneeUserId` nor `status = UNASSIGNED`:** no notification; warning logged; inbox row recorded.
- **E2 — Missing `taskId`/`warehouseId`, or unparseable payload:** non-retryable, straight to the DLT `warehouse.task.events.dlt`, logged at `ERROR` (TL-9).
- **E3 — Database unavailable:** transient; retried 3 times, then DLT (TL-9).

## Business rules

- **BR-1:** Only the (new) assignee is notified of an assignment; the previous assignee is not notified in v1 (TL-20).
- **BR-2:** "Task without worker" goes to all managers of the task's warehouse (role `WAREHOUSE_MANAGER` and the warehouse in their `warehouse_ids`), resolved at read time.
- **BR-3:** Staff notifications may contain the source number; they do not contain recipient personal data.
- **BR-4:** Each (event, type) produces at most one notification.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `taskId`, `warehouseId`, `taskType`, `sourceNumber` | Present | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `notification`, `processed_event`: insert.

## Events published / consumed

- Consumed: `warehouse.TaskCreated.v1`, `warehouse.TaskAssigned.v1`, `warehouse.TaskUnassigned.v1`.
- Published: none.

## Authorization

- Not applicable (event consumer).

## Audit and traceability

- Not audited (warehouse-service audits task reassignments).

## Open decisions

- Resolved: see phase-4-decisions.md TL-20 (reassigning a task does not notify the previous assignee in v1).

## Acceptance criteria

- [ ] A `TaskCreated` with an assignee creates a `TASK_ASSIGNED` notification visible only to that user.
- [ ] A `TaskCreated` with `status = UNASSIGNED` in warehouse A creates a `TASK_WITHOUT_WORKER` notification visible to managers with A in `warehouse_ids`, and not to managers of warehouse B or to workers of A.
- [ ] A `TaskUnassigned` creates the same manager notification.
- [ ] A `TaskAssigned` notifies the new assignee.
- [ ] `TaskStarted` creates no notification.
- [ ] A duplicate event creates one notification.
