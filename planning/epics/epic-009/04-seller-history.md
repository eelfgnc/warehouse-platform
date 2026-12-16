GitHub issue: #124

# feat(activity): seller activity history with allowlist

> Epic: [[EPIC-009]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AO · Area: `backend:activity-service`

## Goal
Sellers see allowlisted actions on their own data with actor roles only.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-002.md` (UC-ACTIVITY-002: Seller views the activity history of their own data)
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/audit-entries` (Seller): configurable allowlist (application config) as listed in the service doc; no `details`, no actor ID, no warehouse data; system actors as role `SYSTEM`.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Non-allowlisted actions (e.g. `STOCK_MOVED`, `STAFF_ATTACHMENT_UPLOADED`, `TASK_REASSIGNED`) never appear.
- [ ] Allowlist change via configuration only (test with an overridden property).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-009]]/02 (#64) — feat(activity): record audit entries from audit.events

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-seller-history` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
