# ADR 0013: Testing strategy and CI quality gates

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

Code is written by AI agents in parallel and merged by the product owner, so automated checks are the main safety net. Services are deployed independently and communicate via REST and events, so contracts between them can break without any single service's tests failing. CI runs on GitHub Actions (ubuntu runners have Docker, so Testcontainers works).

## Options

Integration testing:
- **Testcontainers with real PostgreSQL/Kafka (chosen):** same engines as runtime; Spring Boot `@ServiceConnection` wiring; Testcontainers 2.x is managed by Spring Boot 4 (note the `testcontainers-` artifact prefix).
- **In-memory substitutes (H2, embedded Kafka):** faster, but behave differently from production (SQL dialect, transactions).

Contract testing:
### Option 1: Committed contracts + verification in each side's build (chosen)
OpenAPI documents and event schemas are committed; producers verify they match, consumers test against recorded examples.
- **Pros:** No extra infrastructure; contracts are reviewable diffs in PRs.
- **Cons:** Does not prove a consumer's actual usage is compatible as rigorously as consumer-driven contracts.

### Option 2: Consumer-driven contracts (Pact, with a broker)
- **Pros:** Precise compatibility checks per consumer.
- **Cons:** Extra broker container and workflow; steep for a first microservice project.

### Option 3: Spring Cloud Contract
- **Pros:** Spring-native; generates stubs.
- **Cons:** Producer-centric DSL; adds coupling through shared stub artifacts (conflicts with ADR-0003).

## Decision

Test levels per service:
1. **Unit tests** (JUnit Jupiter, AssertJ, Mockito) for domain rules and state transitions; no Spring context.
2. **Slice/integration tests** with Spring Boot test support and **Testcontainers** (PostgreSQL, Kafka, and MinIO where needed, using the same pinned image as ADR-0011, set explicitly because Testcontainers' default `minio/minio` image no longer exists on Docker Hub) for repositories, Flyway migrations, REST controllers (incl. security and tenancy: a seller cannot access another seller's data), outbox relay and consumers (incl. duplicate delivery).
3. **Contract checks:**
   - an integration test writes the service's OpenAPI document and fails if it differs from the committed `openapi.json` (any API change is visible in the PR);
   - producers validate published events against the documented payloads; consumers test their handlers with example events from `architecture/services/events.md`.
4. **End-to-end smoke tests** across the Compose stack are deferred until several services exist (then Playwright for key journeys).

Every use-case acceptance criterion is covered by at least one test.

**CI quality gates** (required status checks; a PR cannot be merged unless all pass):
- Path-filtered jobs: only changed services/frontend are built; changes under `infra/` or workflows build everything.
- Backend: `./mvnw -B verify` per changed service on JDK 25 (Temurin) — compile, unit + integration tests, OpenAPI drift check, Spring Boot version drift check (ADR-0003).
- Frontend: `npm ci`, lint, type check, unit tests, production build, generated-client drift check, with Node from `.nvmrc`.
- Docker image build for changed services (no push in v1).
- Dependency updates via Dependabot (weekly, grouped).
- **Coverage gate: line coverage ≥ 75%**, blocking merges:
  - Backend: JaCoCo `check` goal bound to `verify` in every service, so `./mvnw verify` fails locally and in CI below 75% (bundle-level line coverage of the service).
  - Frontend: Vitest coverage (`coverage.thresholds.lines: 75`), enforced by the CI test step.
  - Exclusions, so the gate measures real logic: generated code (OpenAPI-generated TypeScript types/clients, any generated Java sources), the Spring Boot application main class, configuration classes (`@Configuration` / `*Config`, `*Properties`), DTO/record-only classes without logic (e.g. `*.dto.*`, request/response records, event payload records), Flyway migrations (SQL, not measured anyway), and in the frontend the app entry point (`main.tsx`), type-only files and test utilities. Exclusion patterns are defined once in the reference service (ADR-0003) and copied; adding further exclusions requires reviewer approval in the PR.

## Consequences

- **Positive:** Realistic tests; contract changes are explicit; CI time stays proportional to the change.
- **Negative / accepted risks:** Testcontainers makes local `verify` slower and requires Docker Desktop running; contract checks are lighter than Pact. The 75% gate applies from a service's **first PR**: every new service (and the frontend) must reach the threshold immediately, which makes early PRs larger and slower.
- **Revisit when:** Contract breakages slip through (introduce Pact); CI time grows beyond about 15 minutes per PR; or the 75% threshold pushes toward low-value tests (e.g. tests that only exercise getters or framework wiring) — then lower it or switch to coverage of changed lines by a superseding ADR.

## Open questions

- None. (Product owner decided: 75% line coverage gate for backend services and frontend.)
