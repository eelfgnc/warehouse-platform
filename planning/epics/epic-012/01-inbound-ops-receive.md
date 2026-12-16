GitHub issue: #89

# feat(frontend): warehouse inbound list, detail, receive and cancel

> Epic: [[EPIC-012]] · Proposed sprint: 4 · Phase: MVP · Parallel group: U · Area: `frontend`

## Goal
Staff see expected shipments of their warehouses, record receipts and (managers) cancel.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-007.md` (UC-INBOUND-007: View inbound shipments (staff view))
- `architecture/use-cases/inbound/UC-INBOUND-008.md` (UC-INBOUND-008: Record receipt of an inbound shipment)
- `architecture/use-cases/inbound/UC-INBOUND-005.md` (UC-INBOUND-005: Cancel submitted inbound shipment (staff))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Ops list (default sort by expected arrival) and detail; receive form (counts per line, packages, flags); manager cancel dialog with reason code and staff note.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Touch-friendly (44 px targets).
- [ ] Drafts never shown.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-005]]/06 (#82) — feat(inbound): record receipt of an inbound shipment
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-inbound-ops-receive` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
