GitHub issue: #122

# feat(warehouse): task queue, auto-assignment and inbound tasks

> Epic: [[EPIC-004]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AO · Area: `backend:warehouse-service`

## Goal
Create tasks from inbound shipment events and assign them automatically to the worker with the fewest open tasks.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-021.md` (UC-WAREHOUSE-021: Auto-assign a task to a worker)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-022.md` (UC-WAREHOUSE-022: Open and close tasks from inbound shipment events)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for `task`, `task_assignment`, `task_source_context`, and the `staff_absence` schema (endpoints in [[EPIC-004]]/13 (#131)).
- Assignment rule of the service document (candidates: active workers of the active warehouse without an absence today in warehouse time; fewest `ASSIGNED`+`IN_PROGRESS` across all their warehouses; tie = oldest last assignment; none -> `UNASSIGNED`).
- Consumers of `InboundShipmentSubmitted/Received/Inspected/Completed/Cancelled` (UC-WAREHOUSE-022): create/complete/cancel `RECEIVING`, `INSPECTION`, `PUT_AWAY`; completion actor from the event; a result event completes a not-started task too; completing a missing `PUT_AWAY` is a no-op.
- Events `TaskCreated`, `TaskAssigned`, `TaskUnassigned`, `TaskCompleted`, `TaskCancelled` (`events.md`).

## Out of scope
- Fulfillment and disposal tasks ([[EPIC-004]]/11 (#125)); task API ([[EPIC-004]]/12 (#128)); absences API ([[EPIC-004]]/13 (#131)); start-of-day job and staff-change triggers ([[EPIC-004]]/14 (#135)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Assignment picks the expected worker in tie and cross-warehouse scenarios (unit tests per rule).
- [ ] No candidate -> task `UNASSIGNED` and `TaskCreated` with status `UNASSIGNED`.
- [ ] Duplicate and out-of-order events do not create duplicate tasks; TL-9 error handling.
- [ ] Inbound `InboundShipmentInspected` with nothing accepted creates no `PUT_AWAY` task.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/09 (#84) — chore(warehouse): narrow the warehouse-provisioning client so it cannot grant ADMIN (ADR-0017 B1)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-tasks-core` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
