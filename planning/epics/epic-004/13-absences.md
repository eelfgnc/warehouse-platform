GitHub issue: #131

# feat(warehouse): staff absences with immediate reassignment

> Epic: [[EPIC-004]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AR · Area: `backend:warehouse-service`

## Goal
Managers record, list and remove absences; an absence covering today reassigns the worker's unstarted tasks.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-018.md` (UC-WAREHOUSE-018: Record a staff absence)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-019.md` (UC-WAREHOUSE-019: List staff absences)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-020.md` (UC-WAREHOUSE-020: Remove a staff absence)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET/POST /api/v1/staff-members/{id}/absences`, `DELETE .../{absenceId}`; audits `STAFF_ABSENCE_RECORDED`, `STAFF_ABSENCE_REMOVED`.
- Triggers: absence covering today -> reassign that worker's `ASSIGNED` tasks; removal -> retry `UNASSIGNED` tasks of the member's warehouses.

## Out of scope
- Start-of-day job ([[EPIC-004]]/14 (#135)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-018 audit: `warehouseId` is set on absence audits only when the member belongs to exactly one warehouse.
- UC-WAREHOUSE-018 maximum length: an absence may span at most 366 days (`toDate - fromDate`), else `422 VALIDATION_FAILED`.
- UC-WAREHOUSE-020 deleting a past absence -> `422 VALIDATION_FAILED` (no new error code).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Overlapping absence -> `409 ABSENCE_OVERLAPS`; past absences may be recorded (TL-17).
- [ ] Only current/future absences can be deleted, "today" per warehouse time zone (TL-17, TL-24).
- [ ] `from`/`to` filters mean overlap; default sort `fromDate,asc` (TL-13); a worker may list only own absences.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/12 (#128) — feat(warehouse): list, view, start and assign tasks

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-absences` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
