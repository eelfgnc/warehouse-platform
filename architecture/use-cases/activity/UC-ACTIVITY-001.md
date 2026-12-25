# Record an audit entry

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-001` |
| Service(s) | `activity-service` (consumer of `audit.events`); producers: all services |
| Actors | System (any service that commits a critical action) |
| Goal | Every critical action committed anywhere in the platform is stored once, immutably and indefinitely, in the central audit log. |

## Preconditions

- The producing service wrote `audit.AuditRecorded.v1` to its outbox in the same transaction as the action (ADR-0015); the relay published it to topic `audit.events` (key = `resourceId`).

## Trigger

Event `audit.AuditRecorded.v1`. Envelope: `id`, `source` (e.g. `/inventory-service`), `type`, `time`, `sellerid`, `traceparent`. Payload: `actorId`, `actorRoles`, `sellerId` (if seller-owned data), `warehouseId` (optional), `action`, `resourceType`, `resourceId`, `occurredAt`, `traceId`, `details`.

## Main flow

1. In one transaction the consumer inserts the event ID into `processed_event` (`ON CONFLICT DO NOTHING`); a duplicate is skipped.
2. It inserts one `audit_entry` row (`ON CONFLICT (event_id) DO NOTHING`):
   - `id` = new UUIDv7; `event_id`, `event_type`, `event_source` from the envelope;
   - `actor_id` (Keycloak `sub` as text, or `system:<service>`), `actor_roles` stored as received (unknown values tolerated);
   - `seller_id`, `warehouse_id` (both optional), `action`, `resource_type`, `resource_id` (stored as text), `occurred_at`, `trace_id`;
   - `details` (object; if larger than 16 KB it is replaced by `{"truncated": true}` and a warning is logged);
   - `recorded_at = now`.
3. Commit. The entry is queryable (UC-ACTIVITY-002, UC-ACTIVITY-003) within seconds of the action.

```mermaid
sequenceDiagram
    participant P as Producing service
    participant K as Kafka (audit.events)
    participant A as activity-service
    P->>P: tx: business change + outbox(AuditRecorded)
    P--)K: AuditRecorded (relay)
    K--)A: AuditRecorded
    A->>A: tx: inbox + INSERT audit_entry ON CONFLICT (event_id) DO NOTHING
```

## Alternative flows

- **A1 — Duplicate event, even after the 30-day inbox purge:** the unique `event_id` prevents a second entry.
- **A2 — System action:** `actorId = "system:<service>"`, `actorRoles = ["SYSTEM"]`; stored as is.
- **A3 — Unknown action or resource type:** stored as is (the allowlist decides seller visibility at read time).
- **A4 — Actor without a platform role:** `actorRoles = []`, e.g. `SELLER_APPLICATION_SUBMITTED` of an applicant (UC-SELLER-001); stored as an empty list.

## Error flows

- **E1 — Required payload field missing** (`actorId`, `actorRoles`, `action`, `resourceType`, `resourceId`, `occurredAt`; an empty `actorRoles` list is not missing, see A4), or `action`/`resourceType` not `UPPER_SNAKE_CASE`, or unparseable payload: non-retryable, straight to the DLT `audit.events.dlt` for manual inspection, logged at `ERROR` (TL-9).
- **E2 — Database unavailable** (connection refused or lost, no connection from the pool, transaction cannot be opened or committed, starting up, shutting down, read-only, disk full, lock conflict, missing table or privilege): retried **without limit** with a back-off that doubles from 1 s to at most 30 s. Consumption of `audit.events` pauses and catches up when the database is back; nothing is dead-lettered. This is the exception to TL-9 for this topic only (#237, product owner, 2026-12-25).
- **E3 — The database refuses the values of the entry** (SQLState class 22 data exception, 23 constraint violation, 54 program limit), **or an unknown failure that does not come from the database:** 3 attempts, then `audit.events.dlt`, logged at `ERROR`, so that one event cannot block the topic.
- **Remaining limit:** an event stays on `audit.events` only for the retention of that topic. No retention is configured, so the broker default of 7 days applies; an outage longer than that still loses entries. The same holds for dead letters on `audit.events.dlt`.

## Business rules

- **BR-1:** Audit entries are **append-only** and kept **indefinitely**. There is no update or delete API; the app database role has no `UPDATE`, `DELETE` or `TRUNCATE` on `audit_entry`, and triggers reject such statements.
- **BR-2:** Which actions are critical is decided by each producing service, not by activity-service.
- **BR-3:** Each event is stored at most once (dedup by CloudEvents `id`).
- **BR-4:** `details` is a small JSON object; producers must not put secrets or unnecessary personal data in it (recipient data never).
- **BR-5:** Writing an audit entry is not itself audited.
- **BR-6:** Audit is part of the MVP (phase 1), because events published before activity-service runs are lost after Kafka's 7-day retention.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `actorId`, `action`, `resourceType`, `resourceId`, `occurredAt` | Present | No retry; DLT + `ERROR` log (TL-9) |
| `actorRoles` | Present and not `null`; an empty list is valid (A4) | No retry; DLT + `ERROR` log (TL-9) |
| `action`, `resourceType` | `^[A-Z][A-Z0-9_]*$` | No retry; DLT + `ERROR` log (TL-9) |
| `details` | JSON object; > 16 KB replaced by `{"truncated": true}` | — |

## Data created or changed

- `audit_entry`: insert only. `processed_event`: insert.

## Events published / consumed

- Consumed: `audit.AuditRecorded.v1` from all producers.
- Published: none.

## Authorization

- Not applicable (event consumer).

## Audit and traceability

- The stored `trace_id` links the entry to the request trace of the producing service (ADR-0012).

## Open decisions

- None.

## Acceptance criteria

- [ ] An `AuditRecorded` event produces exactly one `audit_entry` with all payload fields and `event_source`.
- [ ] The same event delivered twice (also after its inbox row was purged) produces one entry.
- [ ] A system actor `system:inventory-service` with roles `["SYSTEM"]` is stored unchanged.
- [ ] An event with `actorRoles = []` is stored with an empty role list; an event with missing or `null` `actorRoles` ends in `audit.events.dlt` on the first attempt.
- [ ] `details` larger than 16 KB are stored as `{"truncated": true}`.
- [ ] `UPDATE`, `DELETE` and `TRUNCATE` on `audit_entry` fail for the app role and for the owner role (trigger).
- [ ] An event without `action` ends in `audit.events.dlt` on the first attempt (no retries) and is logged at `ERROR`.
- [ ] Events that arrive while the database is unavailable are not dead-lettered, also after more than 3 attempts, and are stored exactly once each when it is back.
- [ ] An invalid event, or one the database refuses, ends in `audit.events.dlt` and does not block the events after it.
