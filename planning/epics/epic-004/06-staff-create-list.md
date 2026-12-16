GitHub issue: #72

# feat(warehouse): create, list and view staff members (Keycloak provisioning)

> Epic: [[EPIC-004]] · Proposed sprint: 3 · Phase: MVP · Parallel group: M · Area: `backend:warehouse-service`

## Goal
Admins create worker/manager accounts provisioned synchronously in Keycloak with a one-time password; managers and admins list staff; staff read their own profile.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-010.md` (UC-WAREHOUSE-010: Create a staff member account)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-011.md` (UC-WAREHOUSE-011: List and view staff members)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration for `keycloak_sync_job` (staff) if not yet present.
- `POST /api/v1/staff-members` (Admin; `Idempotency-Key` accepted): record `PROVISIONING` first, then create the Keycloak user via the `warehouse-provisioning` client (marker attribute = staff member ID, role, `warehouse_ids`, temporary password), then `ACTIVE`; response contains the one-time password.
- `GET /api/v1/staff-members` (filters `role`, `warehouseId`, `status`, `q`), `GET /{id}`, `GET /me` (Worker, Manager).
- Keycloak Testcontainer integration tests with the realm export.

## Out of scope
- Updates, membership, deactivation and background sync ([[EPIC-004]]/07 (#78)); password reset and retry ([[EPIC-004]]/08 (#81)); client narrowing ([[EPIC-004]]/09 (#84)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-010 username rule: `^[a-z0-9._-]{3,255}$` (lower-case), else `422 VALIDATION_FAILED`.
- UC-WAREHOUSE-010 repeated POST with the same key after a `503`: answers `409 USERNAME_TAKEN` (the `PROVISIONING` record holds the username); the Admin uses retry-provisioning (the UI says so).
- UC-WAREHOUSE-010 audit: `STAFF_MEMBER_CREATED` is written only when provisioning succeeds (in the create call or a later successful retry); a record that stays `PROVISIONING` is not audited.
- Client naming: Keycloak Admin API calls use the realm client `warehouse-provisioning` (infra/README.md, ADR-0017 B1), not `warehouse-service` (which has role `SERVICE`).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] The temporary password is returned once and never stored or logged (log-capture test).
- [ ] Idempotent replay returns the stored response **without** the password.
- [ ] Keycloak down -> `503 IDENTITY_PROVIDER_UNAVAILABLE`, record stays `PROVISIONING`.
- [ ] Username clash with an unlinked account -> `409 USERNAME_TAKEN`; e-mail clash -> `409 EMAIL_TAKEN`; no warehouse -> `422` (TL-16); unknown `warehouseId` -> `404` (TL-15).
- [ ] Manager sees only members of own warehouses and only the overlapping warehouse IDs (TL-16); sync error details Admin only (TL-19).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/02 (#56) — feat(warehouse): warehouses and the default inbound warehouse

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-create-list` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
