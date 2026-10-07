# ADR 0002: Microservice architecture in a monorepo with a fixed baseline stack

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

The product owner's goal is to learn how a real microservice system is built, designed and operated by a team of AI agents. These choices were made by the product owner before phase 1 and are recorded here so that later ADRs can refer to them. Version choices and repository layout details are deliberately **not** part of this ADR (see ADR-0003).

## Options

### Option 1: Microservices in one monorepo (chosen)
- **Pros:** Real service boundaries, independent deployability and database-per-service can be practised; one repository keeps docs, issues, CI and cross-service changes together; easy for agents to navigate.
- **Cons:** Higher operational complexity and local resource usage than a monolith; distributed-system problems (consistency, failures) must be handled.

### Option 2: Modular monolith
- **Pros:** Much simpler and cheaper to run; boundaries can still be enforced (e.g. Spring Modulith).
- **Cons:** Does not meet the learning goal (no network boundaries, no independent deployment, no messaging between processes).

### Option 3: Microservices in one repository per service (polyrepo)
- **Pros:** Strict isolation.
- **Cons:** Many repositories, issues and CI configurations to manage; harder for agents and for cross-cutting changes.

## Decision

The system is built as **microservices in a single monorepo**, with this fixed baseline:

| Topic | Decision |
|---|---|
| Backend | Java 25, Spring Boot, Maven; each service has its own Maven wrapper (`mvnw`) |
| Frontend | React + TypeScript, Node version pinned in `.nvmrc` |
| Local infrastructure | Docker Compose |
| CI | GitHub Actions |
| Language | Everything in English (docs, code, issues, UI text) |

## Consequences

- **Positive:** Matches the learning goal; all later ADRs build on a stable base.
- **Negative / accepted risks:** Many JVMs on one laptop (addressed in ADR-0014); more moving parts than a monolith.
- **Revisit when:** The local resource cost makes development impractical even after the measures in ADR-0014.

## Open questions

- None.
