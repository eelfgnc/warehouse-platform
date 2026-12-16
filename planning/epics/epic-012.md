GitHub issue: #45

# epic: frontend warehouse operations area

## Goal
Touch-friendly screens for workers and managers: inbound receiving/inspection/put away, stock views, picking, packing, shipping; in phase 2 tasks, absences, quarantine disposal, adjustments, moves and the audit log.

## Phase
1 and 2

## Design documents
- `architecture/adr/0010-frontend-architecture.md`
- `architecture/adr/0016-ui-component-library.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-012]]/01 | #89 | feat(frontend): warehouse inbound list, detail, receive and cancel | 4 | UC-INBOUND-007, UC-INBOUND-008, UC-INBOUND-005 | [[EPIC-005]]/06 (#82), [[EPIC-010]]/01 (#51) |
| [[EPIC-012]]/02 | #90 | feat(frontend): inspection screen with unit barcodes | 4 | UC-INBOUND-009 | [[EPIC-005]]/07 (#85), [[EPIC-012]]/01 (#89) |
| [[EPIC-012]]/03 | #97 | feat(frontend): put-away screen | 5 | UC-INBOUND-010 | [[EPIC-005]]/08 (#87), [[EPIC-012]]/02 (#90) |
| [[EPIC-012]]/04 | #115 | feat(frontend): warehouse stock items and inventory units | 6 | UC-INVENTORY-003 | [[EPIC-006]]/07 (#98), [[EPIC-010]]/01 (#51) |
| [[EPIC-012]]/05 | #116 | feat(frontend): warehouse order lists (to pick, to pack, to ship), detail and cancel | 6 | UC-FULFILLMENT-009, UC-FULFILLMENT-003 | [[EPIC-007]]/06 (#107), [[EPIC-007]]/05 (#102), [[EPIC-010]]/01 (#51) |
| [[EPIC-012]]/06 | #117 | feat(frontend): picking screen | 6 | UC-FULFILLMENT-010 | [[EPIC-007]]/07 (#110), [[EPIC-012]]/05 (#116) |
| [[EPIC-012]]/07 | #118 | feat(frontend): packing and shipping screens | 6 | UC-FULFILLMENT-011, UC-FULFILLMENT-012 | [[EPIC-007]]/09 (#114), [[EPIC-012]]/06 (#117) |
| [[EPIC-012]]/08 | #134 | feat(frontend): task list, detail, start and assign | 7 | UC-WAREHOUSE-025, UC-WAREHOUSE-026, UC-WAREHOUSE-027 | [[EPIC-004]]/12 (#128), [[EPIC-010]]/01 (#51) |
| [[EPIC-012]]/09 | #146 | feat(frontend): staff absences | 8 | UC-WAREHOUSE-018, UC-WAREHOUSE-019, UC-WAREHOUSE-020 | [[EPIC-004]]/13 (#131), [[EPIC-010]]/01 (#51) |
| [[EPIC-012]]/10 | #147 | feat(frontend): warehouse quarantine lots and disposal | 8 | UC-INVENTORY-005, UC-INVENTORY-007 | [[EPIC-006]]/14 (#141), [[EPIC-010]]/01 (#51) |
| [[EPIC-012]]/11 | #154 | feat(frontend): stock adjustments incl. damaged stock | 9 | UC-INVENTORY-008, UC-INVENTORY-009, UC-INVENTORY-010 | [[EPIC-006]]/17 (#151), [[EPIC-010]]/03 (#133) |
| [[EPIC-012]]/12 | #155 | feat(frontend): move stock between locations | 9 | UC-INVENTORY-021 | [[EPIC-006]]/18 (#153), [[EPIC-012]]/04 (#115) |
| [[EPIC-012]]/13 | #156 | feat(frontend): correct tracking number of a shipped order | 9 | UC-FULFILLMENT-014 | [[EPIC-007]]/11 (#149), [[EPIC-012]]/05 (#116) |
| [[EPIC-012]]/14 | #150 | feat(frontend): audit log screen | 9 | UC-ACTIVITY-003 | [[EPIC-009]]/03 (#109), [[EPIC-010]]/01 (#51) |

## Use cases covered
UC-ACTIVITY-003, UC-FULFILLMENT-003, UC-FULFILLMENT-009, UC-FULFILLMENT-010, UC-FULFILLMENT-011, UC-FULFILLMENT-012, UC-FULFILLMENT-014, UC-INBOUND-005, UC-INBOUND-007, UC-INBOUND-008, UC-INBOUND-009, UC-INBOUND-010, UC-INVENTORY-003, UC-INVENTORY-005, UC-INVENTORY-007, UC-INVENTORY-008, UC-INVENTORY-009, UC-INVENTORY-010, UC-INVENTORY-021, UC-WAREHOUSE-018, UC-WAREHOUSE-019, UC-WAREHOUSE-020, UC-WAREHOUSE-025, UC-WAREHOUSE-026, UC-WAREHOUSE-027

## Done when
- All sub-tasks are closed by merged PRs.
