GitHub issue: #152

# feat(frontend): low-stock thresholds and correction history

> Epic: [[EPIC-011]] · Proposed sprint: 9 · Phase: v1 · Parallel group: BB · Area: `frontend`

## Goal
Sellers set low-stock thresholds and see manager corrections per product.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-004.md` (UC-INVENTORY-004: Manage low-stock thresholds)
- `architecture/use-cases/inventory/UC-INVENTORY-001.md` (UC-INVENTORY-001: View stock totals and correction history (seller view))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Threshold edit/remove on the stock overview, low-stock filter, per-product correction history.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Correction history shows delta, reason and time only.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-006]]/16 (#148) — feat(inventory): stock adjustments (count correction, lost, found) and correction history
- [[EPIC-011]]/06 (#100) — feat(frontend): seller stock overview and serialized units

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-thresholds-corrections` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
