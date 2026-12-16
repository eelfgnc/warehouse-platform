GitHub issue: #146

# feat(frontend): staff absences

> Epic: [[EPIC-012]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AY · Area: `frontend`

## Goal
Managers record and remove absences; workers see their own.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-018.md` (UC-WAREHOUSE-018: Record a staff absence)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-019.md` (UC-WAREHOUSE-019: List staff absences)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-020.md` (UC-WAREHOUSE-020: Remove a staff absence)
- `frontend/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Absence list per member, add (date range, note), remove future/current.

## Out of scope
- None.

## Acceptance criteria
- [ ] The flows of the linked use cases work as described (UI part), including their error flows.
- [ ] `409 ABSENCE_OVERLAPS` shown on the date fields.
- [ ] Built with Mantine 9, the shared `DataTable` wrapper and @mantine/form (ADR-0016); TanStack Query for server state; all UI text in English.
- [ ] Types come from the committed `openapi.json` of the service (`npm run generate:api` leaves the tree clean); component tests mock the API layer, so no running backend is needed.
- [ ] Problem-details errors are shown with friendly messages per error code; `errors[]` map to form fields; loading, empty and error states use the shared components.
- [ ] `npm run lint`, `npm run typecheck`, `npm test` (coverage >= 75 %) and `npm run build` pass; CI green.
- [ ] Warehouse-area screens are touch-friendly: interactive targets >= 44 px (ADR-0010, ADR-0016).

## Dependencies
- [[EPIC-004]]/13 (#131) — feat(warehouse): staff absences with immediate reassignment
- [[EPIC-010]]/01 (#51) — feat(frontend): shared DataTable wrapper, list patterns and problem-details handling

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-absences` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
