GitHub issue: #58

# feat(seller): admin lists, approves and rejects applications

> Epic: [[EPIC-003]] · Proposed sprint: 2 · Phase: MVP · Parallel group: G · Area: `backend:seller-service`

## Goal
Admins review applications; approval creates the Seller and queues Keycloak provisioning in one transaction.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-003.md` (UC-SELLER-003: List and view seller applications)
- `architecture/use-cases/seller/UC-SELLER-004.md` (UC-SELLER-004: Approve a seller application)
- `architecture/use-cases/seller/UC-SELLER-005.md` (UC-SELLER-005: Reject a seller application)
- `architecture/services/seller-service.md`
- `architecture/database/seller-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for `seller` and `keycloak_sync_job` (DB document).
- `GET /api/v1/seller-applications` (filters `status`, `q`, `submittedFrom/To`; sort `submittedAt`, `companyName`), `GET .../{applicationId}` (incl. `applicantEmail`).
- `POST .../{applicationId}/approve`: one transaction = application `APPROVED`, Seller created (UUIDv7), sync job `PENDING`, outbox `SellerApplicationApproved`, audit.
- `POST .../{applicationId}/reject` with required reason; `SellerApplicationRejected`; audit.

## Out of scope
- Pushing the sync job to Keycloak ([[EPIC-003]]/04 (#65)).
- Seller list/profile endpoints ([[EPIC-003]]/06 (#71)).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Approve/reject of a non-`PENDING` application -> `409 APPLICATION_NOT_PENDING`.
- [ ] Reject without reason -> `422 REJECTION_REASON_REQUIRED`.
- [ ] Approval returns `200` with `provisioningStatus = PENDING`; a crash between steps never leaves an approved application without Seller and sync job (single transaction test).
- [ ] Only `ADMIN` may call these endpoints; other roles `403`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-003]]/02 (#55) — feat(seller): submit a seller application and view its status

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-review-applications` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
