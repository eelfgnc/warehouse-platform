# Upload an attachment

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ATTACHMENT-001` |
| Service(s) | `attachment-service`, object storage (MinIO via S3 API), `frontend` (upload component used by inspection, packing, damage adjustment screens) |
| Actors | Seller, Warehouse Worker, Warehouse Manager, Admin |
| Goal | A photo or PDF is stored once and gets an attachment ID that any workflow (inspection, packing, damage adjustment) can reference. |

## Preconditions

- The caller is authenticated with one of the roles `SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`.
- A `SELLER` caller has a `seller_id` claim.
- The object storage bucket of the environment exists.

## Trigger

`POST /api/v1/attachments` as `multipart/form-data` with one file part named `file` and, for staff, a `sellerId` form field (TL-14). `Idempotency-Key` accepted (not required).

## Main flow

1. The user selects a file (e.g. a damage photo during inspection).
2. The service resolves the owning seller: `SELLER` → token `seller_id`; staff → the request's `sellerId` (the seller whose shipment, order or stock the file belongs to).
3. The service receives the whole file and checks it:
   - size between 1 byte and 10 MiB (10,485,760 bytes);
   - the content type **detected from the leading bytes** is one of `image/jpeg`, `image/png`, `image/webp`, `application/pdf` and matches the declared type;
   - computes SHA-256 and size; sanitises the file name (path segments and control characters removed).
4. If an `Idempotency-Key` is present, the service checks it (BR-8).
5. **Transaction 1:** insert the `attachment` row with status `UPLOADING`, `object_key = <sellerId>/<attachmentId>`, `uploaded_by_role` (`ADMIN` wins over other roles), `created_by` = caller `sub`.
6. The service stores the bytes with S3 `PutObject` (content type, length, checksum). No user file name goes into the key or object metadata.
7. **Transaction 2:** status `UPLOADED`, `stored_at`; outbox audit event `ATTACHMENT_UPLOADED` (seller upload) or `STAFF_ATTACHMENT_UPLOADED` (staff or Admin upload, TL-37); idempotency record completed.
8. The service returns `201 Created`, `Location: /api/v1/attachments/{attachmentId}` and the metadata (UC-ATTACHMENT-002).
9. The client later passes the ID to a business request (inspection, pack, damaged adjustment), which validates it (UC-ATTACHMENT-004) and later links it (UC-ATTACHMENT-005).

```mermaid
sequenceDiagram
    actor U as User
    participant G as Gateway
    participant A as attachment-service
    participant S3 as Object storage (S3 API)
    U->>G: POST /api/v1/attachments (multipart: file, sellerId)
    G->>A: forward (JWT)
    A->>A: resolve seller, check size + sniffed type, SHA-256
    A->>A: tx1: attachment UPLOADING
    A->>S3: PutObject <sellerId>/<attachmentId>
    alt stored
        S3-->>A: OK
        A->>A: tx2: UPLOADED, outbox audit ATTACHMENT_UPLOADED
        A-->>U: 201 Created + Location + metadata
    else storage error
        S3-->>A: error
        A->>A: DELETED (UPLOAD_FAILED), no audit
        A-->>U: 503 SERVICE_UNAVAILABLE
    end
```

## Alternative flows

- **A1 — Same file uploaded twice:** two independent attachments with different IDs (no deduplication by checksum).
- **A2 — Replay with the same `Idempotency-Key` and the same seller, file name and content hash:** the stored `201` response is returned; no second object.
- **A3 — Process crash between transaction 1 and 2:** the row stays `UPLOADING` and is cleaned up after 1 hour (UC-ATTACHMENT-006).

## Error flows

- **E1 — File larger than 10 MiB:** `413` `FILE_TOO_LARGE` (the gateway's body limit is slightly above 10 MiB, so the service answers for anything just above the limit).
- **E2 — Type not allowed, or sniffed type differs from the declared type:** `415` `UNSUPPORTED_MEDIA_TYPE`; no row written.
- **E3 — Empty file or missing file part:** `422` `VALIDATION_FAILED` (`errors[].field = "file"`).
- **E4 — Staff caller without `sellerId`:** `422` `SELLER_ID_REQUIRED`.
- **E5 — Seller caller sends a `sellerId` different from the token:** `422` `VALIDATION_FAILED`.
- **E6 — Object storage error:** `503` `SERVICE_UNAVAILABLE`; the row becomes `DELETED` with reason `UPLOAD_FAILED` (`deleted_by` = caller); the idempotency record is deleted; no audit.
- **E7 — Same key, different request:** `422` `IDEMPOTENCY_KEY_REUSED`; key in progress: `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- **E8 — Missing/invalid token:** `401`. A caller without any of the four roles: `403`.
- **E9 — File name longer than 255 characters after sanitising:** `422` `VALIDATION_FAILED` (`errors[].field = "file"`); the name is never truncated (TL-14).

