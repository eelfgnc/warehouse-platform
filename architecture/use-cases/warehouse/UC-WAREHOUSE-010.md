# Create a staff member account

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-010` |
| Service(s) | `warehouse-service`, Keycloak (external), `frontend` |
| Actors | Admin; Keycloak Admin API |
| Goal | A worker or manager account exists in warehouse-service and in Keycloak with role and warehouse membership, and the Admin receives a one-time temporary password to hand over. |

## Preconditions

- Caller has `ADMIN`.
- warehouse-service has its own Keycloak client (`warehouse-service`, client credentials) that may create/update/enable/disable users, log out sessions, set `warehouse_ids` and the marker attribute, and map **only** `WAREHOUSE_WORKER` / `WAREHOUSE_MANAGER` (ADR-0017 B1).
- The realm user profile declares `warehouse_ids` and the marker attribute (e.g. `wfp_staff_member_id`) as admin-only.

## Trigger

The Admin fills in "New staff member" → `POST /api/v1/staff-members` (optional `Idempotency-Key`).

## Main flow

1. The SPA sends `firstName`, `lastName`, `username`, `email`, `role` (`WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER`), `warehouseIds[]`.
2. warehouse-service validates token, role and body; lower-cases `username` and `email`.
3. It checks: every warehouse exists (else E4) and is active (else E5); `username` unused among staff members (else E2); `email` unused among staff members (else E3).
4. **Transaction 1 (record first):** insert `staff_member` (UUIDv7 `id`, `status = PROVISIONING`, `keycloak_user_id = NULL`, `created_by = sub`), the `staff_membership` rows, `keycloak_sync_job` (`status = CREATE_PENDING`, `desired_revision = 1`, `synced_revision = 0`), idempotency record `IN_PROGRESS`. Commit.
5. **Keycloak call (synchronous):**
   1. look up a user by username; if one exists **and** carries the marker attribute equal to this `staff_member.id`, link it (retry case); if one exists without that marker → E6 (`USERNAME_TAKEN`);
   2. otherwise create the user: `username`, `firstName`, `lastName`, `email`, enabled, marker attribute = `staff_member.id`, `warehouse_ids` = the membership IDs, realm role = `role`;
   3. set a strong random password with `temporary = true` (Keycloak forces a change at first login).
6. **Transaction 2:** set `keycloak_user_id`, `status = ACTIVE`, `activated_at`; sync job `SYNCED` (`synced_revision = desired_revision`, `last_synced_at`); write audit `STAFF_MEMBER_CREATED`; complete the idempotency record **without** the password. Commit.
7. Return `201 Created`, `Location: /api/v1/staff-members/{staffMemberId}`, body = staff member (`id`, `username`, `firstName`, `lastName`, `email`, `role`, `warehouseIds`, `status = ACTIVE`, `keycloakSyncStatus = SYNCED`, `version`) **plus `temporaryPassword`** (only in this response).
8. The SPA shows the password once with a "copy" action and a warning that it will not be shown again.

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant DB as warehouse DB
    participant KC as Keycloak Admin API
    A->>W: POST /api/v1/staff-members
    W->>W: validate; warehouses active; username/email unused
    W->>DB: Tx1: staff_member PROVISIONING, memberships, sync job CREATE_PENDING
    W->>KC: find by username (marker?) / create user, attributes, role
    W->>KC: set temporary password
    alt Keycloak ok
        W->>DB: Tx2: keycloak_user_id, ACTIVE, job SYNCED, audit, idempotency (no password)
        W-->>A: 201 + temporaryPassword (shown once)
    else Keycloak down
        W->>DB: job last_error; idempotency row deleted
        W-->>A: 503 IDENTITY_PROVIDER_UNAVAILABLE (record stays PROVISIONING)
    else username/email clash in Keycloak
        W-->>A: 409 USERNAME_TAKEN / EMAIL_TAKEN (record stays PROVISIONING)
    end
```

## Alternative flows

- **A1 — Idempotent replay** (same key and body, within 24 h, after success): the stored `201` response is returned **without** `temporaryPassword`; no Keycloak call. The Admin uses reset-password (UC-WAREHOUSE-015) if the password was lost.
- **A2 — Retry after failure:** the Admin uses retry-provisioning (UC-WAREHOUSE-016), which runs steps 5–7 and returns a **new** password, or repeats the POST with the same key (the failed attempt was not stored); in that case step 3 finds the own `PROVISIONING` record's username and see Open decisions.
- **A3 — Correction before retry:** a `PROVISIONING` record's username, names or e-mail can be corrected (UC-WAREHOUSE-012) or the record deactivated (UC-WAREHOUSE-014).

## Error flows

