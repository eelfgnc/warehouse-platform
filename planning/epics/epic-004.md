GitHub issue: #37

# epic: warehouse-service warehouses, locations, staff and task queue

## Goal
Admins and managers describe warehouses, locations and staff (provisioned in Keycloak with least privilege); in phase 2 the task queue with automatic assignment, absences and the start-of-day job.

## Phase
1 (warehouses, locations, staff) and 2 (tasks, absences, start-of-day)

## Design documents
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-004]]/01 | #52 | feat(warehouse): warehouse-service technical skeleton and compose profile | 1 | — | #25, #30 |
| [[EPIC-004]]/02 | #56 | feat(warehouse): warehouses and the default inbound warehouse | 2 | UC-WAREHOUSE-001, UC-WAREHOUSE-002, UC-WAREHOUSE-003, UC-WAREHOUSE-004, UC-WAREHOUSE-005 | [[EPIC-004]]/01 (#52) |
| [[EPIC-004]]/03 | #59 | feat(warehouse): locations with occupancy check | 2 | UC-WAREHOUSE-006, UC-WAREHOUSE-007, UC-WAREHOUSE-008, UC-WAREHOUSE-009 | [[EPIC-004]]/02 (#56) |
| [[EPIC-004]]/04 | #66 | chore(warehouse): dev seed with the default warehouse, locations and sample staff | 3 | — | [[EPIC-004]]/03 (#59), [[EPIC-001]]/01 (#47) |
| [[EPIC-004]]/05 | #69 | feat(warehouse): internal warehouse and location snapshots for backfill | 3 | UC-WAREHOUSE-029 | [[EPIC-004]]/03 (#59) |
| [[EPIC-004]]/06 | #72 | feat(warehouse): create, list and view staff members (Keycloak provisioning) | 3 | UC-WAREHOUSE-010, UC-WAREHOUSE-011 | [[EPIC-004]]/02 (#56) |
| [[EPIC-004]]/07 | #78 | feat(warehouse): update, membership, deactivation and Keycloak sync of staff | 4 | UC-WAREHOUSE-012, UC-WAREHOUSE-013, UC-WAREHOUSE-014, UC-WAREHOUSE-017 | [[EPIC-004]]/06 (#72) |
| [[EPIC-004]]/08 | #81 | feat(warehouse): reset staff password and retry provisioning | 4 | UC-WAREHOUSE-015, UC-WAREHOUSE-016 | [[EPIC-004]]/07 (#78) |
| [[EPIC-004]]/09 | #84 | chore(warehouse): narrow the warehouse-provisioning client so it cannot grant ADMIN (ADR-0017 B1) | 4 | UC-WAREHOUSE-010, UC-WAREHOUSE-017 | [[EPIC-004]]/08 (#81), [[EPIC-003]]/05 (#68) |
| [[EPIC-004]]/10 | #122 | feat(warehouse): task queue, auto-assignment and inbound tasks | 7 | UC-WAREHOUSE-021, UC-WAREHOUSE-022 | [[EPIC-004]]/09 (#84) |
| [[EPIC-004]]/11 | #125 | feat(warehouse): picking, packing and disposal tasks from events | 7 | UC-WAREHOUSE-023, UC-WAREHOUSE-024 | [[EPIC-004]]/10 (#122) |
| [[EPIC-004]]/12 | #128 | feat(warehouse): list, view, start and assign tasks | 7 | UC-WAREHOUSE-025, UC-WAREHOUSE-026, UC-WAREHOUSE-027 | [[EPIC-004]]/10 (#122) |
| [[EPIC-004]]/13 | #131 | feat(warehouse): staff absences with immediate reassignment | 7 | UC-WAREHOUSE-018, UC-WAREHOUSE-019, UC-WAREHOUSE-020 | [[EPIC-004]]/12 (#128) |
| [[EPIC-004]]/14 | #135 | feat(warehouse): start-of-day job and reassignment on staff changes | 8 | UC-WAREHOUSE-028, UC-WAREHOUSE-021 | [[EPIC-004]]/13 (#131) |

## Use cases covered
UC-WAREHOUSE-001, UC-WAREHOUSE-002, UC-WAREHOUSE-003, UC-WAREHOUSE-004, UC-WAREHOUSE-005, UC-WAREHOUSE-006, UC-WAREHOUSE-007, UC-WAREHOUSE-008, UC-WAREHOUSE-009, UC-WAREHOUSE-010, UC-WAREHOUSE-011, UC-WAREHOUSE-012, UC-WAREHOUSE-013, UC-WAREHOUSE-014, UC-WAREHOUSE-015, UC-WAREHOUSE-016, UC-WAREHOUSE-017, UC-WAREHOUSE-018, UC-WAREHOUSE-019, UC-WAREHOUSE-020, UC-WAREHOUSE-021, UC-WAREHOUSE-022, UC-WAREHOUSE-023, UC-WAREHOUSE-024, UC-WAREHOUSE-025, UC-WAREHOUSE-026, UC-WAREHOUSE-027, UC-WAREHOUSE-028, UC-WAREHOUSE-029

## Done when
- All sub-tasks are closed by merged PRs.
