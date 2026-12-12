# List and view warehouses

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-002` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Admin, Warehouse Manager, Warehouse Worker |
| Goal | Staff see the warehouses they belong to (Admins see all), e.g. to pick a warehouse filter or show warehouse details. |

## Preconditions

- Caller has `ADMIN`, `WAREHOUSE_MANAGER` or `WAREHOUSE_WORKER`.

## Trigger

`GET /api/v1/warehouses` or `GET /api/v1/warehouses/{warehouseId}`.

## Main flow

1. warehouse-service validates token and role.
2. It determines the caller's scope:
   - `ADMIN` (wins if the user has several roles): all warehouses;
   - Worker/Manager: warehouses from the caller's **own membership rows** in warehouse-service (`staff_member.keycloak_user_id = sub` → `staff_membership`), not from the token claim. A staff member whose record is `INACTIVE` (token still valid for up to 5 minutes) has **no scope** (TL-11).
3. List: returns a page of warehouses in scope (active and inactive), default sort `createdAt,desc`, allowed sort fields `code`, `name`, `createdAt`, with `id`, `code`, `name`, `address`, `timeZone`, `dayStartTime`, `defaultForInbound`, `active`, `version`.
4. Detail: returns one warehouse if it is in scope.

```mermaid
sequenceDiagram
    actor U as Staff
    participant W as warehouse-service
    participant DB as warehouse DB
    U->>W: GET /api/v1/warehouses
    W->>DB: ADMIN: all / staff: JOIN staff_membership of caller
    W-->>U: 200 page
    U->>W: GET /api/v1/warehouses/{id}
    W-->>U: 200, or 404 if outside scope
```

## Alternative flows

- **A1 — Staff member without memberships, no staff record for `sub`, or `INACTIVE` staff member:** empty page; any detail → `404`.

## Error flows

- **E1 — Warehouse unknown or outside scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Invalid paging or sort parameters:** `400 VALIDATION_FAILED`.
- **E3 — Seller or role-less caller:** `403 ACCESS_DENIED`; no token `401`.

## Business rules

- **BR-1:** warehouse-service authorizes staff from its own membership data, which is always current (ADR-0017 A5); a membership change is effective here immediately, while other services may lag up to 5 minutes (token claim).
- **BR-2:** Out-of-scope warehouses are never revealed (`404`, not `403`).
- **BR-3:** Sellers never see warehouses.
- **BR-4:** An `INACTIVE` staff member is treated as having no warehouse scope on every warehouse-service endpoint (empty results, `404` on single resources, `403` on writes), even while their token is still valid (TL-11).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `page`, `size` | api-conventions §6 | `400 VALIDATION_FAILED` |
| `sort` | `code`, `name`, `createdAt` + `asc`/`desc`; default `createdAt,desc` | `400 VALIDATION_FAILED` |
| `warehouseId` | UUID | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `ADMIN`: all. `WAREHOUSE_MANAGER`, `WAREHOUSE_WORKER`: own warehouses. `SELLER`: `403`.

## Audit and traceability

- Not audited.

## Open decisions

- **Filter `active`** for the warehouse list is not specified. Recommendation: add it.
- Resolved: see phase-4-decisions.md TL-13 (sort) and TL-11 (inactive staff have no scope).

## Acceptance criteria

- [ ] An Admin sees all warehouses, including inactive ones.
- [ ] A Manager who is a member of W1 only sees W1 in the list and gets `404` for W2's detail.
- [ ] Removing a membership (UC-WAREHOUSE-013) removes the warehouse from the caller's list immediately, without a new token.
- [ ] A Seller gets `403`.
- [ ] An `INACTIVE` staff member with a still-valid token gets an empty list and `404` for any detail.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
