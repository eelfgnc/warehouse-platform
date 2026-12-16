GitHub issue: #94

# feat(frontend): seller profile view and edit

> Epic: [[EPIC-011]] · Proposed sprint: 5 · Phase: MVP · Parallel group: X · Area: `frontend`

## Goal
Sellers view and edit their profile (not the company name).

## Related documents
- `architecture/use-cases/seller/UC-SELLER-008.md` (UC-SELLER-008: View and update own seller profile)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Profile page with form (`version`), company name read-only.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Concurrent modification shows a reload hint.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-003]]/06 (#71) — feat(seller): seller list, own profile and admin profile update
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-seller-profile` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
