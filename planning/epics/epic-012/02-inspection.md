GitHub issue: #90

# feat(frontend): inspection screen with unit barcodes

> Epic: [[EPIC-012]] · Proposed sprint: 4 · Phase: MVP · Parallel group: V · Area: `frontend`

## Goal
Staff record the inspection per line and print/see generated unit barcodes.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-009.md` (UC-INBOUND-009: Record inspection of an inbound shipment)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Per line accepted/rejected, reason codes (+ note for `OTHER`), quarantine location picker; SERIALIZED `units[]` entry; result list of generated barcodes in order. Photo upload added by [[EPIC-010]]/03 (#133).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `422 INSPECTION_QUANTITY_MISMATCH` shown on the line.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-005]]/07 (#85) — feat(inbound): record inspection with unit barcodes and photos
- [[EPIC-012]]/01 (#89) — feat(frontend): warehouse inbound list, detail, receive and cancel

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-inspection` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