- **E1 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`. Nothing is stored.
- **E2 — Username used by another staff member:** `409 USERNAME_TAKEN`; nothing stored.
- **E3 — E-mail used by another staff member:** `409 EMAIL_TAKEN`; nothing stored.
- **E4 — Unknown warehouse ID:** `404 RESOURCE_NOT_FOUND` (TL-15); nothing stored. An empty `warehouseIds` is `422 VALIDATION_FAILED`.
- **E5 — Inactive warehouse:** `422 WAREHOUSE_INACTIVE`.
- **E6 — Keycloak reports the username taken by an account without our marker** (e.g. a seller or admin): `409 USERNAME_TAKEN`; the record stays `PROVISIONING`, `keycloak_sync_job.last_error_code = USERNAME_TAKEN`.
- **E7 — Keycloak reports the e-mail taken:** `409 EMAIL_TAKEN`; record stays `PROVISIONING`.
- **E8 — Keycloak unavailable / error:** `503 IDENTITY_PROVIDER_UNAVAILABLE` with `Retry-After`; record stays `PROVISIONING`, sync job keeps `CREATE_PENDING` with `last_error_*`; the idempotency row is deleted.
- **E9 — Idempotency:** `422 IDEMPOTENCY_KEY_REUSED`; in progress `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- **E10 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** Only Admins create staff accounts; only roles `WAREHOUSE_WORKER` and `WAREHOUSE_MANAGER` can be granted (never `ADMIN` or `SELLER`). Admin accounts are not managed here.
- **BR-2:** Record first (ADR-0017 B2): the local record is committed before Keycloak is called; creation is the only synchronous Keycloak write.
- **BR-3:** The creation retry is idempotent: an existing Keycloak user is linked only if it carries this service's marker with this staff member's ID.
- **BR-4:** The temporary password is never stored (no table, no outbox payload, no idempotency record) and never logged. It is returned only in the successful create response and in retry-provisioning / reset-password responses.
- **BR-5:** The service only modifies Keycloak users it has linked (stored `keycloak_user_id`).
- **BR-6:** Usernames and e-mails are unique among staff and stored in lower case; clashes with non-staff Keycloak accounts are detected by Keycloak and mapped to the same codes.
- **BR-7:** New memberships require active warehouses. A staff member needs **at least one** warehouse (TL-16).
- **BR-8:** No e-mail is sent (no mail server in v1); e-mail is not verified.
- **BR-9:** The new account is used for warehouse scoping immediately in warehouse-service (own data) and in other services via the `warehouse_ids` claim of the user's tokens.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `firstName`, `lastName` | Required, not blank, max 100 | `422 VALIDATION_FAILED` |
| `username` | Required, lower-cased, max 255 (character rules: see Open decisions) | `422 VALIDATION_FAILED` |
| `email` | Required, RFC 5322 address, max 254, lower-cased | `422 VALIDATION_FAILED` |
| `role` | `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` | `422 VALIDATION_FAILED` |
| `warehouseIds` | Required, at least one entry; array of UUIDs, no duplicates | `422 VALIDATION_FAILED` |
| `warehouseIds` | Each existing | `404 RESOURCE_NOT_FOUND` |
| `warehouseIds` | Each active | `422 WAREHOUSE_INACTIVE` |
| `username` / `email` | Unique among staff | `409 USERNAME_TAKEN` / `409 EMAIL_TAKEN` |

## Data created or changed

- `staff_member`, `staff_membership`, `keycloak_sync_job`, `outbox_event` (audit), `idempotency_record` (without password).
- Keycloak: one user (attributes, role, temporary credential).

## Events published / consumed

- No domain events (staff membership is not published in v1). Audit only.

## Authorization

- `ADMIN` only. Managers cannot create accounts (`403`).

## Audit and traceability

- `STAFF_MEMBER_CREATED` (written when the account becomes `ACTIVE`): actor = Admin, `resourceType = STAFF_MEMBER`, `resourceId = staffMemberId`, `warehouseId` set when exactly one warehouse applies, `details` = `username`, `role`, `warehouseIds` (no password).
- Logs never contain the password or tokens.

## Open decisions

- **Username character rules:** none are documented (Keycloak accepts a limited character set). Recommendation: `^[a-z0-9._-]{3,255}$`.
- **Repeated POST with the same key after a `503`:** the local `PROVISIONING` record already holds the username, so step 3 would answer `409 USERNAME_TAKEN`. Recommendation: the Admin uses retry-provisioning; document this in the UI.
- **No audit for a record that stays `PROVISIONING`:** per the data model `STAFF_MEMBER_CREATED` is written only on success; confirm.
- Resolved: see phase-4-decisions.md TL-16 (at least one warehouse), TL-15 (unknown `warehouseId` → `404`), TL-2.

## Acceptance criteria

- [ ] With Keycloak available, a valid request returns `201` with `status = ACTIVE`, `keycloakSyncStatus = SYNCED` and a `temporaryPassword`; the Keycloak user has the role, `warehouse_ids`, marker attribute and a temporary credential.
- [ ] The password does not appear in any table, outbox row, idempotency record or log line (test scans).
- [ ] Replaying with the same key returns `201` without `temporaryPassword` and makes no Keycloak call.
- [ ] With Keycloak down, the response is `503 IDENTITY_PROVIDER_UNAVAILABLE` and a `PROVISIONING` record exists.
- [ ] A username used by a seller account in Keycloak returns `409 USERNAME_TAKEN`; the record stays `PROVISIONING`.
- [ ] A Keycloak user with our marker for this staff member is linked instead of created (retry).
- [ ] An inactive warehouse in `warehouseIds` returns `422 WAREHOUSE_INACTIVE`; an unknown one `404 RESOURCE_NOT_FOUND`; an empty list or role `ADMIN` returns `422 VALIDATION_FAILED`.
- [ ] The warehouse-service Keycloak client cannot map `ADMIN` or `SELLER` (integration test).
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
