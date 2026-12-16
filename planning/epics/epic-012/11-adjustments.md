GitHub issue: #154

# feat(frontend): stock adjustments incl. damaged stock

> Epic: [[EPIC-012]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BC · Area: `frontend`

## Goal
Managers record count corrections, lost, found and damaged stock.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-008.md` (UC-INVENTORY-008: Adjust stock: count correction, lost, found)
- `architecture/use-cases/inventory/UC-INVENTORY-009.md` (UC-INVENTORY-009: Record damaged stock (DAMAGED adjustment to quarantine))
- `architecture/use-cases/inventory/UC-INVENTORY-010.md` (UC-INVENTORY-010: View stock adjustments (staff view))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Adjustment list/detail; create form per reason (staff note required, optional seller note; DAMAGED with damage reason, quarantine location, photos).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] The form explains which note the seller sees.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-006]]/17 (#151) — feat(inventory): DAMAGED adjustment into quarantine
- [[EPIC-010]]/03 (#133) — feat(frontend): attachment upload and viewer, wired into inspection, packing and seller views

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-adjustments` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
