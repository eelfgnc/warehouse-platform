GitHub issue: #134

# feat(frontend): task list, detail, start and assign

> Epic: [[EPIC-012]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AT · Area: `frontend`

## Goal
Workers see and start their tasks; managers see all tasks and assign them.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-025.md` (UC-WAREHOUSE-025: List and view tasks)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-026.md` (UC-WAREHOUSE-026: Start a task)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-027.md` (UC-WAREHOUSE-027: Manually assign or reassign a task)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- My tasks (worker), warehouse task board (manager incl. unassigned), detail with source context and history, start, assign dialog; link from a task to the work screen (receive, inspect, put away, pick, pack, disposal).

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] Assignment error codes shown clearly.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-004]]/12 (#128) — feat(warehouse): list, view, start and assign tasks
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-tasks` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
