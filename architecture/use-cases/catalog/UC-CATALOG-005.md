# Lock the tracking mode when an inbound shipment is submitted

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-CATALOG-005` |
| Service(s) | `catalog-service` |
| Actors | system (event handler); inbound-service (event producer) |
| Goal | Every product in a submitted inbound shipment gets its tracking mode locked, with the mode that inbound-service submitted, so QUANTITY/SERIALIZED can no longer change once goods are on their way. |

## Preconditions

- inbound-service published `inbound.InboundShipmentSubmitted.v1` (topic `inbound.inbound-shipment.events`) with `sellerId`, `shipmentId` and `lines[]` (`productId`, `sku`, `trackingMode`, `expectedQuantity`).

## Trigger

catalog-service consumes `InboundShipmentSubmitted`.

## Main flow

1. In one transaction the handler inserts the CloudEvents `id` into `processed_event` (`ON CONFLICT DO NOTHING`); if zero rows were inserted the event is a duplicate and is skipped (A1).
2. It loads all distinct `productId`s of `lines[]` with `seller_id = event sellerId`.
3. For each product:
   - **unlocked, same mode:** set `tracking_mode_locked = true`, `tracking_mode_locked_at = now`, `tracking_mode_locked_by_shipment_id = shipmentId`, `updated_at = now`, `updated_by = NULL` (system), `version + 1`; write `ProductUpdated` with `changedFields = ["trackingModeLocked"]`. No audit entry.
   - **unlocked, different mode** (race with a seller edit): set `tracking_mode` to the **line's** `trackingMode` and lock as above; write `ProductUpdated` with `changedFields = ["trackingMode","trackingModeLocked"]` and audit `TRACKING_MODE_RESTORED` (A2).
   - **already locked, same mode:** no write (A3).
4. Commit. The relay publishes the `ProductUpdated` events; inbound, inventory and fulfillment update their read models.

```mermaid
sequenceDiagram
    participant IN as inbound-service
    participant K as Kafka
    participant C as catalog-service
    participant DB as catalog DB
    IN--)K: InboundShipmentSubmitted (lines with trackingMode)
    K--)C: consume
    C->>DB: BEGIN; INSERT processed_event (dedupe)
    C->>DB: SELECT products WHERE id = ANY(ids) AND seller_id = event.sellerId
    loop each product
        alt unlocked
            C->>DB: lock (restore mode if different), version+1
            C->>DB: outbox ProductUpdated (+ audit TRACKING_MODE_RESTORED if restored)
        else locked, same mode
            C->>C: no-op
        end
    end
    C->>DB: COMMIT
```

## Alternative flows

- **A1 — Duplicate event:** already in `processed_event` → skipped, nothing changes.
- **A2 — Restore:** the submitted mode is authoritative because inbound validated the shipment against it; the seller's later edit is overwritten and audited.
- **A3 — Product already locked by an earlier shipment:** no change; no event.
- **A4 — Inactive product:** locking does not depend on `active`; it is locked the same way.

## Error flows

- **E1 — Product missing, or belongs to another seller:** impossible state (catalog owns the products and never deletes them; inbound validated the lines against them) → non-retryable: the event goes straight to the dead-letter topic `inbound.inbound-shipment.events.dlt`, logged at `ERROR`; nothing is committed (TL-9).
- **E2 — Already locked but with a different mode:** impossible state (a locked mode never changes) → non-retryable, DLT + `ERROR` log; nothing is committed (TL-9).
- **E2a — Database unavailable:** transient; retried 3 times, then DLT (TL-9).
- **E3 — Optimistic-lock conflict with a concurrent seller `PUT`:** the handler retries and re-reads; the seller's `PUT` may instead get `409 CONCURRENT_MODIFICATION`.

## Business rules

- **BR-1:** The tracking mode is locked when a product appears in any **submitted** inbound shipment (product owner decision). Drafts do not lock.
- **BR-2:** The lock is one-way; there is no unlock.
- **BR-3:** The line's `trackingMode` in the event is authoritative over the current catalog value.
- **BR-4:** A system change sets `updated_by = NULL` and increments `version`; `tracking_mode_locked_at` is the processing time.
- **BR-5:** Processing is idempotent (inbox + "already locked" no-op).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Event products | Exist and belong to the event's `sellerId` | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `processed_event`: one row (purged after 30 days).
- `product`: lock columns, possibly `tracking_mode`, `updated_*`, `version`.
- `outbox_event`: `ProductUpdated` per changed product; audit for restores.

## Events published / consumed

- Consumed: `inbound.InboundShipmentSubmitted.v1`.
- Published: `catalog.ProductUpdated.v1` per changed product (consumers: inbound, inventory, fulfillment).

## Authorization

- No user; Kafka consumer within catalog-service.

## Audit and traceability

- `TRACKING_MODE_RESTORED` (restore only): `actorId = "system:catalog-service"`, `actorRoles = ["SYSTEM"]`, `sellerId`, `resourceType = PRODUCT`, `details` = `previousTrackingMode`, `restoredTrackingMode`, `shipmentId`. Seller-visible.
- A plain lock is not audited. The consumer continues the event's `traceparent`.

## Open decisions

- None.

## Acceptance criteria

- [ ] Consuming a submitted shipment locks every unlocked product of its lines, sets `tracking_mode_locked_by_shipment_id`, increments `version` and publishes `ProductUpdated` with `changedFields = ["trackingModeLocked"]`.
- [ ] If the product's mode differs from the line's mode, the line's mode is restored, `changedFields` contains both fields and audit `TRACKING_MODE_RESTORED` with the system actor is written.
- [ ] Already locked products with matching mode get no write and no event.
- [ ] Delivering the same event twice changes nothing the second time.
- [ ] A product that does not exist or belongs to another seller sends the event to the DLT on the first attempt (no retries), logged at `ERROR`; no partial updates are committed.
- [ ] After the lock, `PUT` with a different tracking mode returns `422 TRACKING_MODE_LOCKED` (UC-CATALOG-003).
