# Run the start-of-day job per warehouse

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-028` |
| Service(s) | `warehouse-service` |
| Actors | system (scheduler) |
| Goal | At each active warehouse's local start-of-day time, unstarted tasks of workers absent today are reassigned and all unassigned tasks get another assignment attempt — exactly once per warehouse per local day. |

## Preconditions

- Warehouses have `timeZone` and `dayStartTime` (default `06:00`).

## Trigger

Scheduler tick (e.g. every minute) on every instance.

## Main flow

1. For each **active** warehouse compute `localNow` in its time zone. It is due if `localNow.time >= dayStartTime` and no `COMPLETED` `start_of_day_run` exists for (`warehouseId`, `localNow.date`).
2. Claim the run: insert (`warehouseId`, `businessDate`) with `status = RUNNING` and a lease; or take over a `FAILED` row or a `RUNNING` row whose lease has expired (`attempts + 1`). Only the instance that wins the claim continues.
3. Step 1: for each `ASSIGNED` task of this warehouse whose assignee cannot do it today (has an absence covering `businessDate`, is `INACTIVE`, or is no longer a member of this warehouse), reassign it (UC-WAREHOUSE-021, reason `START_OF_DAY`, excluding that assignee).
4. Step 2: for each `UNASSIGNED` task of this warehouse (oldest first), try to assign (reason `START_OF_DAY`).
5. Each task is handled in its own short transaction under the assignment lock; the lease is renewed while running.
6. Set the run `COMPLETED` with counters `reassignedCount`, `assignedCount`, `unassignedCount`.

```mermaid
sequenceDiagram
    participant S as Scheduler
    participant W as warehouse-service
    participant DB as warehouse DB
    S->>W: tick
    W->>DB: due active warehouses (local time >= dayStartTime, no COMPLETED run today)
    W->>DB: claim start_of_day_run (warehouse, local date)
    loop ASSIGNED tasks of unavailable assignees
        W->>DB: reassign (START_OF_DAY)
    end
    loop UNASSIGNED tasks
        W->>DB: try assign (START_OF_DAY)
    end
    W->>DB: run COMPLETED + counters
```

## Alternative flows

- **A1 — Service was down at the start time:** the job runs as soon as the service is up again on the same local day.
- **A2 — Re-run after failure:** harmless; each step recomputes from current data.
- **A3 — `dayStartTime` changed after today's run:** not run again today.
- **A4 — Inactive warehouse:** skipped.

## Error flows

- **E1 — Error during the run:** `status = FAILED`, `last_error` (sanitized); the next tick reclaims it (`attempts + 1`).
- **E2 — Instance crash:** the lease expires and another instance takes over.

## Business rules

- **BR-1:** Exactly one completed run per warehouse per local business date.
- **BR-2:** `IN_PROGRESS` tasks are never touched.
- **BR-3:** Uses the same assignment rule as all other triggers (UC-WAREHOUSE-021).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| — | No input | — |

## Data created or changed

- `start_of_day_run` (purged after 90 days), `task`, `task_assignment`, `outbox_event`.

## Events published / consumed

- Published: `TaskAssigned` (reason `START_OF_DAY`), `TaskUnassigned` (`NO_AVAILABLE_WORKER`).

## Authorization

- Internal.

## Audit and traceability

- No audit (automatic assignment). Run counters and logs per warehouse/date.

## Open decisions

- None.

## Acceptance criteria

- [ ] At 06:00 local time of a warehouse in `Europe/Istanbul`, the job runs once for that warehouse and date, independent of the server time zone.
- [ ] `ASSIGNED` tasks of a worker absent today move to another worker or become `UNASSIGNED`.
- [ ] `UNASSIGNED` tasks are assigned when a candidate exists.
- [ ] Two instances never run the same warehouse/date concurrently; a crashed run is taken over after the lease expires.
- [ ] A service started at 09:00 local runs the job immediately for that day.
- [ ] Inactive warehouses are skipped.
