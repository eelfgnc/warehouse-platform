GitHub issue: #113

# feat(frontend): create a fulfillment order

> Epic: [[EPIC-011]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AG · Area: `frontend`

## Goal
Sellers enter a marketplace sale as a fulfillment order.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-001.md` (UC-FULFILLMENT-001: Create a standard fulfillment order)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Form: recipient (name, address, phone, e-mail all required), lines, external reference, sales channel; `Idempotency-Key` per attempt; `422 INSUFFICIENT_STOCK` shows the shortages per product.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Shortage list per product with requested vs available total.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-007]]/03 (#96) — feat(fulfillment): create standard orders and seller order views
- [[EPIC-011]]/07 (#111) — feat(frontend): seller fulfillment order list, detail, cancel and retry

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-order-form` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
