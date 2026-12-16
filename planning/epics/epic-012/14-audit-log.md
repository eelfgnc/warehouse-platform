GitHub issue: #150

# feat(frontend): audit log screen

> Epic: [[EPIC-012]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BA · Area: `frontend`

## Goal
Managers and Admins search the audit log.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-003.md` (UC-ACTIVITY-003: Staff query the audit log)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Filterable table with detail drawer (`details`).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Hidden for workers.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-009]]/03 (#109) — feat(activity): staff audit log query
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-audit-log` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
