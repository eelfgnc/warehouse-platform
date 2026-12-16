GitHub issue: #98

# feat(inventory): staff views of stock items and inventory units

> Epic: [[EPIC-006]] · Proposed sprint: 5 · Phase: MVP · Parallel group: Z · Area: `backend:inventory-service`

## Goal
Warehouse staff see stock per product and location and units with location in their warehouses.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-003.md` (UC-INVENTORY-003: View stock items and inventory units (staff view))
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/stock-items` (filters `warehouseId`, `locationId`, `productId`, `sellerId`, `includeEmpty`), `GET /api/v1/ops/inventory-units` (+ detail).

## Out of scope
- Moves and adjustments.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-INVENTORY-003 OD-1: the query parameter is `includeEmpty=true`.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Empty stock items are hidden unless `includeEmpty=true`.
- [ ] Warehouse scope enforced; sellers -> `403`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-006]]/03 (#80) — feat(inventory): stock items, inventory units and stock on put away

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-stock-views` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
