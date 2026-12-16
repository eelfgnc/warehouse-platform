GitHub issue: #128

# feat(warehouse): list, view, start and assign tasks

> Epic: [[EPIC-004]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AQ · Area: `backend:warehouse-service`

## Goal
Workers see and start their tasks; managers see all tasks of their warehouses and assign them manually.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-025.md` (UC-WAREHOUSE-025: List and view tasks)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-026.md` (UC-WAREHOUSE-026: Start a task)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-027.md` (UC-WAREHOUSE-027: Manually assign or reassign a task)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/tasks` (filters `status`, `type`, `warehouseId`, `assigneeId`, `sourceType`, `sourceId`), `GET /api/v1/tasks/{taskId}` (source context, assignment history).
- `POST /api/v1/tasks/{taskId}/start` (assignee only), `POST .../assign` (Manager own warehouses, Admin; `version` required); events `TaskStarted`, `TaskAssigned`/`TaskUnassigned`; audit `TASK_REASSIGNED`.

## Out of scope
- Automatic triggers ([[EPIC-004]]/13 (#131), /14).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-025: a worker sees only tasks they are the **current** assignee of (no history of reassigned tasks).
- UC-WAREHOUSE-026: starting an `ASSIGNED` task in a warehouse that was deactivated after assignment is allowed.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] A worker lists only tasks currently assigned to them; a non-assignee worker reading/starting a task -> `404` (TL-5).
- [ ] Start by a manager who is not the assignee -> `422 TASK_NOT_ASSIGNED_TO_CALLER`; already started -> `409 TASK_ALREADY_STARTED`.
- [ ] Assign to a member outside the warehouse -> `422 ASSIGNEE_NOT_IN_WAREHOUSE`; inactive -> `422 ASSIGNEE_INACTIVE`; inactive warehouse -> `422 WAREHOUSE_INACTIVE`; to current assignee -> `200` no-op (TL-15); an `IN_PROGRESS` task stays `IN_PROGRESS`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/10 (#122) — feat(warehouse): task queue, auto-assignment and inbound tasks

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-tasks-api` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
