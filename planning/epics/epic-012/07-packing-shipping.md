GitHub issue: #118

# feat(frontend): packing and shipping screens

> Epic: [[EPIC-012]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AK · Area: `frontend`

## Goal
Staff record the parcel and then ship it with carrier and tracking number.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-011.md` (UC-FULFILLMENT-011: Record packing of an order)
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-012.md` (UC-FULFILLMENT-012: Ship an order with carrier and tracking number)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Packing form (weight, dimensions; photos added by [[EPIC-010]]/03 (#133)), 'to ship' list with carrier and tracking entry.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Limits validated client-side and server errors shown.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-007]]/09 (#114) — feat(fulfillment): ship with carrier and tracking number
- [[EPIC-012]]/06 (#117) — feat(frontend): picking screen

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-packing-shipping` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
