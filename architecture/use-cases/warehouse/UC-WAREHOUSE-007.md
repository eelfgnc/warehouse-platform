# List and view locations

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-007` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Worker, Warehouse Manager, Admin |
| Goal | Staff find locations of their warehouses, e.g. to choose a put-away or quarantine location or to maintain the location list. |

## Preconditions

- Caller has `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` or `ADMIN`.

## Trigger

`GET /api/v1/locations?warehouseId=&type=&q=&active=` or `GET /api/v1/locations/{locationId}`.

## Main flow

1. Validate token and role; compute scope from the caller's own memberships (Admin unrestricted).
2. Apply filters, always intersected with the scope:
   - `warehouseId`;
   - `type` (repeatable);
   - `q`: **prefix** match on the code, case-insensitive (input upper-cased);
   - `active`.
3. Return a page of locations (`id`, `warehouseId`, `code`, `type`, `active`, `version`, timestamps); default sort `code,asc`, allowed sort fields `code`, `type`, `createdAt`.
4. Detail returns one location in scope.

```mermaid
sequenceDiagram
    actor U as Staff
    participant W as warehouse-service
    U->>W: GET /api/v1/locations?warehouseId=W1&type=QUARANTINE&active=true
    W->>W: intersect with caller scope
    W-->>U: 200 page
```

## Alternative flows

- **A1 — `warehouseId` outside scope:** `200` with an empty page (not an error).

## Error flows

- **E1 — Location unknown or in a warehouse outside scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Invalid query parameters:** `400 VALIDATION_FAILED`.
- **E3 — Seller / role-less:** `403`; no token `401`.

## Business rules

- **BR-1:** Lists are always intersected with the caller's scope; a single out-of-scope resource is `404`.
- **BR-2:** Workers may read locations (needed for put away, picking, disposal) but not change them.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `type` | One of the five types | `400 VALIDATION_FAILED` |
| `active` | boolean | `400 VALIDATION_FAILED` |
| `warehouseId` | UUID | `400 VALIDATION_FAILED` |
| paging | api-conventions §6 | `400 VALIDATION_FAILED` |
| `sort` | `code`, `type`, `createdAt` + `asc`/`desc` | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Worker, Manager (own warehouses), Admin (all). Seller `403`.

## Audit and traceability

- Not audited.

## Open decisions

- Resolved: see phase-4-decisions.md TL-13 (default sort `code,asc`; sort fields listed above).

## Acceptance criteria

- [ ] A Worker of W1 sees only W1 locations; `warehouseId=W2` returns an empty page.
- [ ] `q=a-01` returns locations whose code starts with `A-01`.
- [ ] `type=QUARANTINE&active=true` returns only active quarantine locations.
- [ ] Without `sort` the list is ordered by `code` ascending; `sort=createdAt,desc` is accepted; an unlisted sort field returns `400 VALIDATION_FAILED`.
- [ ] Detail of a location in another warehouse returns `404` for a Manager/Worker and `200` for an Admin.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
