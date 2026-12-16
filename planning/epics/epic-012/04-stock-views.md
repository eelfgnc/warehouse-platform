GitHub issue: #115

# feat(frontend): warehouse stock items and inventory units

> Epic: [[EPIC-012]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AH · Area: `frontend`

## Goal
Staff look up stock by product/location and units by barcode.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-003.md` (UC-INVENTORY-003: View stock items and inventory units (staff view))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Stock items table (filters, `includeEmpty`), unit search by barcode with location.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Scoped to the user's warehouses.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-006]]/07 (#98) — feat(inventory): staff views of stock items and inventory units
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-stock-views` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
