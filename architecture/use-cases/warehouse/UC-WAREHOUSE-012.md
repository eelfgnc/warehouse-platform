# Update a staff member (names, e-mail, role, username)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-012` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin |
| Goal | The Admin corrects a staff member's names or e-mail, changes their role, or (only before the Keycloak user exists) corrects the username; Keycloak follows through the sync job. |

## Preconditions

- Caller has `ADMIN`; the staff member exists; the Admin knows `version`.

## Trigger

`PUT /api/v1/staff-members/{staffMemberId}` with `firstName`, `lastName`, `email`, `role`, `username`, `version`.

## Main flow

1. Validate token, role, body; lower-case `username` and `email`.
2. Load the staff member (else `404`); compare `version` (else `409`).
3. If `username` changed: allowed only while `keycloak_user_id IS NULL` (else E4); must be unique among staff (else `409 USERNAME_TAKEN`).
4. If `email` changed: unique among staff (else `409 EMAIL_TAKEN`).
5. In one transaction: update the fields, `updated_by`, `version + 1`; if anything Keycloak-relevant changed (names, e-mail, role), increment `keycloak_sync_job.desired_revision` and, if the job is `SYNCED` or `FAILED`, set it `PENDING` with `next_attempt_at = now`, `attempts = 0`; write audit (`STAFF_MEMBER_UPDATED` for names/e-mail/username, `STAFF_ROLE_CHANGED` for role).
6. After commit, if the role changed from `WAREHOUSE_MANAGER` to `WAREHOUSE_WORKER` and the member is `ACTIVE`: retry the `UNASSIGNED` tasks of the member's active warehouses (UC-WAREHOUSE-021, reason `WORKER_AVAILABLE`) (TL-16).
7. Return `200`. The sync worker pushes the new state (UC-WAREHOUSE-017).

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant DB as warehouse DB
    A->>W: PUT /staff-members/{id} {firstName, lastName, email, role, username, version}
    W->>DB: update staff_member; sync job desired_revision+1 (PENDING); outbox audit
    W-->>A: 200 (keycloakSyncStatus PENDING)
    Note over W: sync worker pushes desired state to Keycloak
```

## Alternative flows

- **A1 — `PROVISIONING` record (no Keycloak user yet):** username, names and e-mail can be corrected; the sync job stays `CREATE_PENDING` (only `desired_revision` increments); the next creation (UC-WAREHOUSE-016) pushes the current data.
- **A2 — Worker → Manager:** the staff member keeps their current `ASSIGNED` tasks but is no longer auto-assigned.
- **A3 — Manager → Worker:** becomes an auto-assignment candidate immediately; the `UNASSIGNED` tasks of their active warehouses are retried right away (step 6, TL-16).
- **A4 — No change** (all fields equal the stored values, `version` matches): `200` with the current staff member; no write, no sync job change, no audit, `version` unchanged (TL-7).
- **A5 — `INACTIVE` member:** may be edited (no restriction).

## Error flows

- **E1 — Unknown staff member:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Duplicate username / e-mail among staff:** `409 USERNAME_TAKEN` / `409 EMAIL_TAKEN`.
- **E4 — Username change after the Keycloak user exists:** `422 VALIDATION_FAILED` (field `username`).
- **E5 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E6 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** Username is editable only while no Keycloak user is linked (`PROVISIONING`, or `INACTIVE` never linked).
- **BR-2:** Role is `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER`; the sync replaces the role mapping (exactly one of the two).
- **BR-3:** All Keycloak changes after creation are asynchronous via the sync job (desired state, retried). warehouse-service applies the new role to its own rules (auto-assignment) immediately; other services see it with the next token (≤ 5 minutes).
- **BR-4:** E-mail clashes with non-staff Keycloak accounts surface as a sync error (`last_error_code = EMAIL_TAKEN`) visible on the staff member.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Fields | As in UC-WAREHOUSE-010 | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |
| `username` change | Only while unlinked | `422 VALIDATION_FAILED` |

## Data created or changed

- `staff_member`, `keycloak_sync_job`, `outbox_event` (audit).

## Events published / consumed

- None (audit only).

## Authorization

- `ADMIN` only.

## Audit and traceability

- `STAFF_MEMBER_UPDATED`: changed field names with old/new values (names, e-mail, username).
- `STAFF_ROLE_CHANGED`: `details` = `previousRole`, `newRole`.
- Both written if both kinds of fields changed.

## Open decisions

- **Editing an `INACTIVE` staff member:** not restricted by the documents; this UC allows it (A5). Confirm.
- Resolved: see phase-4-decisions.md TL-16 (username change after linking → `422 VALIDATION_FAILED`; Manager → Worker re-runs auto-assignment), TL-7 (no-change `PUT`).

## Acceptance criteria

- [ ] Changing names/e-mail of an `ACTIVE` member returns `200`, increments `desired_revision`, sets sync status `PENDING`, writes `STAFF_MEMBER_UPDATED`.
- [ ] Changing the role writes `STAFF_ROLE_CHANGED`; the member is no longer auto-assigned after becoming a Manager but keeps existing tasks.
- [ ] Changing an `ACTIVE` member from Manager to Worker immediately retries the `UNASSIGNED` tasks of their active warehouses (`TaskAssigned` reason `WORKER_AVAILABLE`).
- [ ] A `PUT` with unchanged values returns `200` without audit, sync job change or `version` change.
- [ ] Username can be changed while `PROVISIONING`; changing it for a linked member returns `422`.
- [ ] Duplicate e-mail among staff returns `409 EMAIL_TAKEN`.
- [ ] Stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
