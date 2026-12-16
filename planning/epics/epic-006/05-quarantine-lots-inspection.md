GitHub issue: #92

# feat(inventory): quarantine lots from inspection rejections and lot views

> Epic: [[EPIC-006]] · Proposed sprint: 5 · Phase: MVP · Parallel group: X · Area: `backend:inventory-service`

## Goal
Create one quarantine lot per rejected inspection line and let sellers and staff view lots.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-012.md` (UC-INVENTORY-012: Create quarantine lots from inspection rejections)
- `architecture/use-cases/inventory/UC-INVENTORY-005.md` (UC-INVENTORY-005: View quarantine lots (seller and staff views))
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Consumer of `InboundShipmentInspected`: one lot (`QL-` number) per line with rejected items, units `QUARANTINED`, status `AWAITING_DECISION`; `QuarantineLotCreated`; audit `QUARANTINE_LOT_CREATED`.
- `GET /api/v1/quarantine-lots` (+ detail; seller view without location) and `GET /api/v1/ops/quarantine-lots` (+ detail; filters `status`, `warehouseId`, `sellerId`).

## Out of scope
- Decision, disposal, return ([[EPIC-006]]/13 (#138)-15).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Lots are never counted as available or reservable.
- [ ] Seller views contain no warehouse/location data; staff views are warehouse-scoped.
- [ ] Duplicate event creates no second lot.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-006]]/03 (#80) — feat(inventory): stock items, inventory units and stock on put away

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-quarantine-lots-inspection` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
