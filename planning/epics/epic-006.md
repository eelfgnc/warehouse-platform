GitHub issue: #39

# epic: inventory-service stock, reservations, quarantine and adjustments

## Goal
Single source of truth for stock: put away, reservations with warehouse selection, picking consumption, quarantine lots and the seller's decision, adjustments, moves and low-stock detection.

## Phase
1 (stock, reservation, quarantine lots without decision) and 2 (decision, disposal, adjustments, moves, thresholds)

## Design documents
- `architecture/services/inventory-service.md`
- `architecture/database/inventory-service.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-006]]/01 | #74 | feat(inventory): inventory-service technical skeleton and compose profile | 3 | — | #25, #30 |
| [[EPIC-006]]/02 | #76 | feat(inventory): product, warehouse and location read models with backfill | 3 | UC-INVENTORY-019 | [[EPIC-006]]/01 (#74) |
| [[EPIC-006]]/03 | #80 | feat(inventory): stock items, inventory units and stock on put away | 4 | UC-INVENTORY-013 | [[EPIC-006]]/02 (#76) |
| [[EPIC-006]]/04 | #83 | feat(inventory): internal location occupancy endpoint | 4 | UC-INVENTORY-020 | [[EPIC-006]]/03 (#80) |
| [[EPIC-006]]/05 | #92 | feat(inventory): quarantine lots from inspection rejections and lot views | 5 | UC-INVENTORY-012, UC-INVENTORY-005 | [[EPIC-006]]/03 (#80) |
| [[EPIC-006]]/06 | #95 | feat(inventory): seller stock summaries and serialized units | 5 | UC-INVENTORY-001, UC-INVENTORY-002 | [[EPIC-006]]/05 (#92) |
| [[EPIC-006]]/07 | #98 | feat(inventory): staff views of stock items and inventory units | 5 | UC-INVENTORY-003 | [[EPIC-006]]/03 (#80) |
| [[EPIC-006]]/08 | #101 | feat(inventory): internal availability pre-check | 5 | UC-INVENTORY-011 | [[EPIC-006]]/03 (#80) |
| [[EPIC-006]]/09 | #104 | feat(inventory): reserve stock with warehouse selection | 5 | UC-INVENTORY-014 | [[EPIC-006]]/08 (#101) |
| [[EPIC-006]]/10 | #105 | feat(inventory): release reservation on order cancellation | 5 | UC-INVENTORY-015 | [[EPIC-006]]/09 (#104) |
| [[EPIC-006]]/11 | #106 | feat(inventory): consume stock on picking and track packing/shipping (standard orders) | 5 | UC-INVENTORY-016, UC-INVENTORY-017 | [[EPIC-006]]/10 (#105) |
| [[EPIC-006]]/12 | #136 | feat(inventory): low-stock thresholds and detection | 8 | UC-INVENTORY-004, UC-INVENTORY-018 | [[EPIC-006]]/11 (#106) |
| [[EPIC-006]]/13 | #138 | feat(inventory): seller decides quarantine disposition | 8 | UC-INVENTORY-006 | [[EPIC-006]]/05 (#92) |
| [[EPIC-006]]/14 | #141 | feat(inventory): record quarantine disposal | 8 | UC-INVENTORY-007 | [[EPIC-006]]/13 (#138) |
| [[EPIC-006]]/15 | #144 | feat(inventory): pick, pack and ship handling for return-to-seller orders | 8 | UC-INVENTORY-016, UC-INVENTORY-017 | [[EPIC-006]]/13 (#138), [[EPIC-006]]/11 (#106) |
| [[EPIC-006]]/16 | #148 | feat(inventory): stock adjustments (count correction, lost, found) and correction history | 9 | UC-INVENTORY-008, UC-INVENTORY-010, UC-INVENTORY-001 | [[EPIC-006]]/12 (#136) |
| [[EPIC-006]]/17 | #151 | feat(inventory): DAMAGED adjustment into quarantine | 9 | UC-INVENTORY-009 | [[EPIC-006]]/16 (#148) |
| [[EPIC-006]]/18 | #153 | feat(inventory): move stock between locations | 9 | UC-INVENTORY-021 | [[EPIC-006]]/16 (#148) |

## Use cases covered
UC-INVENTORY-001, UC-INVENTORY-002, UC-INVENTORY-003, UC-INVENTORY-004, UC-INVENTORY-005, UC-INVENTORY-006, UC-INVENTORY-007, UC-INVENTORY-008, UC-INVENTORY-009, UC-INVENTORY-010, UC-INVENTORY-011, UC-INVENTORY-012, UC-INVENTORY-013, UC-INVENTORY-014, UC-INVENTORY-015, UC-INVENTORY-016, UC-INVENTORY-017, UC-INVENTORY-018, UC-INVENTORY-019, UC-INVENTORY-020, UC-INVENTORY-021

## Done when
- All sub-tasks are closed by merged PRs.
