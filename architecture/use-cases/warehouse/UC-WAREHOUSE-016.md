# Retry staff provisioning

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-016` |
| Service(s) | `warehouse-service`, Keycloak (external), `frontend` |
| Actors | Admin; Keycloak Admin API |
| Goal | A staff member whose Keycloak creation failed is created now (with a new one-time password), or a failed/pending desired-state sync is pushed again immediately. |

## Preconditions

- Caller has `ADMIN`; the staff member exists.

## Trigger

`POST /api/v1/staff-members/{staffMemberId}/retry-provisioning` (optional `Idempotency-Key`).

## Main flow

Case **creation pending** (`status = PROVISIONING`, sync job `CREATE_PENDING`):

1. Run the creation steps of UC-WAREHOUSE-010 step 5 synchronously with the **current** record data (username, names, e-mail, role, memberships): link a user carrying our marker for this ID, or create a new one; set a **new** temporary password.
2. In one transaction: `keycloak_user_id`, `status = ACTIVE`, `activated_at`; sync job `SYNCED` with `synced_revision` = the revision read; audit `STAFF_MEMBER_CREATED`; idempotency record without password.
3. Return `200` with the staff member and `temporaryPassword`.

Case **sync repair** (linked member, sync job in any status: `FAILED`, `PENDING` or `SYNCED`; TL-16):

1. Set the job `PENDING`, `attempts = 0`, `next_attempt_at = now`; on `SYNCED` also increment `desired_revision` so the worker pushes the full desired state again (repair of a manually changed Keycloak user); write audit `STAFF_PROVISIONING_RETRIED` (TL-19).
2. Return `200` with the staff member (`keycloakSyncStatus = PENDING`), **no** password. The worker pushes the state (UC-WAREHOUSE-017).

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant KC as Keycloak Admin API
    A->>W: POST /staff-members/{id}/retry-provisioning
    alt CREATE_PENDING
        W->>KC: find by marker / create user, role, warehouse_ids, temp password
        W->>W: ACTIVE, job SYNCED, audit STAFF_MEMBER_CREATED
        W-->>A: 200 + new temporaryPassword
    else FAILED, PENDING or SYNCED (repair)
        W->>W: job PENDING, attempts=0, next_attempt_at=now; audit
        W-->>A: 200 (no password)
    end
```

## Alternative flows

- **A1 — Idempotent replay** (same `Idempotency-Key` and body, first request completed): the stored `200` response is returned with `temporaryPassword: null`; **no second execution**: no Keycloak call, no new password, no new sync job, no audit entry. To get a new password the Admin uses the password reset (UC-WAREHOUSE-015) with a new key. In progress: `409 IDEMPOTENCY_KEY_IN_PROGRESS`.

## Error flows

- **E1 — Unknown staff member:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Keycloak unavailable (creation case):** `503 IDENTITY_PROVIDER_UNAVAILABLE`; stays `PROVISIONING`.
- **E3 — Username or e-mail taken in Keycloak by an account without our marker:** `409 USERNAME_TAKEN` / `409 EMAIL_TAKEN`; the Admin corrects the record (UC-WAREHOUSE-012) and retries.
- **E4 — Nothing to retry:** `INACTIVE` never-linked member (reactivate first): `409 INVALID_STATE_TRANSITION`. A linked member with sync `SYNCED` is **not** an error (repair push, TL-16).
- **E5 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** A retried creation always returns a **new** one-time password; the password is never stored.
- **BR-2:** Linking an existing Keycloak user requires our marker attribute with this staff member's ID; otherwise it is a clash.
- **BR-3:** A sync retry resets `attempts` and makes the job due immediately. It is allowed in any sync status, like seller-service (TL-16).
- **BR-4:** Every Admin retry is audited (TL-19).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| State | `PROVISIONING` (creation) or linked (any sync status) | `409 INVALID_STATE_TRANSITION` |

## Data created or changed

- `staff_member`, `keycloak_sync_job`, `outbox_event` (audit), `idempotency_record` (no password); Keycloak user.

## Events published / consumed

- None (audit only).

## Authorization

- `ADMIN` only.

## Audit and traceability

- Creation case: `STAFF_MEMBER_CREATED`. Sync case: `STAFF_PROVISIONING_RETRIED` (actor = Admin, `resourceType = STAFF_MEMBER`, `details` = previous sync status) (TL-19).

## Open decisions

- **Retry for `INACTIVE` never-linked members:** the data model implies reactivation first; `409` proposed.
- Resolved: see phase-4-decisions.md TL-16 (retry allowed in any sync status), TL-19 (Admin retry is audited).

## Acceptance criteria

- [ ] For a `PROVISIONING` member, a retry with Keycloak available returns `200` with a new password and the member becomes `ACTIVE` with sync `SYNCED`.
- [ ] Replaying that request with the same `Idempotency-Key` returns `200` with `temporaryPassword: null`; Keycloak is not called again and the first password still works.
- [ ] A Keycloak user with our marker is linked, not duplicated.
- [ ] For a linked member with sync `FAILED` or `SYNCED`, retry sets `PENDING`, `attempts = 0`, writes `STAFF_PROVISIONING_RETRIED` and returns no password; the worker then pushes.
- [ ] Keycloak down returns `503`; username clash returns `409 USERNAME_TAKEN`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
