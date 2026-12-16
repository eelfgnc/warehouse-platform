GitHub issue: #116

# feat(frontend): warehouse order lists (to pick, to pack, to ship), detail and cancel

> Epic: [[EPIC-012]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AI · Area: `frontend`

## Goal
Staff work from status lists of their warehouse; managers cancel orders until picked.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-009.md` (UC-FULFILLMENT-009: View fulfillment orders of my warehouses (staff view))
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-003.md` (UC-FULFILLMENT-003: Cancel a standard fulfillment order)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Lists by status, detail with pick list; staff names resolved via `/staff-members` for Manager/Admin, short ID otherwise; manager cancel dialog (reason codes TL-36, staff note).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Return-to-seller orders show no cancel action.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-007]]/06 (#107) — feat(fulfillment): staff order views and picking started from tasks
- [[EPIC-007]]/05 (#102) — feat(fulfillment): seller and staff cancellation of standard orders
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-orders-ops` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
