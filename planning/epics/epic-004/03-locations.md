GitHub issue: #59

# feat(warehouse): locations with occupancy check

> Epic: [[EPIC-004]] · Proposed sprint: 2 · Phase: MVP · Parallel group: G · Area: `backend:warehouse-service`

## Goal
Managers and Admins maintain locations; deactivation and type changes are blocked while inventory reports stock.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-006.md` (UC-WAREHOUSE-006: Create a location)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-007.md` (UC-WAREHOUSE-007: List and view locations)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-008.md` (UC-WAREHOUSE-008: Update a location)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-009.md` (UC-WAREHOUSE-009: Deactivate or reactivate a location)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration for `location`.
- `GET/POST /api/v1/locations` (filters `warehouseId`, `type`, `q`, `active`; default sort `code,asc`), `GET/PUT /{locationId}`, `POST .../deactivate`, `.../reactivate`.
- HTTP client for inventory `GET /internal/v1/locations/{locationId}/occupancy` (caller's token forwarded) used on deactivation and on a **type** change only (PO-5, TL-26); tests stub the contract of UC-INVENTORY-020 (WireMock or equivalent).
- Events `LocationCreated`, `LocationUpdated` (also on reactivation), `LocationDeactivated`; audits.

## Out of scope
- inventory-service occupancy endpoint ([[EPIC-006]]/04 (#83)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Occupied location: deactivate or type change -> `409 LOCATION_NOT_EMPTY`; inventory unreachable -> `503 SERVICE_UNAVAILABLE`; code-only change makes no call (TL-26).
- [ ] Creating a location in an inactive warehouse -> `422 WAREHOUSE_INACTIVE`; unknown `warehouseId` -> `404` (TL-15); duplicate code in the warehouse -> `409 DUPLICATE_LOCATION_CODE`.
- [ ] Workers may read but not write (`403`); out-of-scope location -> `404`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/02 (#56) — feat(warehouse): warehouses and the default inbound warehouse
- Contract only (not blocking; stub it in tests): [[EPIC-006]]/04 (#83) — feat(inventory): internal location occupancy endpoint

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-locations` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
