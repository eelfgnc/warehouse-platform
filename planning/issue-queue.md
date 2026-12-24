# Issue Queue

The **single source of truth** for the order of open implementation issues. Maintained by the orchestrator and `planner`; development agents never edit this file.

## Prioritization principles

1. Incorrect behaviour, data security and inventory consistency problems come first.
2. Infrastructure and contract work that unblocks several other issues (scaffolding, gateway, shared library, API contracts) comes before the issues that depend on it.
3. Well-scoped, narrow issues come before those waiting for a product decision.
4. Dependency order within the same flow is preserved (e.g. Receiving → Inspection → Put Away).
5. Epics are not queued as implementation work; their sub-tasks are.

## Queue

**Status:** `ready` · `in-progress` · `in-review` (PR open) · `blocked` (with a note) · `done`  
**Parallel group:** Issues with the same letter, whose dependencies are closed and which touch **different services/folders**, can be handed to different agents at the same time. Groups hold at most three issues and never two issues touching the same folder (a skeleton, a dev seed and a Keycloak client narrowing each touch their service **and** `infra/`).  
**`infra/` serialization:** issues that edit `infra/` (compose file, realm export, `infra/README.md`) never run at the same time, also not across groups. Each such issue depends on the previous `infra/` issue in queue order ("infra/ serialization" in the note). Before handing out an issue that touches `infra/`, the orchestrator checks that no other in-progress issue touches `infra/`.  
**Sprint:** GitHub milestone `Sprint N` of the issue (approved by the product owner on 2026-12-24). Sprints 1-6 = phase 0 finish + phase 1 MVP end-to-end; sprints 7-9 = phase 2 complete v1 (`architecture/services/README.md` §5).  
`blocked` here mostly means "waits for the listed dependencies"; the row becomes `ready` when they close.

