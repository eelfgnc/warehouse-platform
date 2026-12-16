GitHub issue: #65

# feat(seller): provision approved sellers in Keycloak with retries

> Epic: [[EPIC-003]] · Proposed sprint: 3 · Phase: MVP · Parallel group: L · Area: `backend:seller-service`

## Goal
Push the desired state (`seller_id` attribute + realm role `SELLER`) of approved sellers to Keycloak, with retries and an Admin retry action.

## Related documents
- `architecture/use-cases/seller/UC-SELLER-006.md` (UC-SELLER-006: Provision an approved seller in Keycloak (sync and retry))
- `architecture/services/seller-service.md`
- `architecture/database/seller-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Background worker for `keycloak_sync_job` using the `seller-provisioning` client (client credentials, secret from env): sets `seller_id` and maps `SELLER` on the **linked** user (applicant `sub`) only; idempotent full desired-state push; exponential backoff; `FAILED` after the configured attempts with audit `SELLER_PROVISIONING_FAILED` (system actor).
- `POST /api/v1/sellers/{sellerId}/retry-provisioning` (Admin; any provisioning status, TL-16; audit `SELLER_PROVISIONING_RETRIED`, TL-19/TL-22).
- Integration test with a Keycloak Testcontainer importing `infra/keycloak/warehouse-realm.json`.

## Out of scope
- Narrowing the client's permissions ([[EPIC-003]]/05 (#68)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- Client naming: provisioning uses the realm client `seller-provisioning` (infra/README.md, ADR-0017 B1); the `seller-service` client (role `SERVICE`) is only for service-to-service calls. The service document's table names the client `seller-service`; the realm export wins.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] After approval the applicant's next token carries `SELLER` and `seller_id` (Keycloak Testcontainer test).
- [ ] Keycloak unavailable -> job retried with backoff, status visible as `PENDING`/`FAILED`; recovery on retry.
- [ ] The worker never modifies a Keycloak user other than the one linked to the Seller.
- [ ] Retry on a `SYNCED` seller re-pushes the state (repair) and is audited.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-003]]/03 (#58) — feat(seller): admin lists, approves and rejects applications

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-keycloak-provisioning` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
