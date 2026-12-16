GitHub issue: #66

# chore(warehouse): dev seed with the default warehouse, locations and sample staff

> Epic: [[EPIC-004]] · Proposed sprint: 3 · Phase: MVP · Parallel group: O · Area: `backend:warehouse-service`

## Goal
Make a fresh local stack usable: the default dev warehouse with fixed ID, a set of locations and memberships for the sample manager and worker.

## Related documents
- `architecture/services/warehouse-service.md`
- `architecture/database/warehouse-service.md`
- `architecture/adr/0017-warehouse-scoped-staff-and-staff-management.md`
- `infra/README.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `services/catalog-service/README.md` (patterns to follow)
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Spring profile `dev` only, idempotent `ApplicationRunner` that uses the domain services (so outbox events reach the read models of inbound and inventory):
- warehouse `00000000-0000-7000-8000-000000000101` (code `WH1`, default-for-inbound, a sample address, time zone `Europe/Berlin`);
- locations `RCV-01` (RECEIVING), `A-01-01`..`A-01-05` (STORAGE), `Q-01` (QUARANTINE), `PCK-01` (PACKING), `SHP-01` (SHIPPING);
- staff members with fixed record IDs `00000000-0000-7000-8000-000000000301` (sample manager, Keycloak user `...0203`, `WAREHOUSE_MANAGER`) and `...0302` (sample worker, Keycloak user `...0204`, `WAREHOUSE_WORKER`) inserted as `ACTIVE`, Keycloak-linked, sync `SYNCED`, member of `WH1` - without calling Keycloak. These IDs equal the `staff_record_id` marker set on the two users by [[EPIC-001]]/01 (#47), so link, retry and sync logic treat them like any provisioned member.
- Compose profile `warehouse` runs with `dev`; README documents the seed.

## Out of scope
- Seeding in other services.

## Decisions for this issue
Open points of the use cases decided here (phase-4 decision TL-28); do not decide differently without asking the orchestrator.

- Warehouse code `WH1`, time zone `Europe/Berlin` and the location codes are dev-only sample values.

## Acceptance criteria
- [ ] Starting twice creates the data once; outside profile `dev` nothing is seeded.
- [ ] With the stack up, the sample manager lists `WH1` and its locations through the gateway.
- [ ] `WarehouseCreated`/`LocationCreated` events for the seed are published (consumer read models can use them).
- [ ] A retry-provisioning (repair push) on a seeded member succeeds because its record ID matches the marker.
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- [[EPIC-004]]/03 (#59) — feat(warehouse): locations with occupancy check
- [[EPIC-001]]/01 (#47) — chore(infra): fixed IDs for the sample Keycloak users
- Serialization only (both edit `infra/`; start after it is merged): [[EPIC-003]]/06 (#71) — feat(seller): seller list, own profile and admin profile update

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-dev-seed` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
