GitHub issue: #88

# feat(fulfillment): fulfillment-service technical skeleton and compose profile

> Epic: [[EPIC-007]] · Proposed sprint: 4 · Phase: MVP · Parallel group: U · Area: `backend:fulfillment-service`

## Goal
Create `services/fulfillment-service/` as a copy of the catalog-service reference implementation so that feature issues of this epic only add business code.

## Related documents
- `architecture/services/fulfillment-service.md`
- `architecture/database/fulfillment-service.md`
- `services/catalog-service/README.md`
- `architecture/adr/0003-repository-layout-build-and-versions.md`
- `architecture/adr/0018-data-and-persistence-conventions.md`
- `architecture/adr/0014-local-development-environment.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Copy the technical code of `services/catalog-service` (package `com.wfp.catalog.common` and test support) to `com.wfp.fulfillment`, rename every catalog-specific value (`catalog_app`, `system:catalog-service`, client id, database `fulfillment_db`, roles `fulfillment_owner` / `fulfillment_app`).
- Port 8086; Flyway `V1__technical_tables.sql` with the ADR-0018 technical tables this service needs (see its DB document); no business tables.
- Security, problem details, correlation/logging, outbox, inbox, idempotency, audit publisher, retention job, OpenAPI drift test, JaCoCo gate - unchanged patterns from `services/catalog-service/README.md`.
- `Dockerfile`; Compose profile `fulfillment` (and membership in `apps`) in `infra/docker-compose.yml` exactly like the catalog profile from #30 (mem_limit 384m, internal Kafka listener, issuer `http://localhost:8180/realms/warehouse` with in-container JWK URI); gateway route URL env for the service in the `apps` profile.
- `services/fulfillment-service/README.md` (run, test, compose) and `.env.example` entries (placeholders only).

## Out of scope
- Any business endpoint, table, event or consumer (later issues of this epic).

## Acceptance criteria
- [ ] `./mvnw verify` passes in `services/fulfillment-service` (coverage >= 75 %); CI discovers the project automatically and is green.
- [ ] Unauthenticated request -> `401` problem details; wrong role -> `403` problem details (test endpoint).
- [ ] Outbox relay and idempotent consumer tests copied from catalog pass against this service's database.
- [ ] `docker compose -f infra/docker-compose.yml --profile fulfillment up -d --wait` starts the service healthy; `down -v` leaves nothing behind.
- [ ] No catalog identifiers remain (grep for `catalog` in the new project is empty apart from documentation references).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- #25 — fix(catalog): reference implementation review follow-ups
- #30 — chore(infra): catalog-service compose profile
- Serialization only (both edit `infra/`; start after it is merged): [[EPIC-004]]/09 (#84) — chore(warehouse): narrow the warehouse-provisioning client so it cannot grant ADMIN (ADR-0017 B1)

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-service-skeleton` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
