# Auto-assign a task to a worker

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-021` |
| Service(s) | `warehouse-service` |
| Actors | system (assignment engine) |
| Goal | Each task that needs a worker gets the available worker of its warehouse with the fewest open tasks, or stays `UNASSIGNED` and managers are notified. This use case defines the single assignment rule used by all triggers. |

## Preconditions

- A task needs an assignment decision (see Trigger). The task's warehouse is active (otherwise the task stays/becomes `UNASSIGNED` without a decision).

## Trigger

| Trigger | Tasks considered | Reason recorded |
|---|---|---|
| Task created from an event (UC-WAREHOUSE-022/023/024) | the new task | `TASK_CREATED` (reported via `TaskCreated`) |
| Start-of-day job (UC-WAREHOUSE-028) | `ASSIGNED` tasks whose assignee is absent, `INACTIVE` or no longer a member of the warehouse, then all `UNASSIGNED` | `START_OF_DAY` |
| Absence covering today recorded (UC-WAREHOUSE-018) | that member's `ASSIGNED` tasks | `ABSENCE` |
| Staff member deactivated (UC-WAREHOUSE-014) | that member's `ASSIGNED` tasks | `ASSIGNEE_DEACTIVATED` |
| Membership removed (UC-WAREHOUSE-013) | that member's `ASSIGNED` tasks in removed warehouses | `MEMBERSHIP_CHANGED` |
| Worker reactivated, membership added, absence removed, warehouse reactivated, role changed Manager → Worker (TL-16) | `UNASSIGNED` tasks of the affected active warehouse(s) | `WORKER_AVAILABLE` |

## Main flow

For one task in active warehouse `W`, with `today` = current date in `W.timeZone`:

1. Take the global assignment lock (`pg_advisory_xact_lock` with a fixed key) in the decision's transaction, so two decisions never pick the same "least loaded" worker from one snapshot.
2. **Candidates:** staff members with role `WAREHOUSE_WORKER`, status `ACTIVE`, a membership in `W`, and no absence with `fromDate <= today <= toDate`. When moving a task away from someone, that person is excluded.
3. **Choice:** the candidate with the fewest open tasks (`ASSIGNED` + `IN_PROGRESS`) counted **across all warehouses** of the worker. Tie: the candidate whose most recent assignment (any task, any warehouse) is the oldest; never assigned counts as oldest; final tie-break by staff member ID.
4. **Write:** set `assignee_staff_member_id`, `assigned_at`, `status = ASSIGNED` (from `UNASSIGNED`); insert `task_assignment` (from, to, reason, `changed_by_user_id = NULL`); write the task event to the outbox.
5. **No candidate:**
   - new task: created `UNASSIGNED` (no history row); `TaskCreated` with `status = UNASSIGNED` notifies the warehouse's managers;
   - task that loses its assignee: `status = UNASSIGNED`, history row with `to = NULL`, `TaskUnassigned` (`reason = NO_AVAILABLE_WORKER`);
   - `UNASSIGNED` task retried: stays unchanged, no event.

```mermaid
sequenceDiagram
    participant T as Trigger
    participant E as Assignment engine
    participant DB as warehouse DB
    participant K as Kafka
    T->>E: task(s) needing a decision
    E->>DB: advisory lock
    E->>DB: candidates: active workers of W, not absent today (W time zone)
    E->>DB: open-task counts (all warehouses), last assignment time
    alt candidate
        E->>DB: task ASSIGNED, task_assignment row, outbox TaskCreated/TaskAssigned
    else none
        E->>DB: UNASSIGNED; outbox TaskCreated(UNASSIGNED) / TaskUnassigned
    end
    DB--)K: relay -> activity notifies assignee or managers
```

## Alternative flows

- **A1 — Inactive warehouse:** no decision; new tasks are created `UNASSIGNED`; tasks become eligible after reactivation.
- **A2 — Batch triggers:** each task is decided in its own short transaction, oldest task first (`created_at`).

## Error flows

- **E1 — Database error during a decision:** the transaction rolls back; for event triggers the consumer retries the event; for jobs the next run retries.

## Business rules

- **BR-1:** Only workers are auto-assigned; managers are never chosen automatically.
- **BR-2:** `IN_PROGRESS` tasks are never moved automatically.
- **BR-3:** Absence is evaluated against the task warehouse's local date.
- **BR-4:** Assignment controls what a worker sees, but it is **not a lock**: inbound, fulfillment and inventory only enforce the warehouse boundary; the audit log records who did the work.
- **BR-5:** Automatic assignments are recorded in task history and events, not in the audit log. `assignedByUserId` in events = `system:warehouse-service`.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| — | Internal decision, no input | — |

## Data created or changed

- `task`, `task_assignment` (append-only), `outbox_event`.

## Events published / consumed

- Published (topic `warehouse.task.events`, key `taskId`, `sellerid` set; common fields `taskId`, `taskType`, `warehouseId`, `sellerId`, `sourceType`, `sourceId`, `sourceNumber`, `status`, `assigneeStaffMemberId`, `assigneeUserId`):
  - `TaskCreated` (`createdAt`) — with assignee or `status = UNASSIGNED`;
  - `TaskAssigned` (`previousAssigneeUserId`, `assignedByUserId`, `reason`, `assignedAt`);
  - `TaskUnassigned` (`previousAssigneeUserId`, `reason = NO_AVAILABLE_WORKER`, `occurredAt`).
- Consumer: activity-service (notifies the new assignee, or the managers of the warehouse when unassigned).

## Authorization

- Internal.

## Audit and traceability

- No audit for automatic assignments. Task history (`task_assignment`) records who/when/why.

## Open decisions

- None.

## Acceptance criteria

- [ ] With workers A (2 open tasks across all warehouses) and B (1), a new task goes to B.
- [ ] With equal counts, the worker whose last assignment is older wins; a never-assigned worker beats one with assignments.
- [ ] An absent worker (absence covers today in the task warehouse's time zone) is never chosen.
- [ ] Managers and inactive staff are never auto-assigned.
- [ ] With no candidate, a new task is `UNASSIGNED` and `TaskCreated` carries `status = UNASSIGNED`; a task losing its assignee publishes `TaskUnassigned` with `NO_AVAILABLE_WORKER`.
- [ ] Two concurrent decisions do not both pick the same worker based on the same count (lock test).
- [ ] `IN_PROGRESS` tasks are never changed by any automatic trigger.
