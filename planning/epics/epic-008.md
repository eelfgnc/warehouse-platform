GitHub issue: #41

# epic: attachment-service photos and PDFs

## Goal
Upload, serve, validate, link and clean up attachments (inspection, packing and damage photos).

## Phase
2

## Design documents
- `architecture/services/attachment-service.md`
- `architecture/database/attachment-service.md`
- `architecture/adr/0011-file-and-attachment-storage.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-008]]/01 | #108 | feat(attachment): attachment-service technical skeleton and compose profile | 6 | — | #25, #30 |
| [[EPIC-008]]/02 | #123 | feat(attachment): upload attachments | 7 | UC-ATTACHMENT-001 | [[EPIC-008]]/01 (#108) |
| [[EPIC-008]]/03 | #126 | feat(attachment): metadata, download and delete | 7 | UC-ATTACHMENT-002, UC-ATTACHMENT-003 | [[EPIC-008]]/02 (#123) |
| [[EPIC-008]]/04 | #129 | feat(attachment): internal attachment validation | 7 | UC-ATTACHMENT-004 | [[EPIC-008]]/02 (#123) |
| [[EPIC-008]]/05 | #139 | feat(attachment): link attachments from events and clean up orphans | 8 | UC-ATTACHMENT-005, UC-ATTACHMENT-006 | [[EPIC-008]]/03 (#126) |

## Use cases covered
UC-ATTACHMENT-001, UC-ATTACHMENT-002, UC-ATTACHMENT-003, UC-ATTACHMENT-004, UC-ATTACHMENT-005, UC-ATTACHMENT-006

## Done when
- All sub-tasks are closed by merged PRs.
