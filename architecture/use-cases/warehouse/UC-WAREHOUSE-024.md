# Open and close disposal tasks from quarantine lot events

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-024` |
| Service(s) | `warehouse-service` |
| Actors | system (event handler); inventory-service (producer) |
| Goal | When a seller decides to dispose of a quarantine lot, a `DISPOSAL` task is created and assigned; it is completed when inventory records the disposal. |

## Preconditions

- inventory-service publishes on `inventory.quarantine-lot.events` (key `lotId`). Common lot fields: `lotId`, `lotNumber` (`QL-`), `sellerId`, `warehouseId`, `locationId`, `locationCode`, `productId`, `sku`, `trackingMode`, `quantity`, `units[]`, `sourceType`, `sourceShipmentNumber` (inspection only).

## Trigger

Consumption of `QuarantineDispositionDecided` and `QuarantineLotDisposed`.

## Main flow

| Event | Task effect | Source context update |
|---|---|---|
| `QuarantineDispositionDecided`, `decision = DISPOSE` | Create `DISPOSAL` (source `QUARANTINE_LOT`, `sourceId = lotId`, `sourceNumber = lotNumber`) + auto-assign; `TaskCreated` | status `DISPOSAL_DECIDED`; attributes `decision`, `locationCode`, `sourceShipmentNumber`, `trackingMode`; lines `[{productId, sku, quantity, locationCode, unitCount}]` |
| `QuarantineDispositionDecided`, `decision = RETURN_TO_SELLER` | No task (the return order produces `PICKING`/`PACKING` via fulfillment, UC-WAREHOUSE-023); only the inbox row is written | none |
| `QuarantineLotDisposed` | Complete `DISPOSAL` (`disposedAt`, `disposedByUserId`); `TaskCompleted` | status `DISPOSED` |

Each handler runs in one transaction with the inbox insert.

```mermaid
sequenceDiagram
    participant I as inventory-service
    participant K as Kafka
    participant W as warehouse-service
    I--)K: QuarantineDispositionDecided (DISPOSE)
    K--)W: create DISPOSAL, auto-assign, TaskCreated
    I--)K: QuarantineLotDisposed
    K--)W: complete DISPOSAL, TaskCompleted
```

## Alternative flows

- **A1 — `RETURN_TO_SELLER`:** no task, no context row.
- **A2 — Disposal recorded before the task was started:** completed anyway.

## Error flows

- **E1 — Unknown `warehouseId`:** impossible state (warehouse-service owns warehouses and never deletes them) → non-retryable: straight to the dead-letter topic, logged at `ERROR`, nothing changed (TL-9).
- **E1a — Unparseable payload:** non-retryable, DLT + `ERROR` log (TL-9). **Database unavailable:** transient; retried 3 times, then DLT.
- **E2 — `QuarantineLotDisposed` without a task:** no-op (context upserted).

## Business rules

- **BR-1:** The `returnRecipient` personal data in `QuarantineDispositionDecided` is **never stored** in warehouse-service.
- **BR-2:** Same lifecycle rules as UC-WAREHOUSE-022.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Event | Valid `v1` payload | Unparseable → DLT without retry, `ERROR` log (TL-9) |

## Data created or changed

- `processed_event`, `task_source_context`, `task`, `task_assignment`, `outbox_event`.

## Events published / consumed

- Consumed: `inventory.QuarantineDispositionDecided.v1`, `inventory.QuarantineLotDisposed.v1`.
- Published: `TaskCreated`, `TaskCompleted`, assignment side effects.

## Authorization

- Internal.

## Audit and traceability

- No audit (inventory audits the decision and disposal).

## Open decisions

- **Cancellation of a `DISPOSAL` task:** no event cancels it in v1 (decisions are final). Confirm no cancel path is needed.

## Acceptance criteria

- [ ] A `DISPOSE` decision creates one `DISPOSAL` task with `sourceNumber = lotNumber` and a lot summary (location code, quantity) in the context.
- [ ] A `RETURN_TO_SELLER` decision creates no task and stores no recipient data.
- [ ] `QuarantineLotDisposed` completes the task with the event's actor and time.
- [ ] Duplicate events have no further effect.
