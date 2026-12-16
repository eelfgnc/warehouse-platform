# Clean up orphaned and failed uploads

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ATTACHMENT-006` |
| Service(s) | `attachment-service` (scheduled jobs), object storage |
| Actors | System (scheduler) |
| Goal | Files that were uploaded but never used by a business record, and uploads that never completed, are removed automatically, so storage does not fill with orphans. |

## Preconditions

- The scheduler runs in every instance; the jobs are safe with several instances (`FOR UPDATE SKIP LOCKED`).

## Trigger

A scheduled run (for example every 15 minutes; configurable).

## Main flow

1. **Orphan cleanup.** The job selects, in batches of 100, rows with `status = UPLOADED` that are:
   - never validated (`last_validated_at IS NULL`) and created more than **24 hours** ago; or
   - validated but still unlinked and created more than **7 days** ago.
2. For each selected row, in one transaction: `status = DELETED`, `deleted_at`, `deleted_by = NULL`, `deletion_reason = ORPHAN_CLEANUP`, `updated_by = NULL`; outbox audit `ATTACHMENT_DELETED` with the system actor.
3. **Stale uploads.** The job moves rows with `status = UPLOADING` created more than **1 hour** ago to `DELETED` with `deletion_reason = UPLOAD_FAILED` (`deleted_by = NULL`). Not audited.
4. **Object purge.** For every `DELETED` row with `object_deleted_at IS NULL`, the job calls `DeleteObject` ("not found" counts as success) and sets `object_deleted_at`. Failures are retried in the next run.
5. **Housekeeping.** The job deletes sent outbox rows older than 7 days, inbox rows older than 30 days and idempotency records past `expires_at` (24 h).

```mermaid
sequenceDiagram
    participant J as Cleanup job
    participant DB as attachment DB
    participant S3 as Object storage
    J->>DB: select UPLOADED orphans (24 h / 7 d) FOR UPDATE SKIP LOCKED
    J->>DB: DELETED (ORPHAN_CLEANUP) + outbox audit (system actor)
    J->>DB: UPLOADING > 1 h -> DELETED (UPLOAD_FAILED)
    J->>DB: select DELETED with object_deleted_at IS NULL
    J->>S3: DeleteObject
    J->>DB: set object_deleted_at
```

## Alternative flows

- **A1 — Link event arrives while the job runs:** the row lock decides: if the link commits first, the row is `LINKED` and no longer a candidate; if the cleanup commits first, the late link event ignores the `DELETED` ID (UC-ATTACHMENT-005 E1).
- **A2 — Object storage unavailable:** metadata deletion still happens; the purge step retries later.

## Error flows

- **E1 — Database error in a batch:** the batch transaction rolls back; the next run picks the rows again.

## Business rules

- **BR-1:** Never-validated unlinked attachments are deleted after **24 hours**; validated but unlinked attachments after **7 days** (covers a slow or stalled event path).
- **BR-2:** `LINKED` attachments are never deleted by the job.
- **BR-3:** Each orphan deletion is audited as `ATTACHMENT_DELETED` (seller upload) or `STAFF_ATTACHMENT_DELETED` (staff upload, not seller-visible, TL-37) with `actorId = "system:attachment-service"`, `actorRoles = ["SYSTEM"]`.
- **BR-4:** Failed uploads (`UPLOAD_FAILED`) are not audited, because the upload never completed.
- **BR-5:** Rows are kept as tombstones indefinitely; only the bytes are removed.
- **BR-6:** Periods and schedule are configuration properties with the defaults above.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| — | No user input | — |

## Data created or changed

- `attachment`: status, deletion columns, `object_deleted_at`.
- Object storage: objects deleted.
- `outbox_event`: audit events; purges of `outbox_event`, `processed_event`, `idempotency_record`.

## Events published / consumed

- Published: `audit.AuditRecorded.v1` (`ATTACHMENT_DELETED`, system actor).

## Authorization

- Not applicable (scheduled job).

## Audit and traceability

- Audit `ATTACHMENT_DELETED`: system actor, `sellerId` = attachment's seller, resource `ATTACHMENT` / ID, `details`: `deletionReason = ORPHAN_CLEANUP`, `validated` (true if the 7-day rule applied). Seller-visible as role `SYSTEM`.

## Open decisions

- None.

## Acceptance criteria

- [ ] An `UPLOADED`, never validated attachment created 25 hours ago is `DELETED` (`ORPHAN_CLEANUP`) after a run, with an audit event by `system:attachment-service` and `validated = false`.
- [ ] A validated, unlinked attachment created 2 days ago is kept; one created 8 days ago is deleted with `validated = true`.
- [ ] A `LINKED` attachment created 30 days ago is kept.
- [ ] An `UPLOADING` row older than 1 hour becomes `DELETED` (`UPLOAD_FAILED`) without an audit event.
- [ ] Objects of deleted rows are removed and `object_deleted_at` is set; when storage is down, the next run completes the purge.
- [ ] Two job instances running at the same time do not delete or audit the same row twice.
