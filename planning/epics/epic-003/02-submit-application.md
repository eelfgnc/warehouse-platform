GitHub issue: #55

# feat(seller): submit a seller application and view its status

> Epic: [[EPIC-003]] · Proposed sprint: 2 · Phase: MVP · Parallel group: F · Area: `backend:seller-service`

## Goal
A self-registered user without a role applies as a seller and follows the application status.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-001.md` (UC-SELLER-001: Submit a seller application)
- `architecture/use-cases/seller/UC-SELLER-002.md` (UC-SELLER-002: View own application status)
- `architecture/services/seller-service.md`
- `architecture/database/seller-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration for `seller_application` (DB document).
- `POST /api/v1/seller-applications` (authenticated, role-less or any non-SELLER user; `Idempotency-Key` accepted) - applicant = token `sub`, `applicantEmail` snapshot from the `email` claim.
- `GET /api/v1/seller-applications/me` (latest application).
- `SellerApplicationSubmitted` event; audit `SELLER_APPLICATION_SUBMITTED`.

## Out of scope
- Admin review, approval and rejection ([[EPIC-003]]/03 (#58)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-SELLER-002 (decider ID): the `/me` response does **not** contain the deciding Admin's ID; it shows status, decision time and rejection reason only.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] A second application while one is `PENDING` -> `409 APPLICATION_ALREADY_PENDING`; a caller with role `SELLER` -> `409 ALREADY_A_SELLER` (TL-18); after a rejection a new application is accepted.
- [ ] `/me` without any application -> `404`; an approved seller can still read it (TL-18).
- [ ] Required fields (company name, contact name, phone, country, address) -> `422 VALIDATION_FAILED`; tax number optional.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-003]]/01 (#50) — feat(seller): seller-service technical skeleton and compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-submit-application` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
