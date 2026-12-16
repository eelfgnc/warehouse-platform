GitHub issue: #145

# feat(frontend): seller activity history panel

> Epic: [[EPIC-011]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AX · Area: `frontend`

## Goal
Sellers see the history of their products, shipments, orders and lots.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-002.md` (UC-ACTIVITY-002: Seller views the activity history of their own data)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Reusable history panel on product, shipment, order and lot detail pages (role only, no names).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Panel lists entries newest first with paging.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-009]]/04 (#124) — feat(activity): seller activity history with allowlist
- [[EPIC-011]]/07 (#111) — feat(frontend): seller fulfillment order list, detail, cancel and retry

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-activity-history` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
