# attachment-service

Stores and serves photos and PDFs for any workflow and owns their metadata (ADR-0011). Bytes live in object storage (MinIO locally, S3 API only).

| Item | Value |
|---|---|
| Base package | `com.wfp.attachment` |
| Host port (IDE) | 8087 |
| Database / roles | `attachment`; roles `attachment_owner` (migrations) and `attachment_app` (runtime) (ADR-0018) |
| Object storage | One bucket per environment; key `<sellerId>/<attachmentId>` (ADR-0011) |
| Public path prefix | `/api/v1/attachments` |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`.

## Responsibilities

- Accept uploads (multipart; JPEG, PNG, WebP, PDF; max 10 MiB, ADR-0018) through the gateway. Compute checksum and size, store bytes via the S3 API, and keep metadata.
- Serve metadata and content with tenancy enforcement (proxied download, ADR-0011). Sellers may read attachments whose owning seller is their own: their own uploads in any readable status, and staff-uploaded photos such as packing photos (phase-4 PO-2) **only once they are `LINKED`** to a resource of that seller; unlinked staff uploads are never seller-readable (phase-4 TL-30). Sellers see the uploader's **role** only, never a staff user ID.
- Validate attachment references for other services (exist, same seller, not deleted). Each successful validation records `lastValidatedAt`.
- Track whether an attachment is **linked**: domain events that reference attachment IDs mark them linked, with reference types `INBOUND_SHIPMENT`, `FULFILLMENT_ORDER` and `QUARANTINE_LOT`.
- **Cleanup job** deletes unlinked attachments:
  - **validated but unlinked**: after **7 days** (covers a slow event path);
  - **never validated**: after **24 hours**.

  Each deletion writes an `ATTACHMENT_DELETED` audit event with the system actor `system:attachment-service` (ADR-0018).

## Not responsible for

- What an attachment means (inspection damage photo, packing photo): the referencing service stores the ID in its own record.
- Videos and presigned URLs (later, ADR-0011).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Attachment | ID (UUIDv7), owning seller, original file name, content type, size, checksum, uploader (`sub` and role), created at, last validated at, linked flag (with first referencing resource type and ID). Never carries warehouse data. |

## REST API

| Method | Path | Description | Roles |
|---|---|---|---|
| POST | `/api/v1/attachments` | Upload one file (multipart). Sellers upload for themselves; staff must pass `sellerId` (the seller whose shipment, order or stock the photo belongs to). `Idempotency-Key` accepted (not required) | Seller, Worker, Manager, Admin |
| GET | `/api/v1/attachments/{attachmentId}` | Metadata. Seller callers get the uploader role only; staff also get the uploader user ID | Seller (own uploads; staff uploads only when `LINKED`, TL-30), Worker, Manager, Admin |
| GET | `/api/v1/attachments/{attachmentId}/content` | Download bytes (`Content-Type` and `Content-Disposition: inline` set) | Seller (own `sellerId`: own uploads; staff uploads only when `LINKED`, TL-30), Worker, Manager, Admin |
| DELETE | `/api/v1/attachments/{attachmentId}` | Delete an **unlinked** attachment (`409` if linked) | Uploader, Admin |

Attachments have no warehouse dimension, so staff can read any attachment by ID; IDs are unguessable UUIDs. The validation call ensures a staff member can only link an attachment of the same seller as the shipment or order.

### Internal API

| Method | Path | Description | Caller |
|---|---|---|---|
| POST | `/internal/v1/attachment-validations` | Body: `sellerId`, attachment IDs (max **100** per call, phase-4 decision TL-12; more → `422 VALIDATION_FAILED`). Returns which are valid (exist, same seller, not deleted); records `lastValidatedAt` | inbound, fulfillment, inventory (user token forwarded) |

## Events

Published: none in v1.

Consumed:

| Event | From | Reaction |
|---|---|---|
| `InboundShipmentInspected` | inbound | Mark referenced attachment IDs linked (`INBOUND_SHIPMENT`) |
| `FulfillmentOrderPacked` | fulfillment | Mark referenced attachment IDs linked (`FULFILLMENT_ORDER`) |
| `QuarantineLotCreated` | inventory | Mark referenced attachment IDs linked (`QUARANTINE_LOT`; damage photos of `DAMAGED` adjustments) |

## Dependencies

| Type | Target | Purpose |
|---|---|---|
| Sync outgoing | MinIO via S3 API | Store/read/delete bytes |
| Sync incoming | inbound, fulfillment, inventory | Validation |
| Async | inbound, fulfillment, inventory | Linking |

Read models: none.

## Critical actions (audit)

`ATTACHMENT_UPLOADED`, `ATTACHMENT_DELETED` (by user, or by the cleanup job with actor `system:attachment-service`) for seller uploads. For staff and Admin uploads the same facts are audited as `STAFF_ATTACHMENT_UPLOADED` / `STAFF_ATTACHMENT_DELETED`, which are not seller-visible: a staff upload reaches the seller only through the resource it is linked to (phase-4 decision TL-37).

## Domain error codes

`UNSUPPORTED_MEDIA_TYPE`, `FILE_TOO_LARGE`, `ATTACHMENT_LINKED`, `SELLER_ID_REQUIRED`.
