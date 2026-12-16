GitHub issue: #109

# feat(activity): staff audit log query

> Epic: [[EPIC-009]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AE · Area: `backend:activity-service`

## Goal
Admins and managers query the audit log (managers scoped to their warehouses).

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-003.md` (UC-ACTIVITY-003: Staff query the audit log)
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/ops/audit-entries` (filters per the service doc; newest first) and `/{entryId}`, incl. `details` (TL-20).

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Manager sees entries of own warehouses plus entries without a warehouse; Worker and Seller -> `403`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-009]]/02 (#64) — feat(activity): record audit entries from audit.events

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-audit-query` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
