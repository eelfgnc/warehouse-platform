# ADR 0005: Inter-service communication: REST for queries and commands, Kafka events for business facts

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

Services must cooperate in long-running workflows (inbound shipment → receiving → inspection → put away → stock available; fulfillment order → reservation → picking → packing → shipping). The business design suggests "REST for synchronous queries, events (Kafka) for business events". Constraints: learning project, one laptop, Docker Desktop, eventual consistency is acceptable between services but stock must never be over-reserved.

## Options

Interaction style:
- **A. Synchronous REST only** – simple, but temporal coupling: one service down breaks the workflow; leads to call chains.
- **B. REST + asynchronous events (chosen)** – REST where an immediate answer is needed, events for state changes others react to.
- **C. Messaging only (incl. request/reply)** – maximal decoupling, but awkward for queries from the UI and harder to debug.

Broker:

### Option 1: Apache Kafka (single KRaft broker, `apache/kafka` 4.x image)
- **Pros:** Durable, replayable log — consumers can rebuild read models; per-key ordering; industry standard for event-driven microservices; suggested by the business design; first-class Spring for Apache Kafka support and Testcontainers module; no ZooKeeper since Kafka 4.0.
- **Cons:** Heavier (single broker roughly 300–600 MB RAM); more concepts (partitions, consumer groups, offsets); no built-in per-message retry/delay (handled by Spring Kafka retry and dead-letter topics).

### Option 2: RabbitMQ
- **Pros:** Lighter (around 150 MB); flexible routing; native dead-lettering and per-message acks; simpler mental model.
- **Cons:** Messages are gone once consumed — no replay to rebuild read models; ordering weaker with competing consumers; less aligned with the "event log" concepts the project wants to learn.

### Option 3: Redis Streams / PostgreSQL-based queue
- **Pros:** Re-uses or adds very light infrastructure.
- **Cons:** Niche for this purpose; weaker tooling; teaches less transferable knowledge.

## Decision

**B with Kafka.**
- **REST (HTTP/JSON)** for frontend → gateway → service calls and for the few service-to-service queries that need an immediate answer. Service-to-service clients use Spring `RestClient` with HTTP interface clients (`@HttpExchange`), explicit connect/read timeouts (default 2 s / 5 s) and retries only for idempotent calls (Spring Framework 7 `@Retryable`). At most one synchronous hop per request, no cycles (ADR-0004).
- **Events on Kafka** for business facts (past tense, e.g. `InventoryReserved`), published by the owning service, consumed by any interested service. Events are notifications **with state** (event-carried state transfer) so consumers can maintain read models without calling back.
- Commands are not sent over Kafka in v1; multi-service workflows are **choreographed** through events. If a workflow becomes hard to follow, an orchestrating saga may be proposed in a new ADR.
- Topics: one topic per owning service and aggregate type, named `<domain>.<aggregate>.events` (e.g. `inventory.stock.events`), message key = aggregate ID (preserves per-aggregate order). Locally: replication factor 1, 3 partitions, retention 7 days. Consumer group ID = service name.
- Reliability, envelope format and versioning are defined in ADR-0006.

## Consequences

- **Positive:** Services keep working when a peer is down; workflows are observable as event streams; replay supports read-model rebuilds.
- **Negative / accepted risks:** Eventual consistency in the UI (e.g. stock appears after put away completes); Kafka adds memory (capped in ADR-0014).
- **Revisit when:** Kafka's footprint makes local development impractical (then RabbitMQ via a superseding ADR), or workflows need central orchestration.

## Open questions

- None. (Product owner chose Kafka.)
