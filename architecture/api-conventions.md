# API Conventions

Binding rules for every REST API exposed through the gateway and between services. Related decisions: ADR-0005 (communication), ADR-0008 (authentication), ADR-0017 (warehouse-scoped staff, warehouses invisible to sellers), ADR-0009 (gateway), ADR-0010 (frontend client), ADR-0012 (correlation). Status: **Approved** together with the phase 1 ADRs.

## 1. General

- JSON (`application/json`, UTF-8) for all request and response bodies; errors use `application/problem+json` (section 5).
- Field names in `camelCase`; enum values in `UPPER_SNAKE_CASE` (e.g. `SERIALIZED`, `AWAITING_PICKING`). Clients must tolerate **unknown enum values and unknown fields** (APIs evolve additively).
- Fields with `null` value are omitted from responses; empty collections are returned as `[]`.
- Identifiers are UUID strings. Business numbers shown to humans (e.g. shipment number) are separate fields.
- Every service publishes an OpenAPI 3 document (springdoc-openapi), committed as `services/<name>-service/openapi.json` (ADR-0010, ADR-0013). Each operation has a stable `operationId` (`listFulfillmentOrders`, `cancelFulfillmentOrder`) and one tag per resource.

## 2. URLs and resources

- Public base path: `/api/v1`. Resource names are **plural nouns in kebab-case**: `/api/v1/inbound-shipments`, `/api/v1/fulfillment-orders/{orderId}`.
- Sub-resources only for true containment: `/api/v1/inbound-shipments/{shipmentId}/packages`.
- Nesting depth at most two levels; otherwise use a top-level resource with a filter.
- State transitions that are not plain field updates are **action sub-resources** using a verb, always `POST`: `POST /api/v1/fulfillment-orders/{orderId}/cancel`, `POST /api/v1/tasks/{taskId}/complete`. The response is the updated resource.
- No trailing slashes, no file extensions, query parameters in `camelCase`.
- Each top-level resource path belongs to exactly one service (assigned in phase 2); the gateway routes by path prefix (ADR-0009).
- Service-to-service endpoints that must not be public use `/internal/v1/...`; the gateway never routes `/internal/**`.
- **Audience-specific path prefixes** (accepted in phase 2, ADR-0017):

  | Prefix | Audience | Content rule |
  |---|---|---|
  | `/api/v1/<resource>` | Seller-facing (also used by staff where the schema fits) | Schemas contain **no warehouse data** (ADR-0017 decision C, section 10) |
  | `/api/v1/ops/<resource>` | Staff / operations views of the same aggregates | May contain warehouse data; always filtered by the caller's `warehouse_ids` (`ADMIN` unrestricted, section 10) |
  | `/internal/v1/...` | Service-to-service only | May contain warehouse data; **not exposed by the gateway** |

## 3. Versioning

- The **major** version is in the path (`/api/v1`). Backward-compatible changes (new optional fields, new endpoints, new enum values) do not change the version.
- A breaking change introduces `/api/v2/<resource>` alongside v1. The old version is marked with `Deprecation` and `Sunset` response headers and removed only after all clients migrated.

## 4. Methods and status codes

| Method | Use | Success |
|---|---|---|
| `GET` | Read a resource or collection | `200 OK` |
| `POST` (collection) | Create | `201 Created` + `Location` header + body |
| `POST` (action) | State transition / command | `200 OK` with updated resource, or `202 Accepted` if processed asynchronously |
| `PUT` | Replace the editable fields of a resource | `200 OK` |
| `DELETE` | Delete / deactivate (if allowed by business rules) | `204 No Content` |

`PATCH` is not used in v1.

| Error status | When |
|---|---|
| `400 Bad Request` | Malformed JSON or wrong JSON types in the body, e.g. a number for an enum field (`MALFORMED_REQUEST`); invalid path parameters (e.g. a non-UUID ID), invalid query parameters and missing/invalid required headers, e.g. a required `Idempotency-Key` (`VALIDATION_FAILED`) |
| `401 Unauthorized` | Missing, invalid or expired token |
| `403 Forbidden` | Authenticated but role not allowed for this operation |
| `404 Not Found` | Resource does not exist, **belongs to another seller, or (for staff) is in a warehouse outside the caller's scope** (never reveal foreign data; ADR-0008, ADR-0017) |
| `409 Conflict` | Optimistic-lock version mismatch; illegal state transition; duplicate business key; idempotency key in progress (`IDEMPOTENCY_KEY_IN_PROGRESS`) |
| `413 Content Too Large` | Uploaded file exceeds the size limit (`FILE_TOO_LARGE`) |
| `415 Unsupported Media Type` | Uploaded file type not allowed (`UNSUPPORTED_MEDIA_TYPE`) |
| `422 Unprocessable Content` | Syntactically valid but violates a validation or business rule, including request-body field rules such as "required" and unknown enum strings (`VALIDATION_FAILED`; e.g. reserving more than available); idempotency key reused with a different body |
| `429 Too Many Requests` | Rate limit exceeded (gateway), with `Retry-After` |
| `500` / `503` | Unexpected error / dependency unavailable; no internal details in the body |

