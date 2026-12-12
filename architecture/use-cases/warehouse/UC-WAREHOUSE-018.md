# Record a staff absence

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-018` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Manager (staff of own warehouses), Admin |
| Goal | An absence period is recorded so the worker is not auto-assigned on those days; if it covers today, their unstarted tasks move immediately. |

## Preconditions

- Caller is `ADMIN`, or `WAREHOUSE_MANAGER` sharing at least one warehouse with the staff member.

## Trigger

`POST /api/v1/staff-members/{staffMemberId}/absences` with `fromDate`, `toDate`, `note` (optional).

## Main flow

1. Validate token, role, body.
2. Load the staff member in the caller's scope (else `404`).
3. In one transaction: insert `staff_absence` (UUIDv7, inclusive dates, `created_by = sub`); the exclusion constraint rejects overlaps with existing absences of this member (else E2); audit `STAFF_ABSENCE_RECORDED`.
4. After commit: for each warehouse in which the member has `ASSIGNED` tasks, compute today's date in that warehouse's time zone; if the absence covers it, reassign those tasks with the assignment rule (UC-WAREHOUSE-021, reason `ABSENCE`, excluding this member).
5. Return `201 Created`, `Location: /api/v1/staff-members/{id}/absences/{absenceId}`, body = absence (`id`, `staffMemberId`, `fromDate`, `toDate`, `note`, `createdAt`).

```mermaid
sequenceDiagram
    actor M as Manager
    participant W as warehouse-service
    M->>W: POST /staff-members/{id}/absences {fromDate, toDate, note}
    W->>W: scope check; INSERT absence (no overlap); audit
    alt covers today (warehouse-local)
        W->>W: reassign ASSIGNED tasks (ABSENCE)
    end
    W-->>M: 201 Created
```

## Alternative flows

- **A1 — Future absence:** no immediate effect; the start-of-day job and every assignment decision exclude the worker on those days.
- **A2 — Absence for a manager:** stored; managers are not auto-assigned anyway, but the record documents availability.
- **A3 — Absence entirely in the past:** allowed and stored for the record; it has no effect on assignment (TL-17).

## Error flows

- **E1 — Staff member unknown or outside scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Overlaps an existing absence of this member:** `409 ABSENCE_OVERLAPS`.
- **E3 — `toDate` before `fromDate`, missing dates, note > 1000:** `422 VALIDATION_FAILED`; malformed JSON or a non-date value `400 MALFORMED_REQUEST`.
- **E4 — Worker or Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** Absence dates are calendar dates, inclusive, interpreted in the time zone of the warehouse whose task is being assigned.
- **BR-2:** Absences of one member never overlap; there is no update — remove and record again.
- **BR-3:** A worker is available on a day if `ACTIVE`, a member of the warehouse and without an absence covering that warehouse-local date.
- **BR-4:** `IN_PROGRESS` tasks are never moved automatically.
- **BR-5:** The note is optional free text; no medical details are expected.
- **BR-6:** Past absences may be recorded (record keeping); only future or current absences may be removed (UC-WAREHOUSE-020). "Today" is the warehouse-local date (TL-17).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `fromDate`, `toDate` | Required ISO dates, `toDate >= fromDate` | `422 VALIDATION_FAILED` |
| `note` | Optional, max 1000 | `422 VALIDATION_FAILED` |
| Overlap | None with the member's other absences | `409 ABSENCE_OVERLAPS` |

## Data created or changed

- `staff_absence`; `task`, `task_assignment` (reassignment); `outbox_event`.

## Events published / consumed

- Published: `TaskAssigned` (reason `ABSENCE`) / `TaskUnassigned` for moved tasks.

## Authorization

- `ADMIN`; `WAREHOUSE_MANAGER` for staff of own warehouses. Workers cannot record absences.

## Audit and traceability

- `STAFF_ABSENCE_RECORDED`: `details` = `fromDate`, `toDate` (note omitted); `warehouseId` see Open decisions.

## Open decisions

- **Audit `warehouseId` for multi-warehouse staff:** the data model says it is set for absence actions, but a member can belong to several warehouses. Recommendation: set it only when the member belongs to exactly one warehouse (same as membership changes).
- **Maximum length of an absence** — none specified.
- Resolved: see phase-4-decisions.md TL-17 (past absences allowed), TL-5 (`ABSENCE_OVERLAPS` is `409`).

## Acceptance criteria

- [ ] A Manager records an absence for a worker of their warehouse: `201`, audit written.
- [ ] An absence covering today (warehouse-local) immediately reassigns the worker's `ASSIGNED` tasks in that warehouse; `IN_PROGRESS` tasks stay.
- [ ] An overlapping absence returns `409 ABSENCE_OVERLAPS`; adjacent ranges are allowed.
- [ ] `toDate < fromDate` returns `422 VALIDATION_FAILED`.
- [ ] An absence entirely in the past is stored (`201`) and reassigns nothing.
- [ ] A Manager of another warehouse gets `404`; a Worker gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
