# List and view tasks

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-025` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager, Admin |
| Goal | A worker sees their own task queue; a manager sees all tasks of their warehouses including unassigned ones; an Admin sees everything. |

## Preconditions

- Caller has `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` or `ADMIN`.

## Trigger

`GET /api/v1/tasks` (filters `status`, `type`, `warehouseId`, `assigneeId`, `sourceType`, `sourceId`) or `GET /api/v1/tasks/{taskId}`.

## Main flow

1. Validate token and role; resolve the caller's staff member and memberships (own data).
2. Visibility:
   - **Worker:** only tasks whose **current assignee** is the caller (any status);
   - **Manager:** all tasks of own warehouses, including `UNASSIGNED`;
   - **Admin:** all tasks.
3. Apply filters (repeatable `status`/`type` = OR), always intersected with visibility. Default sort `createdAt,desc`; allowed sort fields `createdAt`, `assignedAt`, `type` (TL-13).
4. List items: `id`, `type`, `status`, `warehouseId`, `sellerId`, `sourceType`, `sourceId`, `sourceNumber`, assignee (`staffMemberId`, display name), `assignedAt`, `startedAt`, `createdAt`, `version`, and a short source summary (from the task source context).
5. Detail: list fields plus full source context (status, attributes, line summary), `completedAt`, `completedByUserId`, `cancelledAt`, `cancelReason`, and the **assignment history** (from, to, reason, changed by, time).

```mermaid
sequenceDiagram
    actor U as Worker
    participant W as warehouse-service
    U->>W: GET /api/v1/tasks?status=ASSIGNED&status=IN_PROGRESS
    W->>W: assignee = caller
    W-->>U: 200 own tasks with source summary
    U->>W: GET /api/v1/tasks/{id}
    W-->>U: 200 details + history, or 404 if not own
```

## Alternative flows

- **A1 — Manager filters `status=UNASSIGNED`:** the "tasks without worker" list.
- **A2 — `warehouseId` outside scope:** empty page.
- **A3 — Seller name display:** the SPA resolves `sellerId` via seller-service (UC-SELLER-007).
- **A4 — `INACTIVE` staff member with a still-valid token:** no scope (TL-11): empty list, `404` on detail.

## Error flows

- **E1 — Task unknown, outside scope, or (Worker) not assigned to the caller:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Invalid query parameters:** `400 VALIDATION_FAILED`.
- **E3 — Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** A worker sees only tasks currently assigned to them; a task reassigned away disappears from their list.
- **BR-2:** Task data may include warehouse data; sellers never have access.
- **BR-3:** No buyer personal data is shown on tasks.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status`, `type`, `sourceType` | Valid enum values | `400 VALIDATION_FAILED` |
| `warehouseId`, `assigneeId`, `sourceId` | UUIDs | `400 VALIDATION_FAILED` |
| paging | api-conventions §6 | `400 VALIDATION_FAILED` |
| `sort` | `createdAt`, `assignedAt`, `type` + `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Worker (own), Manager (own warehouses), Admin (all). Seller `403`.

## Audit and traceability

- Not audited.

## Open decisions

- **Worker history:** should a worker also see tasks they completed but that were later reassigned? Current rule: only current assignee.
- Resolved: see phase-4-decisions.md TL-13 (default sort `createdAt,desc`; sort fields listed above), TL-11.

## Acceptance criteria

- [ ] A worker's list contains only tasks assigned to them; another task's detail returns `404`.
- [ ] A manager of W1 sees all W1 tasks including `UNASSIGNED`, none of W2.
- [ ] Filters combine (AND across fields, OR within repeated values).
- [ ] Detail contains source context and the ordered assignment history.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
