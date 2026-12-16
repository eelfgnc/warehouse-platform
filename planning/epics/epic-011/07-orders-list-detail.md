GitHub issue: #111

# feat(frontend): seller fulfillment order list, detail, cancel and retry

> Epic: [[EPIC-011]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AF · Area: `frontend`

## Goal
Sellers follow their orders, cancel them before picking and retry on-hold orders.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-002.md` (UC-FULFILLMENT-002: View own fulfillment orders (seller view))
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-003.md` (UC-FULFILLMENT-003: Cancel a standard fulfillment order)
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-004.md` (UC-FULFILLMENT-004: Retry the reservation of an on-hold order)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- List (filters), detail (status, lines, recipient, hold reason, carrier/tracking), cancel with optional reason, 'Try again' for `ON_HOLD`.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Cancel hidden/disabled once picking started; `409 CANCELLATION_NOT_ALLOWED` handled.
- [ ] Shortage reasons rendered without warehouse names (`NOT_IN_SINGLE_WAREHOUSE` = "cannot be shipped together").
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-007]]/05 (#102) — feat(fulfillment): seller and staff cancellation of standard orders
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-orders-list-detail` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
