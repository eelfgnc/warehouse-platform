# ADR 0006: Reliable messaging: transactional outbox, idempotent consumers, CloudEvents JSON envelope

- **Status:** Accepted (outbox/inbox table naming and retention refined by ADR-0018)
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

A service that updates its database and then publishes to Kafka can fail between the two steps ("dual write"): the change is saved but the event is lost, or the event is sent for a change that was rolled back. Kafka delivers **at least once**, so consumers will see duplicates. Events are long-lived contracts between independently deployed services and must evolve safely.

## Options

Publishing:
### Option 1: Hand-written transactional outbox + polling relay (chosen)
- **Pros:** The concept is explicit and easy to learn; only PostgreSQL + Kafka needed; full control.
- **Cons:** Code per service (ADR-0003 forbids shared libraries in v1); polling adds small latency.

### Option 2: Outbox + Change Data Capture (Debezium / Kafka Connect)
- **Pros:** No polling code; low latency; production-grade.
- **Cons:** Extra JVM container (Kafka Connect) and configuration; heavy for a laptop; hides the mechanism.

### Option 3: Spring Modulith event publication registry with Kafka externalization
- **Pros:** Little code; maintained by the Spring team.
- **Cons:** Designed for modular monoliths; less transparent for learning; another framework to understand.

Schema format:
- **JSON + JSON Schema documented in the repo (chosen)** – readable, no extra infrastructure.
- **Avro/Protobuf + Schema Registry** – enforced compatibility, but another container and tooling; overkill now.

## Decision

1. **Outbox:** every service that publishes events writes them to an `outbox` table **in the same database transaction** as the business change. A relay (one scheduled thread per service, e.g. every 500 ms) reads unsent rows in insertion order, publishes them to Kafka (idempotent producer, `acks=all`), and marks them sent. Sent rows are deleted after 7 days.
2. **Inbox / idempotent consumers:** every consumer records the processed `id` of each event in a `processed_event` table **in the same transaction** as its own changes; already-processed events are skipped. Handlers must also be safe to repeat.
3. **Failures:** consumers retry with backoff (Spring Kafka `DefaultErrorHandler`, 3 attempts), then publish to a dead-letter topic `<topic>.dlt`. DLT messages are inspected manually in v1.
4. **Ordering:** guaranteed only per aggregate (Kafka key = aggregate ID). Consumers must tolerate events of different aggregates arriving in any order.
5. **Envelope:** [CloudEvents 1.0](https://cloudevents.io/) structured JSON:

   | Attribute | Example / rule |
   |---|---|
   | `specversion` | `"1.0"` |
   | `id` | UUID, unique per event (used for deduplication) |
   | `source` | producing service, e.g. `"/inventory-service"` |
   | `type` | `<domain>.<EventName>.v<major>`, e.g. `"inventory.InventoryReserved.v1"` |
   | `subject` | aggregate ID |
   | `time` | UTC ISO-8601 instant of the business fact |
   | `datacontenttype` | `"application/json"` |
   | `sellerid` | extension: owning seller ID, if the data is seller-owned (tenancy, ADR-0008) |
   | `traceparent` | extension: W3C trace context (ADR-0012) |
   | `data` | the event payload |

6. **Versioning:** within a major version only **backward-compatible** changes (add optional fields; never rename, remove or change meaning). Consumers ignore unknown fields. A breaking change creates a new `type` with `v2`; the producer publishes v1 and v2 in parallel until all consumers migrated.
7. **Contracts:** each event's payload is documented (and later a JSON Schema file kept) in `architecture/services/events.md`, owned by the producing service.

## Consequences

- **Positive:** No lost or phantom events; duplicates are harmless; contracts evolve safely; the patterns are visible and teachable.
- **Negative / accepted risks:** Two technical tables and relay code per service; up to about a second of extra latency; DLT handling is manual.
- **Revisit when:** Latency or relay code duplication becomes a problem (consider Debezium or a shared starter), or schema drift causes incidents (consider a schema registry).

## Refinement (phase 4)

Rule 3 is refined by phase-4 decision **TL-9** ([`../use-cases/phase-4-decisions.md`](../use-cases/phase-4-decisions.md)): the 3 retries apply to **transient** errors only (database or broker unavailable, lock conflicts, a read-model row not yet replicated). **Non-transient** errors (unparseable payload, missing required field, unknown enum value, a state that should be impossible) go to `<topic>.dlt` without retries and are logged at `ERROR`. Late events whose effect has already happened or been superseded, as documented per use case, are acknowledged and ignored, not dead-lettered.

One exception (#237, product owner, 2026-12-25): the consumer of `audit.events` retries **without limit** while its database is unavailable, so that audit entries are not moved to a dead-letter topic by an outage. See TL-9 and UC-ACTIVITY-001 E2.

## Open questions

- None.
