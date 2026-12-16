GitHub issue: #132

# feat(frontend): notification bell and list

> Epic: [[EPIC-010]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AR · Area: `frontend`

## Goal
Every user sees an unread badge and a notification list and can mark notifications read.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-007.md` (UC-ACTIVITY-007: Read my notifications and mark them as read)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Bell with unread count (polling interval 60 s), list drawer/page, mark one / all read, link targets to the resource screens; works for role-less applicants (TL-10).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Unread count updates after marking read.
- [ ] Seller notifications show no warehouse data.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.

## Dependencies
- [[EPIC-009]]/05 (#127) — feat(activity): notification store and read API
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-notifications-bell` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