| Order | Issue | Sprint | Area | Parallel group | Status | Dependency / note |
| ----: | ----: | ------ | ---- | :------------: | ------ | ----------------- |
| 1 | #10 | — | infra | — | done | chore(infra): local Docker Compose environment — merged |
| 2 | #11 | — | infra | — | done | chore(ci): GitHub Actions quality gates and Dependabot — merged |
| 3 | #12 | — | backend | — | done | feat(catalog): technical skeleton and reference implementation — PR #17 merged |
| 4 | #14 | — | frontend | — | done | feat(frontend): application skeleton — PR #19 merged |
| 5 | #26 | 1 | infra | A | done | fix(ci): main is red — PR #27 merged |
| 6 | #25 | 1 | backend | A | done | fix(catalog): reference implementation review follow-ups — PR #28 merged |
| 7 | #13 | 1 | backend | A | done | feat(gateway): API gateway skeleton — PR #33 merged |
| 8 | #29 | 1 | frontend | B | done | fix(frontend): skeleton review follow-ups — PR #31 merged |
| 9 | #24 | 1 | docs | B | done | docs: phase 4 review follow-ups — PR #32 merged |
| 10 | #30 | 1 | infra | B | done | chore(infra): catalog-service compose profile — PR #165 merged |
| 11 | #7 | 1 | docs | C | done | docs: phase 5 epics, issues and queue — PR #158 merged |
| 12 | #47 | 1 | infra | C | done | [[EPIC-001]]/01 chore(infra): fixed IDs for the sample Keycloak users — PR #169 merged |
| 13 | #48 | 1 | backend:catalog | C | done | [[EPIC-002]]/01 feat(catalog): create, list and view products — PR #166 merged |
| 13a | #167 | 1 | backend:catalog | — | done | fix(catalog): common code gaps before the next service skeleton — PR #170 merged |
| 13b | #172 | 1 | infra | — | done | fix(ci): main is red after the TypeScript 7 and Spring Boot 4.2 updates — PR #173 merged |
| 13c | #159 | 1 | backend:catalog, gateway | — | done | fix(observability): add spanId to JSON logs — PR #182 merged |
| 13d | #168 | 1 | docs | — | done | docs: enum validation rule, maximum page and product barcode index — PR #181 merged |
| 13e | #180 | 1 | backend:catalog | — | done | perf(catalog): index on product.barcode for the product search — PR #183 merged |
| 13f | #186 | 1 | backend:catalog | — | done | flaky audit test in `OutboxIntegrationTest` — PR #187 merged |
| 13g | #191 | 1 | backend:catalog | — | done | retry the start of the Kafka test container — PR #192 merged |
| 14 | #49 | 1 | backend:catalog | D | done | [[EPIC-002]]/02 feat(catalog): update, deactivate and reactivate products — PR #188 merged |
| 15 | #50 | 1 | backend:seller | D | done | [[EPIC-003]]/01 feat(seller): seller-service technical skeleton and compose profile — PR #174 merged |
| 16 | #51 | 1 | frontend | D | done | [[EPIC-010]]/01 feat(frontend): shared DataTable wrapper, list patterns and problem-details handling — PR #164 merged |
| 17 | #52 | 1 | backend:warehouse | E | done | [[EPIC-004]]/01 feat(warehouse): warehouse-service technical skeleton and compose profile — PR #194 merged |
| 17a | #189 | 1 | backend:seller | — | done | outbox send timeout — PR #201 merged |
| 17b | #198 | 1 | backend:warehouse | — | done | default Keycloak roles do not belong in audit entries — PR #202 merged |
| 18 | #53 | 1 | frontend | E | done | [[EPIC-011]]/03 feat(frontend): seller product list, detail and form — PR #190 merged |
| 19 | #54 | 2 | backend:catalog | F | done | [[EPIC-002]]/03 feat(catalog): lock tracking mode on InboundShipmentSubmitted — PR #193 merged |
| 20 | #55 | 2 | backend:seller | F | done | [[EPIC-003]]/02 feat(seller): submit a seller application and view its status — PR #197 merged |
| 21 | #56 | 2 | backend:warehouse | F | done | [[EPIC-004]]/02 feat(warehouse): warehouses and the default inbound warehouse — PR #199 merged |
| 22 | #57 | 2 | backend:catalog | G | done | [[EPIC-002]]/04 feat(catalog): internal product snapshot endpoint for backfill — PR #195 merged |
| 22a | #196 | 2 | backend:catalog | — | ready | fix(catalog): product list has no 200 response in the OpenAPI document |
| 23 | #58 | 2 | backend:seller | G | done | [[EPIC-003]]/03 feat(seller): admin lists, approves and rejects applications — PR #200 merged |
| 24 | #59 | 2 | backend:warehouse | G | done | [[EPIC-004]]/03 feat(warehouse): locations with occupancy check — PR #204 merged |
| 25 | #60 | 2 | backend:inbound | H | done | [[EPIC-005]]/01 feat(inbound): inbound-service technical skeleton and compose profile — PR #205 merged |
| 26 | #63 | 2 | frontend | H | done | [[EPIC-013]]/01 feat(frontend): admin seller application review — PR #203 merged |
| 27 | #62 | 2 | backend:activity | I | done | [[EPIC-009]]/01 feat(activity): activity-service technical skeleton and compose profile — PR #213 merged |
| 27a | #208 | 2 | docs | — | done | docs(architecture): audit entries of users without a role — PR #221 merged |
| 28 | #64 | 2 | backend:activity | J | done | [[EPIC-009]]/02 feat(activity): record audit entries from audit.events — PR #231 merged |
| 28a | #237 | 6 | backend:activity | — | blocked | docs(architecture): audit events must survive a long database outage — needs a decision |
| 29 | #160 | 2 | infra | J | done | [[EPIC-001]]/04 chore(infra): enable Keycloak self-registration for seller applicants — PR #211 merged |
| 29a | #210 | 2 | infra | — | done | chore(infra): the e-mail-as-username setting also overrides staff usernames — PR #223 merged |
| 30 | #61 | 2 | frontend | K | done | [[EPIC-011]]/01 feat(frontend): seller application form and status page — PR #214 merged |
| 31 | #65 | 3 | backend:seller | L | done | [[EPIC-003]]/04 feat(seller): provision approved sellers in Keycloak with retries — PR #206 merged |
| 32 | #69 | 3 | backend:warehouse | L | done | [[EPIC-004]]/05 feat(warehouse): internal warehouse and location snapshots for backfill — PR #209 merged |
| 33 | #67 | 3 | backend:inbound | L | done | [[EPIC-005]]/02 feat(inbound): product, warehouse and location read models with backfill — PR #215 merged |
| 34 | #68 | 3 | backend:seller | M | done | [[EPIC-003]]/05 chore(seller): narrow the seller-provisioning client so it cannot grant ADMIN (ADR-0017 B1) — PR #228 merged |
| 34a | #229 | 4 | infra | — | blocked | chore(infra): protect Admin accounts from the Keycloak provisioning clients — needs a decision; after #84 |
| 35 | #72 | 3 | backend:warehouse | M | in-progress | [[EPIC-004]]/06 feat(warehouse): create, list and view staff members (Keycloak provisioning) |
| 36 | #70 | 3 | backend:inbound | M | done | [[EPIC-005]]/03 feat(inbound): create, edit and view inbound shipment drafts (seller view) — PR #217 merged |
| 37 | #71 | 3 | backend:seller | N | done | [[EPIC-003]]/06 feat(seller): seller list, own profile and admin profile update — PR #207 merged |
| 38 | #73 | 3 | backend:inbound | N | done | [[EPIC-005]]/04 feat(inbound): submit and seller-cancel inbound shipments — PR #218 merged |
| 39 | #75 | 3 | frontend | N | done | [[EPIC-011]]/04 feat(frontend): seller inbound shipment list and detail — PR #225 merged |
| 39a | #227 | 3 | frontend | — | done | fix(frontend): deep links are lost after sign-in — PR #230 merged |
| 39b | #234 | 3 | frontend | — | done | fix(frontend): keep the requested page when the first sign-in attempt fails — PR #238 merged |
| 39c | #233 | 3 | backend | — | in-progress | chore(backend): use Lombok in the remaining services — seller PR #239; one PR per service, warehouse after #72; the gateway stays without Lombok (no gain) |
| 39d | #232 | 3 | backend:catalog | — | done | chore(catalog): introduce Lombok (ADR-0019) in the reference implementation — PR #235 merged |
| 40 | #66 | 3 | backend:warehouse | O | done | [[EPIC-004]]/04 chore(warehouse): dev seed with the default warehouse, locations and sample staff — PR #212 merged |
| 41 | #77 | 3 | frontend | O | done | [[EPIC-013]]/03 feat(frontend): warehouse management — PR #216 merged |
| 42 | #74 | 3 | backend:inventory | P | ready | [[EPIC-006]]/01 feat(inventory): inventory-service technical skeleton and compose profile |
| 43 | #76 | 3 | backend:inventory | Q | blocked | [[EPIC-006]]/02 feat(inventory): product, warehouse and location read models with backfill — waits for [[EPIC-006]]/01 (#74) |
| 44 | #78 | 4 | backend:warehouse | R | blocked | [[EPIC-004]]/07 feat(warehouse): update, membership, deactivation and Keycloak sync of staff — waits for [[EPIC-004]]/06 (#72) |
| 45 | #79 | 4 | backend:inbound | R | ready | [[EPIC-005]]/05 feat(inbound): staff view of inbound shipments and staff cancellation |
| 46 | #80 | 4 | backend:inventory | R | blocked | [[EPIC-006]]/03 feat(inventory): stock items, inventory units and stock on put away — waits for [[EPIC-006]]/02 (#76) |
| 47 | #81 | 4 | backend:warehouse | S | blocked | [[EPIC-004]]/08 feat(warehouse): reset staff password and retry provisioning — waits for [[EPIC-004]]/07 (#78) |
| 48 | #82 | 4 | backend:inbound | S | blocked | [[EPIC-005]]/06 feat(inbound): record receipt of an inbound shipment — waits for [[EPIC-005]]/05 (#79) |
| 49 | #83 | 4 | backend:inventory | S | blocked | [[EPIC-006]]/04 feat(inventory): internal location occupancy endpoint — waits for [[EPIC-006]]/03 (#80) |
| 50 | #84 | 4 | backend:warehouse | T | blocked | [[EPIC-004]]/09 chore(warehouse): narrow the warehouse-provisioning client so it cannot grant ADMIN (ADR-0017 B1) — waits for [[EPIC-004]]/08 (#81), [[EPIC-003]]/05 (#68), [[EPIC-006]]/01 (#74) (infra/ serialization: after [[EPIC-006]]/01 (#74)) |
| 51 | #85 | 4 | backend:inbound | T | blocked | [[EPIC-005]]/07 feat(inbound): record inspection with unit barcodes and photos — waits for [[EPIC-005]]/06 (#82) |
| 51a | #226 | 4 | frontend | — | blocked | feat(frontend): rejection reasons and unit barcodes in the seller inbound detail — waits for #85 |
| 52 | #86 | 4 | frontend | T | in-review | [[EPIC-011]]/05 feat(frontend): create, edit, submit and cancel inbound shipments — PR #236 |
| 53 | #87 | 4 | backend:inbound | U | blocked | [[EPIC-005]]/08 feat(inbound): record put away of accepted items — waits for [[EPIC-005]]/07 (#85) |
| 54 | #88 | 4 | backend:fulfillment | U | blocked | [[EPIC-007]]/01 feat(fulfillment): fulfillment-service technical skeleton and compose profile — waits for #25, #30, [[EPIC-004]]/09 (#84) (infra/ serialization: after [[EPIC-004]]/09 (#84)) |
| 55 | #89 | 4 | frontend | U | blocked | [[EPIC-012]]/01 feat(frontend): warehouse inbound list, detail, receive and cancel — waits for [[EPIC-005]]/06 (#82), [[EPIC-010]]/01 (#51) |
| 56 | #90 | 4 | frontend | V | blocked | [[EPIC-012]]/02 feat(frontend): inspection screen with unit barcodes — waits for [[EPIC-005]]/07 (#85), [[EPIC-012]]/01 (#89) |
| 57 | #91 | 4 | frontend | W | ready | [[EPIC-013]]/04 feat(frontend): location management |
| 58 | #92 | 5 | backend:inventory | X | blocked | [[EPIC-006]]/05 feat(inventory): quarantine lots from inspection rejections and lot views — waits for [[EPIC-006]]/03 (#80) |
| 59 | #93 | 5 | backend:fulfillment | X | blocked | [[EPIC-007]]/02 feat(fulfillment): product read model with backfill — waits for [[EPIC-007]]/01 (#88) |
| 60 | #94 | 5 | frontend | X | ready | [[EPIC-011]]/02 feat(frontend): seller profile view and edit |
| 61 | #95 | 5 | backend:inventory | Y | blocked | [[EPIC-006]]/06 feat(inventory): seller stock summaries and serialized units — waits for [[EPIC-006]]/05 (#92) |
| 62 | #96 | 5 | backend:fulfillment | Y | blocked | [[EPIC-007]]/03 feat(fulfillment): create standard orders and seller order views — waits for [[EPIC-007]]/02 (#93) |
| 63 | #97 | 5 | frontend | Y | blocked | [[EPIC-012]]/03 feat(frontend): put-away screen — waits for [[EPIC-005]]/08 (#87), [[EPIC-012]]/02 (#90) |
| 64 | #98 | 5 | backend:inventory | Z | blocked | [[EPIC-006]]/07 feat(inventory): staff views of stock items and inventory units — waits for [[EPIC-006]]/03 (#80) |
| 65 | #99 | 5 | backend:fulfillment | Z | blocked | [[EPIC-007]]/04 feat(fulfillment): reservation results, on-hold and retry — waits for [[EPIC-007]]/03 (#96) |
| 66 | #100 | 5 | frontend | Z | blocked | [[EPIC-011]]/06 feat(frontend): seller stock overview and serialized units — waits for [[EPIC-006]]/06 (#95), [[EPIC-010]]/01 (#51) |
| 67 | #101 | 5 | backend:inventory | AA | blocked | [[EPIC-006]]/08 feat(inventory): internal availability pre-check — waits for [[EPIC-006]]/03 (#80) |
| 68 | #102 | 5 | backend:fulfillment | AA | blocked | [[EPIC-007]]/05 feat(fulfillment): seller and staff cancellation of standard orders — waits for [[EPIC-007]]/04 (#99) |
| 69 | #103 | 5 | frontend | AA | blocked | [[EPIC-013]]/05 feat(frontend): staff list, detail and creation with one-time password — waits for [[EPIC-004]]/06 (#72), [[EPIC-010]]/01 (#51) |
| 70 | #104 | 5 | backend:inventory | AB | blocked | [[EPIC-006]]/09 feat(inventory): reserve stock with warehouse selection — waits for [[EPIC-006]]/08 (#101) |
| 71 | #105 | 5 | backend:inventory | AC | blocked | [[EPIC-006]]/10 feat(inventory): release reservation on order cancellation — waits for [[EPIC-006]]/09 (#104) |
| 72 | #106 | 5 | backend:inventory | AD | blocked | [[EPIC-006]]/11 feat(inventory): consume stock on picking and track packing/shipping (standard orders) — waits for [[EPIC-006]]/10 (#105) |
| 73 | #107 | 6 | backend:fulfillment | AE | blocked | [[EPIC-007]]/06 feat(fulfillment): staff order views and picking started from tasks — waits for [[EPIC-007]]/04 (#99) |
| 74 | #108 | 6 | backend:attachment | AE | blocked | [[EPIC-008]]/01 feat(attachment): attachment-service technical skeleton and compose profile — waits for #25, #30, [[EPIC-007]]/01 (#88) (infra/ serialization: after [[EPIC-007]]/01 (#88)) |
| 75 | #109 | 6 | backend:activity | AE | ready | [[EPIC-009]]/03 feat(activity): staff audit log query |
| 76 | #110 | 6 | backend:fulfillment | AF | blocked | [[EPIC-007]]/07 feat(fulfillment): confirm picking — waits for [[EPIC-007]]/06 (#107) |
| 77 | #111 | 6 | frontend | AF | blocked | [[EPIC-011]]/07 feat(frontend): seller fulfillment order list, detail, cancel and retry — waits for [[EPIC-007]]/05 (#102), [[EPIC-010]]/01 (#51) |
| 78 | #112 | 6 | backend:fulfillment | AG | blocked | [[EPIC-007]]/08 feat(fulfillment): record packing with photos — waits for [[EPIC-007]]/07 (#110) |
| 79 | #113 | 6 | frontend | AG | blocked | [[EPIC-011]]/08 feat(frontend): create a fulfillment order — waits for [[EPIC-007]]/03 (#96), [[EPIC-011]]/07 (#111) |
| 80 | #114 | 6 | backend:fulfillment | AH | blocked | [[EPIC-007]]/09 feat(fulfillment): ship with carrier and tracking number — waits for [[EPIC-007]]/08 (#112) |
| 81 | #115 | 6 | frontend | AH | blocked | [[EPIC-012]]/04 feat(frontend): warehouse stock items and inventory units — waits for [[EPIC-006]]/07 (#98), [[EPIC-010]]/01 (#51) |
| 82 | #116 | 6 | frontend | AI | blocked | [[EPIC-012]]/05 feat(frontend): warehouse order lists (to pick, to pack, to ship), detail and cancel — waits for [[EPIC-007]]/06 (#107), [[EPIC-007]]/05 (#102), [[EPIC-010]]/01 (#51) |
| 83 | #117 | 6 | frontend | AJ | blocked | [[EPIC-012]]/06 feat(frontend): picking screen — waits for [[EPIC-007]]/07 (#110), [[EPIC-012]]/05 (#116) |
| 84 | #118 | 6 | frontend | AK | blocked | [[EPIC-012]]/07 feat(frontend): packing and shipping screens — waits for [[EPIC-007]]/09 (#114), [[EPIC-012]]/06 (#117) |
| 85 | #119 | 6 | frontend | AL | ready | [[EPIC-013]]/02 feat(frontend): admin seller list, profile edit and retry provisioning |
| 86 | #120 | 6 | frontend | AM | blocked | [[EPIC-013]]/06 feat(frontend): staff edit, membership, deactivation, password reset and retry — waits for [[EPIC-004]]/08 (#81), [[EPIC-013]]/05 (#103) |
| 87 | #121 | 6 | frontend | AN | blocked | [[EPIC-001]]/02 test(e2e): Playwright smoke test of the MVP journey — waits for [[EPIC-001]]/04 (#160), [[EPIC-011]]/01 (#61), [[EPIC-013]]/01 (#63), [[EPIC-011]]/03 (#53), [[EPIC-011]]/05 (#86), [[EPIC-012]]/01 (#89), [[EPIC-012]]/02 (#90), [[EPIC-012]]/03 (#97), [[EPIC-011]]/08 (#113), [[EPIC-011]]/07 (#111), [[EPIC-012]]/05 (#116), [[EPIC-012]]/06 (#117), [[EPIC-012]]/07 (#118), [[EPIC-006]]/11 (#106), [[EPIC-004]]/04 (#66), [[EPIC-003]]/06 (#71), [[EPIC-003]]/05 (#68) |
| 88 | #122 | 7 | backend:warehouse | AO | blocked | [[EPIC-004]]/10 feat(warehouse): task queue, auto-assignment and inbound tasks — waits for [[EPIC-004]]/09 (#84) |
| 89 | #123 | 7 | backend:attachment | AO | blocked | [[EPIC-008]]/02 feat(attachment): upload attachments — waits for [[EPIC-008]]/01 (#108) |
| 90 | #124 | 7 | backend:activity | AO | ready | [[EPIC-009]]/04 feat(activity): seller activity history with allowlist |
| 91 | #125 | 7 | backend:warehouse | AP | blocked | [[EPIC-004]]/11 feat(warehouse): picking, packing and disposal tasks from events — waits for [[EPIC-004]]/10 (#122) |
| 92 | #126 | 7 | backend:attachment | AP | blocked | [[EPIC-008]]/03 feat(attachment): metadata, download and delete — waits for [[EPIC-008]]/02 (#123) |
| 93 | #127 | 7 | backend:activity | AP | ready | [[EPIC-009]]/05 feat(activity): notification store and read API |
| 94 | #128 | 7 | backend:warehouse | AQ | blocked | [[EPIC-004]]/12 feat(warehouse): list, view, start and assign tasks — waits for [[EPIC-004]]/10 (#122) |
| 95 | #129 | 7 | backend:attachment | AQ | blocked | [[EPIC-008]]/04 feat(attachment): internal attachment validation — waits for [[EPIC-008]]/02 (#123) |
| 96 | #130 | 7 | backend:activity | AQ | blocked | [[EPIC-009]]/06 feat(activity): notify sellers, applicants and admins about business events — waits for [[EPIC-009]]/05 (#127) |
| 97 | #131 | 7 | backend:warehouse | AR | blocked | [[EPIC-004]]/13 feat(warehouse): staff absences with immediate reassignment — waits for [[EPIC-004]]/12 (#128) |
| 98 | #132 | 7 | frontend | AR | blocked | [[EPIC-010]]/02 feat(frontend): notification bell and list — waits for [[EPIC-009]]/05 (#127), [[EPIC-010]]/01 (#51) |
| 99 | #133 | 7 | frontend | AS | blocked | [[EPIC-010]]/03 feat(frontend): attachment upload and viewer, wired into inspection, packing and seller views — waits for [[EPIC-008]]/03 (#126), [[EPIC-012]]/02 (#90), [[EPIC-012]]/07 (#118) |
| 100 | #134 | 7 | frontend | AT | blocked | [[EPIC-012]]/08 feat(frontend): task list, detail, start and assign — waits for [[EPIC-004]]/12 (#128), [[EPIC-010]]/01 (#51) |
| 101 | #135 | 8 | backend:warehouse | AU | blocked | [[EPIC-004]]/14 feat(warehouse): start-of-day job and reassignment on staff changes — waits for [[EPIC-004]]/13 (#131) |
| 102 | #136 | 8 | backend:inventory | AU | blocked | [[EPIC-006]]/12 feat(inventory): low-stock thresholds and detection — waits for [[EPIC-006]]/11 (#106) |
| 103 | #137 | 8 | backend:fulfillment | AU | blocked | [[EPIC-007]]/10 feat(fulfillment): create return-to-seller orders from quarantine decisions — waits for [[EPIC-007]]/09 (#114) |
| 104 | #138 | 8 | backend:inventory | AV | blocked | [[EPIC-006]]/13 feat(inventory): seller decides quarantine disposition — waits for [[EPIC-006]]/05 (#92) |
| 105 | #139 | 8 | backend:attachment | AV | blocked | [[EPIC-008]]/05 feat(attachment): link attachments from events and clean up orphans — waits for [[EPIC-008]]/03 (#126) |
| 106 | #140 | 8 | backend:activity | AV | blocked | [[EPIC-009]]/07 feat(activity): notify staff about task assignments and unassigned tasks — waits for [[EPIC-009]]/06 (#130) |
| 107 | #141 | 8 | backend:inventory | AW | blocked | [[EPIC-006]]/14 feat(inventory): record quarantine disposal — waits for [[EPIC-006]]/13 (#138) |
| 108 | #142 | 8 | backend:activity | AW | blocked | [[EPIC-009]]/08 feat(activity): 14-day quarantine reminder and retention purge — waits for [[EPIC-009]]/06 (#130) |
| 109 | #143 | 8 | frontend | AW | blocked | [[EPIC-011]]/10 feat(frontend): seller quarantine lots and decision — waits for [[EPIC-006]]/13 (#138), [[EPIC-010]]/03 (#133) |
| 110 | #144 | 8 | backend:inventory | AX | blocked | [[EPIC-006]]/15 feat(inventory): pick, pack and ship handling for return-to-seller orders — waits for [[EPIC-006]]/13 (#138), [[EPIC-006]]/11 (#106) |
| 111 | #145 | 8 | frontend | AX | blocked | [[EPIC-011]]/11 feat(frontend): seller activity history panel — waits for [[EPIC-009]]/04 (#124), [[EPIC-011]]/07 (#111) |
| 112 | #146 | 8 | frontend | AY | blocked | [[EPIC-012]]/09 feat(frontend): staff absences — waits for [[EPIC-004]]/13 (#131), [[EPIC-010]]/01 (#51) |
| 113 | #147 | 8 | frontend | AZ | blocked | [[EPIC-012]]/10 feat(frontend): warehouse quarantine lots and disposal — waits for [[EPIC-006]]/14 (#141), [[EPIC-010]]/01 (#51) |
| 114 | #148 | 9 | backend:inventory | BA | blocked | [[EPIC-006]]/16 feat(inventory): stock adjustments (count correction, lost, found) and correction history — waits for [[EPIC-006]]/12 (#136) |
| 115 | #149 | 9 | backend:fulfillment | BA | blocked | [[EPIC-007]]/11 feat(fulfillment): correct carrier and tracking number of a shipped order — waits for [[EPIC-007]]/09 (#114) |
| 116 | #150 | 9 | frontend | BA | blocked | [[EPIC-012]]/14 feat(frontend): audit log screen — waits for [[EPIC-009]]/03 (#109), [[EPIC-010]]/01 (#51) |
| 117 | #151 | 9 | backend:inventory | BB | blocked | [[EPIC-006]]/17 feat(inventory): DAMAGED adjustment into quarantine — waits for [[EPIC-006]]/16 (#148) |
| 118 | #152 | 9 | frontend | BB | blocked | [[EPIC-011]]/09 feat(frontend): low-stock thresholds and correction history — waits for [[EPIC-006]]/16 (#148), [[EPIC-011]]/06 (#100) |
| 119 | #153 | 9 | backend:inventory | BC | blocked | [[EPIC-006]]/18 feat(inventory): move stock between locations — waits for [[EPIC-006]]/16 (#148) |
| 120 | #154 | 9 | frontend | BC | blocked | [[EPIC-012]]/11 feat(frontend): stock adjustments incl. damaged stock — waits for [[EPIC-006]]/17 (#151), [[EPIC-010]]/03 (#133) |
| 121 | #155 | 9 | frontend | BD | blocked | [[EPIC-012]]/12 feat(frontend): move stock between locations — waits for [[EPIC-006]]/18 (#153), [[EPIC-012]]/04 (#115) |
| 122 | #156 | 9 | frontend | BE | blocked | [[EPIC-012]]/13 feat(frontend): correct tracking number of a shipped order — waits for [[EPIC-007]]/11 (#149), [[EPIC-012]]/05 (#116) |
| 123 | #157 | 9 | frontend | BF | blocked | [[EPIC-001]]/03 test(e2e): Playwright journeys for quarantine, tasks and notifications — waits for [[EPIC-001]]/02 (#121), [[EPIC-006]]/05 (#92), [[EPIC-011]]/10 (#143), [[EPIC-006]]/13 (#138), [[EPIC-007]]/10 (#137), [[EPIC-006]]/15 (#144), [[EPIC-012]]/10 (#147), [[EPIC-006]]/14 (#141), [[EPIC-004]]/11 (#125), [[EPIC-012]]/08 (#134), [[EPIC-009]]/06 (#130), [[EPIC-009]]/07 (#140), [[EPIC-010]]/02 (#132), [[EPIC-010]]/03 (#133), [[EPIC-008]]/05 (#139) |

