GitHub issue: #147

# feat(frontend): warehouse quarantine lots and disposal

> Epic: [[EPIC-012]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AZ · Area: `frontend`

## Goal
Staff see quarantine lots of their warehouses and record disposals.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-005.md` (UC-INVENTORY-005: View quarantine lots (seller and staff views))
- `architecture/use-cases/inventory/UC-INVENTORY-007.md` (UC-INVENTORY-007: Record quarantine disposal)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Lot list (e.g. `AWAITING_DECISION` for managers) and detail; record disposal with optional note.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Disposal only for `DISPOSAL_REQUESTED` lots.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-006]]/14 (#141) — feat(inventory): record quarantine disposal
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-quarantine-ops` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
