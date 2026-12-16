# Delete an unlinked attachment

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ATTACHMENT-003` |
| Service(s) | `attachment-service`, object storage, `frontend` (remove a photo before submitting a form) |
| Actors | Uploader (any role), Admin |
| Goal | A user removes a file uploaded by mistake before it is used by any business record. |

## Preconditions

- The attachment is `UPLOADED` (not yet linked).
- The caller is its uploader or an Admin.

## Trigger

`DELETE /api/v1/attachments/{attachmentId}` (no body, no `version`).

## Main flow

1. The user removes a photo from a form that has not been submitted yet.
2. The service loads the attachment (status `UPLOADED`/`LINKED`; `SELLER` callers also filtered by `seller_id`).
3. The service checks that the caller is the uploader (`created_by = sub`) or has role `ADMIN`.
4. The attachment is `UPLOADED`.
5. In one transaction (status guard + `@Version`): status `DELETED`, `deleted_at`, `deleted_by = sub`, `deletion_reason = USER_REQUEST`; outbox audit `ATTACHMENT_DELETED`.
6. The service returns `204 No Content`.
7. After commit the service deletes the object (`DeleteObject`, "not found" counts as success) and sets `object_deleted_at`. If that fails, the purge job retries (UC-ATTACHMENT-006).

```mermaid
sequenceDiagram
    actor U as Uploader / Admin
    participant A as attachment-service
    participant S3 as Object storage
    U->>A: DELETE /api/v1/attachments/{id}
    A->>A: load, uploader or ADMIN?, status UPLOADED?
    A->>A: tx: DELETED (USER_REQUEST), outbox audit
    A-->>U: 204
    A->>S3: DeleteObject (after commit)
    A->>A: object_deleted_at
```

## Alternative flows

- **A1 — Race with a link event:** whichever transaction commits first wins. If the link wins, the delete returns `409 ATTACHMENT_LINKED`; if the delete wins, the link event finds `DELETED` and ignores the ID (UC-ATTACHMENT-005).
- **A2 — Object deletion fails after commit:** the attachment is already unreadable and invalid; the purge job removes the bytes later.

## Error flows

- **E1 — Attachment is `LINKED`:** `409` `ATTACHMENT_LINKED`; nothing changes.
- **E2 — Unknown ID, already `DELETED`, still `UPLOADING`, or (for sellers) another seller's attachment or an unlinked staff upload (not seller-readable, TL-30):** `404` `RESOURCE_NOT_FOUND`.
- **E3 — Staff caller who is not the uploader and not Admin:** `403` `ACCESS_DENIED` (see Open decisions). A seller and a `LINKED` staff upload of their own seller (readable per PO-2) gets E1 `409 ATTACHMENT_LINKED`, because only unlinked attachments are deletable.
- **E4 — Missing/invalid token:** `401`.

## Business rules

- **BR-1:** Only **unlinked** attachments can be deleted. Linked attachments are kept indefinitely in v1 (no unlink).
- **BR-2:** Only the uploader or an Admin may delete.
- **BR-3:** Deletion is soft: the row stays as a tombstone (kept indefinitely); the bytes are removed.
- **BR-4:** A deleted attachment is immediately unreadable (`404`) and invalid for validation.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `attachmentId` | UUID | `400` `VALIDATION_FAILED` |
| Status | `UPLOADED` | `409` `ATTACHMENT_LINKED` (if `LINKED`) |
| Caller | Uploader or `ADMIN` | `403` / `404` (seller) |

## Data created or changed

- `attachment`: `status = DELETED`, `deleted_at`, `deleted_by`, `deletion_reason = USER_REQUEST`, `updated_*`, `version`; later `object_deleted_at`.
- Object storage: object deleted.
- `outbox_event`: audit event.

## Events published / consumed

- Published: `audit.AuditRecorded.v1` (`ATTACHMENT_DELETED`).

## Authorization

- Uploader (any of the four roles) for own uploads; `ADMIN` for any attachment.

## Audit and traceability

- Audit `ATTACHMENT_DELETED` for a seller upload, `STAFF_ATTACHMENT_DELETED` (not seller-visible, TL-37) for a staff upload: actor = caller `sub` + roles, `sellerId`, resource `ATTACHMENT` / ID, `details`: `deletionReason = USER_REQUEST`. Seller-visible.

## Open decisions

- The status code for a staff member who can read the attachment but is not its uploader is not specified (`403` vs `404`). This UC uses `403 ACCESS_DENIED`, because staff can already see that the attachment exists.

## Acceptance criteria

- [ ] The uploader deletes an `UPLOADED` attachment: `204`, later `GET` returns `404`, the object is removed and `ATTACHMENT_DELETED` is audited.
- [ ] Deleting a `LINKED` attachment returns `409 ATTACHMENT_LINKED`.
- [ ] A worker deleting another worker's upload gets `403`; an Admin can delete it.
- [ ] A seller deleting another seller's attachment gets `404`.
- [ ] A seller deleting an unlinked staff upload that carries their `sellerId` gets `404` (TL-30).
- [ ] If `DeleteObject` fails, the row is `DELETED` with `object_deleted_at` empty, and the purge job removes the object later.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
