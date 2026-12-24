# Submit a seller application

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-001` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Applicant (a self-registered Keycloak user with **no role**) |
| Goal | The applicant's company data is stored as a `PENDING` application that an Admin can review. |

## Preconditions

- The user registered on the Keycloak self-registration page (username, e-mail, name and password). The account is enabled but has **no realm role** and no `seller_id` attribute (services README, boundary decision B4).
- The user is logged in; the access token is valid and carries `sub` and (normally) `email`.
- The user has no `PENDING` application, no `APPROVED` application and is not linked to a `seller` record.

## Trigger

The applicant fills in the application form in the SPA and clicks "Submit" → `POST /api/v1/seller-applications`.

## Main flow

1. The SPA sends `POST /api/v1/seller-applications` with the body: `companyName`, `contactName`, `phone`, `address` (`line1`, `line2`, `city`, `postalCode`, `region`, `country`), optional `taxNumber`. An `Idempotency-Key` header may be sent.
2. The gateway validates the token and routes to seller-service.
3. seller-service validates the token again (resource server) and checks that the caller holds **no role** (BR-1).
4. seller-service validates the body (see Validations).
5. In one transaction seller-service:
   1. checks that the caller (`sub`) has no `APPROVED` application and no `seller` row with `keycloak_user_id = sub` (else E3);
   2. checks that the caller has no `PENDING` application (else E4);
   3. inserts a `seller_application` row: new UUIDv7 `id`, `applicant_user_id = sub`, `applicant_email` = the token's `email` claim, the submitted data, `status = PENDING`, `submitted_at = now`;
   4. writes `seller.SellerApplicationSubmitted.v1` and the audit event `SELLER_APPLICATION_SUBMITTED` to `outbox_event`;
   5. completes the idempotency record if a key was sent.
6. seller-service returns `201 Created`, `Location: /api/v1/seller-applications/{applicationId}` and the application (status `PENDING`).
7. The SPA shows the "Application pending" page (see UC-SELLER-002).
8. activity-service consumes `SellerApplicationSubmitted` and notifies all Admins ("New seller application"; activity module).

```mermaid
sequenceDiagram
    actor U as Applicant
    participant G as Gateway
    participant S as seller-service
    participant DB as seller DB
    participant K as Kafka
    U->>G: POST /api/v1/seller-applications (company data)
    G->>S: forward (token)
    S->>S: validate token, caller has no role, validate body
    S->>DB: BEGIN; check no APPROVED / seller / PENDING for sub
    S->>DB: INSERT seller_application (PENDING, applicant_email from token)
    S->>DB: INSERT outbox_event (SellerApplicationSubmitted, audit)
    S->>DB: COMMIT
    S-->>U: 201 Created + Location (status PENDING)
    S--)K: relay: seller.SellerApplicationSubmitted.v1, audit.AuditRecorded.v1
