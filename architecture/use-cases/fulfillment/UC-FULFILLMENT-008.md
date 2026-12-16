# Mark picking as started from the warehouse task

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-FULFILLMENT-008` |
| Service(s) | `fulfillment-service` (consumer of warehouse-service events) |
| Actors | System (warehouse-service event, caused by a worker starting the picking task) |
| Goal | When a worker starts the `PICKING` task of an order, the order moves to `PICKING`, after which the seller can no longer cancel it. |

## Preconditions

- The order is `READY_FOR_PICKING`; warehouse-service has created a `PICKING` task for it.

## Trigger

Event `warehouse.TaskStarted.v1` (topic `warehouse.task.events`, key `taskId`). Relevant payload: `taskId`, `taskType`, `warehouseId`, `sellerId`, `sourceType`, `sourceId`, `sourceNumber`, `startedByUserId`, `startedAt`.

## Main flow

1. Inbox check; duplicates skipped.
2. The event has `taskType = PICKING` and `sourceType = FULFILLMENT_ORDER` (otherwise A1).
3. The consumer loads the order `sourceId`; it is `READY_FOR_PICKING`.
4. In one transaction: `status = PICKING`, `picking_task_id = taskId`, `picking_started_at = startedAt`, `picking_started_by = startedByUserId`, `updated_by = NULL` (system), `version + 1`.

```mermaid
sequenceDiagram
    actor W as Worker
    participant WH as warehouse-service
    participant K as Kafka
    participant F as fulfillment-service
    W->>WH: POST /api/v1/tasks/{id}/start
    WH--)K: TaskStarted (PICKING, FULFILLMENT_ORDER)
    K--)F: TaskStarted
    F->>F: inbox; order READY_FOR_PICKING?
    alt yes
        F->>F: tx: status PICKING, task id, started at/by
    else no (PICKED, CANCELLED, ...)
        F->>F: record inbox row, ignore
    end
```

## Alternative flows

- **A1 — Other task type or source type** (e.g. `PACKING`, inbound tasks, `DISPOSAL`): ignored, inbox row recorded.
- **A2 — Order not `READY_FOR_PICKING`:** e.g. already `PICKED` (the pick was confirmed before the task was started, UC-FULFILLMENT-010) or `CANCELLED` (cancel won the race): ignored, inbox row recorded.

## Error flows

- **E1 — Optimistic lock conflict with a concurrent cancel or pick:** transient; the handler retries and re-evaluates (then A2).
- **E2 — Order unknown** (a `PICKING` task with source `FULFILLMENT_ORDER` is created only from this service's `FulfillmentOrderReadyForPicking`, so this is an impossible state): non-retryable, straight to the DLT `warehouse.task.events.dlt`, logged at `ERROR`, nothing changed (TL-9).
- **E3 — Unparseable payload:** non-retryable, DLT + `ERROR` log (TL-9).

## Business rules

- **BR-1:** `PICKING` is set only from `READY_FOR_PICKING`.
- **BR-2:** From `PICKING` on, the seller can no longer cancel; managers and Admins can until `PICKED`.
- **BR-3:** No event and no audit entry are written by fulfillment-service for this transition (the task start itself is warehouse-service's record).
- **BR-4:** The task assignment is not a lock: any in-scope worker or manager may confirm the pick, regardless of who started the task.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `taskType`, `sourceType` | `PICKING` and `FULFILLMENT_ORDER` | Ignored otherwise |
| `sourceId` | Existing order | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `fulfillment_order`: `status`, `picking_task_id`, `picking_started_at`, `picking_started_by`, `updated_at`, `version`.
- `processed_event`.

## Events published / consumed

- Consumed: `warehouse.TaskStarted.v1`.
- Published: none.

## Authorization

- Not applicable (event consumer).

## Audit and traceability

- No audit event from fulfillment-service. `picking_started_by` keeps the worker's `sub` for the staff view.

## Open decisions

- Resolved: see phase-4-decisions.md TL-9 (former A3: an unknown order is an impossible state and is dead-lettered, not ignored).

## Acceptance criteria

- [ ] A `TaskStarted` (`PICKING`, `FULFILLMENT_ORDER`) for a `READY_FOR_PICKING` order sets status `PICKING` and stores task ID, start time and starter.
- [ ] After that, the seller's cancel returns `409 CANCELLATION_NOT_ALLOWED`.
- [ ] A `TaskStarted` for a `CANCELLED` or `PICKED` order changes nothing.
- [ ] `TaskStarted` events of other task types are ignored without error.
- [ ] A duplicate event is processed once.
- [ ] A `TaskStarted` (`PICKING`, `FULFILLMENT_ORDER`) for an unknown order ID goes to the DLT on the first attempt and is logged at `ERROR`.
