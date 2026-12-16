GitHub issue: #46

# epic: frontend admin area

## Goal
Admin (and manager where allowed) screens: seller applications, sellers, warehouses, locations and staff management.

## Phase
1

## Design documents
- `architecture/adr/0010-frontend-architecture.md`
- `architecture/adr/0016-ui-component-library.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-013]]/01 | #63 | feat(frontend): admin seller application review | 2 | UC-SELLER-003, UC-SELLER-004, UC-SELLER-005 | [[EPIC-003]]/03 (#58), [[EPIC-010]]/01 (#51) |
| [[EPIC-013]]/02 | #119 | feat(frontend): admin seller list, profile edit and retry provisioning | 6 | UC-SELLER-006, UC-SELLER-007, UC-SELLER-009 | [[EPIC-003]]/06 (#71), [[EPIC-003]]/04 (#65), [[EPIC-010]]/01 (#51) |
| [[EPIC-013]]/03 | #77 | feat(frontend): warehouse management | 3 | UC-WAREHOUSE-001, UC-WAREHOUSE-002, UC-WAREHOUSE-003, UC-WAREHOUSE-004, UC-WAREHOUSE-005 | [[EPIC-004]]/02 (#56), [[EPIC-010]]/01 (#51) |
| [[EPIC-013]]/04 | #91 | feat(frontend): location management | 4 | UC-WAREHOUSE-006, UC-WAREHOUSE-007, UC-WAREHOUSE-008, UC-WAREHOUSE-009 | [[EPIC-004]]/03 (#59), [[EPIC-010]]/01 (#51) |
| [[EPIC-013]]/05 | #103 | feat(frontend): staff list, detail and creation with one-time password | 5 | UC-WAREHOUSE-010, UC-WAREHOUSE-011 | [[EPIC-004]]/06 (#72), [[EPIC-010]]/01 (#51) |
| [[EPIC-013]]/06 | #120 | feat(frontend): staff edit, membership, deactivation, password reset and retry | 6 | UC-WAREHOUSE-012, UC-WAREHOUSE-013, UC-WAREHOUSE-014, UC-WAREHOUSE-015, UC-WAREHOUSE-016 | [[EPIC-004]]/08 (#81), [[EPIC-013]]/05 (#103) |

## Use cases covered
UC-SELLER-003, UC-SELLER-004, UC-SELLER-005, UC-SELLER-006, UC-SELLER-007, UC-SELLER-009, UC-WAREHOUSE-001, UC-WAREHOUSE-002, UC-WAREHOUSE-003, UC-WAREHOUSE-004, UC-WAREHOUSE-005, UC-WAREHOUSE-006, UC-WAREHOUSE-007, UC-WAREHOUSE-008, UC-WAREHOUSE-009, UC-WAREHOUSE-010, UC-WAREHOUSE-011, UC-WAREHOUSE-012, UC-WAREHOUSE-013, UC-WAREHOUSE-014, UC-WAREHOUSE-015, UC-WAREHOUSE-016

## Done when
- All sub-tasks are closed by merged PRs.
