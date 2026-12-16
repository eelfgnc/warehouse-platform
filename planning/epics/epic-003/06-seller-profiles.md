GitHub issue: #71

# feat(seller): seller list, own profile and admin profile update

> Epic: [[EPIC-003]] · Proposed sprint: 3 · Phase: MVP · Parallel group: N · Area: `backend:seller-service`

## Goal
Staff resolve seller names and profiles; sellers view/update their own profile; Admins update any profile.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-007.md` (UC-SELLER-007: List and view sellers (staff))
- `architecture/use-cases/seller/UC-SELLER-008.md` (UC-SELLER-008: View and update own seller profile)
- `architecture/use-cases/seller/UC-SELLER-009.md` (UC-SELLER-009: Admin updates a seller profile)
- `architecture/services/seller-service.md`
- `architecture/database/seller-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `GET /api/v1/sellers` (Admin, Manager, Worker; filters `q`, `provisioningStatus`; sort `companyName`, `createdAt`, default `companyName,asc`), `GET /api/v1/sellers/{sellerId}`.
- `GET /api/v1/sellers/me`, `PUT /api/v1/sellers/me` (Seller), `PUT /api/v1/sellers/{sellerId}` (Admin), both with `version`; audit `SELLER_PROFILE_UPDATED` with changed field names only (TL-19).
- `GET /internal/v1/sellers` (role `SERVICE`; paginated).
- Dev seed (Spring profile `dev` only, idempotent): Seller `00000000-0000-7000-8000-000000000001` linked to the sample seller user `...0201` ([[EPIC-001]]/01 (#47)), provisioning `SYNCED`.
- `infra/docker-compose.yml`: the Compose profile `seller` runs seller-service with Spring profile `dev`; the service README documents the seed.

## Out of scope
- Provisioning worker ([[EPIC-003]]/04 (#65)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] A seller sending `companyName` on `/sellers/me` -> `422 VALIDATION_FAILED` (TL-27); Admin may change it.
- [ ] No-change `PUT` -> no write, no audit, `version` unchanged (TL-7).
- [ ] Sync `lastError`/`attempts` appear for Admin only (TL-19).
- [ ] Sellers calling `/sellers` or `/sellers/{id}` -> `403`.
- [ ] Dev seed creates the sample seller once and is skipped outside profile `dev`.
- [ ] With `docker compose --profile seller up`, the sample seller's `GET /api/v1/sellers/me` returns `200`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-003]]/03 (#58) — feat(seller): admin lists, approves and rejects applications
- [[EPIC-001]]/01 (#47) — chore(infra): fixed IDs for the sample Keycloak users
- Serialization only (both edit `infra/`; start after it is merged): [[EPIC-003]]/05 (#68) — chore(seller): narrow the seller-provisioning client so it cannot grant ADMIN (ADR-0017 B1)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-seller-profiles` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
