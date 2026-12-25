# Open and close tasks from fulfillment order events

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-WAREHOUSE-023` |
| Service(s) | `warehouse-service` |
| Actors | system (event handler); fulfillment-service (producer) |
| Goal | `PICKING` and `PACKING` tasks are created, completed or cancelled as a fulfillment order (standard or return-to-seller) moves through picking and packing. |

## Preconditions

- fulfillment-service publishes on `fulfillment.fulfillment-order.events` (key `orderId`). Common fields: `orderId`, `orderNumber`, `sellerId`, `orderType` (`STANDARD`, `RETURN_TO_SELLER`), `quarantineLotId` (return only), `warehouseId` (once known).

## Trigger

Consumption of `FulfillmentOrderReadyForPicking`, `FulfillmentOrderPicked`, `FulfillmentOrderPacked`, `FulfillmentOrderCancelled`.

## Main flow

Same transaction pattern as UC-WAREHOUSE-022 (inbox, context upsert for (`FULFILLMENT_ORDER`, `orderId`), task change, outbox):

| Event | Task effect | Source context update |
|---|---|---|
| `FulfillmentOrderReadyForPicking` | Create `PICKING` (`sourceNumber = orderNumber` (`FO-`/`RS-`), `warehouseId` from the event) + auto-assign; `TaskCreated` | status `READY_FOR_PICKING`; attributes `orderType`, `quarantineLotId`; lines from `pickList` `{productId, sku, quantity, locationCode, unitCount}` |
| `FulfillmentOrderPicked` | Complete `PICKING` (`pickedAt`, `pickedByUserId`); create `PACKING` + auto-assign | status `PICKED` |
| `FulfillmentOrderPacked` | Complete `PACKING` (`packedAt`, `packedByUserId`) | status `PACKED` |
| `FulfillmentOrderCancelled` | Cancel open tasks of the order (`cancel_reason` = the event's `reasonCode` if present (fulfillment list `ITEM_NOT_FOUND`, `ITEM_DAMAGED`, `SELLER_REQUEST`, `ADDRESS_ISSUE`, `OTHER`, TL-33, TL-36), otherwise its optional `reason`; `cancelledAt`); `TaskCancelled` | status `CANCELLED` |

```mermaid
sequenceDiagram
    participant F as fulfillment-service
    participant K as Kafka
    participant W as warehouse-service
    F--)K: FulfillmentOrderReadyForPicking
    K--)W: create PICKING, auto-assign
    Note over W: worker starts task (UC-WAREHOUSE-026) -> TaskStarted -> fulfillment
    F--)K: FulfillmentOrderPicked
    K--)W: complete PICKING; create PACKING
    F--)K: FulfillmentOrderPacked
    K--)W: complete PACKING
```

## Alternative flows

- **A1 — Cancel before `ReadyForPicking`** (order on hold or awaiting reservation): no task exists. If the event names no warehouse, only the inbox row is written; otherwise context only.
- **A2 — Cancel in the same moment as a task start:** the task is cancelled even if `IN_PROGRESS` (accepted race; the worker sees it cancelled).
- **A3 — Return-to-seller orders:** handled exactly like standard orders (they are never cancelled by fulfillment).
- **A4 — Non-creating event arrives and no context row exists:** the context row is created from the event's common fields.
- **A5 — Shipping:** `FulfillmentOrderShipped` is not consumed; shipping has no task type.

## Error flows

- **E1 — Unknown `warehouseId`:** impossible state (warehouse-service owns warehouses and never deletes them) → non-retryable: straight to the dead-letter topic, logged at `ERROR`, nothing changed (TL-9).
- **E1a — Unparseable payload:** non-retryable, DLT + `ERROR` log (TL-9). **Database unavailable:** transient; retried 3 times, then DLT.
- **E2 — Result/cancel for a finished or missing task:** no-op.

## Business rules

- **BR-1:** Same rules as UC-WAREHOUSE-022 BR-1 … BR-5.
- **BR-2:** `TaskStarted` of a `PICKING` task is what moves the order to `PICKING` in fulfillment (after which the seller can no longer cancel; fulfillment module).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| Event | Valid `v1` payload | Unparseable → DLT without retry, `ERROR` log (TL-9) |

## Data created or changed

- `processed_event`, `task_source_context`, `task`, `task_assignment`, `outbox_event`.

## Events published / consumed

- Consumed: the four fulfillment events above.
- Published: `TaskCreated`, `TaskCompleted`, `TaskCancelled`, `TaskAssigned`/`TaskUnassigned` side effects.

## Authorization

- Internal.

## Audit and traceability

- No audit; `created_from_event_id`, trace continuation.

## Open decisions

- None.

## Acceptance criteria

- [ ] `ReadyForPicking` creates one `PICKING` task in the event's warehouse with `sourceNumber = orderNumber` and a pick-list summary in the context.
- [ ] `Picked` completes `PICKING` (actor from `pickedByUserId`) and creates `PACKING`.
- [ ] `Packed` completes `PACKING`.
- [ ] `Cancelled` cancels open tasks including `IN_PROGRESS`; a cancel before any task exists changes no task.
- [ ] Duplicate events have no further effect.