### Proposed sprints

| Sprint | Goal | Issues | Parallel groups |
|---|---|---:|---|
| 1 | Finish the walking skeleton (CI, gateway, catalog follow-ups, compose) and start the MVP: products, shared table, seller and warehouse skeletons | 14 | A–E |
| 2 | Seller applications, warehouses and locations, catalog lock/backfill, inbound and activity skeletons, audit recording | 12 | F–K |
| 3 | Seller provisioning and B1 narrowing, staff creation, warehouse seed/backfill, inbound drafts and submit, inventory skeleton and read models | 13 | L–Q |
| 4 | Staff lifecycle and B1 narrowing, inbound receive/inspect/put away, stock model, occupancy, fulfillment skeleton | 14 | R–W |
| 5 | Quarantine lots, stock views, pre-check, reservation, release, consumption; fulfillment create/reserve/cancel | 15 | X–AD |
| 6 | Picking, packing, shipping, ops screens, audit query, MVP end-to-end test (end of phase 1); attachment skeleton | 15 | AE–AN |
| 7 | Attachments, task queue, notifications, seller history (phase 2) | 13 | AO–AT |
| 8 | Start-of-day job, low stock, quarantine decision/disposal/return, return-to-seller orders, reminders | 13 | AU–AZ |
| 9 | Adjustments, damaged stock, stock moves, tracking correction, remaining screens, v1 end-to-end test | 10 | BA–BF |

## Automation protocol

On every development round the orchestrator:

1. Verifies on GitHub that the issues are still open and their dependencies are closed.
2. Picks the `ready` row with the lowest order number. It may also pick other `ready` rows from the same parallel group (provided they touch a different service/folder); `blocked` rows are skipped.
3. Hands each issue to the matching development agent (`backend-dev` / `frontend-dev`) in its own worktree and sets the row to `in-progress`.
4. The agent runs the tests; if they fail or a product decision is unclear, no PR is opened, the row becomes `blocked` and the blocker is noted.
5. On success the agent opens a draft PR; the row becomes `in-review`. `reviewer` and `qa` review the PR.
6. **Review loop:** if the review or QA has blocking (🔴) or not-met (❌) findings, the orchestrator starts the same development agent in review-response mode with the PR number and fix round `n` (starting at 1), then runs `reviewer` (and `qa` if code changed) again. After round 3, if blocking findings remain, the row becomes `blocked` and the open points are escalated to the product owner.
7. When the product owner merges the PR, the row becomes `done` with the PR number in the note; issues it unblocks become `ready`.
8. If an issue is already satisfied, the evidence is posted as an issue comment and no unnecessary code change is made.
