GitHub issue: #120

# feat(frontend): staff edit, membership, deactivation, password reset and retry

> Epic: [[EPIC-013]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AM · Area: `frontend`

## Goal
Admins maintain staff accounts.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-012.md` (UC-WAREHOUSE-012: Update a staff member (names, e-mail, role, username))
- `architecture/use-cases/warehouse/UC-WAREHOUSE-013.md` (UC-WAREHOUSE-013: Change a staff member's warehouse membership)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-014.md` (UC-WAREHOUSE-014: Deactivate or reactivate a staff member)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-015.md` (UC-WAREHOUSE-015: Reset a staff member's password)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-016.md` (UC-WAREHOUSE-016: Retry staff provisioning)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Edit form, membership editor, deactivate/reactivate, reset password and retry (one-time password dialog).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Username editable only while `PROVISIONING`.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-004]]/08 (#81) — feat(warehouse): reset staff password and retry provisioning
- [[EPIC-013]]/05 (#103) — feat(frontend): staff list, detail and creation with one-time password

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-actions` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
