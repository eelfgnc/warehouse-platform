GitHub issue: #68

# chore(seller): narrow the seller-provisioning client so it cannot grant ADMIN (ADR-0017 B1)

> Epic: [[EPIC-003]] · Proposed sprint: 3 · Phase: MVP · Parallel group: M · Area: `backend:seller-service`

## Goal
Close the known gap of infra/README.md: `seller-provisioning` may map only `SELLER` and must not grant `ADMIN` or any other role, verified by an integration test against the realm export.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-006.md` (UC-SELLER-006: Provision an approved seller in Keycloak (sync and retry))
- `architecture/services/seller-service.md`
- `architecture/database/seller-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `infra/README.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `infra/keycloak/warehouse-realm.json`: set `adminPermissionsEnabled: true` on the realm (enables Fine-Grained Admin Permissions v2 realm-wide; Keycloak 26.4).
- Remove `realm-management/manage-users` from the `seller-provisioning` service account and grant instead, through FGAP v2 permissions with a client policy matching only `seller-provisioning`: resource type **Users** (all users) with scopes `view`, `manage` and `map-roles`; resource type **Roles** on the realm role `SELLER` only with scope `map-role`. Keep only those `realm-management` roles Keycloak still needs for user lookup (e.g. `query-users`), none that manage realm, clients or roles.
- `warehouse-provisioning` keeps `manage-users` until [[EPIC-004]]/09 (#84), so staff provisioning keeps working after the realm-wide switch (verify with the warehouse-service Keycloak tests if they exist).
- Integration test in `services/seller-service` (Keycloak Testcontainer with the realm export): the client can map `SELLER` and set `seller_id`; mapping `ADMIN`, `WAREHOUSE_MANAGER`, `WAREHOUSE_WORKER` or `SERVICE` is refused by Keycloak; changing realm, client or role configuration is refused.
- Update the 'Known gap' paragraph of `infra/README.md` for the seller client.

## Out of scope
- `warehouse-provisioning` ([[EPIC-004]]/09 (#84)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- Restricting the attribute to `seller_id` cannot be fully enforced by Keycloak permissions; it is enforced in code (the worker writes only `seller_id`, unit-tested) and the attribute stays admin-only in the user profile (ADR-0017 A2).

## Acceptance criteria
- [ ] The new integration test fails against the old realm export and passes against the new one.
- [ ] The [[EPIC-003]]/04 (#65) provisioning test still passes.
- [ ] `docker compose down -v && up` imports the realm without errors.
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-003]]/04 (#65) — feat(seller): provision approved sellers in Keycloak with retries
- [[EPIC-001]]/04 (#160) — chore(infra): enable Keycloak self-registration for seller applicants

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-narrow-seller-provisioning` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
