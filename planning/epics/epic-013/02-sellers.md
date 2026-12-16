GitHub issue: #119

# feat(frontend): admin seller list, profile edit and retry provisioning

> Epic: [[EPIC-013]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AL · Area: `frontend`

## Goal
Admins see sellers with provisioning status, edit profiles and retry provisioning.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-006.md` (UC-SELLER-006: Provision an approved seller in Keycloak (sync and retry))
- `architecture/use-cases/seller/UC-SELLER-007.md` (UC-SELLER-007: List and view sellers (staff))
- `architecture/use-cases/seller/UC-SELLER-009.md` (UC-SELLER-009: Admin updates a seller profile)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Seller list/detail (Admin; read-only for Manager/Worker), edit form, retry-provisioning action, sync error details.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Sync error details visible to Admin only.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-003]]/06 (#71) — feat(seller): seller list, own profile and admin profile update
- [[EPIC-003]]/04 (#65) — feat(seller): provision approved sellers in Keycloak with retries
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-sellers` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
