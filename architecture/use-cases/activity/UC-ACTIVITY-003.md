# Staff query the audit log

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-003` |
| Service(s) | `activity-service`, `frontend` (ops audit log screen) |
| Actors | Warehouse Manager, Admin |
| Goal | Managers and Admins find out who did what, when, to which resource, e.g. who picked an order or who changed a staff member's membership. |

## Preconditions

- Caller has role `WAREHOUSE_MANAGER` (with `warehouse_ids` claim) or `ADMIN`.

## Trigger

- `GET /api/v1/ops/audit-entries` with filters `actorId`, `sellerId`, `warehouseId`, `resourceType`, `resourceId`, `action`, `occurredFrom`, `occurredTo`, and `page`, `size`, `sort`.
- `GET /api/v1/ops/audit-entries/{entryId}`.

## Main flow

1. The manager opens the audit log and filters, e.g. by `resourceType=FULFILLMENT_ORDER&resourceId=<id>`.
2. For a manager the service adds `(warehouse_id = ANY(<token warehouse_ids>) OR warehouse_id IS NULL)`; a `warehouseId` filter is intersected with the claim. Admins have no restriction.
3. The service returns a page sorted by `occurredAt` (default descending, ties by ID) with full entries: `id`, `eventId`, `source`, `actorId`, `actorRoles`, `sellerId`, `warehouseId`, `action`, `resourceType`, `resourceId`, `occurredAt`, `recordedAt`, `traceId`, `details`.
4. The manager opens one entry: `GET /api/v1/ops/audit-entries/{entryId}` returns the same fields for that entry.

```mermaid
sequenceDiagram
    actor M as Manager / Admin
    participant G as Gateway
    participant A as activity-service
    M->>G: GET /api/v1/ops/audit-entries?resourceId=...
    G->>A: forward (JWT)
    A->>A: manager: warehouse_id IN warehouse_ids OR NULL; admin: no scope
    A-->>M: 200 page of full entries
    M->>G: GET /api/v1/ops/audit-entries/{entryId}
    A-->>M: 200 entry (404 if outside scope)
```

## Alternative flows

- **A1 — Manager with empty or missing `warehouse_ids`:** `200` with an empty page (deny by default, also for entries without a warehouse); detail returns `404`.
- **A2 — `warehouseId` filter outside scope:** empty page.
- **A3 — `actorId=system:inventory-service`:** returns that service's system actions.

## Error flows

- **E1 — Entry outside the manager's scope or unknown:** `404` `RESOURCE_NOT_FOUND`.
- **E2 — Invalid query parameter:** `400` `VALIDATION_FAILED`.
- **E3 — Missing/invalid token:** `401`. `WAREHOUSE_WORKER` and `SELLER`: `403` `ACCESS_DENIED`.

## Business rules

- **BR-1:** Admins see all entries.
- **BR-2:** Managers see entries of their warehouses plus entries without a warehouse (e.g. product or seller actions).
- **BR-3:** Workers have no audit access.
- **BR-4:** Entries are read-only; there is no update or delete API.
- **BR-5:** Sort is fixed to `occurredAt`; paginated (default 20, max 100); exact counts in v1.
- **BR-6:** Reading audit entries is not audited in v1.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `actorId` | String, max 255 (UUID or `system:<service>`) | `400` `VALIDATION_FAILED` |
| `sellerId`, `warehouseId` | UUID | `400` `VALIDATION_FAILED` |
| `occurredFrom`, `occurredTo` | ISO-8601 instants | `400` `VALIDATION_FAILED` |
| `page`, `size`, `sort` | `size` 1–100; sort only `occurredAt` | `400` `VALIDATION_FAILED` |
| `entryId` | UUID | `400` `VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- `WAREHOUSE_MANAGER`: scoped (own warehouses + entries without warehouse).
- `ADMIN`: unrestricted.
- `WAREHOUSE_WORKER`, `SELLER`: `403`.

## Audit and traceability

- Not audited.

## Open decisions

- Resolved: see phase-4-decisions.md TL-20 (the audit list includes `details`; the detail returns the same fields).

## Acceptance criteria

- [ ] An Admin sees entries of all warehouses and sellers.
- [ ] A manager of warehouse A sees entries with `warehouseId = A` and entries without a warehouse, but not entries of warehouse B.
- [ ] A manager requesting an entry of warehouse B gets `404`.
- [ ] A manager with an empty claim gets an empty page.
- [ ] List items and the detail both include `details`.
- [ ] A worker gets `403`.
- [ ] Filtering by `actorId` returns only that actor's entries.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
