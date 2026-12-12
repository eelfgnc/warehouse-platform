# Remove a staff absence

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-020` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Manager (staff of own warehouses), Admin |
| Goal | A current or future absence is removed (e.g. the worker came back early), and waiting tasks can be assigned to the worker again. |

## Preconditions

- Caller is `ADMIN` or a Manager sharing a warehouse with the staff member.
- The absence is not entirely in the past.

## Trigger

`DELETE /api/v1/staff-members/{staffMemberId}/absences/{absenceId}`.

## Main flow

1. Validate token and role; load staff member (scope) and the absence belonging to them (else `404`).
2. Check that the absence is current or future: `toDate >= today`, where "today" is the local date of a warehouse the member belongs to, evaluated per warehouse with each warehouse's own time zone; the absence counts as past only if `toDate < today` in **every** one of the member's warehouses (else E2) (TL-17).
3. In one transaction: delete the row; audit `STAFF_ABSENCE_REMOVED` with the dates (the audit log keeps the history).
4. After commit: retry the `UNASSIGNED` tasks of the member's active warehouses (UC-WAREHOUSE-021, reason `WORKER_AVAILABLE`).
5. Return `204 No Content`.

```mermaid
sequenceDiagram
    actor M as Manager
    participant W as warehouse-service
    M->>W: DELETE /staff-members/{id}/absences/{absenceId}
    W->>W: scope, not in the past, delete, audit
    W->>W: retry UNASSIGNED tasks (WORKER_AVAILABLE)
    W-->>M: 204
```

## Alternative flows

- **A1 — Absence covering today removed:** the worker becomes a candidate immediately.

## Error flows

- **E1 — Unknown staff member/absence or out of scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Absence entirely in the past:** `422 VALIDATION_FAILED` (see Open decisions).
- **E3 — Worker or Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** Only current or future absences can be removed; past absences remain as records (TL-17).
- **BR-2:** Removal is a physical delete; history lives in the audit log.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Absence | `toDate >= today` (warehouse-local, see step 2) | `422 VALIDATION_FAILED` |

## Data created or changed

- `staff_absence` (delete); `task`, `task_assignment`; `outbox_event`.

## Events published / consumed

- Published: `TaskAssigned` (reason `WORKER_AVAILABLE`) for tasks assigned by the retry.

## Authorization

- `ADMIN`; Manager (own warehouses).

## Audit and traceability

- `STAFF_ABSENCE_REMOVED`: `details` = `fromDate`, `toDate`.

## Open decisions

- **Error code for a past absence:** no domain code exists (`422 VALIDATION_FAILED` used); a dedicated code may be preferred.
- Resolved: see phase-4-decisions.md TL-17 ("today" per warehouse time zone; only current/future absences may be deleted).

## Acceptance criteria

- [ ] Deleting a future absence returns `204` and writes audit `STAFF_ABSENCE_REMOVED`.
- [ ] Deleting an absence covering today makes the worker eligible; `UNASSIGNED` tasks of their warehouses are assigned (`WORKER_AVAILABLE`).
- [ ] Deleting a past absence returns `422`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
