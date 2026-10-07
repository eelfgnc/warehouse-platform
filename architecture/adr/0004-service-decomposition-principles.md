# ADR 0004: Service decomposition principles

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

Phase 2 (`service-designer`) defines the concrete services. This ADR only gives the **rules** for cutting services so that the result is consistent and runnable on one laptop. The business domains (e.g. identity, product catalog, inbound, warehouse operations and locations, inventory, fulfillment, notifications, billing, returns) are inputs, not a fixed service list.

## Options

### Option 1: By business capability / bounded context
- **Pros:** Services change for business reasons independently; each owns a coherent data set; aligns with domain-driven design and the event model.
- **Cons:** Requires thinking about boundaries up front; some data is needed by several services (solved with events and read models).

### Option 2: By entity (one CRUD service per table/entity)
- **Pros:** Easy to start.
- **Cons:** Chatty synchronous calls, distributed transactions for every workflow, "distributed monolith".

### Option 3: By workflow step (receiving service, picking service, ...)
- **Pros:** Mirrors physical processes.
- **Cons:** Steps share the same data (tasks, stock), causing shared databases or heavy coupling.

## Decision

**Option 1**, with these principles:
1. A service owns a business capability **and** its data; every piece of data has exactly one owning service (ADR-0007).
2. Services collaborate through published APIs and events only (ADR-0005); no shared tables, no shared domain code (ADR-0003).
3. Copies of another service's data are explicit, read-only **read models** fed by events.
4. A single user request should need at most **one** synchronous call to another service; no cyclic synchronous dependencies.
5. **Prefer fewer, coarser services** when in doubt: a capability gets its own service only if it has its own data, lifecycle and reason to change. Splitting later is acceptable; merging later is costly.
6. Cross-cutting needs (authentication, audit, file storage) follow their ADRs (0008, 0015, 0011), not ad-hoc per-service solutions.
7. Resource budget: at most about **8 backend services** in v1 (plus gateway), so that the full system fits into the 8 GB Docker Desktop allowance of the 16 GB development laptop (ADR-0014). Domains that do not fit (e.g. billing, returns) are deferred or merged.

## Consequences

- **Positive:** Loosely coupled services, clear ownership, manageable footprint.
- **Negative / accepted risks:** Eventual consistency between services must be designed explicitly in phase 2.
- **Revisit when:** A service grows to cover several unrelated capabilities, or two services always change together.

## Open questions

- None. (Product owner confirmed the ceiling of about 8 backend services for a 16 GB laptop with 8 GB for Docker.)
