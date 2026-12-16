GitHub issue: #34

# epic: platform, walking skeleton and end-to-end verification

## Goal
Finish the phase 0 walking skeleton (infra, CI, gateway, catalog reference implementation, frontend skeleton) and verify the MVP and v1 journeys end to end across the Compose stack.

## Phase
0 (walking skeleton), checkpoints at the end of phase 1 and phase 2

## Design documents
- `architecture/adr/0013-testing-strategy-and-ci-quality-gates.md`
- `architecture/adr/0014-local-development-environment.md`
- `infra/README.md`
- `architecture/use-cases/phase-4-decisions.md` (binding)

## Sub-tasks
| Sub-task | Issue | Title | Sprint | Use cases | Depends on |
|---|---:|---|---:|---|---|
| [[EPIC-001]]/01 | #47 | chore(infra): fixed IDs for the sample Keycloak users | 1 | — | #30 |
| [[EPIC-001]]/02 | #121 | test(e2e): Playwright smoke test of the MVP journey | 6 | — | [[EPIC-001]]/04 (#160), [[EPIC-011]]/01 (#61), [[EPIC-013]]/01 (#63), [[EPIC-011]]/03 (#53), [[EPIC-011]]/05 (#86), [[EPIC-012]]/01 (#89), [[EPIC-012]]/02 (#90), [[EPIC-012]]/03 (#97), [[EPIC-011]]/08 (#113), [[EPIC-011]]/07 (#111), [[EPIC-012]]/05 (#116), [[EPIC-012]]/06 (#117), [[EPIC-012]]/07 (#118), [[EPIC-006]]/11 (#106), [[EPIC-004]]/04 (#66), [[EPIC-003]]/06 (#71), [[EPIC-003]]/05 (#68) |
| [[EPIC-001]]/03 | #157 | test(e2e): Playwright journeys for quarantine, tasks and notifications | 9 | — | [[EPIC-001]]/02 (#121), [[EPIC-006]]/05 (#92), [[EPIC-011]]/10 (#143), [[EPIC-006]]/13 (#138), [[EPIC-007]]/10 (#137), [[EPIC-006]]/15 (#144), [[EPIC-012]]/10 (#147), [[EPIC-006]]/14 (#141), [[EPIC-004]]/11 (#125), [[EPIC-012]]/08 (#134), [[EPIC-009]]/06 (#130), [[EPIC-009]]/07 (#140), [[EPIC-010]]/02 (#132), [[EPIC-010]]/03 (#133), [[EPIC-008]]/05 (#139) |
| [[EPIC-001]]/04 | #160 | chore(infra): enable Keycloak self-registration for seller applicants | 2 | UC-SELLER-001 | [[EPIC-001]]/01 (#47) |

Existing issues of the walking skeleton belonging to this epic: #10, #11, #12, #13, #14, #25, #26, #29, #30.

## Use cases covered
UC-SELLER-001

## Done when
- All sub-tasks are closed by merged PRs.
