GitHub issue: #36

# epic: seller-service onboarding and seller profiles

## Goal
Self-registered users apply as sellers, Admins approve or reject, approved sellers are provisioned in Keycloak with least privilege, and sellers maintain their profile.

## Phase
1

## Design documents
- `architecture/services/seller-service.md`
- `architecture/database/seller-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-003]]/01 | #50 | feat(seller): seller-service technical skeleton and compose profile | 1 | — | #25, #30 |
| [[EPIC-003]]/02 | #55 | feat(seller): submit a seller application and view its status | 2 | UC-SELLER-001, UC-SELLER-002 | [[EPIC-003]]/01 (#50) |
| [[EPIC-003]]/03 | #58 | feat(seller): admin lists, approves and rejects applications | 2 | UC-SELLER-003, UC-SELLER-004, UC-SELLER-005 | [[EPIC-003]]/02 (#55) |
| [[EPIC-003]]/04 | #65 | feat(seller): provision approved sellers in Keycloak with retries | 3 | UC-SELLER-006 | [[EPIC-003]]/03 (#58) |
| [[EPIC-003]]/05 | #68 | chore(seller): narrow the seller-provisioning client so it cannot grant ADMIN (ADR-0017 B1) | 3 | UC-SELLER-006 | [[EPIC-003]]/04 (#65), [[EPIC-001]]/04 (#160) |
| [[EPIC-003]]/06 | #71 | feat(seller): seller list, own profile and admin profile update | 3 | UC-SELLER-007, UC-SELLER-008, UC-SELLER-009 | [[EPIC-003]]/03 (#58), [[EPIC-001]]/01 (#47) |

## Use cases covered
UC-SELLER-001, UC-SELLER-002, UC-SELLER-003, UC-SELLER-004, UC-SELLER-005, UC-SELLER-006, UC-SELLER-007, UC-SELLER-008, UC-SELLER-009

## Done when
- All sub-tasks are closed by merged PRs.
