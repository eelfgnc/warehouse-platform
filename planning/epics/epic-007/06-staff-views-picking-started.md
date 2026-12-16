GitHub issue: #107

# feat(fulfillment): staff order views and picking started from tasks

> Epic: [[EPIC-007]] · Proposed sprint: 6 · Phase: MVP · Parallel group: AE · Area: `backend:fulfillment-service`

## Goal
Staff list and view orders of their warehouses with pick lists; a started picking task moves the order to PICKING.

## Related documents
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-009.md` (UC-FULFILLMENT-009: View fulfillment orders of my warehouses (staff view))
- `architecture/use-cases/fulfillment/UC-FULFILLMENT-008.md` (UC-FULFILLMENT-008: Mark picking as started from the warehouse task)
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/ops/fulfillment-orders` (filters `status`, `type`, `warehouseId`, `sellerId`, `q`; warehouse-less orders for Admin only) and detail with pick list and parcel.
- Consumer of `TaskStarted` (type `PICKING`) -> status `PICKING`.

## Out of scope
- None.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-FULFILLMENT-009: the list summary uses the field set proposed in the UC.
- UC-FULFILLMENT-009: the API returns staff **user IDs** only; the frontend resolves names via `GET /api/v1/staff-members` where the caller may (Manager/Admin) and shows a short ID otherwise.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Out-of-scope order -> `404`; `AWAITING_RESERVATION`/`ON_HOLD` orders invisible to Manager/Worker.
- [ ] Unknown order in `TaskStarted` -> DLT (TL-9).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-007]]/04 (#99) — feat(fulfillment): reservation results, on-hold and retry
- Contract only (not blocking; stub it in tests): [[EPIC-004]]/12 (#128) — feat(warehouse): list, view, start and assign tasks

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-views-picking-started` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
