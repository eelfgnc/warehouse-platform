# Serve warehouse and location snapshots for read-model backfill

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-029` |
| Service(s) | `warehouse-service` |
| Actors | inbound-service, inventory-service (system callers with client credentials) |
| Goal | Consumers can rebuild their warehouse and location read models when Kafka no longer holds the events. |

## Preconditions

- The caller uses its own client-credentials token carrying the realm role `SERVICE` (one client per service, TL-4); the gateway never routes `/internal/**`.

## Trigger

`GET /internal/v1/warehouses` or `GET /internal/v1/locations` (paginated).

## Main flow

1. warehouse-service validates the service token and requires the role `SERVICE`.
2. Returns snapshots ordered by `id` (keyset/page):
   - warehouses: `warehouseId`, `code`, `name`, `address`, `timeZone`, `defaultForInbound`, `active`, `version` (same as the warehouse event payload);
   - locations: `locationId`, `warehouseId`, `code`, `type`, `active`, `version`.
3. The caller upserts each snapshot, keeping the higher `version`.

```mermaid
sequenceDiagram
    participant X as inbound / inventory
    participant W as warehouse-service
    X->>W: GET /internal/v1/locations?page=0&size=100
    W-->>X: 200 page of location snapshots (ordered by id)
    X->>X: upsert if version newer
```

## Alternative flows

- None.

## Error flows

- **E1 — Missing/invalid token:** `401`.
- **E2 — Token without role `SERVICE` (e.g. a user token):** `403 ACCESS_DENIED`.
- **E3 — Invalid paging:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** All warehouses and locations, active and inactive, are returned (no staff scope applies to service clients).
- **BR-2:** Snapshot shapes equal the event payloads of `warehouse.warehouse.events` / `warehouse.location.events`.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| paging | api-conventions §6 | `400 VALIDATION_FAILED` |
| Caller | Realm role `SERVICE` | `403 ACCESS_DENIED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

- Service clients with realm role `SERVICE` (callers in v1: inbound, inventory). User tokens are not accepted on these endpoints.

## Audit and traceability

- Not audited.

## Open decisions

- A per-endpoint client allowlist beyond the `SERVICE` role is not defined.
- Resolved: see phase-4-decisions.md TL-4 (technical role `SERVICE`).

## Acceptance criteria

- [ ] A service client gets all warehouses (incl. inactive) with the event snapshot fields.
- [ ] A service client gets all locations ordered by `id`.
- [ ] The endpoints are not reachable through the gateway.
- [ ] A staff user token gets `403`; no token `401`.
