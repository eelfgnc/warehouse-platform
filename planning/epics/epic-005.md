GitHub issue: #38

# epic: inbound-service shipments from draft to put away

## Goal
Sellers announce inbound shipments; warehouse staff receive, inspect and put away the goods (Receiving -> Inspection -> Put Away).

## Phase
1

## Design documents
- `architecture/services/inbound-service.md`
- `architecture/database/inbound-service.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-005]]/01 | #60 | feat(inbound): inbound-service technical skeleton and compose profile | 2 | — | #25, #30 |
| [[EPIC-005]]/02 | #67 | feat(inbound): product, warehouse and location read models with backfill | 3 | UC-INBOUND-011 | [[EPIC-005]]/01 (#60) |
| [[EPIC-005]]/03 | #70 | feat(inbound): create, edit and view inbound shipment drafts (seller view) | 3 | UC-INBOUND-001, UC-INBOUND-002, UC-INBOUND-006 | [[EPIC-005]]/02 (#67) |
| [[EPIC-005]]/04 | #73 | feat(inbound): submit and seller-cancel inbound shipments | 3 | UC-INBOUND-003, UC-INBOUND-004 | [[EPIC-005]]/03 (#70) |
| [[EPIC-005]]/05 | #79 | feat(inbound): staff view of inbound shipments and staff cancellation | 4 | UC-INBOUND-007, UC-INBOUND-005 | [[EPIC-005]]/04 (#73) |
| [[EPIC-005]]/06 | #82 | feat(inbound): record receipt of an inbound shipment | 4 | UC-INBOUND-008 | [[EPIC-005]]/05 (#79) |
| [[EPIC-005]]/07 | #85 | feat(inbound): record inspection with unit barcodes and photos | 4 | UC-INBOUND-009 | [[EPIC-005]]/06 (#82) |
| [[EPIC-005]]/08 | #87 | feat(inbound): record put away of accepted items | 4 | UC-INBOUND-010 | [[EPIC-005]]/07 (#85) |

## Use cases covered
UC-INBOUND-001, UC-INBOUND-002, UC-INBOUND-003, UC-INBOUND-004, UC-INBOUND-005, UC-INBOUND-006, UC-INBOUND-007, UC-INBOUND-008, UC-INBOUND-009, UC-INBOUND-010, UC-INBOUND-011

## Done when
- All sub-tasks are closed by merged PRs.