```

## Alternative flows

- **A1 — Reapplication after rejection:** the caller's latest application is `REJECTED`. The checks in step 5 pass (a rejected application blocks nothing) and a **new** row is inserted; the rejected row is not changed.
- **A2 — Idempotent replay:** the same `Idempotency-Key` with the same body within 24 hours returns the stored `201` response (same `applicationId`, same `Location`) without inserting another row or publishing another event.
- **A3 — Token without `email` claim:** the application is stored with `applicant_email = NULL` (not expected, because self-registration requires an e-mail).

## Error flows

- **E1 — Not authenticated:** missing, invalid or expired token → `401 UNAUTHENTICATED`.
- **E2 — Caller holds a role:** a caller with `ADMIN`, `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` → `403 ACCESS_DENIED`. A caller with `SELLER` is answered by E3.
- **E3 — Already a seller:** the caller holds the `SELLER` role, or has an `APPROVED` application or a linked `seller` row (also during the short window before the `SELLER` role is synced) → `409 ALREADY_A_SELLER`; nothing is written.
- **E4 — Application already pending:** the caller already has a `PENDING` application → `409 APPLICATION_ALREADY_PENDING`. A unique-index violation on insert caused by a concurrent submit is translated to the same response.
- **E5 — Validation failed:** → `422 VALIDATION_FAILED` with one `errors[]` entry per invalid field.
- **E6 — Malformed request:** invalid JSON or wrong JSON types → `400 MALFORMED_REQUEST`.
- **E7 — Idempotency key reused** with a different body → `422 IDEMPOTENCY_KEY_REUSED`; same key while the first request is still running → `409 IDEMPOTENCY_KEY_IN_PROGRESS`.

## Business rules

- **BR-1:** This endpoint (and `GET /seller-applications/me`, UC-SELLER-002) are the only endpoints in the system that accept a token **without any role**.
- **BR-2:** The applicant is identified only by the token's `sub`. `applicantEmail` is copied from the token's `email` claim and is never taken from the request body. It is a snapshot and is not updated later.
- **BR-3:** A user may have several applications over time, but at most **one** `PENDING` application.
- **BR-4:** No application may be submitted once the user has an `APPROVED` application or is linked to a seller.
- **BR-5:** A rejected applicant may submit a new application at any time (no waiting period).
- **BR-6:** Submitted data is immutable; there is no endpoint to edit or withdraw an application.
- **BR-7:** "Country" is the address country (one value, ISO 3166-1 alpha-2).
- **BR-8:** Company name and tax number are **not** unique across applications or sellers.
- **BR-9:** Applications are kept indefinitely in v1 (including rejected ones).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `companyName` | Required, not blank after trim, max 200 characters | `422 VALIDATION_FAILED` |
| `contactName` | Required, not blank after trim, max 200 | `422 VALIDATION_FAILED` |
| `phone` | Required, E.164: `+` followed by 2–15 digits, first digit 1–9 (`^\+[1-9][0-9]{1,14}$`) | `422 VALIDATION_FAILED` |
| `address.line1` | Required, not blank, max 200 | `422 VALIDATION_FAILED` |
| `address.line2` | Optional, max 200 | `422 VALIDATION_FAILED` |
| `address.city` | Required, not blank, max 100 | `422 VALIDATION_FAILED` |
| `address.postalCode` | Optional, max 20 | `422 VALIDATION_FAILED` |
| `address.region` | Optional, max 100 | `422 VALIDATION_FAILED` |
| `address.country` | Required, upper-case ISO 3166-1 alpha-2, must be an assigned code | `422 VALIDATION_FAILED` |
| `taxNumber` | Optional, max 50 | `422 VALIDATION_FAILED` |
| `applicantEmail`, `status`, `id` in the body | Not part of the request schema; never used | — |
| Body | Valid JSON with correct types | `400 MALFORMED_REQUEST` |

## Data created or changed

- `seller_application`: one new row (`PENDING`).
- `outbox_event`: `seller.SellerApplicationSubmitted.v1` (topic `seller.seller-application.events`, key `applicationId`, **no** `sellerid` extension) and `audit.AuditRecorded.v1` (topic `audit.events`).
- `idempotency_record`: created/completed when a key was sent (24 h retention).

## Events published / consumed

- Published: `seller.SellerApplicationSubmitted.v1` — payload `applicationId`, `applicantUserId`, `companyName`, `country`, `submittedAt`. Consumer: activity-service (notifies all Admins).
- Consumed: none.

## Authorization

- Authenticated user with **no role** only.
- Users with `ADMIN`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` → `403`.
- Users with `SELLER` → `409 ALREADY_A_SELLER` (TL-18).

## Audit and traceability

- Audit action `SELLER_APPLICATION_SUBMITTED`: `actorId` = applicant `sub`, `actorRoles` = `[]`, no `sellerId`, `resourceType` = `SELLER_APPLICATION`, `resourceId` = `applicationId`, `details` = `companyName`, `country`. Not seller-visible.
- `X-Correlation-Id` on the response; the `traceparent` is stored in the outbox CloudEvent.

## Open decisions

- Resolved: see phase-4-decisions.md TL-18 (a `SELLER` caller gets `409 ALREADY_A_SELLER`).
- Resolved: see phase-4-decisions.md TL-1 (body field rules, including "required", → `422 VALIDATION_FAILED`).
- Resolved: see phase-4-decisions.md TL-2 (`409 IDEMPOTENCY_KEY_IN_PROGRESS`).

## Acceptance criteria

- [ ] A role-less user submitting a valid application gets `201`, a `Location` header and status `PENDING`; a `seller_application` row exists with `applicant_user_id = sub` and `applicant_email` = token `email`.
- [ ] An `applicantEmail` sent in the body is ignored; the stored value comes from the token.
- [ ] `SellerApplicationSubmitted` (without `sellerid` extension) and audit `SELLER_APPLICATION_SUBMITTED` are in the outbox in the same transaction as the row; if the transaction rolls back, neither exists.
- [ ] A second submit while one is `PENDING` returns `409 APPLICATION_ALREADY_PENDING`; two concurrent submits create exactly one row.
- [ ] After a rejection the same user can submit again and gets a new `applicationId`.
- [ ] After an approval (even before the Keycloak sync succeeded) a submit returns `409 ALREADY_A_SELLER`; a caller holding `SELLER` also gets `409 ALREADY_A_SELLER`.
- [ ] Each validation rule in the table returns `422 VALIDATION_FAILED` with the field path in `errors[]`; invalid JSON returns `400 MALFORMED_REQUEST`.
- [ ] Replaying with the same `Idempotency-Key` and body returns the same response and no new row; a different body with the same key returns `422 IDEMPOTENCY_KEY_REUSED`; the same key while the first request is still running returns `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Callers with `ADMIN`, `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER` get `403`; missing/invalid credentials get `401`.
