GitHub issue: #69

# feat(warehouse): internal warehouse and location snapshots for backfill

> Epic: [[EPIC-004]] · Proposed sprint: 3 · Phase: MVP · Parallel group: L · Area: `backend:warehouse-service`

## Goal
Serve paginated warehouse and location snapshots for the read models of inbound and inventory.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-029.md` (UC-WAREHOUSE-029: Serve warehouse and location snapshots for read-model backfill)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /internal/v1/warehouses`, `GET /internal/v1/locations` (role `SERVICE`; filter `updatedFrom`; item shapes = event snapshots of `events.md`).

## Out of scope
- Consumers' backfill logic.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-029: no per-endpoint client allowlist; role `SERVICE` is sufficient (TL-4).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] `SERVICE` token -> all warehouses/locations incl. inactive; any user token -> `403`.
- [ ] Paging visits every row exactly once in a stable order.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-004]]/03 (#59) — feat(warehouse): locations with occupancy check

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-backfill-endpoints` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
