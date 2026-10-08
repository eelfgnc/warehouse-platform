# attachment-service

Stores and serves photos and PDFs for any workflow and owns their metadata (ADR-0011). Bytes live in object storage (MinIO locally, S3 API only).

| Item | Value |
|---|---|
| Base package | `com.wfp.attachment` |
| Host port (IDE) | 8087 |
| Database / role | `attachment` / `attachment_app` |
| Object storage | One bucket per environment; key `<sellerId>/<attachmentId>` (ADR-0011) |
| Public path prefix | `/api/v1/attachments` |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`.

## Responsibilities

- Accept uploads (multipart; JPEG, PNG, WebP, PDF; max 10 MB) through the gateway. Compute checksum and size, store bytes via the S3 API, and keep metadata.
- Serve metadata and content with tenancy enforcement (proxied download, ADR-0011).
- Validate attachment references for other services (exist, same seller, not deleted).
- Track whether an attachment is **linked**: domain events that reference attachment IDs mark them linked. Unlinked uploads older than 24 hours are deleted by a cleanup job.

## Not responsible for

- What an attachment means (inspection damage photo, packing photo): the referencing service stores the ID in its own record.
- Videos and presigned URLs (later, ADR-0011).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Attachment | ID, owning seller, original file name, content type, size, checksum, uploader (`sub`), created at, linked flag (with first referencing resource type and ID). Never carries warehouse data. |

## REST API

| Method | Path | Description | Roles |
|---|---|---|---|
| POST | `/api/v1/attachments` | Upload one file (multipart). Sellers upload for themselves; staff must pass `sellerId` (the seller whose shipment or order the photo belongs to) | Seller, Worker, Manager, Admin |
| GET | `/api/v1/attachments/{attachmentId}` | Metadata | Seller (own), Worker, Manager, Admin |
| GET | `/api/v1/attachments/{attachmentId}/content` | Download bytes (`Content-Type` and `Content-Disposition` set) | Seller (own), Worker, Manager, Admin |
| DELETE | `/api/v1/attachments/{attachmentId}` | Delete an **unlinked** attachment (`409` if linked) | Uploader, Admin |

Attachments have no warehouse dimension, so staff can read any attachment by ID; IDs are unguessable UUIDs. The validation call ensures a staff member can only link an attachment of the same seller as the shipment or order.

### Internal API

| Method | Path | Description | Caller |
|---|---|---|---|
| POST | `/internal/v1/attachment-validations` | Body: `sellerId`, attachment IDs. Returns which are valid (exist, same seller, not deleted) | inbound, fulfillment (user token forwarded) |

## Events

Published: none in v1.

Consumed:

| Event | From | Reaction |
|---|---|---|
| `InboundShipmentInspected` | inbound | Mark referenced attachment IDs linked |
| `FulfillmentOrderPacked` | fulfillment | Mark referenced attachment IDs linked |

## Dependencies

| Type | Target | Purpose |
|---|---|---|
| Sync outgoing | MinIO via S3 API | Store/read/delete bytes |
| Sync incoming | inbound, fulfillment | Validation |
| Async | inbound, fulfillment | Linking |

Read models: none.

## Critical actions (audit)

`ATTACHMENT_UPLOADED`, `ATTACHMENT_DELETED`.

## Domain error codes

`UNSUPPORTED_MEDIA_TYPE`, `FILE_TOO_LARGE`, `ATTACHMENT_LINKED`, `SELLER_ID_REQUIRED`.
