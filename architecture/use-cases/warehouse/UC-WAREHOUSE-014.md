# Deactivate or reactivate a staff member

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-014` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin |
| Goal | A staff member loses access (Keycloak user disabled, sessions revoked, unstarted tasks reassigned) or regains it. Accounts are never deleted. |

## Preconditions

- Caller has `ADMIN`; the staff member exists.

## Trigger

`POST /api/v1/staff-members/{staffMemberId}/deactivate` or `.../reactivate`, optional body `{version}`.

## Main flow

Deactivate (from `ACTIVE`):

1. Validate token/role; load the staff member (else `404`); status must be `ACTIVE` or `PROVISIONING` (else `409`).
2. In one transaction: `status = INACTIVE`, `deactivated_at`, `deactivated_by = sub`, `version + 1`; if linked: `keycloak_sync_job.desired_revision + 1`, status `PENDING`, due now; audit `STAFF_MEMBER_DEACTIVATED`.
3. After commit: reassign the member's `ASSIGNED` tasks in all warehouses (UC-WAREHOUSE-021, reason `ASSIGNEE_DEACTIVATED`, excluding this member).
4. Return `200`.
5. The sync worker disables the Keycloak user and logs out all its sessions (UC-WAREHOUSE-017); token refresh fails at once; already issued access tokens expire within 5 minutes.

Reactivate (from `INACTIVE`):

1. If linked (`keycloak_user_id` set): `status = ACTIVE`, clear deactivation fields, sync job `desired_revision + 1` (enable user); then, if the member is a worker, retry the `UNASSIGNED` tasks of all their active warehouses (reason `WORKER_AVAILABLE`).
2. If never linked: `status = PROVISIONING` (creation still pending; the Admin then uses retry-provisioning, UC-WAREHOUSE-016).
3. Audit `STAFF_MEMBER_REACTIVATED`; return `200`.

```mermaid
sequenceDiagram
    actor A as Admin
    participant W as warehouse-service
    participant KC as Keycloak
    A->>W: POST /staff-members/{id}/deactivate
    W->>W: INACTIVE; sync job desired_revision+1; audit
    W->>W: reassign ASSIGNED tasks (ASSIGNEE_DEACTIVATED)
    W-->>A: 200
    W->>KC: (sync worker) disable user, logout sessions
```

## Alternative flows

- **A1 — Deactivate a `PROVISIONING` record:** status `INACTIVE`; nothing to push (no Keycloak user); the sync job stays `CREATE_PENDING` and is ignored by the worker.
- **A2 — `IN_PROGRESS` tasks of the deactivated member:** not moved automatically; Managers see them and can reassign (UC-WAREHOUSE-027).

## Error flows

- **E1 — Unknown staff member:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Wrong state** (deactivate `INACTIVE`, reactivate `ACTIVE`/`PROVISIONING`): `409 INVALID_STATE_TRANSITION`.
- **E2a — `version` sent and stale:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** Accounts are deactivated, never deleted, so audit entries keep resolving.
- **BR-2:** Deactivation is enforced immediately in warehouse-service (own data) and through Keycloak (disabled + sessions revoked) elsewhere; an already issued access token remains valid for at most 5 minutes (accepted).
- **BR-3:** Memberships are kept on deactivation.
- **BR-4:** Only unstarted (`ASSIGNED`) tasks are reassigned automatically.
- **BR-5:** From the moment of deactivation, warehouse-service treats the member as having **no warehouse scope**, even while their access token is still valid (empty results, `404` on single resources, `403` on writes) (TL-11).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| State | As above | `409 INVALID_STATE_TRANSITION` |
| `version` | Optional; if sent, equals current | `409 CONCURRENT_MODIFICATION` |

## Data created or changed

- `staff_member`, `keycloak_sync_job`, `task`, `task_assignment`, `outbox_event`.

## Events published / consumed

- Published: `TaskAssigned` (reason `ASSIGNEE_DEACTIVATED` or `WORKER_AVAILABLE`) / `TaskUnassigned` (`NO_AVAILABLE_WORKER`) for affected tasks.

## Authorization

- `ADMIN` only.

## Audit and traceability

- `STAFF_MEMBER_DEACTIVATED` / `STAFF_MEMBER_REACTIVATED`: actor = Admin, `resourceType = STAFF_MEMBER`.

## Open decisions

- Resolved: see phase-4-decisions.md TL-11 (inactive staff have no scope), TL-6 (optional `version`).

## Acceptance criteria

- [ ] Deactivating an `ACTIVE` worker returns `200`, status `INACTIVE`, writes audit, and the sync worker disables the Keycloak user and revokes sessions (refresh fails).
- [ ] The worker's `ASSIGNED` tasks move to other available workers or become `UNASSIGNED`; `IN_PROGRESS` tasks stay.
- [ ] Deactivating a `PROVISIONING` record makes it `INACTIVE` without any Keycloak call.
- [ ] Reactivating a linked member returns `ACTIVE`, enables the user via sync and retries `UNASSIGNED` tasks of their active warehouses.
- [ ] Reactivating a never-linked member returns `PROVISIONING`.
- [ ] Wrong-state calls return `409 INVALID_STATE_TRANSITION`.
- [ ] Right after deactivation, the member's still-valid token gets empty lists and `403` on writes in warehouse-service.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
