GitHub issue: #140

# feat(activity): notify staff about task assignments and unassigned tasks

> Epic: [[EPIC-009]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AV · Area: `backend:activity-service`

## Goal
Notify the assignee of new/reassigned tasks and managers of tasks without a worker.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-005.md` (UC-ACTIVITY-005: Notify staff about task assignments and unassigned tasks)
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumers of `TaskCreated`, `TaskAssigned`, `TaskUnassigned`.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Previous assignee is not notified on reassignment (TL-20).
- [ ] Managers addressed per warehouse.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-009]]/06 (#130) — feat(activity): notify sellers, applicants and admins about business events

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-task-notifications` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
