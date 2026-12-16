GitHub issue: #75

# feat(frontend): seller inbound shipment list and detail

> Epic: [[EPIC-011]] · Proposed sprint: 3 · Phase: MVP · Parallel group: N · Area: `frontend`

## Goal
Sellers see their inbound shipments and the per-line progress.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-006.md` (UC-INBOUND-006: View inbound shipments (seller view))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- List (filters `status`, `q`, dates) and detail: `shipTo`, lines with expected/received/accepted/rejected/stored, rejection reasons, packages with flags, unit barcodes.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Count differences are highlighted.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-005]]/03 (#70) — feat(inbound): create, edit and view inbound shipment drafts (seller view)
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-inbound-list-detail` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
