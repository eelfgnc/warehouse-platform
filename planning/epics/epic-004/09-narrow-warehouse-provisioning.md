GitHub issue: #84

# chore(warehouse): narrow the warehouse-provisioning client so it cannot grant ADMIN (ADR-0017 B1)

> Epic: [[EPIC-004]] · Proposed sprint: 4 · Phase: MVP · Parallel group: T · Area: `backend:warehouse-service`

## Goal
Close the known gap of infra/README.md: `warehouse-provisioning` may map only `WAREHOUSE_WORKER` and `WAREHOUSE_MANAGER`, verified by an integration test against the realm export.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-010.md` (UC-WAREHOUSE-010: Create a staff member account)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-017.md` (UC-WAREHOUSE-017: Synchronise staff members to Keycloak (background))
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `infra/README.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `infra/keycloak/warehouse-realm.json` (realm already has `adminPermissionsEnabled: true` from [[EPIC-003]]/05 (#68)): remove `realm-management/manage-users` from the `warehouse-provisioning` service account and grant instead, through FGAP v2 permissions with a client policy matching only `warehouse-provisioning`: resource type **Users** (all users) with scopes `view`, `manage` (create, update, enable/disable, logout sessions, reset password, set `warehouse_ids` and `staff_record_id`) and `map-roles`; resource type **Roles** on `WAREHOUSE_WORKER` and `WAREHOUSE_MANAGER` only with scope `map-role`. Keep only the `realm-management` roles Keycloak still needs for lookup (e.g. `query-users`); no realm/client/role management.
- Integration test in `services/warehouse-service` (Keycloak Testcontainer with the realm export): mapping `ADMIN`, `SELLER` or `SERVICE` is refused; configuration changes are refused; the staff flows of [[EPIC-004]]/06 (#72), [[EPIC-004]]/07 (#78) and [[EPIC-004]]/08 (#81) still work.
- Update the 'Known gap' paragraph of `infra/README.md` (remove it once both clients are narrowed).

## Out of scope
- `seller-provisioning` ([[EPIC-003]]/05 (#68)).

## Acceptance criteria
- [ ] The new test fails against the old realm export and passes against the new one.
- [ ] All warehouse-service Keycloak integration tests pass; realm import works after `down -v`.
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-004]]/08 (#81) — feat(warehouse): reset staff password and retry provisioning
- [[EPIC-003]]/05 (#68) — chore(seller): narrow the seller-provisioning client so it cannot grant ADMIN (ADR-0017 B1)
- Serialization only (both edit `infra/`; start after it is merged): [[EPIC-006]]/01 (#74) — feat(inventory): inventory-service technical skeleton and compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-narrow-warehouse-provisioning` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
