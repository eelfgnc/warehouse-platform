GitHub issue: #64

# feat(activity): record audit entries from audit.events

> Epic: [[EPIC-009]] · Proposed sprint: 2 · Phase: MVP · Parallel group: J · Area: `backend:activity-service`

## Goal
Store every `audit.AuditRecorded.v1` event append-only so no audit data is lost after Kafka retention.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-001.md` (UC-ACTIVITY-001: Record an audit entry)
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migration `audit_entry` (DB document; append-only, no update/delete grants).
- Consumer of `audit.events` deduplicated by event ID; optional `warehouseId` stored.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Duplicate events stored once; unparseable -> DLT (TL-9).
- [ ] An empty `actorRoles` list is stored as `{}`; missing or `null` -> DLT (#208).
- [ ] The app role cannot update or delete audit rows (test).
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-009]]/01 (#62) — feat(activity): activity-service technical skeleton and compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-record-audit` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
