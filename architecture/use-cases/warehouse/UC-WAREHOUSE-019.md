# List staff absences

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-019` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Worker (own absences), Warehouse Manager (staff of own warehouses), Admin |
| Goal | Users see recorded absences for planning. |

## Preconditions

- Caller is the staff member themself (Worker), a Manager sharing a warehouse with them, or Admin.

## Trigger

`GET /api/v1/staff-members/{staffMemberId}/absences?from=&to=`.

## Main flow

1. Validate token and role; load the staff member within scope:
   - Worker: only if `staffMemberId` is the caller's own staff member;
   - Manager: staff of own warehouses (including themself);
   - Admin: anyone.
2. Return a page of absences overlapping `[from, to]` (both inclusive dates, optional); default sort `fromDate,asc`, allowed sort fields `fromDate`, `createdAt` (TL-13).

```mermaid
sequenceDiagram
    actor U as Worker/Manager/Admin
    participant W as warehouse-service
    U->>W: GET /staff-members/{id}/absences?from=2026-12-01&to=2026-12-31
    W->>W: scope check
    W-->>U: 200 page of absences
```

## Alternative flows

- **A1 — No filter:** all absences of the member.

## Error flows

- **E1 — Staff member unknown, outside scope, or (Worker) not self:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Invalid dates, `from > to`, or invalid paging/sort:** `400 VALIDATION_FAILED`.
- **E3 — Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** Worker access is limited to own absences.
- **BR-2:** An absence matches the filter if its range overlaps `[from, to]` (TL-13).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `from`, `to` | ISO dates, `from <= to` | `400 VALIDATION_FAILED` |
| paging | api-conventions §6 | `400 VALIDATION_FAILED` |
| `sort` | `fromDate`, `createdAt` + `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Worker (self), Manager (own warehouses), Admin.

## Audit and traceability

- Not audited.

## Open decisions

- Resolved: see phase-4-decisions.md TL-13 (`from`/`to` mean overlap; default sort `fromDate,asc`).

## Acceptance criteria

- [ ] A Worker sees own absences and gets `404` for a colleague's.
- [ ] A Manager sees absences of staff of their warehouses.
- [ ] `from`/`to` return absences overlapping the range.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
