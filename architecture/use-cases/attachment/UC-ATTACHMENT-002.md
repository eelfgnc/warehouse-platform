# View attachment metadata and download its content

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-ATTACHMENT-002` |
| Service(s) | `attachment-service`, object storage, `frontend` (thumbnails, photo viewer, PDF download) |
| Actors | Seller, Warehouse Worker, Warehouse Manager, Admin |
| Goal | A user who may see a business record can view or download the photos and PDFs referenced by it. |

## Preconditions

- The caller is authenticated with one of the four roles.
- The caller knows the attachment ID (from a shipment, order, lot or adjustment record; for sellers e.g. `packingAttachmentIds` in the seller order detail, PO-2).

## Trigger

- `GET /api/v1/attachments/{attachmentId}` (metadata).
- `GET /api/v1/attachments/{attachmentId}/content` (bytes).

## Main flow

1. The UI shows a record with attachment IDs and requests the metadata.
2. The service loads the attachment with status `UPLOADED` or `LINKED`; for a `SELLER` caller additionally `seller_id = <token seller_id>` **and** either the attachment was uploaded by a seller (`uploaded_by_role = SELLER`) or it is `LINKED` (TL-30).
3. The service returns the metadata: `id`, `fileName`, `contentType`, `sizeBytes`, `checksumSha256`, `createdAt`, `uploadedByRole`, `linked`, `linkedAt`, first reference (`resourceType`, `resourceId`; smallest `linked_at`, ties by ID), `lastValidatedAt`, `version`. Staff and Admin callers also get `uploadedBy` (uploader `sub`).
4. The user opens the file; the UI requests `/content`.
5. The service applies the same access check, reads the object with S3 `GetObject` and streams it with `Content-Type` = stored content type, `Content-Length` = stored size, and `Content-Disposition: inline` carrying the sanitised file name (TL-14).

```mermaid
sequenceDiagram
    actor U as User
    participant G as Gateway
    participant A as attachment-service
    participant S3 as Object storage
    U->>G: GET /api/v1/attachments/{id}
    G->>A: forward (JWT)
    A->>A: load (status UPLOADED/LINKED; SELLER: own seller_id and (own upload or LINKED))
    A-->>U: 200 metadata
    U->>G: GET /api/v1/attachments/{id}/content
    G->>A: forward
    A->>S3: GetObject <sellerId>/<id>
    S3-->>A: bytes
    A-->>U: 200 stream (Content-Type, Content-Disposition)
```

## Alternative flows

- **A1 — Staff caller:** may read any attachment by ID (attachments have no warehouse dimension; IDs are unguessable UUIDv7).
- **A2 — Not yet linked:** `linked = false`; no reference fields.
- **A3 — Seller opens staff-uploaded photos:** a seller may read metadata and content of a staff-uploaded attachment whose `sellerId` is their own **only once it is `LINKED`** (inspection, damage and packing photos; PO-2, TL-30). Linking happens only after the same-seller check against a real shipment, order or lot (UC-ATTACHMENT-004/005), so a staff upload with a mistyped `sellerId` is never readable by that seller.
- **A4 — Staff upload not yet linked:** for a `SELLER` caller it does not exist: `404` for metadata and content (TL-30). Staff and Admins can read it.

## Error flows

- **E1 — Unknown ID, status `UPLOADING` or `DELETED`, or (for sellers) another seller's attachment or a staff upload that is not `LINKED`:** `404` `RESOURCE_NOT_FOUND`.
- **E2 — Object storage unavailable or object missing although the row is readable:** `503` `SERVICE_UNAVAILABLE` (no internal details).
- **E3 — Invalid UUID in path:** `400` `VALIDATION_FAILED`.
- **E4 — Missing/invalid token:** `401`. A caller without one of the four roles: `403`.

## Business rules

- **BR-1:** Sellers see only attachments whose `sellerId` equals their token `seller_id`: their own uploads (`uploadedByRole = SELLER`) in any readable status, and staff uploads (e.g. packing photos; PO-2) only when `LINKED` (TL-30). Unlinked staff uploads are never seller-readable. Sellers see only the uploader's **role**, never a staff user ID.
- **BR-2:** Staff and Admins may read any readable attachment and see the uploader `sub`.
- **BR-3:** Download is proxied through the service (no presigned URLs, no direct storage access from the browser in v1).
- **BR-4:** Attachment metadata never contains warehouse data, seller names, shipment/order/lot numbers.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `attachmentId` | UUID | `400` `VALIDATION_FAILED` |

## Data created or changed

- None.

## Events published / consumed

- None.

## Authorization

| Role | Access |
|---|---|
| `SELLER` | Attachments with own `sellerId`: own uploads (`UPLOADED` or `LINKED`), staff uploads only when `LINKED` (PO-2, TL-30); `uploadedByRole` only |
| `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN` | Any attachment by ID; plus `uploadedBy` |

## Audit and traceability

- Reads are not audited.

## Open decisions

- Resolved: see phase-4-decisions.md TL-14 (`Content-Disposition: inline` with the sanitised file name).
- Resolved: see phase-4-decisions.md PO-2 (sellers can download attachments of their own seller, including packing photos) and TL-30 (staff uploads only after they are linked).

## Acceptance criteria

- [ ] A seller reads metadata of an own attachment and sees `uploadedByRole` but no `uploadedBy`.
- [ ] A worker reads the same attachment and sees `uploadedBy`.
- [ ] A seller can read metadata and content of a packing photo uploaded by a worker for that seller's order once it is `LINKED`.
- [ ] A staff upload with the seller's `sellerId` that is not yet linked (`UPLOADED`) returns `404` to that seller for metadata and content; a worker can read it.
- [ ] A seller can read their own `UPLOADED` (not yet linked) attachment.
- [ ] A seller requesting another seller's attachment gets `404` for metadata and content.
- [ ] A deleted attachment returns `404` for everyone.
- [ ] With object storage unavailable, `/content` of a readable attachment returns `503 SERVICE_UNAVAILABLE` without internal details.
- [ ] A non-UUID `attachmentId` returns `400 VALIDATION_FAILED`.
- [ ] The content response has the stored content type, size and `Content-Disposition: inline` with the file name, and the bytes' SHA-256 equals `checksumSha256`.
- [ ] A linked attachment shows `linked = true` and the first referencing resource type and ID.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
