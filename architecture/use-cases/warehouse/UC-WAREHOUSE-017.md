# Synchronise staff members to Keycloak (background)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-017` |
| Service(s) | `warehouse-service`, Keycloak (external) |
| Actors | system (sync worker); Keycloak Admin API |
| Goal | Every local staff change after creation (names, e-mail, role, membership, deactivation, reactivation) reaches Keycloak reliably as a complete desired state. |

## Preconditions

- A `keycloak_sync_job` row with `status = PENDING` and `next_attempt_at <= now` exists for a **linked** staff member.

## Trigger

Scheduled worker poll (on every instance).

## Main flow

1. The worker claims due jobs: `status = PENDING AND next_attempt_at <= now AND (lease_until IS NULL OR lease_until < now)` with `FOR UPDATE SKIP LOCKED`, and sets a lease.
2. For each job it reads the **current** local state and the current `desired_revision` (= read revision):
   - enabled = `status = ACTIVE`;
   - `firstName`, `lastName`, `email`;
   - realm role mapping = exactly the staff member's role (`WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER`; the other is removed);
   - `warehouse_ids` = full list of current memberships;
   - marker attribute = staff member ID.
3. It pushes this state to the linked Keycloak user only; if the user is disabled, it also logs out all the user's sessions.
4. On success: `synced_revision = read revision`, `attempts = 0`, `last_synced_at = now`, `status = SYNCED` if `desired_revision` still equals the read revision, otherwise stays `PENDING` and due now (a change committed during the push is not lost).

```mermaid
sequenceDiagram
    participant WK as Sync worker
    participant DB as warehouse DB
    participant KC as Keycloak Admin API
    WK->>DB: claim due PENDING jobs (SKIP LOCKED, lease)
    WK->>DB: read current staff state + desired_revision
    WK->>KC: push enabled, names, e-mail, role, warehouse_ids, marker; logout if disabled
    alt success
        WK->>DB: synced_revision = read; SYNCED or PENDING if newer change
    else error
        WK->>DB: attempts+1, backoff, last_error_*
    else 10th failure
        WK->>DB: FAILED; outbox audit STAFF_KEYCLOAK_SYNC_FAILED
    end
```

## Alternative flows

- **A1 — Several changes before a push:** they coalesce into one push of the latest state.
- **A2 — `CREATE_PENDING` jobs:** never picked by the worker (creation is synchronous because it returns a password; UC-WAREHOUSE-010/016).
- **A3 — `FAILED` job and a new local change:** the change sets the job `PENDING` again.

## Error flows

- **E1 — Keycloak error / timeout:** `attempts + 1`, `last_attempt_at`, `last_error_code` (e.g. `IDENTITY_PROVIDER_UNAVAILABLE`, `EMAIL_TAKEN`, `HTTP_403`), sanitized `last_error_message`, `next_attempt_at = now + backoff`.
- **E2 — Retries exhausted (10th failure):** `status = FAILED`; audit `STAFF_KEYCLOAK_SYNC_FAILED` (system actor) in the same transaction; no further automatic retry until retry-provisioning (UC-WAREHOUSE-016) or a new local change.
- **E3 — Linked Keycloak user no longer exists:** treated as an error (retries, then `FAILED`).

## Business rules

- **BR-1:** Desired-state sync: every push writes the complete state, so repeated or concurrent pushes converge (ADR-0017 B2b).
- **BR-2:** Retry policy (ADR-0018, configurable defaults): backoff from 10 s, doubling, capped at 15 min, max 10 attempts (~50 minutes), then `FAILED`.
- **BR-3:** Only users whose ID is stored in `staff_member.keycloak_user_id` are touched.
- **BR-4:** Columns written by the worker are outside `staff_member`, so a push never bumps `staff_member.version`.
- **BR-5:** Passwords are never part of the sync.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Job | Linked staff member; not `CREATE_PENDING` | Skipped |

## Data created or changed

- `keycloak_sync_job`; `outbox_event` (audit on final failure); Keycloak user.

## Events published / consumed

- None (audit only).

## Authorization

- Technical: warehouse-service Keycloak client (least privilege, ADR-0017 B1).

## Audit and traceability

- `STAFF_KEYCLOAK_SYNC_FAILED`: `actorId = "system:warehouse-service"`, `actorRoles = ["SYSTEM"]`, `resourceType = STAFF_MEMBER`, `details` = `lastErrorCode`, `attempts`.
- Admins see the sync status on the staff member (UC-WAREHOUSE-011).

## Open decisions

- None.

## Acceptance criteria

- [ ] After a role change, the Keycloak user has exactly the new realm role and the job is `SYNCED`.
- [ ] After a membership change, Keycloak `warehouse_ids` equals the full new set; a new token contains it.
- [ ] After deactivation, the Keycloak user is disabled and its sessions are logged out (refresh token rejected).
- [ ] A change committed during a push leaves the job `PENDING` and is pushed next.
- [ ] With Keycloak down, attempts follow the backoff; after the 10th failure the job is `FAILED` and `STAFF_KEYCLOAK_SYNC_FAILED` is audited with the system actor.
- [ ] Two instances never push the same job concurrently.
- [ ] `staff_member.version` is unchanged by a push.
