GitHub issue: #51

# feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

> Epic: [[EPIC-010]] · Proposed sprint: 1 · Phase: MVP · Parallel group: D · Area: `frontend`

## Goal
Provide the shared table/list/form building blocks every feature screen uses.

## Related documents
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `DataTable` wrapper on mantine-datatable (ADR-0016): server-side pagination and sorting per api-conventions (`page`, `size`, `sort`), loading/empty/error states, optional row selection.
- In warehouse areas, unlabeled row-selection checkboxes get a hit area of at least 44 px (PR #31 re-review).
- List-page helpers: URL-synced filters, date-range filter (overlap semantics TL-13).
- Problem-details helper: maps `code` to user-facing English messages and `errors[]` to @mantine/form fields.
- Navigation fixes from the PR #31 re-review: the `/warehouse` area route check is exact (`/warehouse` or `/warehouse/...`, not `/warehouse-foo`); tests assert Burger and NavLink touch sizes in warehouse areas.

## Out of scope
- Feature screens.

## Acceptance criteria
- [ ] Unit tests cover pagination/sort parameter mapping, the 44 px selection hit area, the exact `/warehouse` match, and Burger/NavLink sizes.
- [ ] A sample usage is documented in `frontend/README.md`.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- #29 — fix(frontend): skeleton review follow-ups

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-data-table-list-patterns` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
