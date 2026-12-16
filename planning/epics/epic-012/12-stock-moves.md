GitHub issue: #155

# feat(frontend): move stock between locations

> Epic: [[EPIC-012]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BD · Area: `frontend`

## Goal
Staff move unreserved stock to another storage location.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-021.md` (UC-INVENTORY-021: Move stock between locations)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Move form (product, from, to, quantity or barcodes) and move history.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `422 RESERVED_STOCK_PROTECTED` explained.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-006]]/18 (#153) — feat(inventory): move stock between locations
- [[EPIC-012]]/04 (#115) — feat(frontend): warehouse stock items and inventory units

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-stock-moves` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
