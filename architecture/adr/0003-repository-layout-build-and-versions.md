# ADR 0003: Repository layout, build structure and version baseline

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

ADR-0002 fixes microservices in a monorepo with Java 25, Spring Boot and Maven. Still open: how the Maven builds are structured, whether services may share code, and which framework versions to use. Constraints: development agents work on **one service per issue** in parallel worktrees and run `./mvnw verify` inside the service folder; CI should build only what changed.

Verified version facts (October 2026):
- Spring Boot **4.1.x** (4.1.1 current) supports Java 17–26, i.e. Java 25 officially; requires Maven 3.6.3+.
- Spring Cloud **2025.1.x "Oakwood"** (2025.1.2 current) is the release train for Spring Boot 4.0.x and 4.1.x.
- Spring Boot 3.5 (last 3.x) reached open-source end of life on 2026-06-30, so it is not an option.

## Options

### Option 1: Independent Maven project per service, no shared libraries
Each `services/<name>-service/` and `gateway/` is a standalone project with its own `mvnw` and `spring-boot-starter-parent` as parent.
- **Pros:** True independence (build, version, deploy); an issue touches one folder; trivial CI path filtering; no build-order problems in worktrees.
- **Cons:** Cross-cutting code (error handling, security config, outbox) is duplicated; versions can drift between services.

### Option 2: Maven multi-module reactor with a shared parent POM
- **Pros:** One place for versions and plugins; one command builds everything.
- **Cons:** Couples all services to one parent release; changes to the parent touch every service; agents working in parallel conflict on the root POM; weakens the "independent service" lesson.

### Option 3: Independent projects plus a shared technical library (`libs/`)
- **Pros:** Removes duplication of technical code.
- **Cons:** Library must be built and installed before services (CI ordering, stale versions in worktrees); tends to grow into a "shared domain" library that couples services.

## Decision

**Option 1.** Layout:

| Path | Contents |
|---|---|
| `services/<name>-service/` | One standalone Spring Boot service (own `pom.xml`, `mvnw`, `Dockerfile`) |
| `gateway/` | Standalone API gateway project (ADR-0009) |
| `frontend/` | The web application (ADR-0010) |
| `infra/` | Docker Compose files, database init scripts, identity-provider realm export (ADR-0014) |
| `.github/workflows/` | CI workflows (ADR-0013) |

Rules:
- Parent: `spring-boot-starter-parent` **4.1.x**; Spring Cloud BOM **2025.1.x** only where Spring Cloud is used; `<java.version>25</java.version>`.
- Maven `groupId` `com.wfp` and base package `com.wfp.<service>` (e.g. `com.wfp.inventory`).
- **No shared code between services in v1.** Each consumer defines its own DTOs for the events and APIs it uses (tolerant reader), based on the contracts in `architecture/services/`.
- The first implemented service is the **reference implementation** for cross-cutting concerns; later services copy its patterns.
- All services use the same Spring Boot minor version; a CI check flags drift. Version upgrades are done in a dedicated PR per service.

## Consequences

- **Positive:** Matches the one-issue/one-service workflow; services are genuinely independent; simple CI.
- **Negative / accepted risks:** Duplicated technical code (a few hundred lines per service) may drift.
- **Revisit when:** The same technical code is copied into three or more services and starts to diverge; then propose a small technical starter library (never domain code) in a superseding ADR. Also revisit on Spring Boot 4.2 (expected November 2026).

## Open questions

- None. (Product owner confirmed: groupId/package `com.wfp`; no shared library in v1, revisit after three services.)
