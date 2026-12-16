# Open and close tasks from inbound shipment events

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-022` |
| Service(s) | `warehouse-service` |
| Actors | system (event handler); inbound-service (producer) |
| Goal | `RECEIVING`, `INSPECTION` and `PUT_AWAY` tasks are created, completed or cancelled as an inbound shipment moves through its flow, and task cards show the shipment context. |

## Preconditions

- inbound-service publishes on `inbound.inbound-shipment.events` (key `shipmentId`, ordered per shipment). Common fields: `shipmentId`, `shipmentNumber`, `sellerId`, `warehouseId`.

## Trigger

Consumption of `InboundShipmentSubmitted`, `InboundShipmentReceived`, `InboundShipmentInspected`, `InboundShipmentCompleted`, `InboundShipmentCancelled`.

## Main flow

Each event is handled in one transaction that first inserts the event ID into `processed_event` (duplicate → skip), upserts the **task source context** for (`INBOUND_SHIPMENT`, `shipmentId`) unless the stored `last_event_at` is newer, and then:

| Event | Task effect | Source context update |
|---|---|---|
| `InboundShipmentSubmitted` | Create `RECEIVING` (source `INBOUND_SHIPMENT`, `sourceId = shipmentId`, `sourceNumber = shipmentNumber`, `sellerId`, `warehouseId`, `created_from_event_id`), then auto-assign (UC-WAREHOUSE-021); `TaskCreated` | status `SUBMITTED`; attributes `expectedArrivalDate`, `packageCount`; lines `{productId, sku, quantity = expectedQuantity}` |
| `InboundShipmentReceived` | Complete `RECEIVING` (`completed_at = receivedAt`, `completed_by_user_id = receivedByUserId`), `TaskCompleted`; create `INSPECTION` + auto-assign, `TaskCreated` | status `RECEIVED`; `hasDiscrepancy`; line quantities = `receivedQuantity` |
| `InboundShipmentInspected` | Complete `INSPECTION` (`inspectedAt`, `inspectedByUserId`); create `PUT_AWAY` + auto-assign **only if** the sum of `acceptedQuantity` > 0 | status `INSPECTED`; line quantities = `acceptedQuantity` |
| `InboundShipmentCompleted` | Complete `PUT_AWAY` (`completedAt`, `completedByUserId` if present, else `NULL`); **no-op if no `PUT_AWAY` task exists** (nothing was accepted, A2) | status `COMPLETED` |
| `InboundShipmentCancelled` | Cancel all open tasks (`UNASSIGNED`, `ASSIGNED`, `IN_PROGRESS`) of the shipment: `status = CANCELLED`, `cancelled_at = cancelledAt`, `cancel_reason` = the event's `reasonCode` if present (staff cancellation, TL-33), otherwise its optional `reason`; `TaskCancelled` per task | status `CANCELLED` |

```mermaid
sequenceDiagram
    participant IN as inbound-service
    participant K as Kafka
    participant W as warehouse-service
    IN--)K: InboundShipmentSubmitted
    K--)W: create RECEIVING, auto-assign, TaskCreated
    IN--)K: InboundShipmentReceived
    K--)W: complete RECEIVING; create INSPECTION
    IN--)K: InboundShipmentInspected
    K--)W: complete INSPECTION; create PUT_AWAY if accepted > 0
    IN--)K: InboundShipmentCompleted
    K--)W: complete PUT_AWAY
```

## Alternative flows

- **A1 — Result event for a task that was not started** (`UNASSIGNED` or `ASSIGNED`): the task is completed anyway; the completing actor comes from the event (assignment is not a lock).
- **A2 — Nothing accepted at inspection:** no `PUT_AWAY` task; the later `InboundShipmentCompleted` finds no task: completing a put away for which no task exists is a **no-op** (no task row, no `TaskCompleted`, no error, not dead-lettered); only the context is updated and the inbox row recorded.
- **A3 — Cancellation of a draft shipment** (no tasks exist) or of an already completed task: no-op for tasks.
- **A4 — Inactive warehouse:** tasks are still created (stay `UNASSIGNED`), completed and cancelled.
- **A5 — Duplicate creation:** a second create for the same (source, type) is a no-op (unique constraint as safety net besides the inbox).

## Error flows

- **E1 — Unknown `warehouseId`** (warehouse row missing): impossible state (warehouse-service owns warehouses and never deletes them) → non-retryable: straight to the dead-letter topic, logged at `ERROR`, nothing changed (TL-9).
- **E1a — Unparseable payload:** non-retryable, DLT + `ERROR` log (TL-9). **Database unavailable:** transient; retried 3 times, then DLT.
- **E2 — Completion/cancel event for a task already `COMPLETED`/`CANCELLED`:** no-op.

## Business rules

- **BR-1:** Tasks are opened and closed only by domain events; there is no complete/cancel REST endpoint.
- **BR-2:** One task per type per source.
- **BR-3:** System actors in `...ByUserId` (`system:<service>`) are stored as `NULL` in `completed_by_user_id`.
- **BR-4:** The source context stores no buyer or personal data.
- **BR-5:** Older events never overwrite newer context (`last_event_at`).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Event | Valid `v1` payload; unknown fields ignored | Unparseable → DLT without retry, `ERROR` log (TL-9) |

## Data created or changed

- `processed_event`, `task_source_context`, `task`, `task_assignment`, `outbox_event`.

## Events published / consumed

- Consumed: the five inbound events above.
- Published: `TaskCreated`, `TaskCompleted` (`completedByUserId`, `completedAt`), `TaskCancelled` (`reason`, `cancelledAt`), plus `TaskAssigned` side effects; consumer activity (notifications); `TaskCompleted`/`TaskCancelled` have no v1 consumer.

## Authorization

- Internal Kafka consumer.

## Audit and traceability

- No audit (system task lifecycle; the business actions are audited by inbound). `created_from_event_id` links each task to its creating event; `traceparent` continues.

## Open decisions

- None.

## Acceptance criteria

- [ ] `InboundShipmentSubmitted` creates exactly one `RECEIVING` task with `sourceNumber = shipmentNumber` and an assignment decision; redelivery creates nothing new.
- [ ] `InboundShipmentReceived` completes `RECEIVING` with `completedByUserId = receivedByUserId` and creates `INSPECTION`.
- [ ] `InboundShipmentInspected` with accepted quantity 0 completes `INSPECTION` and creates no `PUT_AWAY`.
- [ ] `InboundShipmentCompleted` completes `PUT_AWAY`; with no `completedByUserId` the completion actor is empty.
- [ ] `InboundShipmentCompleted` for a shipment without a `PUT_AWAY` task (nothing accepted) creates no task, publishes no `TaskCompleted`, does not fail, and sets the context status to `COMPLETED`.
- [ ] `InboundShipmentCancelled` cancels every open task of the shipment and publishes `TaskCancelled` for each.
- [ ] Completing a never-started task works and publishes `TaskCompleted`.
- [ ] Task cards show shipment number, seller and line summary from the context without calling inbound.
