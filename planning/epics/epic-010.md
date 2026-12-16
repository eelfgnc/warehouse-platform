GitHub issue: #43

# epic: frontend shared components (tables, notifications, attachments)

## Goal
Shared UI building blocks used by every area: the data table wrapper and list patterns, the notification bell, and the attachment upload/viewer component.

## Phase
1 and 2

## Design documents
- `architecture/adr/0010-frontend-architecture.md`
- `architecture/adr/0016-ui-component-library.md`
- `architecture/api-conventions.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-010]]/01 | #51 | feat(frontend): shared DataTable wrapper, list patterns and problem-details handling | 1 | — | #29 |
| [[EPIC-010]]/02 | #132 | feat(frontend): notification bell and list | 7 | UC-ACTIVITY-007 | [[EPIC-009]]/05 (#127), [[EPIC-010]]/01 (#51) |
| [[EPIC-010]]/03 | #133 | feat(frontend): attachment upload and viewer, wired into inspection, packing and seller views | 7 | UC-ATTACHMENT-001, UC-ATTACHMENT-002, UC-ATTACHMENT-003, UC-FULFILLMENT-002 | [[EPIC-008]]/03 (#126), [[EPIC-012]]/02 (#90), [[EPIC-012]]/07 (#118) |

## Use cases covered
UC-ACTIVITY-007, UC-ATTACHMENT-001, UC-ATTACHMENT-002, UC-ATTACHMENT-003, UC-FULFILLMENT-002

## Done when
- All sub-tasks are closed by merged PRs.
