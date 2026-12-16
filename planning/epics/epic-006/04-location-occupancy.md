GitHub issue: #83

# feat(inventory): internal location occupancy endpoint

> Epic: [[EPIC-006]] · Proposed sprint: 4 · Phase: MVP · Parallel group: S · Area: `backend:inventory-service`

## Goal
Tell warehouse-service whether a location holds stock before it is deactivated or its type changes.

## Related documents
- `architecture/use-cases/inventory/UC-INVENTORY-020.md` (UC-INVENTORY-020: Report stock occupancy of a location (internal))
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /internal/v1/locations/{locationId}/occupancy` (forwarded Manager/Admin token or role `SERVICE`): `locationId`, `occupied`, `stockItemCount`, `inventoryUnitCount`, `quarantineLotCount` as defined in the service document.
- Migration for `quarantine_lot` if not yet present (count source).

## Out of scope
- warehouse-service client ([[EPIC-004]]/03 (#59)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Unknown location -> `occupied = false`, all counts 0.
- [ ] Seller and Worker tokens -> `403`; out-of-scope Manager -> as the UC states.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-006]]/03 (#80) — feat(inventory): stock items, inventory units and stock on put away

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-location-occupancy` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
