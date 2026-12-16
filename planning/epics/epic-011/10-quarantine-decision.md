GitHub issue: #143

# feat(frontend): seller quarantine lots and decision

> Epic: [[EPIC-011]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AW · Area: `frontend`

## Goal
Sellers see quarantine lots with reasons and photos and decide dispose or return.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-005.md` (UC-INVENTORY-005: View quarantine lots (seller and staff views))
- `architecture/use-cases/inventory/UC-INVENTORY-006.md` (UC-INVENTORY-006: Decide quarantine disposition)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Lot list/detail with photos; decision dialog; return recipient prefilled from the seller profile (contact name, phone, address) and the applicant e-mail; confirmation that the decision is final.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `422 RETURN_RECIPIENT_REQUIRED` mapped to fields; decided lots read-only.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-006]]/13 (#138) — feat(inventory): seller decides quarantine disposition
- [[EPIC-010]]/03 (#133) — feat(frontend): attachment upload and viewer, wired into inspection, packing and seller views

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-quarantine-decision` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
