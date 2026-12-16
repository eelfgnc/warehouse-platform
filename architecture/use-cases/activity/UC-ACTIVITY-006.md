# Remind the seller of an undecided quarantine lot after 14 days

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-006` |
| Service(s) | `activity-service` (consumer and scheduler); producer: inventory-service |
| Actors | System |
| Goal | If a seller has not decided what to do with a quarantine lot within 14 days, they get exactly one "Decision still needed" notification. |

## Preconditions

- activity-service consumes `inventory.quarantine-lot.events`.

## Trigger

- `inventory.QuarantineLotCreated.v1`: schedule.
- `inventory.QuarantineDispositionDecided.v1`: cancel.
- Scheduler run (e.g. every minute): send due reminders.

## Main flow

1. **Schedule.** In the same transaction as the `QUARANTINE_DECISION_NEEDED` notification (UC-ACTIVITY-004), the consumer inserts a `scheduled_reminder`: `reminder_type = QUARANTINE_DECISION`, `subject_type = QUARANTINE_LOT`, `subject_id = lotId`, `seller_id`, `due_at = createdAt + 14 days`, `status = PENDING`, `payload` = `lotNumber`, `sku`, `quantity`, `sourceShipmentNumber` (seller-safe; no warehouse or location), `created_by_event_id` (`ON CONFLICT (reminder_type, subject_id) DO NOTHING`).
2. **Cancel.** On `QuarantineDispositionDecided` (any decision) the consumer sets the `PENDING` reminder of the lot to `CANCELLED` with `cancelled_at` and `cancelled_by_event_id`. No notification.
3. **Send.** The scheduler selects `PENDING` reminders with `due_at <= now` (`FOR UPDATE SKIP LOCKED`, batches). Per reminder, in one transaction: insert a `QUARANTINE_DECISION_REMINDER` notification for audience `SELLER` (`dedup_key = REMINDER:<reminderId>`, link `QUARANTINE_LOT` / `lotId`, content: "Decision still needed", `lotNumber`, `sku`, `quantity`, `occurred_at = due_at`) and set the reminder `SENT` with `sent_at` and `notification_id`.

```mermaid
sequenceDiagram
    participant I as inventory-service
    participant A as activity-service
    participant J as Reminder scheduler
    actor S as Seller
    I--)A: QuarantineLotCreated
    A->>A: notification DECISION_NEEDED + reminder PENDING (due = createdAt + 14d)
    alt seller decides within 14 days
        I--)A: QuarantineDispositionDecided
        A->>A: reminder CANCELLED
    else no decision
        J->>A: due reminders (SKIP LOCKED)
        A->>A: tx: notification DECISION_REMINDER + reminder SENT
        S->>A: GET /api/v1/notifications
    end
```

## Alternative flows

- **A1 — Decision after the reminder was sent:** no change (`SENT` is final).
- **A2 — Decision event processed before the creation event** (e.g. DLT replay): the handler inserts a `CANCELLED` tombstone reminder, so the later `QuarantineLotCreated` schedules nothing.
- **A3 — Downtime:** overdue reminders are sent at the next scheduler run.

## Error flows

- **E1 — Scheduler and cancel run at the same time:** the row lock (and `version`) serialises them; the reminder is either sent or cancelled, never both.
- **E2 — Database error in the scheduler:** the transaction rolls back; the reminder stays `PENDING` and is retried next run.
- **E3 — Consumed event with `lotId`, `sellerId` or `createdAt` missing, or unparseable:** non-retryable, straight to the DLT `inventory.quarantine-lot.events.dlt`, logged at `ERROR` (TL-9).

## Business rules

- **BR-1:** The delay is 14 days from the lot's business creation time (`createdAt`), not from processing time; configurable (`activity.reminders.quarantine-decision-delay`, default `P14D`).
- **BR-2:** At most one reminder per lot, sent at most once.
- **BR-3:** There is no automatic action on undecided lots; managers see them in inventory-service's ops list.
- **BR-4:** The reminder text contains no warehouse or location data.
- **BR-5:** Any `QuarantineDispositionDecided` (`DISPOSE` or `RETURN_TO_SELLER`) cancels the reminder.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `lotId`, `sellerId`, `createdAt` | Present | No retry; DLT + `ERROR` log (TL-9) |

## Data created or changed

- `scheduled_reminder`: insert, `PENDING` → `SENT` / `CANCELLED`.
- `notification`: insert when sent. `processed_event`.

## Events published / consumed

- Consumed: `inventory.QuarantineLotCreated.v1`, `inventory.QuarantineDispositionDecided.v1`.
- Published: none.

## Authorization

- Not applicable (event consumer / scheduler).

## Audit and traceability

- Not audited.

## Open decisions

- None.

## Acceptance criteria

- [ ] A `QuarantineLotCreated` with `createdAt = T` creates a `PENDING` reminder with `due_at = T + 14 days`.
- [ ] A decision before `due_at` cancels it and no reminder notification is ever created.
- [ ] Without a decision, the scheduler run after `due_at` creates exactly one `QUARANTINE_DECISION_REMINDER` seller notification and sets the reminder `SENT`.
- [ ] Running two scheduler instances in parallel creates only one notification.
- [ ] A decision event processed before the creation event results in no reminder.
- [ ] The reminder notification contains the lot number and SKU and no location code.
