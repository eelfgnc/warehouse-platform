# Serve product snapshots for read-model backfill

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-CATALOG-006` |
| Service(s) | `catalog-service` |
| Actors | inbound-service, inventory-service, fulfillment-service (system callers with client credentials) |
| Goal | A consumer service can (re)build its product read model when Kafka no longer holds the events (7-day retention) or after a reset. |

## Preconditions

- The caller uses an OAuth2 client-credentials token of its own service client, which carries the realm role `SERVICE` (TL-4).
- The request comes from inside the service network; the gateway never routes `/internal/**`.

## Trigger

A consumer starts a backfill (e.g. on first start, after a DLT incident, or by an operator) → `GET /internal/v1/products?updatedFrom=...&page=...&size=...`.

## Main flow

1. catalog-service validates the client-credentials token and requires the realm role `SERVICE`.
2. It returns products ordered by `updatedAt, id` (ascending), optionally filtered by `updatedFrom` (inclusive).
3. Each item is a `ProductSnapshot` (`productId`, `sellerId`, `sku`, `name`, `barcode`, `trackingMode`, `active`, `trackingModeLocked`, `weightGrams`, `lengthMm`, `widthMm`, `heightMm`, `version`) plus `updatedAt`.
4. The caller pages through all results and upserts each snapshot, keeping the one with the higher `version`.

```mermaid
sequenceDiagram
    participant X as Consumer service
    participant C as catalog-service
    X->>C: GET /internal/v1/products?updatedFrom=T&page=0&size=100 (client credentials)
    C-->>X: 200 page of ProductSnapshot (ordered by updatedAt, id)
    X->>X: upsert by productId if version is newer
```

## Alternative flows

- **A1 — Full backfill:** no `updatedFrom` → all products.
- **A2 — Incremental:** the consumer starts slightly before its last seen `updatedAt` and ignores duplicates by `version`.

## Error flows

- **E1 — Missing/invalid token:** `401 UNAUTHENTICATED`.
- **E2 — Token without the `SERVICE` role (e.g. a seller or staff user token):** `403 ACCESS_DENIED`.
- **E3 — Invalid `updatedFrom` / paging parameters:** `400 VALIDATION_FAILED`.

## Business rules

- **BR-1:** Snapshots across all sellers are returned (service-to-service API, no tenancy filter).
- **BR-2:** The snapshot shape is the same as in the `catalog.product.events` payload; `description` is not included.
- **BR-3:** `updated_at` also changes on system changes (lock, restore), so incremental backfills see them.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `updatedFrom` | ISO-8601 instant | `400 VALIDATION_FAILED` |
| `page`, `size` | api-conventions §6 | `400 VALIDATION_FAILED` |

## Data created or changed

- None in catalog.

## Events published / consumed

- None.

## Authorization

- Realm role `SERVICE` only (one client-credentials client per service; used by inbound, inventory, fulfillment). User tokens are not accepted (TL-4).

## Audit and traceability

- Not audited. Requests carry `traceparent`.

## Open decisions

- Resolved: see phase-4-decisions.md TL-4 (realm role `SERVICE` on one client-credentials client per service).

## Acceptance criteria

- [ ] A service client gets `200` with snapshots ordered by `updatedAt`, `id`.
- [ ] `updatedFrom` returns only products with `updatedAt >= updatedFrom`, including products changed by the tracking-mode lock.
- [ ] The snapshot has exactly the `ProductSnapshot` fields of `events.md`.
- [ ] The path is not reachable through the gateway.
- [ ] A token without the `SERVICE` role (seller or staff user token) gets `403`; no token `401`.
