GitHub issue: #35

# epic: catalog-service products

## Goal
Sellers manage their products (create, list, update, deactivate/reactivate); the tracking mode is locked on the first submitted inbound shipment; other services can backfill product read models.

## Phase
0/1

## Design documents
- `architecture/services/catalog-service.md`
- `architecture/database/catalog-service.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-002]]/01 | #48 | feat(catalog): create, list and view products | 1 | UC-CATALOG-001, UC-CATALOG-002 | #25 |
| [[EPIC-002]]/02 | #49 | feat(catalog): update, deactivate and reactivate products | 1 | UC-CATALOG-003, UC-CATALOG-004 | [[EPIC-002]]/01 (#48) |
| [[EPIC-002]]/03 | #54 | feat(catalog): lock tracking mode on InboundShipmentSubmitted | 2 | UC-CATALOG-005 | [[EPIC-002]]/02 (#49) |
| [[EPIC-002]]/04 | #57 | feat(catalog): internal product snapshot endpoint for backfill | 2 | UC-CATALOG-006 | [[EPIC-002]]/01 (#48) |

## Use cases covered
UC-CATALOG-001, UC-CATALOG-002, UC-CATALOG-003, UC-CATALOG-004, UC-CATALOG-005, UC-CATALOG-006

## Done when
- All sub-tasks are closed by merged PRs.
