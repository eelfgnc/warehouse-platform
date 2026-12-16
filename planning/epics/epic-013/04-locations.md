GitHub issue: #91

# feat(frontend): location management

> Epic: [[EPIC-013]] · Proposed sprint: 4 · Phase: MVP · Parallel group: W · Area: `frontend`

## Goal
Managers and Admins maintain locations.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-006.md` (UC-WAREHOUSE-006: Create a location)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-007.md` (UC-WAREHOUSE-007: List and view locations)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-008.md` (UC-WAREHOUSE-008: Update a location)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-009.md` (UC-WAREHOUSE-009: Deactivate or reactivate a location)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- List with filters, create/edit, deactivate/reactivate; `409 LOCATION_NOT_EMPTY` suggests a stock move.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Workers see read-only lists.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-004]]/03 (#59) — feat(warehouse): locations with occupancy check
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-locations` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
