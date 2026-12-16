GitHub issue: #97

# feat(frontend): put-away screen

> Epic: [[EPIC-012]] · Proposed sprint: 5 · Phase: MVP · Parallel group: Y · Area: `frontend`

## Goal
Staff place accepted items into storage locations, possibly in several parts.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-010.md` (UC-INBOUND-010: Record put away of accepted items)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Remaining quantities per line, location picker (active STORAGE), barcode entry for SERIALIZED, partial submit.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Remaining quantities update after each partial put away.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-005]]/08 (#87) — feat(inbound): record put away of accepted items
- [[EPIC-012]]/02 (#90) — feat(frontend): inspection screen with unit barcodes

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-put-away` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
