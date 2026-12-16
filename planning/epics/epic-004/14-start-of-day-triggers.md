GitHub issue: #135

# feat(warehouse): start-of-day job and reassignment on staff changes

> Epic: [[EPIC-004]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AU · Area: `backend:warehouse-service`

## Goal
Reassign tasks of absent workers each morning per warehouse and re-run assignment when staff change.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-028.md` (UC-WAREHOUSE-028: Run the start-of-day job per warehouse)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-021.md` (UC-WAREHOUSE-021: Auto-assign a task to a worker)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration `start_of_day_run`; per-warehouse job at its `dayStartTime` in its time zone (skips inactive warehouses; one run per warehouse and local date, safe with several instances).
- Triggers from [[EPIC-004]]/07 (#78): deactivation or membership removal reassigns the member's `ASSIGNED` tasks; reactivation, membership addition and role change Manager->Worker retry `UNASSIGNED` tasks (TL-16).

## Out of scope
- Notifications (activity-service).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Job runs once per warehouse-local day even with two instances (integration test with a fixed `Clock`).
- [ ] `IN_PROGRESS` tasks are never moved automatically.
- [ ] Each staff-change trigger reassigns as the UC describes (tests per trigger).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/13 (#131) — feat(warehouse): staff absences with immediate reassignment

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-start-of-day-triggers` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
