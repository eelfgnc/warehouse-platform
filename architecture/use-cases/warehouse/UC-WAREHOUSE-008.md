# Update a location

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-008` |
| Service(s) | `warehouse-service`, `frontend` |
| Actors | Warehouse Manager (own warehouses), Admin |
| Goal | The code or type of a location is corrected, and inbound/inventory receive the new values. |

## Preconditions

- Caller is a Manager of the location's warehouse, or Admin; caller knows `version`.

## Trigger

`PUT /api/v1/locations/{locationId}` with `code`, `type`, `version`.

## Main flow

1. Validate token, role and body; upper-case `code`.
2. Load the location in scope (else `404`); compare `version` (else `409`).
3. If the code changed, check uniqueness within the warehouse (else `409 DUPLICATE_LOCATION_CODE`).
4. In one transaction: update `code`/`type`, `updated_by`, `version + 1`; write `warehouse.LocationUpdated.v1` and audit `LOCATION_UPDATED`.
5. Return `200`.

```mermaid
sequenceDiagram
    actor M as Manager or Admin
    participant W as warehouse-service
    participant K as Kafka
    M->>W: PUT /api/v1/locations/{id} {code, type, version}
    W->>W: scope, version, uniqueness, update, outbox
    W-->>M: 200 location
    W--)K: LocationUpdated -> inbound, inventory
```

## Alternative flows

- **A1 — Inactive location:** can be updated.
- **A2 — No change** (same `code` and `type`, `version` matches): `200` with the current location; no write, no event, no audit, `version` unchanged (TL-7).

## Error flows

- **E1 — Unknown or out of scope:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Duplicate code:** `409 DUPLICATE_LOCATION_CODE`.
- **E4 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E5 — Worker/Seller:** `403`; no token `401`.

## Business rules

- **BR-1:** Only `code` and `type` are editable; the warehouse never changes; `active` changes only via UC-WAREHOUSE-009.
- **BR-2:** Existing stock at the location is unaffected; inventory shows the new code from its read model.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `code`, `type` | As in UC-WAREHOUSE-006 | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |

## Data created or changed

- `location`; `outbox_event`.

## Events published / consumed

- Published: `warehouse.LocationUpdated.v1` (snapshot). Consumers: inbound, inventory.

## Authorization

- Manager (own warehouses), Admin.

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
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
