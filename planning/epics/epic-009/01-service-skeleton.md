GitHub issue: #62

# feat(activity): activity-service technical skeleton and compose profile

> Epic: [[EPIC-009]] · Proposed sprint: 2 · Phase: MVP · Parallel group: I · Area: `backend:activity-service`

## Goal
Create `services/activity-service/` as a copy of the catalog-service reference implementation so that feature issues of this epic only add business code.

## Related documents
- `architecture/services/activity-service.md`
- `architecture/database/activity-service.md`
- `architecture/adr/0015-audit-logging.md`
- `services/catalog-service/README.md`
- `architecture/adr/0003-repository-layout-build-and-versions.md`
- `architecture/adr/0018-data-and-persistence-conventions.md`
- `architecture/adr/0014-local-development-environment.md`
- `architecture/services/events.md` (event contracts)
- `architecture/api-conventions.md`
- `architecture/use-cases/phase-4-decisions.md` (binding; wins over older documents)

## Scope
- Copy the technical code of `services/catalog-service` (package `com.wfp.catalog.common` and test support) to `com.wfp.activity`, rename every catalog-specific value (`catalog_app`, `system:catalog-service`, client id, database `activity_db`, roles `activity_owner` / `activity_app`).
- Port 8088; Flyway `V1__technical_tables.sql` with the ADR-0018 technical tables this service needs (see its DB document); no business tables.
- Security, problem details, correlation/logging, outbox, inbox, idempotency, audit publisher, retention job, OpenAPI drift test, JaCoCo gate - unchanged patterns from `services/catalog-service/README.md`.
- `Dockerfile`; Compose profile `activity` (and membership in `apps`) in `infra/docker-compose.yml` exactly like the catalog profile from #30 (mem_limit 384m, internal Kafka listener, issuer `http://localhost:8180/realms/warehouse` with in-container JWK URI); gateway route URL env for the service in the `apps` profile.
- `services/activity-service/README.md` (run, test, compose) and `.env.example` entries (placeholders only).

## Out of scope
- Any business endpoint, table, event or consumer (later issues of this epic).

## Acceptance criteria
- [ ] `./mvnw verify` passes in `services/activity-service` (coverage >= 75 %); CI discovers the project automatically and is green.
- [ ] Unauthenticated request -> `401` problem details; wrong role -> `403` problem details (test endpoint).
- [ ] Outbox relay and idempotent consumer tests copied from catalog pass against this service's database.
- [ ] `docker compose -f infra/docker-compose.yml --profile activity up -d --wait` starts the service healthy; `down -v` leaves nothing behind.
- [ ] No catalog identifiers remain (grep for `catalog` in the new project is empty apart from documentation references).
- [ ] `./mvnw verify` passes (line coverage >= 75 %); `openapi.json` regenerated and committed (drift test green); CI green.

## Dependencies
- #25 — fix(catalog): reference implementation review follow-ups
- #30 — chore(infra): catalog-service compose profile
- Serialization only (both edit `infra/`; start after it is merged): [[EPIC-005]]/01 (#60) — feat(inbound): inbound-service technical skeleton and compose profile

## Definition of done
- One PR for this issue only, description contains `Closes #<this issue>`; branch `feature/<issue-no>-service-skeleton` (or `chore/...`).
- If a product decision is unclear or tests fail, comment on this issue instead of opening a PR.
