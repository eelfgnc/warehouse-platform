GitHub issue: #42

# epic: activity-service audit log and notifications

## Goal
Record the platform-wide audit log (MVP) and serve audit queries, in-app notifications, the quarantine reminder and retention purges (phase 2).

## Phase
1 (audit recording) and 2 (queries, notifications)

## Design documents
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-009]]/01 | #62 | feat(activity): activity-service technical skeleton and compose profile | 2 | — | #25, #30 |
| [[EPIC-009]]/02 | #64 | feat(activity): record audit entries from audit.events | 2 | UC-ACTIVITY-001 | [[EPIC-009]]/01 (#62) |
| [[EPIC-009]]/03 | #109 | feat(activity): staff audit log query | 6 | UC-ACTIVITY-003 | [[EPIC-009]]/02 (#64) |
| [[EPIC-009]]/04 | #124 | feat(activity): seller activity history with allowlist | 7 | UC-ACTIVITY-002 | [[EPIC-009]]/02 (#64) |
| [[EPIC-009]]/05 | #127 | feat(activity): notification store and read API | 7 | UC-ACTIVITY-007 | [[EPIC-009]]/02 (#64) |
| [[EPIC-009]]/06 | #130 | feat(activity): notify sellers, applicants and admins about business events | 7 | UC-ACTIVITY-004 | [[EPIC-009]]/05 (#127) |
| [[EPIC-009]]/07 | #140 | feat(activity): notify staff about task assignments and unassigned tasks | 8 | UC-ACTIVITY-005 | [[EPIC-009]]/06 (#130) |
| [[EPIC-009]]/08 | #142 | feat(activity): 14-day quarantine reminder and retention purge | 8 | UC-ACTIVITY-006, UC-ACTIVITY-008 | [[EPIC-009]]/06 (#130) |

## Use cases covered
UC-ACTIVITY-001, UC-ACTIVITY-002, UC-ACTIVITY-003, UC-ACTIVITY-004, UC-ACTIVITY-005, UC-ACTIVITY-006, UC-ACTIVITY-007, UC-ACTIVITY-008

## Done when
- All sub-tasks are closed by merged PRs.
