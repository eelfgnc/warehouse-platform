GitHub issue: #81

# feat(warehouse): reset staff password and retry provisioning

> Epic: [[EPIC-004]] · Proposed sprint: 4 · Phase: MVP · Parallel group: S · Area: `backend:warehouse-service`

## Goal
Admins reset a staff member's password (new one-time password) and retry/repair provisioning.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-015.md` (UC-WAREHOUSE-015: Reset a staff member's password)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-016.md` (UC-WAREHOUSE-016: Retry staff provisioning)
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `POST /api/v1/staff-members/{id}/reset-password` (revokes sessions; one-time password shown once).
- `POST .../retry-provisioning`: completes a pending creation (returns a **new** one-time password) or re-pushes the sync in any sync status (TL-16); audit `STAFF_PROVISIONING_RETRIED`.
- Replays of both endpoints return the stored `200` with `temporaryPassword: null` and never reset again.

## Out of scope
- Client narrowing ([[EPIC-004]]/09 (#84)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-015: reset for a member not yet linked to Keycloak -> `409 INVALID_STATE_TRANSITION` (no new error code).
- UC-WAREHOUSE-016: retry for an `INACTIVE` member that was never linked -> `409 INVALID_STATE_TRANSITION` (reactivate first).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Reset for `INACTIVE` -> `409 INVALID_STATE_TRANSITION` (TL-16); Keycloak down -> `503 IDENTITY_PROVIDER_UNAVAILABLE`.
- [ ] Password never stored or logged; audit `STAFF_PASSWORD_RESET` without the password.
- [ ] Retry of a `PROVISIONING` member makes it `ACTIVE` and writes `STAFF_MEMBER_CREATED`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/07 (#78) — feat(warehouse): update, membership, deactivation and Keycloak sync of staff

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-password-reset-retry` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
