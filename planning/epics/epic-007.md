GitHub issue: #40

# epic: fulfillment-service orders from creation to shipping

## Goal
Sellers create standard fulfillment orders; staff pick, pack and ship them; return-to-seller orders ship quarantined goods back.

## Phase
1 (standard orders) and 2 (return-to-seller, tracking correction)

## Design documents
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-007]]/01 | #88 | feat(fulfillment): fulfillment-service technical skeleton and compose profile | 4 | — | #25, #30 |
| [[EPIC-007]]/02 | #93 | feat(fulfillment): product read model with backfill | 5 | UC-FULFILLMENT-013 | [[EPIC-007]]/01 (#88) |
| [[EPIC-007]]/03 | #96 | feat(fulfillment): create standard orders and seller order views | 5 | UC-FULFILLMENT-001, UC-FULFILLMENT-002 | [[EPIC-007]]/02 (#93) |
| [[EPIC-007]]/04 | #99 | feat(fulfillment): reservation results, on-hold and retry | 5 | UC-FULFILLMENT-005, UC-FULFILLMENT-006, UC-FULFILLMENT-004 | [[EPIC-007]]/03 (#96) |
| [[EPIC-007]]/05 | #102 | feat(fulfillment): seller and staff cancellation of standard orders | 5 | UC-FULFILLMENT-003 | [[EPIC-007]]/04 (#99) |
| [[EPIC-007]]/06 | #107 | feat(fulfillment): staff order views and picking started from tasks | 6 | UC-FULFILLMENT-009, UC-FULFILLMENT-008 | [[EPIC-007]]/04 (#99) |
| [[EPIC-007]]/07 | #110 | feat(fulfillment): confirm picking | 6 | UC-FULFILLMENT-010 | [[EPIC-007]]/06 (#107) |
| [[EPIC-007]]/08 | #112 | feat(fulfillment): record packing with photos | 6 | UC-FULFILLMENT-011 | [[EPIC-007]]/07 (#110) |
| [[EPIC-007]]/09 | #114 | feat(fulfillment): ship with carrier and tracking number | 6 | UC-FULFILLMENT-012 | [[EPIC-007]]/08 (#112) |
| [[EPIC-007]]/10 | #137 | feat(fulfillment): create return-to-seller orders from quarantine decisions | 8 | UC-FULFILLMENT-007 | [[EPIC-007]]/09 (#114) |
| [[EPIC-007]]/11 | #149 | feat(fulfillment): correct carrier and tracking number of a shipped order | 9 | UC-FULFILLMENT-014 | [[EPIC-007]]/09 (#114) |

## Use cases covered
UC-FULFILLMENT-001, UC-FULFILLMENT-002, UC-FULFILLMENT-003, UC-FULFILLMENT-004, UC-FULFILLMENT-005, UC-FULFILLMENT-006, UC-FULFILLMENT-007, UC-FULFILLMENT-008, UC-FULFILLMENT-009, UC-FULFILLMENT-010, UC-FULFILLMENT-011, UC-FULFILLMENT-012, UC-FULFILLMENT-013, UC-FULFILLMENT-014

## Done when
- All sub-tasks are closed by merged PRs.
