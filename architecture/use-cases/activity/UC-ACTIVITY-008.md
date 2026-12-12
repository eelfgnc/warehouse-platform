# Purge expired notifications, reminders and inbox rows

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ACTIVITY-008` |
| Service(s) | `activity-service` (scheduled jobs) |
| Actors | System (scheduler) |
| Goal | Notifications, read marks and finished reminders are removed after 90 days; audit entries are never removed. |

## Preconditions

- The jobs run with the app database role `activity_app`.

## Trigger

Daily scheduled run (time configurable).

## Main flow

1. **Notification purge:** delete, in batches, `notification` rows with `created_at < now() - 90 days`. Read marks are deleted by cascade; `scheduled_reminder.notification_id` is set to `NULL`.
2. **Reminder purge:** delete `scheduled_reminder` rows with `status <> 'PENDING'` and `updated_at < now() - 90 days`.
3. **Inbox purge:** delete `processed_event` rows with `processed_at < now() - 30 days`.
4. Audit entries are not touched.

```mermaid
sequenceDiagram
    participant J as Daily job
    participant DB as activity DB
    J->>DB: DELETE notification WHERE created_at < now - 90d (batches, cascade read marks)
    J->>DB: DELETE scheduled_reminder WHERE status <> PENDING AND updated_at < now - 90d
    J->>DB: DELETE processed_event WHERE processed_at < now - 30d
    Note over J,DB: audit_entry: never deleted
```

## Alternative flows

- **A1 — Several instances:** batch deletes are idempotent; running twice deletes nothing more.

## Error flows

- **E1 — Database error:** the batch rolls back; the next run continues.

## Business rules

- **BR-1:** Notifications and their read marks are kept **90 days**.
- **BR-2:** Finished (sent or cancelled) reminders are kept 90 days after finishing; **pending reminders are never purged**.
- **BR-3:** Inbox rows are kept 30 days (ADR-0018); permanent duplicate protection comes from `uq_audit_entry_event_id`, `uq_notification_dedup_key` and `uq_scheduled_reminder_subject`.
- **BR-4:** Audit entries are kept indefinitely; the app role cannot delete them.
- **BR-5:** Retention periods are configuration properties with these defaults.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| — | No user input | — |

## Data created or changed

- Deletes in `notification`, `notification_read`, `scheduled_reminder`, `processed_event`.

## Events published / consumed

- None.

## Authorization

- Not applicable (scheduled job).

## Audit and traceability

- Not audited; the job logs the number of deleted rows per table.

## Open decisions

- None.

## Acceptance criteria

- [ ] A notification created 91 days ago is deleted together with its read marks; one created 89 days ago is kept.
- [ ] A `SENT` reminder finished 91 days ago is deleted; a `PENDING` reminder created 200 days ago is kept.
- [ ] Inbox rows older than 30 days are deleted.
- [ ] No `audit_entry` row is ever deleted by the job.
