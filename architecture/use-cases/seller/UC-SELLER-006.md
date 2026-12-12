# Provision an approved seller in Keycloak (sync and retry)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-006` |
| Service(s) | `seller-service`, Keycloak (external), `frontend` |
| Actors | system (Keycloak sync worker), Admin (manual retry), Keycloak Admin API (external service) |
| Goal | The approved seller's Keycloak user carries the attribute `seller_id = sellerId` and the realm role `SELLER`; failures are retried automatically and can be retried by an Admin. |

## Preconditions

- A `seller` row exists (created by UC-SELLER-004) with a `PENDING` `keycloak_sync_job`, or an Admin requests a retry.
- seller-service has its own confidential Keycloak client (`seller-service`, client credentials) that may only map the realm role `SELLER` and set the attribute `seller_id` (ADR-0017 B1).
- In the realm user profile, `seller_id` is editable by admins only.

## Trigger

- **System:** the sync worker polls due jobs (`status = PENDING AND next_attempt_at <= now`).
- **Admin:** `POST /api/v1/sellers/{sellerId}/retry-provisioning`.

## Main flow

Sync worker:

1. In one transaction the worker selects due jobs `ORDER BY next_attempt_at ... FOR UPDATE SKIP LOCKED` (several instances never process the same job).
2. For each job it derives the **desired state** from the `seller` row: user = `seller.keycloak_user_id`, attribute `seller_id = seller.id`, realm role `SELLER`.
3. It calls the Keycloak Admin API (short timeouts) and writes the complete desired state (set the attribute, ensure the role mapping). It touches **only** this user.
4. On success: job `SUCCEEDED`, `completed_at = now`; seller `provisioning_status = SYNCED`, `provisioning_synced_at = now`, `updated_by = NULL` (system), `version + 1`.
5. The applicant's next login or token refresh yields a token with `roles` containing `SELLER` and the `seller_id` claim; the SPA switches to the seller area.

```mermaid
sequenceDiagram
    participant W as Sync worker (seller-service)
    participant DB as seller DB
    participant KC as Keycloak Admin API
    W->>DB: SELECT due PENDING jobs FOR UPDATE SKIP LOCKED
    W->>KC: set attribute seller_id, map role SELLER (linked user only)
    alt success
        W->>DB: job SUCCEEDED; seller SYNCED
    else error, attempts left
        W->>DB: attempt_count+1, last_error, next_attempt_at = now + backoff
    else 10th attempt failed
        W->>DB: job FAILED; seller FAILED; outbox audit SELLER_PROVISIONING_FAILED
    end
    W->>DB: COMMIT
```

Admin retry (`POST /api/v1/sellers/{sellerId}/retry-provisioning`):

1. seller-service validates token and `ADMIN` role and loads the seller (else `404`).
2. If a `PENDING` job exists: set its `next_attempt_at = now` (skip the backoff); `attempt_count` is **not** reset.
3. Otherwise (seller `SYNCED` or `FAILED`): insert a new job (`trigger = ADMIN_RETRY`, `attempt_count = 0`, `next_attempt_at = now`, `created_by` = Admin) and set `seller.provisioning_status = PENDING`, `updated_by` = Admin.
4. In the same transaction, audit `SELLER_PROVISIONING_RETRIED` is written to the outbox.
5. Return `200` with the seller (incl. `provisioningStatus`, latest job `attemptCount`, `lastError`).

## Alternative flows

- **A1 — Retry while `SYNCED` (repair):** allowed; a new job re-pushes the desired state (e.g. after someone changed the user in the Keycloak console).
- **A2 — Transient error:** the job stays `PENDING`, `provisioning_status` stays `PENDING`; Admins see `attemptCount` and `lastError` on the seller detail.
- **A3 — Idempotent replay of the retry:** same `Idempotency-Key` and body → stored `200`, no further job.

## Error flows

