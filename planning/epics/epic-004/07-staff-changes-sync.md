GitHub issue: #78

# feat(warehouse): update, membership, deactivation and Keycloak sync of staff

> Epic: [[EPIC-004]] · Proposed sprint: 4 · Phase: MVP · Parallel group: R · Area: `backend:warehouse-service`

## Goal
Admins change staff names, e-mail, role and warehouse membership and deactivate/reactivate them; a background job pushes the desired state to Keycloak with retries.

## Related documents
- `architecture/use-cases/warehouse/UC-WAREHOUSE-012.md` (UC-WAREHOUSE-012: Update a staff member (names, e-mail, role, username))
- `architecture/use-cases/warehouse/UC-WAREHOUSE-013.md` (UC-WAREHOUSE-013: Change a staff member's warehouse membership)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-014.md` (UC-WAREHOUSE-014: Deactivate or reactivate a staff member)
- `architecture/use-cases/warehouse/UC-WAREHOUSE-017.md` (UC-WAREHOUSE-017: Synchronise staff members to Keycloak (background))
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- `PUT /api/v1/staff-members/{id}` (username only while `PROVISIONING`), `PUT .../warehouses`, `POST .../deactivate` (also from `PROVISIONING`), `POST .../reactivate`; each commits a sync job in the same transaction.
- Sync worker: desired-state push (names, e-mail, role, `warehouse_ids`, enabled; on deactivation disable + log out sessions) for linked users only; backoff; `STAFF_KEYCLOAK_SYNC_FAILED` (system actor).
- Audits `STAFF_MEMBER_UPDATED`, `STAFF_ROLE_CHANGED`, `STAFF_MEMBERSHIP_CHANGED`, `STAFF_MEMBER_DEACTIVATED`, `STAFF_MEMBER_REACTIVATED`.

## Out of scope
- Task reassignment triggers on these changes ([[EPIC-004]]/14 (#135)).

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- UC-WAREHOUSE-012: editing an `INACTIVE` staff member is allowed (A5 as written).

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Changing the username of a Keycloak-linked member -> `422 VALIDATION_FAILED` (TL-16).
- [ ] Removing all warehouses -> `422`; no-change `PUT` -> no write/audit/sync (TL-7).
- [ ] After deactivation the Keycloak user is disabled and sessions revoked (Testcontainer); the member has no scope even with a still-valid token (TL-11).
- [ ] Sync failures retry with backoff and end `FAILED` with the audit entry after the configured attempts.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-004]]/06 (#72) — feat(warehouse): create, list and view staff members (Keycloak provisioning)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-staff-changes-sync` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
