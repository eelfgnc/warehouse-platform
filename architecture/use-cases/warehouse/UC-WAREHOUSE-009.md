# Deactivate or reactivate a location

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-009` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Manager (own warehouses), Admin |
| Goal | An empty location stops (or resumes) receiving new put away, quarantine placement and reservations. A location that still holds stock cannot be deactivated. |

## Preconditions

- Caller is a Manager of the location's warehouse, or Admin.
- Deactivate: inventory-service is reachable (occupancy check).

## Trigger

`POST /api/v1/locations/{locationId}/deactivate` or `.../reactivate`, optional body `{version}`.

## Main flow

Deactivate:

1. Validate token/role; load location in scope (else `404`); must be active (else `409`); compare `version` if sent (else `409 CONCURRENT_MODIFICATION`).
2. Ask inventory-service whether the location holds stock: `GET /internal/v1/locations/{locationId}/occupancy`, forwarding the caller's token. Response `200 {"locationId", "occupied", "stockItemCount", "inventoryUnitCount", "quarantineLotCount"}`.
3. If `occupied = true` → `409 LOCATION_NOT_EMPTY`; nothing changes.
4. In one transaction: `active = false`, `deactivated_at/by`, `version + 1`; write `warehouse.LocationDeactivated.v1` and audit `LOCATION_DEACTIVATED`.
5. Return `200`.

Reactivate:

1. Location must be inactive (else `409`) and its warehouse active (else `422 WAREHOUSE_INACTIVE`).
2. In one transaction: `active = true`, clear deactivation fields, `version + 1`; write `LocationUpdated` (`active=true`) and audit `LOCATION_REACTIVATED`.
3. Return `200`.

```mermaid
sequenceDiagram
    actor M as Manager or Admin
    participant W as warehouse-service
    participant K as Kafka
    participant I as inventory-service
    M->>W: POST /locations/{id}/deactivate
    W->>I: GET /internal/v1/locations/{id}/occupancy (forwarded token)
    I-->>W: 200 {occupied, counts}
    alt occupied
        W-->>M: 409 LOCATION_NOT_EMPTY
    else empty
        W->>W: active=false; outbox LocationDeactivated + audit
        W-->>M: 200
        W--)K: LocationDeactivated -> inbound, inventory
    end
```

## Alternative flows

- **A1 — Deactivation while the warehouse is inactive:** allowed (same occupancy check).
- **A2 — Location unknown to inventory-service** (never held stock): inventory answers `occupied = false`; deactivation proceeds.
- **A3 — Reactivation:** no occupancy check.

## Error flows

- **E1 — Unknown or out of scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Wrong state:** `409 INVALID_STATE_TRANSITION`.
- **E3 — Reactivate in an inactive warehouse:** `422 WAREHOUSE_INACTIVE`.
- **E3a — Location still holds stock** (any stock item with on-hand quantity, any located serialized unit, or any open quarantine lot at the location): `409 LOCATION_NOT_EMPTY`; nothing changes. The `detail` may state the counts (staff-only endpoint).
- **E3b — inventory-service unavailable or timing out:** `503 SERVICE_UNAVAILABLE` with `Retry-After`; nothing changes.
- **E3c — `version` sent and stale:** `409 CONCURRENT_MODIFICATION`.
- **E4 — Worker/Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** An inactive location accepts no new put away, quarantine placement or reservation; inbound-service and inventory-service enforce this from their location read models.
- **BR-2:** A location that holds any stock cannot be deactivated (PO-5). warehouse-service has no stock data and asks inventory-service synchronously. To empty a location, staff move its sellable stock to another active `STORAGE` location of the same warehouse (UC-INVENTORY-021, PO-9; not seller-visible). Reserved stock leaves the location when the order is picked or cancelled, and quarantine lots leave it by disposal or return (TL-34).
- **BR-2a:** The check and the deactivation are not atomic across services; a placement racing with the deactivation is accepted (best effort). inbound-service rejects new put aways once its location read model has the location inactive (UC-INBOUND-010 BR-2); inventory-service no longer reserves from it and rejects it as a target of adjustments and moves. A put away that raced with the deactivation still lands (inventory applies `InboundPutAwayRecorded` as a fact); that stock is moved out with UC-INVENTORY-021 (an inactive location is allowed as the source of a move), or the location is reactivated.
- **BR-3:** A location can be reactivated only while its warehouse is active.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| State | As above | `409 INVALID_STATE_TRANSITION` |
| Occupancy (deactivate) | `occupied = false` | `409 LOCATION_NOT_EMPTY` |
| `version` | Optional; if sent, equals current | `409 CONCURRENT_MODIFICATION` |
| Warehouse (reactivate) | Active | `422 WAREHOUSE_INACTIVE` |

## Data created or changed

- `location`; `outbox_event`.

## Events published / consumed

- Published: `warehouse.LocationDeactivated.v1` / `warehouse.LocationUpdated.v1` (`active=true`). Consumers: inbound, inventory.
- Sync call (not an event): inventory-service `GET /internal/v1/locations/{locationId}/occupancy` (UC-INVENTORY-020) on deactivate.

## Authorization

- Manager (own warehouses), Admin.
- The occupancy call forwards the caller's token; inventory-service also accepts a `SERVICE` token (TL-4).

## Audit and traceability

- `LOCATION_DEACTIVATED` / `LOCATION_REACTIVATED` with `warehouseId`.

## Open decisions

- Resolved: see phase-4-decisions.md PO-5 (deactivation blocked while the location holds stock), TL-6 (optional `version`), PO-9 and TL-34 (stock moves are the way to empty a location).

## Acceptance criteria

- [ ] Deactivating an active location returns `200` and publishes `LocationDeactivated`; a second call returns `409 INVALID_STATE_TRANSITION`.
- [ ] Deactivating a location for which inventory-service reports `occupied = true` returns `409 LOCATION_NOT_EMPTY`; the location stays active and no event is written.
- [ ] If inventory-service is unavailable, deactivation returns `503 SERVICE_UNAVAILABLE` and nothing changes.
- [ ] Reactivating publishes `LocationUpdated` with `active = true`.
- [ ] Reactivating a location of an inactive warehouse returns `422 WAREHOUSE_INACTIVE`.
- [ ] A Manager of another warehouse gets `404`; a Worker gets `403`.
- [ ] After the stock of an occupied location has been moved away (UC-INVENTORY-021) and inventory-service reports `occupied = false`, deactivation returns `200`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
