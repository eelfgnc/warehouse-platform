# ADR 0007: Data ownership and persistence: database per service on PostgreSQL with Flyway

- **Status:** Accepted (partially superseded by ADR-0018: database roles)
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

Microservices are only independent if each owns its data (the business design states "every microservice owns its own database"). Locally, one container per database would cost too much memory. A migration tool is needed so that schema changes are versioned and reproducible in tests and CI.

## Options

Physical layout locally:
### Option 1: One PostgreSQL instance, one database + one login role per service (chosen)
- **Pros:** Logical isolation equivalent to separate servers (a role can only connect to its own database; cross-database joins are impossible in PostgreSQL); one container (~100–250 MB).
- **Cons:** Shared instance is a single point of failure locally; noisy neighbours (irrelevant at this scale).

### Option 2: One PostgreSQL container per service
- **Pros:** Strongest isolation; mirrors production.
- **Cons:** ~8 extra containers and memory for no learning gain.

### Option 3: One database, one schema per service
- **Pros:** Lightest.
- **Cons:** Cross-schema joins and foreign keys are possible, which invites violations of ownership.

Migration tool:
- **Flyway (chosen):** plain versioned SQL files, minimal concepts, first-class Spring Boot support, Testcontainers-friendly.
- **Liquibase:** database-agnostic changelogs (XML/YAML/SQL), rollbacks, diffing; more concepts and verbosity than needed for a PostgreSQL-only system.

## Decision

- **PostgreSQL 18** (official image), one instance locally; each service gets its **own database and role** (e.g. `inventory` / `inventory_app`), created by an init script in `infra/`. Services never receive credentials for another service's database.
- **No cross-service joins, foreign keys or shared tables.** Other services' entities are referenced **by ID only**. Needed foreign data is obtained from a read model fed by events or, if it must be fresh, a REST call (ADR-0005).
- **No distributed transactions** (no XA/2PC); cross-service consistency is achieved with events and compensating actions.
- **Flyway** with SQL migrations in `src/main/resources/db/migration` (`V<n>__<description>.sql`); applied migrations are never edited; Hibernate runs with `ddl-auto=validate`.
- Persistence via Spring Data JPA (Hibernate, version managed by Spring Boot).
- Identifiers: UUIDs (time-ordered UUIDv7 recommended) for all externally visible IDs, so IDs are not guessable across sellers.
- Every seller-owned table carries a `seller_id` column used for tenant filtering (ADR-0008). Timestamps are stored as `timestamptz` in UTC.
- Redis (mentioned in the business design) is **not** introduced in v1; add it by ADR when a concrete caching or locking need appears.
- Table/column design is done by `db-designer` in phase 3.

## Consequences

- **Positive:** Clear ownership; schema history in git; low memory footprint; tests use the same database engine (Testcontainers).
- **Negative / accepted risks:** Data duplication in read models; reporting across services requires dedicated read models instead of SQL joins.
- **Revisit when:** Moving to a real deployment (separate instances per service), or tenant filtering bugs appear (consider PostgreSQL row-level security).

## Open questions

- None.
