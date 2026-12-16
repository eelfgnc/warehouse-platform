GitHub issue: #103

# feat(frontend): staff list, detail and creation with one-time password

> Epic: [[EPIC-013]] · Proposed sprint: 5 · Phase: MVP · Parallel group: AA · Area: `frontend`

## Goal
Admins create staff accounts and see the one-time password once; managers see their staff.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-010.md` (UC-WAREHOUSE-010: Create a staff member account)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-011.md` (UC-WAREHOUSE-011: List and view staff members)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- List/detail (sync status), create form; one-time password dialog with copy and a warning that it is shown once; on `503` explain retry-provisioning.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Password never kept in state after the dialog closes.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-004]]/06 (#72) — feat(warehouse): create, list and view staff members (Keycloak provisioning)
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-create-list` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