- **E1 — Keycloak unavailable / error (worker):** no API error is returned to anyone; the job records `attempt_count + 1`, `last_attempt_at`, `last_error` (short technical reason, truncated, no secrets) and `next_attempt_at = now + backoff`.
- **E2 — Retries exhausted:** after the **10th** failed attempt: job `FAILED`, `completed_at`; seller `provisioning_status = FAILED`; audit `SELLER_PROVISIONING_FAILED` in the same transaction.
- **E3 — Unknown seller on retry:** `404 RESOURCE_NOT_FOUND`.
- **E4 — Concurrent change:** the worker bumps `seller.version`; a seller editing the profile at that moment gets `409 CONCURRENT_MODIFICATION` and reloads (accepted).
- **E5 — Not Admin (retry):** `403`; no token `401`.

## Business rules

- **BR-1:** Every attempt writes the **complete** desired state (attribute + role), so attempts are idempotent and converge.
- **BR-2:** Retry policy (configuration properties, defaults per ADR-0018): exponential backoff starting at **10 s**, doubling, capped at **15 min**, at most **10 attempts** (waits 10 s, 20 s, 40 s, 80 s, 160 s, 320 s, 640 s, 900 s, 900 s; about 50 minutes), then `FAILED`.
- **BR-3:** At most one `PENDING` job per seller. Finished jobs are never reopened; they are kept as history.
- **BR-4:** The worker only modifies the Keycloak user whose ID is stored in `seller.keycloak_user_id` ("only touch linked users").
- **BR-5:** The seller client may only map `SELLER` and set `seller_id`; it cannot grant other roles.
- **BR-6:** The account is not enabled/disabled by this sync (pending and rejected accounts are already enabled, role-less).
- **BR-7:** Retry-provisioning is allowed in **any** provisioning status.
- **BR-8:** Provisioning status values: `PENDING` (queued or retrying), `SYNCED`, `FAILED`.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `sellerId` | UUID of an existing seller | `400 VALIDATION_FAILED` / `404 RESOURCE_NOT_FOUND` |

## Data created or changed

- `keycloak_sync_job`: status, attempts, errors, `next_attempt_at`; new row on retry from `SYNCED`/`FAILED`.
- `seller`: `provisioning_status`, `provisioning_synced_at`, `updated_by`, `version`.
- `outbox_event`: audit on final failure and on every Admin retry.

## Events published / consumed

- None (no domain event for provisioning). Audit only.

## Authorization

- Worker: technical, no user. Retry endpoint: `ADMIN` only.

## Audit and traceability

- `SELLER_PROVISIONING_FAILED` (after retries exhausted): `actorId = "system:seller-service"`, `actorRoles = ["SYSTEM"]`, `sellerId` set, `resourceType` = `SELLER`, `resourceId` = `sellerId`, `details` = attempts, last error (no secrets).
- `SELLER_PROVISIONING_RETRIED` (Admin retry, TL-19): `actorId` = Admin `sub`, `actorRoles` = `["ADMIN"]`, `sellerId` set, `resourceType` = `SELLER`, `resourceId` = `sellerId`, `details` = previous `provisioningStatus`, whether a new job was created. Not seller-visible.
- Worker logs carry the job ID and seller ID, never tokens or secrets.

## Open decisions

- Resolved: see phase-4-decisions.md TL-19 (Admin retry-provisioning is audited as `SELLER_PROVISIONING_RETRIED`; retry allowed in any sync status, TL-16).

## Acceptance criteria

- [ ] After approval, the worker sets `seller_id` and maps `SELLER` on the applicant's Keycloak user; job `SUCCEEDED`, seller `SYNCED` with `provisioning_synced_at`.
- [ ] A subsequent token for the applicant contains `SELLER` and `seller_id` (integration test against the realm).
- [ ] With Keycloak down, the job retries with the configured backoff; after the 10th failure the job is `FAILED`, the seller `FAILED`, and audit `SELLER_PROVISIONING_FAILED` with the system actor is in the outbox.
- [ ] Two worker instances never process the same job (`SKIP LOCKED`).
- [ ] Retry on a seller with a `PENDING` job sets `next_attempt_at = now` without creating a second job; on `FAILED` or `SYNCED` it creates a new `ADMIN_RETRY` job and sets `provisioning_status = PENDING`.
- [ ] Every Admin retry writes audit `SELLER_PROVISIONING_RETRIED` in the same transaction.
- [ ] The seller client cannot map any role other than `SELLER` (integration test).
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
