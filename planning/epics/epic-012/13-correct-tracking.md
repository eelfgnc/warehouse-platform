GitHub issue: #156

# feat(frontend): correct tracking number of a shipped order

> Epic: [[EPIC-012]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BE · Area: `frontend`

## Goal
Managers correct carrier and tracking number.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-014.md` (UC-FULFILLMENT-014: Correct carrier and tracking number of a shipped order)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Action on the ops order detail for shipped standard orders.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Hidden for return-to-seller orders and for workers.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-007]]/11 (#149) — feat(fulfillment): correct carrier and tracking number of a shipped order
- [[EPIC-012]]/05 (#116) — feat(frontend): warehouse order lists (to pick, to pack, to ship), detail and cancel

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-correct-tracking` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
