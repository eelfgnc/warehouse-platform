GitHub issue: #117

# feat(frontend): picking screen

> Epic: [[EPIC-012]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AJ · Area: `frontend`

## Goal
Staff confirm picking per allocation.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-010.md` (UC-FULFILLMENT-010: Confirm picking of an order)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Pick list grouped by location; quantity confirmation; barcode entry for SERIALIZED.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `422 PICK_MISMATCH` highlights the failing allocation.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-007]]/07 (#110) — feat(fulfillment): confirm picking
- [[EPIC-012]]/05 (#116) — feat(frontend): warehouse order lists (to pick, to pack, to ship), detail and cancel

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-picking` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