## 5. Error format (RFC 9457 Problem Details)

All errors are `application/problem+json` (Spring `ProblemDetail`):

```json
{
  "type": "urn:wfp:problem:insufficient-stock",
  "title": "Insufficient stock",
  "status": 422,
  "detail": "Requested 5 units of SKU ABC-1 but only 3 are available.",
  "instance": "/api/v1/fulfillment-orders",
  "code": "INSUFFICIENT_STOCK",
  "correlationId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "errors": [
    { "field": "lines[0].quantity", "code": "MAX_EXCEEDED", "message": "must be at most 3" }
  ]
}
```

- `type` is `urn:wfp:problem:<kebab-case-code>`; `code` is the same in `UPPER_SNAKE_CASE` and is **stable** (clients switch on `code`, never on `detail`).
- `errors` is present only for validation problems (`400`/`422`), one entry per field (JSON path style).
- `correlationId` is always present (section 9).
- `detail` is human-readable English and never contains stack traces, SQL or other sellers' data.
- Generic codes: `VALIDATION_FAILED`, `MALFORMED_REQUEST`, `UNAUTHENTICATED`, `ACCESS_DENIED`, `RESOURCE_NOT_FOUND`, `CONCURRENT_MODIFICATION`, `INVALID_STATE_TRANSITION`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_KEY_IN_PROGRESS`, `RATE_LIMITED`, `INTERNAL_ERROR`, `SERVICE_UNAVAILABLE`. Domain codes are defined per service in phase 2.

## 6. Pagination, sorting, filtering

- Collections are always paginated. Query parameters: `page` (0-based, default `0`, max `21474836`), `size` (default `20`, max `100`), `sort=<field>,<asc|desc>` (repeatable; allowed fields documented per endpoint). A value outside these limits returns `400` `VALIDATION_FAILED`. The `page` maximum keeps `page * size` within a 32-bit integer; a page after the last one is an empty page (`200`), not an error.
- Response shape:

```json
{
  "content": [ { "id": "..." } ],
  "page": { "number": 0, "size": 20, "totalElements": 135, "totalPages": 7 }
}
```

  (matches Spring Data's `PagedModel` DTO serialization.)
- Filters are plain query parameters named after the field: `status=AWAITING_PICKING&status=PICKING` (repeat = OR), ranges with `From`/`To` suffixes (`createdFrom`, `createdTo`, inclusive from, exclusive to), free-text search with `q` where supported.
- Cursor-based pagination may be added for very large or streaming lists by a later decision.

## 7. Idempotency and concurrency

- **Idempotency keys:** `POST` requests that create resources or trigger actions **accept** an `Idempotency-Key` header (client-generated UUID). It is **required** where a duplicate would cause real harm — at least creating fulfillment orders and inbound shipments, and stock-changing actions (the list is fixed in phase 2).
  - The server stores key + caller + request hash + response for 24 hours.
  - Same key and same body: the original response is returned again (no second execution).
  - Same key and different body: `422` `IDEMPOTENCY_KEY_REUSED`. Same key while the first request is still running: `409` `IDEMPOTENCY_KEY_IN_PROGRESS`.
  - A missing required key: `400` `VALIDATION_FAILED` (`errors[].field = "Idempotency-Key"`).
- **Optimistic concurrency:** mutable resources expose an integer `version`. `PUT` and action requests that modify the resource include the `version` they are based on; a mismatch returns `409` `CONCURRENT_MODIFICATION`.

## 8. Data formats

| Kind | Format | Example |
|---|---|---|
| Instant (timestamp) | ISO-8601 UTC with `Z`, millisecond precision | `"2026-10-07T14:03:22.123Z"` |
| Calendar date | ISO-8601 date | `"2026-10-07"` |
| Duration | ISO-8601 duration | `"PT48H"` |
| Money | Object with decimal **string** amount and ISO 4217 currency | `{ "amount": "12.50", "currency": "USD" }` |
| Quantity (units) | Integer | `5` |
| Weight / dimensions | Integer in SI base units with the unit in the field name | `"weightGrams": 1250`, `"lengthMm": 300` |
| Country | ISO 3166-1 alpha-2 | `"US"` |
| Phone number | E.164 string | `"+15551234567"` |
| Email | RFC 5322 address string | `"jane@example.com"` |

**Money rules.** v1 has no money fields yet; the first service that adds one implements and tests these rules (the common JSON configuration alone is more lenient today).

- `amount` is a JSON **string** in requests **and** responses, never a JSON number, so no client loses precision.
- Requests: the string matches `^(0|[1-9][0-9]{0,14})(\.[0-9]{1,3})?$`, with at most as many decimals as the currency has (USD 2, JPY 0). No sign, exponent, blanks, leading zeros or thousands separators: `" 12.50"`, `"+5"`, `"-5"` and `"1e3"` are rejected.
- A string that breaks these rules is `422` `VALIDATION_FAILED`; a JSON number is a wrong type, `400` `MALFORMED_REQUEST`.
- Responses always write exactly the currency's number of decimals (`"12.50"`, not `"12.5"`).

Field names for instants end in `At` (`createdAt`, `shippedAt`); for dates in `Date` (`expectedArrivalDate`). Display conversions (time zones, imperial units) are done in the frontend.

## 9. Headers

| Header | Direction | Purpose |
|---|---|---|
| `Authorization: Bearer <JWT>` | request | Access token from the identity provider (ADR-0008) |
| `Idempotency-Key` | request | See section 7 |
| `traceparent` | internal requests, Kafka | W3C Trace Context, created by the gateway, propagated by services (ADR-0012) |
| `X-Correlation-Id` | response | The trace ID of the request; also in every error body and every log line. Clients show it in error messages and bug reports |
| `Location` | response | URL of a created resource |
| `Retry-After` | response | With `429` / `503` |

## 10. Authenticated user, seller and warehouse context

- Services obtain the caller's identity **only from the validated JWT** (each service is an OAuth2 resource server). Identity headers such as `X-User-Id`, `X-Seller-Id` or `X-Warehouse-Id` are never trusted or used.
- Relevant claims: `sub` (user ID; also identifies a staff member), `roles` (`SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`), `seller_id` (only for seller users), `warehouse_ids` (JSON array of warehouse ID strings, only for staff users; ADR-0017).
- **Seller-scoped endpoints** (e.g. `/api/v1/products`) serve sellers and staff with the same URL. For a `SELLER` caller the seller ID comes from the token and is applied to every query and write; any `sellerId` in the request is ignored for reads and rejected (`422`) if it differs on writes. Staff may filter with the `sellerId` query parameter.
- No `/sellers/{sellerId}/...` paths are used for seller-owned data, to avoid confusing token and path identities.
- **Warehouse-scoped data** (data with a warehouse dimension, e.g. inbound shipments, stock, reservations, fulfillment orders, tasks, locations; the list is fixed per service in phase 2), ADR-0017:
  - `ADMIN` callers are unrestricted and need no `warehouse_ids` claim. If a user holds several roles, `ADMIN` wins.
  - For `WAREHOUSE_WORKER` and `WAREHOUSE_MANAGER` callers, every read and write is filtered by `warehouse_ids` taken **only from the token**, never from path, query or body. A missing or empty claim means **no warehouse access** (deny by default).
  - A single resource (read or action) in a warehouse outside the caller's scope returns `404` `RESOURCE_NOT_FOUND`.
  - Collections are always intersected with the caller's scope. A `warehouseId` filter outside the scope returns an empty page (`200`), not an error.
  - The service that owns staff membership checks against its own database (always current); other services rely on the claim, which can lag a membership change by up to the access token lifetime (5 minutes).
  - Data without a warehouse dimension (e.g. products, seller profiles) stays visible to staff as described above.
- **No warehouse data for sellers** (ADR-0017):
  - No schema returned to a `SELLER` caller contains warehouse data: no warehouse ID, code or name, no location, zone or bin, and no per-warehouse breakdown. This also applies to error `detail`, notifications and audit entries shown to sellers.
  - Seller-facing request schemas have no warehouse field; the system chooses the warehouse.
  - The only exception is the receiving warehouse's **shipping address** on an inbound shipment, returned as a plain address value without any warehouse identifier.
  - Seller stock is returned as totals per product across all warehouses. Serialized units may show status but no location.
  - A URL shared by sellers and staff is allowed only if its schema has no warehouse data; otherwise the service offers a separate seller-facing schema or endpoint (designed per service in phase 2), so the generated seller client never contains warehouse types.
  - `/internal/v1/...` APIs and events may carry warehouse IDs.
- Service-to-service calls forward the user's token for user-initiated requests and use a client-credentials token for background work (ADR-0008).
- Personal data of buyers (recipient name, phone, email, address) is returned only to the owning seller and to warehouse staff who need it, and is never written to logs.
