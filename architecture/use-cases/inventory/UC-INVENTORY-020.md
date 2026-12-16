# Report stock occupancy of a location (internal)

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-INVENTORY-020` |
| Service(s) | `inventory-service` (provider); caller warehouse-service |
| Actors | system (warehouse-service, acting with the forwarded user token or its own `SERVICE` client-credentials token) |
| Goal | warehouse-service learns synchronously and without side effects whether a location still holds any stock, so it can block deactivating a non-empty location (UC-WAREHOUSE-009, PO-5) and changing the type of a non-empty location (UC-WAREHOUSE-008, TL-26), both with `409 LOCATION_NOT_EMPTY`. |

## Preconditions

- The call comes from warehouse-service on `/internal/v1/...` (not routed by the gateway).
- The token is either the forwarded token of the Manager/Admin who asked to deactivate the location or change its type, or a client-credentials token with realm role `SERVICE`.

## Trigger

`GET /internal/v1/locations/{locationId}/occupancy` (phase-4 decision PO-5).

## Main flow

1. inventory-service validates the token and the path parameter.
2. For a forwarded `WAREHOUSE_MANAGER` token it looks up the location's warehouse in its location read model (`location_summary`) and checks that the warehouse is in the token's `warehouse_ids`.
3. Without taking locks, it counts:
   - `stockItemCount`: stock items at the location with `onHand > 0` (`stock_item.on_hand > 0`; covers QUANTITY and SERIALIZED products, including reserved stock);
   - `inventoryUnitCount`: serialized units whose current location is the location (`inventory_unit.location_id = locationId`; by the data model these are units in `AVAILABLE`, `RESERVED` or `QUARANTINED`);
   - `quarantineLotCount`: quarantine lots at the location (`quarantine_lot.location_id = locationId`) in status `AWAITING_DECISION` or `DISPOSAL_REQUESTED`, or in `RETURN_REQUESTED` whose goods have not yet been picked (`return_picked_at IS NULL`).
4. It returns `200 OK` with `{ "locationId", "occupied", "stockItemCount", "inventoryUnitCount", "quarantineLotCount" }`, where `occupied` is `true` if any count is greater than `0`.
5. warehouse-service refuses the deactivation (UC-WAREHOUSE-009) or the type change (UC-WAREHOUSE-008) with `409 LOCATION_NOT_EMPTY` if `occupied = true`.

```mermaid
sequenceDiagram
    participant WH as warehouse-service
    participant INV as inventory-service
    participant DB as inventory DB
    WH->>INV: GET /internal/v1/locations/{locationId}/occupancy (forwarded token or SERVICE)
    INV->>DB: scope check (location_summary) for Manager tokens
    INV->>DB: count stock items (onHand > 0), units at location, open lots at location (no locks)
    INV-->>WH: 200 {locationId, occupied, stockItemCount, inventoryUnitCount, quarantineLotCount}
```

## Alternative flows

- **A1 — Location unknown to inventory** (no read-model row yet, never held stock): `200` with `occupied = false` and all counts `0`. For a Manager token the scope check is skipped in this case, because there is nothing to reveal; warehouse-service has already checked the location's scope itself.
- **A2 — Location of type `QUARANTINE` or `PACKING`:** counted the same way; quarantine lots and units are the usual content of a `QUARANTINE` location.
- **A3 — Only empty stock items** (`onHand = 0`) at the location: they do not count; `occupied = false`.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Token with a role other than `WAREHOUSE_MANAGER`, `ADMIN` or `SERVICE` (e.g. `SELLER`, `WAREHOUSE_WORKER`):** `403 ACCESS_DENIED`.
- **E3 — Manager token and the location's warehouse is not in `warehouse_ids`:** `404 RESOURCE_NOT_FOUND`.
- **E4 — `locationId` is not a UUID:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Read-only: no locks, no writes, no events, no audit.
- **BR-2:** A location is occupied if it holds sellable stock (`onHand > 0`), any serialized unit, or quarantined goods that have not left it (PO-5).
- **BR-3:** The answer is a snapshot; a put away or lot placement racing with the deactivation or type change is possible but harmless: a deactivated location only blocks new put aways, placements and reservations (existing stock is unaffected), and such stock can be moved out with UC-INVENTORY-021.
- **BR-4:** The endpoint never calls another service (one-hop rule).
- **BR-5:** The response may carry the location ID because `/internal/v1/...` APIs are never shown to sellers (api-conventions section 10).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `locationId` (path) | UUID | `400 VALIDATION_FAILED` |
| Caller role | `WAREHOUSE_MANAGER` (scoped), `ADMIN` or `SERVICE` | `403 ACCESS_DENIED` / `404 RESOURCE_NOT_FOUND` |

## Data created or changed

- None (reads `stock_item`, `inventory_unit`, `quarantine_lot`, `location_summary`).

## Events published / consumed

- None.

## Authorization

- Internal endpoint for warehouse-service only (location deactivation and type change). Accepted tokens: forwarded `WAREHOUSE_MANAGER` (location's warehouse in `warehouse_ids`), forwarded `ADMIN` (unrestricted), or realm role `SERVICE` (phase-4 decision TL-4). All other roles `403`.

## Audit and traceability

- Not audited (read-only); the deactivation or update itself is audited by warehouse-service. Logs carry the trace ID of the user's request.

## Open decisions

- None.

## Acceptance criteria

- [ ] A location with a stock item `onHand = 3` returns `occupied = true`, `stockItemCount = 1`.
- [ ] A location whose only stock item has `onHand = 0` returns `occupied = false` with all counts `0`.
- [ ] A `QUARANTINE` location holding one `AWAITING_DECISION` lot returns `occupied = true`, `quarantineLotCount = 1`; after the lot is `DISPOSED`, or after its return goods are picked, it returns `quarantineLotCount = 0`.
- [ ] A location holding a SERIALIZED unit in status `AVAILABLE` returns `inventoryUnitCount = 1`.
- [ ] An unknown location ID returns `200` with `occupied = false`.
- [ ] A Manager token for a location outside `warehouse_ids` returns `404`; a `SELLER` or `WAREHOUSE_WORKER` token returns `403`; a `SERVICE` token is accepted.
- [ ] The call writes nothing (no outbox rows).
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
