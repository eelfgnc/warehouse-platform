GitHub issue: #100

# feat(frontend): seller stock overview and serialized units

> Epic: [[EPIC-011]] · Proposed sprint: 5 · Phase: MVP · Parallel group: Z · Area: `frontend`

## Goal
Sellers see stock totals per product and their serialized units.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-001.md` (UC-INVENTORY-001: View stock totals and correction history (seller view))
- `architecture/use-cases/inventory/UC-INVENTORY-002.md` (UC-INVENTORY-002: View own serialized units (seller view))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Stock summary table (onHand, available, reserved, quarantined, low-stock flag), unit list and unit history (cause type only).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] No warehouse data anywhere.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-006]]/06 (#95) — feat(inventory): seller stock summaries and serialized units
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-stock-overview` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
