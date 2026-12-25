# List and view staff members

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-011` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin, Warehouse Manager, Warehouse Worker (own profile only) |
| Goal | Admins and managers see staff (status, role, warehouses, Keycloak sync status); every staff user sees their own profile and warehouses. |

## Preconditions

- Caller has `ADMIN` or `WAREHOUSE_MANAGER` (list/detail), or `WAREHOUSE_WORKER`/`WAREHOUSE_MANAGER` (`/me`).

## Trigger

`GET /api/v1/staff-members`, `GET /api/v1/staff-members/{staffMemberId}`, `GET /api/v1/staff-members/me`.

## Main flow

1. **List:** filters `role`, `warehouseId`, `status` (`PROVISIONING`, `ACTIVE`, `INACTIVE`), `q` (case-insensitive substring of username, first name, last name, e-mail), `userId` (user ID = token `sub`, repeatable, at most 50; used to show the names of the actors of orders and tasks). All filters combine with AND. A `userId` that is unknown or belongs to a member the caller may not see is left out without an error; a caller sends a `size` of at least the number of IDs to get them in one page. Admin: all staff. Manager: staff who are members of at least one of the Manager's warehouses. Default sort `createdAt,desc`; allowed sort fields `lastName`, `username`, `createdAt`.
2. Each item: `id`, `username`, `firstName`, `lastName`, `email`, `role`, `status`, `warehouseIds` (for a Manager caller: only the IDs that overlap the Manager's own warehouses), `keycloakSyncStatus` (`CREATE_PENDING`, `PENDING`, `SYNCED`, `FAILED`), `keycloakUserId` (the user ID; left out while no account is linked).
3. **Detail:** the item fields plus `activatedAt`, `deactivatedAt`, `createdAt`, `updatedAt`, `version`, and sync details: `lastSyncedAt` for all callers; `lastErrorCode`, `lastErrorMessage`, `attempts` for **Admin only** (TL-19).
4. **Me:** resolves the staff member by `keycloak_user_id = sub` and returns own profile and own warehouses (`id`, `code`, `name`, `active` of each).

```mermaid
sequenceDiagram
    actor M as Manager
    participant W as warehouse-service
    M->>W: GET /api/v1/staff-members?warehouseId=W1&role=WAREHOUSE_WORKER
    W->>W: intersect with Manager's warehouses (own data)
    W-->>M: 200 page
    actor U as Worker
    U->>W: GET /api/v1/staff-members/me
    W-->>U: 200 own profile + warehouses
```

## Alternative flows

- **A1 — `warehouseId` outside the Manager's scope:** empty page.
- **A2 — Caller has no staff record (e.g. an Admin calling `/me`):** `404 RESOURCE_NOT_FOUND`.
- **A3 — `INACTIVE` Manager with a still-valid token:** no warehouse scope (TL-11): empty list, `404` on detail.

## Error flows

- **E1 — Staff member unknown or not in the Manager's warehouses:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Worker calling list or detail:** `403 ACCESS_DENIED`.
- **E3 — Seller:** `403`; no token `401`.
- **E4 — Invalid query parameters:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Managers see only staff who share at least one warehouse with them, and only the warehouse IDs that overlap their own (TL-16).
- **BR-1a:** Sync error details (`lastErrorCode`, `lastErrorMessage`, `attempts`) are shown to Admins only; Managers see `keycloakSyncStatus` and `lastSyncedAt` (TL-19).
- **BR-2:** `/me` is the source for the SPA's "my warehouses" context; it is computed from warehouse-service data (always current), not from the token.
- **BR-3:** Passwords are never returned here.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `role`, `status` | Valid enum values | `400 VALIDATION_FAILED` |
| `warehouseId` | UUID | `400 VALIDATION_FAILED` |
| `userId` | UUIDs, at most 50 values (repeats count) | `400 VALIDATION_FAILED` |
| paging | api-conventions §6 | `400 VALIDATION_FAILED` |
| `sort` | `lastName`, `username`, `createdAt` + `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- List/detail: `ADMIN` (all), `WAREHOUSE_MANAGER` (members of own warehouses). `/me`: `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`.

## Audit and traceability

- Not audited.

## Open decisions

- Resolved: see phase-4-decisions.md TL-16 (Manager sees overlapping warehouse IDs only), TL-19 (sync error details Admin only), TL-13 (sort), TL-11 (inactive staff).

## Acceptance criteria

- [ ] An Admin lists all staff with `keycloakSyncStatus`; `status=PROVISIONING` filters correctly.
- [ ] A Manager of W1 sees only staff with a W1 membership; detail of a W2-only worker returns `404`.
- [ ] A Manager of W1 viewing a worker of W1 and W2 sees `warehouseIds = [W1]` and no `lastErrorCode`/`lastErrorMessage`/`attempts`; an Admin sees all of them.
- [ ] A Worker gets `403` on list/detail and `200` on `/me` with own warehouses.
- [ ] `/me` reflects a membership change immediately.
- [ ] `userId` returns the members with these user IDs; unknown IDs are left out.
- [ ] A Manager does not find a member of other warehouses by `userId`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
