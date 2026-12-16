GitHub issue: #44

# epic: frontend seller area

## Goal
Screens for applicants and sellers: onboarding, profile, products, inbound shipments, stock, fulfillment orders, quarantine decisions, thresholds and activity history.

## Phase
1 and 2

## Design documents
- `architecture/adr/0010-frontend-architecture.md`
- `architecture/adr/0016-ui-component-library.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-011]]/01 | #61 | feat(frontend): seller application form and status page | 2 | UC-SELLER-001, UC-SELLER-002 | [[EPIC-003]]/02 (#55), [[EPIC-010]]/01 (#51), [[EPIC-001]]/04 (#160) |
| [[EPIC-011]]/02 | #94 | feat(frontend): seller profile view and edit | 5 | UC-SELLER-008 | [[EPIC-003]]/06 (#71), [[EPIC-010]]/01 (#51) |
| [[EPIC-011]]/03 | #53 | feat(frontend): seller product list, detail and form | 1 | UC-CATALOG-001, UC-CATALOG-002, UC-CATALOG-003, UC-CATALOG-004 | [[EPIC-002]]/02 (#49), [[EPIC-010]]/01 (#51) |
| [[EPIC-011]]/04 | #75 | feat(frontend): seller inbound shipment list and detail | 3 | UC-INBOUND-006 | [[EPIC-005]]/03 (#70), [[EPIC-010]]/01 (#51) |
| [[EPIC-011]]/05 | #86 | feat(frontend): create, edit, submit and cancel inbound shipments | 4 | UC-INBOUND-001, UC-INBOUND-002, UC-INBOUND-003, UC-INBOUND-004 | [[EPIC-005]]/04 (#73), [[EPIC-011]]/04 (#75) |
| [[EPIC-011]]/06 | #100 | feat(frontend): seller stock overview and serialized units | 5 | UC-INVENTORY-001, UC-INVENTORY-002 | [[EPIC-006]]/06 (#95), [[EPIC-010]]/01 (#51) |
| [[EPIC-011]]/07 | #111 | feat(frontend): seller fulfillment order list, detail, cancel and retry | 6 | UC-FULFILLMENT-002, UC-FULFILLMENT-003, UC-FULFILLMENT-004 | [[EPIC-007]]/05 (#102), [[EPIC-010]]/01 (#51) |
| [[EPIC-011]]/08 | #113 | feat(frontend): create a fulfillment order | 6 | UC-FULFILLMENT-001 | [[EPIC-007]]/03 (#96), [[EPIC-011]]/07 (#111) |
| [[EPIC-011]]/09 | #152 | feat(frontend): low-stock thresholds and correction history | 9 | UC-INVENTORY-004, UC-INVENTORY-001 | [[EPIC-006]]/16 (#148), [[EPIC-011]]/06 (#100) |
| [[EPIC-011]]/10 | #143 | feat(frontend): seller quarantine lots and decision | 8 | UC-INVENTORY-005, UC-INVENTORY-006 | [[EPIC-006]]/13 (#138), [[EPIC-010]]/03 (#133) |
| [[EPIC-011]]/11 | #145 | feat(frontend): seller activity history panel | 8 | UC-ACTIVITY-002 | [[EPIC-009]]/04 (#124), [[EPIC-011]]/07 (#111) |

## Use cases covered
UC-ACTIVITY-002, UC-CATALOG-001, UC-CATALOG-002, UC-CATALOG-003, UC-CATALOG-004, UC-FULFILLMENT-001, UC-FULFILLMENT-002, UC-FULFILLMENT-003, UC-FULFILLMENT-004, UC-INBOUND-001, UC-INBOUND-002, UC-INBOUND-003, UC-INBOUND-004, UC-INBOUND-006, UC-INVENTORY-001, UC-INVENTORY-002, UC-INVENTORY-004, UC-INVENTORY-005, UC-INVENTORY-006, UC-SELLER-001, UC-SELLER-002, UC-SELLER-008

## Done when
- All sub-tasks are closed by merged PRs.
