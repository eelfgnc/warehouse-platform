GitHub issue: #86

# feat(frontend): create, edit, submit and cancel inbound shipments

> Epic: [[EPIC-011]] · Proposed sprint: 4 · Phase: MVP · Parallel group: T · Area: `frontend`

## Goal
Sellers prepare a shipment draft, submit it and cancel it if needed.

## Related documents
- `architecture/use-cases/inbound/UC-INBOUND-001.md` (UC-INBOUND-001: Create inbound shipment draft)
- `architecture/use-cases/inbound/UC-INBOUND-002.md` (UC-INBOUND-002: Edit inbound shipment draft)
- `architecture/use-cases/inbound/UC-INBOUND-003.md` (UC-INBOUND-003: Submit inbound shipment)
- `architecture/use-cases/inbound/UC-INBOUND-004.md` (UC-INBOUND-004: Cancel inbound shipment (seller))
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Draft form (lines from own active products, packages, expected arrival date), submit, cancel with optional reason; `Idempotency-Key` generated per create attempt.
- After submit, if `shipTo` differs from the previous value, show a notice that the shipping address changed.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Limits and validation errors shown per field.
- [ ] Changed `shipTo` notice shown (UC-INBOUND-003 A1).
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-005]]/04 (#73) — feat(inbound): submit and seller-cancel inbound shipments
- [[EPIC-011]]/04 (#75) — feat(frontend): seller inbound shipment list and detail

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-inbound-form` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
