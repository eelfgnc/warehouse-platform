# ADR 0015: Audit logging via audit events through the transactional outbox

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

A core business rule: **every critical action is written to the audit log** (e.g. inspection accepted/rejected, stock adjusted, fulfillment order cancelled, seller approved). Critical actions happen in many services. An audit entry must never be lost when the action succeeds, and must not exist when the action is rolled back. Audit data is business data (who did what, when, to which resource), unlike technical logs (ADR-0012).

## Options

### Option 1: Each service keeps its own audit table
- **Pros:** Simple; written in the same transaction as the action.
- **Cons:** No platform-wide audit view; every service must also provide audit query APIs; inconsistent formats.

### Option 2: Services emit audit events via their outbox; one owner stores them centrally (chosen)
- **Pros:** Guaranteed consistency with the action (same transaction, ADR-0006); one append-only store and query API; one format.
- **Cons:** Audit view is eventually consistent (seconds); needs an owning capability.

### Option 3: Derive audit from technical logs
- **Pros:** No extra code.
- **Cons:** Logs are not guaranteed, not structured for business queries, and may be sampled or rotated.

## Decision

**Option 2.**
- When a service performs a critical action it writes an audit event into its **outbox in the same transaction**; the relay publishes it to the topic `audit.events`.
- Audit event `type`: `audit.AuditRecorded.v1` (CloudEvents envelope, ADR-0006) with payload: `actorId`, `actorRoles`, `sellerId` (if seller-owned data), `action` (e.g. `INSPECTION_COMPLETED`), `resourceType`, `resourceId`, `occurredAt`, `traceId`, and a small `details` object (relevant changed values, no secrets, no unnecessary personal data).
- One owner (decided in phase 2) consumes `audit.events` and stores entries **append-only** (no update/delete API). Entries are **kept indefinitely** (no retention-based deletion in v1). Admins and managers can query all entries; **sellers can query the audit entries of their own data** (entries with their `sellerId`), with the same tenancy rules as other seller data (ADR-0008).
- Which actions are "critical" is listed per service in phase 2 and per use case in phase 4.

## Consequences

- **Positive:** Reliable, uniform, queryable audit trail across services, reusing the outbox mechanism.
- **Negative / accepted risks:** Small delay before entries are visible; one more consumer.
- **Revisit when:** Legal retention or tamper-evidence requirements appear (e.g. hash chaining, WORM storage).

## Open questions

- None. (Product owner decided: kept indefinitely; sellers see entries of their own data.)
- Phase 2: which fields of an entry are shown to sellers (e.g. whether staff actor IDs are visible or shown only as a role).
