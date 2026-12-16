GitHub issue: #56

# feat(warehouse): warehouses and the default inbound warehouse

> Epic: [[EPIC-004]] · Proposed sprint: 2 · Phase: MVP · Parallel group: F · Area: `backend:warehouse-service`

## Goal
Admins create and maintain warehouses; exactly one active warehouse is the default for inbound; staff see their own warehouses.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-001.md` (UC-WAREHOUSE-001: Create a warehouse)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-002.md` (UC-WAREHOUSE-002: List and view warehouses)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-003.md` (UC-WAREHOUSE-003: Update a warehouse)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-004.md` (UC-WAREHOUSE-004: Deactivate or reactivate a warehouse)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-005.md` (UC-WAREHOUSE-005: Change the default inbound warehouse)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for `warehouse`, and the schema of `staff_member` + `staff_membership` (DB document) so the warehouse scope can be resolved from own membership data (ADR-0017 A5); staff endpoints come later.
- `GET/POST /api/v1/warehouses`, `GET/PUT /{warehouseId}`, `POST .../deactivate`, `.../reactivate`, `.../make-default-for-inbound`.
- Events `WarehouseCreated`, `WarehouseUpdated` (also on reactivation and default change), `WarehouseDeactivated`; audits listed in the service document.
- A reusable warehouse-scope component: Admin unrestricted; Manager/Worker = memberships of their `ACTIVE` staff record (TL-11: inactive = no scope).

## Out of scope
- Locations ([[EPIC-004]]/03 (#59)), staff endpoints ([[EPIC-004]]/06 (#72)), dev seed ([[EPIC-004]]/04 (#66)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-002 (`active` filter): no `active` filter in v1 (the list is short; the UI filters client-side). Not added to the contract.
- UC-WAREHOUSE-003 (`dayStartTime` in `PUT`): `dayStartTime` is **required** in `PUT` (missing -> `422 VALIDATION_FAILED`); `POST` defaults it to `06:00`.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] The first warehouse created becomes default-for-inbound; `make-default-for-inbound` moves the flag atomically; making the current default default again -> `200` no-op (TL-15).
- [ ] Deactivating the default -> `422 DEFAULT_WAREHOUSE_REQUIRED`; making an inactive warehouse default -> `422 WAREHOUSE_INACTIVE`; duplicate code -> `409 DUPLICATE_WAREHOUSE_CODE`.
- [ ] Manager/Worker list only warehouses of their memberships; others -> `404`; sellers -> `403`.
- [ ] Events carry the fields of `events.md` and are published once per change.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/01 (#52) — feat(warehouse): warehouse-service technical skeleton and compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-warehouses` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
