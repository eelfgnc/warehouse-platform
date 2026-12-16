# Update a location

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-008` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Manager (own warehouses), Admin |
| Goal | The code or type of a location is corrected, and inbound/inventory receive the new values. The type of a location that holds stock cannot be changed. |

## Preconditions

- Caller is a Manager of the location's warehouse, or Admin; caller knows `version`.
- Type change: inventory-service is reachable (occupancy check).

## Trigger

`PUT /api/v1/locations/{locationId}` with `code`, `type`, `version`.

## Main flow

1. Validate token, role and body; upper-case `code`.
2. Load the location in scope (else `404`); compare `version` (else `409`).
3. If the code changed, check uniqueness within the warehouse (else `409 DUPLICATE_LOCATION_CODE`).
4. If the `type` changed: ask inventory-service whether the location holds stock: `GET /internal/v1/locations/{locationId}/occupancy` (UC-INVENTORY-020), forwarding the caller's token. If `occupied = true` → `409 LOCATION_NOT_EMPTY`; nothing changes. If inventory-service is unavailable or times out → `503 SERVICE_UNAVAILABLE`; nothing changes (TL-26).
5. In one transaction: update `code`/`type`, `updated_by`, `version + 1`; write `warehouse.LocationUpdated.v1` and audit `LOCATION_UPDATED`.
6. Return `200`.

```mermaid
sequenceDiagram
    actor M as Manager or Admin
    participant W as warehouse-service
    participant K as Kafka
    participant I as inventory-service
    M->>W: PUT /api/v1/locations/{id} {code, type, version}
    W->>W: scope, version, uniqueness
    opt type changed
        W->>I: GET /internal/v1/locations/{id}/occupancy (forwarded token)
        I-->>W: 200 {occupied, counts}
    end
    alt occupied
        W-->>M: 409 LOCATION_NOT_EMPTY
    else empty or type unchanged
        W->>W: update, outbox LocationUpdated + audit
        W-->>M: 200 location
        W--)K: LocationUpdated -> inbound, inventory
    end
```

## Alternative flows

- **A1 — Inactive location:** can be updated.
- **A2 — No change** (same `code` and `type`, `version` matches): `200` with the current location; no write, no event, no audit, `version` unchanged (TL-7).
- **A3 — Code-only change:** no occupancy check; the location may hold stock (inventory shows the new code from its read model).
- **A4 — Type change of an empty location** (inventory answers `occupied = false`, including a location inventory has never seen): proceeds.

## Error flows

- **E1 — Unknown or out of scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Duplicate code:** `409 DUPLICATE_LOCATION_CODE`.
- **E4 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E5 — Worker/Seller:** `403`; no token `401`.
- **E6 — Type change while the location holds stock** (any stock item with on-hand quantity, any located serialized unit, or any open quarantine lot): `409 LOCATION_NOT_EMPTY`; nothing changes. The stock must first be moved to another location (UC-INVENTORY-021) or leave the location through normal flows (picking, disposal, return).
- **E7 — inventory-service unavailable or timing out during a type change:** `503 SERVICE_UNAVAILABLE` with `Retry-After`; nothing changes.

## Business rules

- **BR-1:** Only `code` and `type` are editable; the warehouse never changes; `active` changes only via UC-WAREHOUSE-009.
- **BR-2:** A `type` change is blocked while the location holds any stock (TL-26, same rule as deactivation in PO-5): a location changed, for example, from `STORAGE` to `PACKING` would strand its stock (no longer reservable or adjustable). A code-only change needs no check; existing stock stays and inventory shows the new code from its read model.
- **BR-3:** As with deactivation, the check and the update are not atomic across services; a put away racing with a type change is accepted (best effort). The stock can then be moved out (UC-INVENTORY-021) and the type corrected again.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `code`, `type` | As in UC-WAREHOUSE-006 | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |
| Occupancy (type change only) | `occupied = false` | `409 LOCATION_NOT_EMPTY` |

## Data created or changed

- `location`; `outbox_event`.

## Events published / consumed

- Published: `warehouse.LocationUpdated.v1` (snapshot). Consumers: inbound, inventory.
- Sync call (not an event): inventory-service `GET /internal/v1/locations/{locationId}/occupancy` (UC-INVENTORY-020), only when `type` changes.

## Authorization

- Manager (own warehouses), Admin.
- The occupancy call forwards the caller's token; inventory-service also accepts a `SERVICE` token (TL-4).

## Audit and traceability

- `LOCATION_UPDATED`: `warehouseId`, `resourceType = LOCATION`, `details` = old/new `code`/`type`.

## Open decisions

- Resolved: see phase-4-decisions.md TL-26 (a type change on a location that holds stock is rejected with `409 LOCATION_NOT_EMPTY`, using the inventory occupancy check of UC-INVENTORY-020 as in UC-WAREHOUSE-009).
- Resolved: see phase-4-decisions.md TL-7 (no-change `PUT`).

## Acceptance criteria

- [ ] A Manager renames a location in their warehouse: `200`, `version + 1`, `LocationUpdated` + audit.
- [ ] Renaming to an existing code of the same warehouse returns `409 DUPLICATE_LOCATION_CODE`.
- [ ] A Manager of another warehouse gets `404`.
- [ ] Stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] A `PUT` with unchanged values returns `200` without event, audit or `version` change.
- [ ] Changing the `type` of a location for which inventory-service reports `occupied = true` returns `409 LOCATION_NOT_EMPTY`; the location, its `version` and the outbox are unchanged.
- [ ] Changing the `type` of a location for which inventory-service reports `occupied = false` returns `200` and publishes `LocationUpdated` with the new type.
- [ ] Changing only the `code` of a location that holds stock returns `200` without calling inventory-service.
- [ ] If inventory-service is unavailable during a type change, the response is `503 SERVICE_UNAVAILABLE` and nothing changes.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
