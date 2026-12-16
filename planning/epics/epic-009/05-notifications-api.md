GitHub issue: #127

# feat(activity): notification store and read API

> Epic: [[EPIC-009]] · Proposed sprint: 7 · Phase: v1 · Parallel group: AP · Area: `backend:activity-service`

## Goal
Users list their notifications, see the unread count and mark them read.

## Related documents
- `architecture/use-cases/activity/UC-ACTIVITY-007.md` (UC-ACTIVITY-007: Read my notifications and mark them as read)
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Migrations for notifications and per-user read state.
- `GET /api/v1/notifications` (filter `read`), `/unread-count`, `POST /{id}/mark-read`, `POST /mark-all-read` (`200 {unreadCount}`); any authenticated user incl. role-less (TL-10); audience resolved from token claims.

## Out of scope
- None.

## Acceptance criteria
- [ ] All acceptance criteria of the linked use cases are covered by automated tests (unit + Testcontainers integration); test names or comments cite the UC and criterion.
- [ ] Audience types user / seller / role / role-in-warehouse resolve correctly (tests per type).
- [ ] Marking another user's notification -> `404`.
- [ ] Errors are problem details with the codes of the use cases (api-conventions, phase-4 TL-1/TL-5); missing token -> `401`, wrong role -> `403`; warehouse scope and seller tenancy follow ADR-0017 (out of scope -> `404`/empty page).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-009]]/02 (#64) — feat(activity): record audit entries from audit.events

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-notifications-api` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