## Business rules

- **BR-1:** Allowed types: JPEG, PNG, WebP, PDF only. Videos are out of scope in v1.
- **BR-2:** Maximum size 10 MiB = 10,485,760 bytes; empty files are rejected.
- **BR-3:** The content type is decided from the file's bytes, never from the file name or the client header alone.
- **BR-4:** The object key is always `<sellerId>/<attachmentId>`; never derived from the user's file name. One bucket per environment.
- **BR-5:** Every attachment belongs to exactly one seller. Staff must name the seller; the service does not verify that the seller exists (a wrong ID only produces an attachment that fails validation and is cleaned up after 24 hours).
- **BR-6:** The checksum is SHA-256 computed by the server; clients do not send one.
- **BR-7:** The row is committed before the bytes are written, so there is never an untracked object.
- **BR-8:** `Idempotency-Key` is optional; scope caller `sub` + key, 24 h; the request hash covers `sellerId`, sanitised file name and file SHA-256; only `201` responses are stored.
- **BR-9:** Attachments carry no warehouse data.
- **BR-10:** A new attachment is unlinked; if it is never validated it is deleted after 24 hours, if validated but never linked after 7 days (UC-ATTACHMENT-006).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `file` | Present, size 1 B – 10 MiB | `422` `VALIDATION_FAILED` / `413` `FILE_TOO_LARGE` |
| `file` content | Sniffed type in allowed list and equal to declared type | `415` `UNSUPPORTED_MEDIA_TYPE` |
| File name | Sanitised; 1–255 characters after sanitising; longer names are rejected, not truncated | `422` `VALIDATION_FAILED` |
| `sellerId` (staff) | Required UUID | `422` `SELLER_ID_REQUIRED` |
| `sellerId` (seller) | Absent or equal to token `seller_id` | `422` `VALIDATION_FAILED` |
| `Idempotency-Key` | Optional, max 64 | `422` `IDEMPOTENCY_KEY_REUSED` on reuse |

## Data created or changed

- `attachment`: new row (`UPLOADING` → `UPLOADED`, or → `DELETED`/`UPLOAD_FAILED`).
- Object storage: new object.
- `outbox_event`: audit event. `idempotency_record` if a key was sent.

## Events published / consumed

- Published: `audit.AuditRecorded.v1` (`ATTACHMENT_UPLOADED`). No domain events in v1.

## Authorization

- `SELLER`: uploads for own seller only.
- `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`: upload for any seller (must pass `sellerId`).

## Audit and traceability

- Seller upload: audit `ATTACHMENT_UPLOADED`: actor = uploader `sub` + roles, `sellerId`, resource `ATTACHMENT` / attachment ID, `details`: `contentType`, `sizeBytes`, `fileName`; never `warehouseId`. Seller-visible (role only).
- Staff or Admin upload: audit `STAFF_ATTACHMENT_UPLOADED` with the same fields; **not** seller-visible (TL-37). A staff upload becomes visible to the seller only through the resource it is linked to (inspection, adjustment/lot or packing, each with its own seller-visible audit), so a staff upload under a wrong `sellerId` leaves no trace in that seller's activity list.
- Failed uploads are not audited.

## Open decisions

- Resolved: see phase-4-decisions.md TL-3 (`413 FILE_TOO_LARGE` and `415 UNSUPPORTED_MEDIA_TYPE` are allowed statuses in api-conventions).
- Resolved: see phase-4-decisions.md TL-14 (multipart fields `file`, `sellerId`; sanitised file names longer than 255 characters are rejected).

## Acceptance criteria

- [ ] A seller uploading a 2 MB JPEG gets `201`, a `Location` header, metadata with `contentType = image/jpeg`, correct `sizeBytes` and `checksumSha256`, and the object exists at `<sellerId>/<attachmentId>`.
- [ ] A worker uploading without `sellerId` gets `422 SELLER_ID_REQUIRED`.
- [ ] A file of 10,485,761 bytes gets `413 FILE_TOO_LARGE`; a file of exactly 10,485,760 bytes is accepted.
- [ ] A PNG renamed to `.pdf` and declared `application/pdf` gets `415 UNSUPPORTED_MEDIA_TYPE`; an `.exe` gets `415`.
- [ ] When object storage is down, the response is `503`, the row is `DELETED` with `UPLOAD_FAILED`, and no audit event exists.
- [ ] An `ATTACHMENT_UPLOADED` audit event is written in the same transaction as the `UPLOADED` status for a seller upload; a worker upload writes `STAFF_ATTACHMENT_UPLOADED` instead, which does not appear in the seller's activity list (UC-ACTIVITY-002).
- [ ] A file whose sanitised name is longer than 255 characters gets `422 VALIDATION_FAILED`.
- [ ] Repeating with the same `Idempotency-Key` and the same file returns the same attachment ID; the same key while the first request is still running returns `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
