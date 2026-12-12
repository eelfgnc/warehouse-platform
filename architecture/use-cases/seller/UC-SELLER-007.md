# List and view sellers (staff)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-007` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Admin, Warehouse Manager, Warehouse Worker; system (internal backfill caller) |
| Goal | Staff find sellers and see seller profiles; the frontend resolves seller names for staff screens (tasks, shipments, orders show only `sellerId`). |

## Preconditions

- Caller has `ADMIN`, `WAREHOUSE_MANAGER` or `WAREHOUSE_WORKER`.

## Trigger

- Staff open the seller list or a seller page, or any staff screen needs seller names: `GET /api/v1/sellers`, `GET /api/v1/sellers/{sellerId}`.
- Internal: `GET /internal/v1/sellers` (read-model backfill; no consumer in v1).

## Main flow

1. The SPA sends `GET /api/v1/sellers?q=...&provisioningStatus=...`.
2. seller-service validates token and role.
3. Filters: `q` = case-insensitive substring on `companyName` or `contactName`; `provisioningStatus` (repeatable) = `PENDING`, `SYNCED`, `FAILED`.
4. Default sort: `companyName,asc` (case-insensitive; documented in the seller-service definition), `id` as tie-breaker; allowed sort fields `companyName`, `createdAt`. Page per api-conventions.
5. Each item: `id`, `companyName`, `contactName`, `country` (= address country), `provisioningStatus`, `createdAt`.
6. Detail `GET /api/v1/sellers/{sellerId}`: full profile (`companyName`, `contactName`, `phone`, `address`, `taxNumber`), `applicationId`, `provisioningStatus`, `provisioningSyncedAt`, `createdAt`, `updatedAt`, `version`; for Admins also the latest sync job's `attemptCount`, `lastError`, `lastAttemptAt` (Admin only, TL-19).

```mermaid
sequenceDiagram
    actor U as Staff user
    participant G as Gateway
    participant S as seller-service
    U->>G: GET /api/v1/sellers?q=acme
    G->>S: forward
    S-->>U: 200 page (id, companyName, country, provisioningStatus)
    U->>G: GET /api/v1/sellers/{sellerId}
    G->>S: forward
    S-->>U: 200 seller profile
```

## Alternative flows

- **A1 — Name resolution:** the SPA collects distinct `sellerId`s from a staff list and resolves names through this endpoint (no seller names are copied into other services).
- **A2 — Internal backfill:** `GET /internal/v1/sellers` returns a paginated list ordered by `id` for a service client holding the realm role `SERVICE` (client credentials, TL-4); not routed by the gateway.

## Error flows

- **E1 — Unknown seller:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Invalid query parameters:** `400 VALIDATION_FAILED`.
- **E3 — Caller is `SELLER` or role-less:** `403 ACCESS_DENIED` (sellers use `/sellers/me`, UC-SELLER-008). No token → `401`.

## Business rules

- **BR-1:** Seller profiles have no warehouse dimension, so all staff (any warehouse) can read all sellers.
- **BR-2:** The list "status" is `provisioningStatus`; sellers have no lifecycle status in v1.
- **BR-3:** Responses contain no warehouse data.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `provisioningStatus` | `PENDING`, `SYNCED`, `FAILED` | `400 VALIDATION_FAILED` |
| `page`, `size`, `sort` | api-conventions §6; sort fields `companyName`, `createdAt` | `400 VALIDATION_FAILED` |
| `sellerId` | UUID | `400 VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `ADMIN`, `WAREHOUSE_MANAGER`, `WAREHOUSE_WORKER`: read all sellers.
- `SELLER`, role-less: `403`.
- `/internal/v1/sellers`: realm role `SERVICE` only (client-credentials token, TL-4); user tokens → `403`.
- Sync job details (`attemptCount`, `lastError`, `lastAttemptAt`): `ADMIN` only; Managers and Workers see `provisioningStatus` only (TL-19).

## Audit and traceability

- Not audited (read).

## Open decisions

- Resolved: see phase-4-decisions.md TL-19 (sync `lastError`/`attempts` visible to Admin only).
- Resolved: see phase-4-decisions.md TL-13 (allowed sort fields are those listed here: `companyName`, `createdAt`).
- Resolved: see phase-4-decisions.md TL-4 (realm role `SERVICE` for `/internal/**` callers).

## Acceptance criteria

- [ ] A Worker, Manager or Admin gets `200` for the list and for any seller detail.
- [ ] `q` matches company and contact name case-insensitively; `provisioningStatus=FAILED` returns only failed sellers.
- [ ] The default order is by company name ascending.
- [ ] A `SELLER` caller gets `403` on `/api/v1/sellers` and `/api/v1/sellers/{id}`.
- [ ] Unknown `sellerId` returns `404`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
