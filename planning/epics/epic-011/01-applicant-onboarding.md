GitHub issue: #61

# feat(frontend): seller application form and status page

> Epic: [[EPIC-011]] · Proposed sprint: 2 · Phase: MVP · Parallel group: K · Area: `frontend`

## Goal
Role-less users apply as sellers and see their application status.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-001.md` (UC-SELLER-001: Submit a seller application)
- `architecture/use-cases/seller/UC-SELLER-002.md` (UC-SELLER-002: View own application status)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Unauthenticated users get a "Register" entry point next to "Sign in" (`signinRedirect` with `kc_action`/prompt `create` or the Keycloak registration URL), returning to the applicant area after registration.
- Authenticated users without a known role land on an applicant area instead of 'access denied': status page (`/me`, `404` -> form), application form, pending/rejected states with reapply.
- After approval, tell the user to sign in again / refresh the token to get the seller area.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `409 APPLICATION_ALREADY_PENDING` / `ALREADY_A_SELLER` handled with clear messages.
- [ ] Role-less users can reach only the applicant area.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Seller screens never show warehouse or location data (ADR-0017 C).

## Dependencies
- [[EPIC-003]]/02 (#55) — feat(seller): submit a seller application and view its status
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling
- [[EPIC-001]]/04 (#160) — chore(infra): enable Keycloak self-registration for seller applicants

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-applicant-onboarding` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
