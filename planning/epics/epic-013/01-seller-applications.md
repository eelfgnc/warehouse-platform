GitHub issue: #63

# feat(frontend): admin seller application review

> Epic: [[EPIC-013]] · Proposed sprint: 2 · Phase: MVP · Parallel group: H · Area: `frontend`

## Goal
Admins review applications and approve or reject them.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-003.md` (UC-SELLER-003: List and view seller applications)
- `architecture/use-cases/seller/UC-SELLER-004.md` (UC-SELLER-004: Approve a seller application)
- `architecture/use-cases/seller/UC-SELLER-005.md` (UC-SELLER-005: Reject a seller application)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- List with filters, detail (incl. applicant e-mail), approve, reject with reason.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] After approval the provisioning status is shown.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-003]]/03 (#58) — feat(seller): admin lists, approves and rejects applications
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-seller-applications` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
