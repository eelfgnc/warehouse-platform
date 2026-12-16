GitHub issue: #142

# feat(activity): 14-day quarantine reminder and retention purge

> Epic: [[EPIC-009]] · Proposed sprint: 8 · Phase: v1 · Parallel group: AW · Area: `backend:activity-service`

## Goal
Remind sellers of undecided lots once after 14 days; purge old notifications, reminders and inbox rows.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-006.md` (UC-ACTIVITY-006: Remind the seller of an undecided quarantine lot after 14 days)
- `architecture/use-cases/activity/UC-ACTIVITY-008.md` (UC-ACTIVITY-008: Purge expired notifications, reminders and inbox rows)
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Schedule on `QuarantineLotCreated`, cancel on `QuarantineDispositionDecided`, due job.
- Daily purge after 90 days (notifications with read marks, finished reminders); audit entries kept.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Reminder fires once, never after a decision (fixed `Clock` tests).
- [ ] Purge never deletes audit entries.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.
- [ ] Published events and audit entries go through the outbox in the business transaction and match `architecture/services/events.md` and the service's audit list; consumers deduplicate via the inbox and follow TL-9.

## Dependencies
- [[EPIC-009]]/06 (#130) — feat(activity): notify sellers, applicants and admins about business events

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-reminder-purge` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
