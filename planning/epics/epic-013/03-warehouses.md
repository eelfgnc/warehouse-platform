GitHub issue: #77

# feat(frontend): warehouse management

> Epic: [[EPIC-013]] · Proposed sprint: 3 · Phase: MVP · Parallel group: O · Area: `frontend`

## Goal
Admins create, edit, deactivate/reactivate warehouses and choose the inbound default.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-001.md` (UC-WAREHOUSE-001: Create a warehouse)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-002.md` (UC-WAREHOUSE-002: List and view warehouses)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-003.md` (UC-WAREHOUSE-003: Update a warehouse)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-004.md` (UC-WAREHOUSE-004: Deactivate or reactivate a warehouse)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-005.md` (UC-WAREHOUSE-005: Change the default inbound warehouse)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- List (client-side active filter), detail, form (address, time zone, start-of-day time), actions.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `DEFAULT_WAREHOUSE_REQUIRED` explained.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-004]]/02 (#56) — feat(warehouse): warehouses and the default inbound warehouse
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-warehouses` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
