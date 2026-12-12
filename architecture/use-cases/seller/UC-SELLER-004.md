# Approve a seller application

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-004` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Admin |
| Goal | A pending application becomes `APPROVED`, a Seller with a new `sellerId` is created, and Keycloak provisioning of the applicant (`seller_id` attribute + `SELLER` role) is queued. |

## Preconditions

- The caller is logged in with role `ADMIN`.
- The application exists and is `PENDING`.
- The Admin has loaded the application and knows its `version` (UC-SELLER-003).

## Trigger

The Admin clicks "Approve" → `POST /api/v1/seller-applications/{applicationId}/approve` with body `{ "version": <n> }`.

## Main flow

1. seller-service validates the token and the `ADMIN` role, and the body.
2. In **one transaction** seller-service:
   1. loads the application `FOR UPDATE`; checks `status = PENDING` (else E2) and `version` (else E3);
   2. sets `status = APPROVED`, `decided_by_user_id = sub`, `decided_at = now`, `version + 1`;
   3. inserts the `seller` row: new UUIDv7 `id` (= `sellerId`), `application_id`, `keycloak_user_id = applicant_user_id`, profile fields copied from the application, `provisioning_status = PENDING`, `created_by = sub`;
   4. inserts a `keycloak_sync_job` (`trigger = APPROVAL`, `status = PENDING`, `attempt_count = 0`, `next_attempt_at = now`, `keycloak_user_id` = applicant);
   5. writes `seller.SellerApplicationApproved.v1` and the audit event `SELLER_APPLICATION_APPROVED` to the outbox;
   6. completes the idempotency record if a key was sent.
3. seller-service returns `200` with the updated application (status `APPROVED`, `sellerId`, `provisioningStatus = PENDING`).
4. Asynchronously the Keycloak sync worker sets `seller_id` and grants `SELLER` (UC-SELLER-006).
5. activity-service consumes `SellerApplicationApproved` and notifies the applicant (activity module).
6. The applicant gets `SELLER` and `seller_id` in the next token after the sync succeeds (login or token refresh).

```mermaid
sequenceDiagram
    actor A as Admin
    participant G as Gateway
    participant S as seller-service
    participant DB as seller DB
    participant K as Kafka
    A->>G: POST /seller-applications/{id}/approve {version}
    G->>S: forward
    S->>DB: BEGIN; SELECT application FOR UPDATE (PENDING, version)
    S->>DB: UPDATE application APPROVED
    S->>DB: INSERT seller (provisioning PENDING)
    S->>DB: INSERT keycloak_sync_job (APPROVAL)
    S->>DB: INSERT outbox (SellerApplicationApproved, audit)
    S->>DB: COMMIT
    S-->>A: 200 APPROVED, sellerId, provisioningStatus PENDING
    S--)K: relay events
    Note over S: sync worker pushes seller_id + SELLER to Keycloak (UC-SELLER-006)
```

## Alternative flows

- **A1 — Idempotent replay:** same `Idempotency-Key` and body → stored `200` response, no second seller or job.

## Error flows

- **E1 — Unknown application:** → `404 RESOURCE_NOT_FOUND`.
- **E2 — Not pending:** the application is `APPROVED` or `REJECTED` → `409 APPLICATION_NOT_PENDING`; nothing changes.
- **E3 — Version mismatch:** → `409 CONCURRENT_MODIFICATION`.
- **E4 — Validation:** `version` missing or not an integer ≥ 0 → `422 VALIDATION_FAILED` (`400 MALFORMED_REQUEST` for invalid JSON).
- **E5 — Applicant already linked to a seller** (defence in depth; `ux_seller_keycloak_user` violated) → `409 ALREADY_A_SELLER`; transaction rolled back.
- **E6 — Idempotency:** different body with the same key → `422 IDEMPOTENCY_KEY_REUSED`; key in progress → `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
- **E7 — Not Admin:** → `403 ACCESS_DENIED`; no token → `401`.

## Business rules

- **BR-1:** Only `PENDING` applications can be approved. `APPROVED` and `REJECTED` are terminal.
- **BR-2:** The application decision, the Seller, the sync job, the domain event and the audit event are committed together or not at all (ADR-0017 B2b "record first").
- **BR-3:** The Seller's profile is copied from the application; `sellerId` is a new UUIDv7 and becomes the `seller_id` Keycloak attribute and the `seller_id` in every other service.
- **BR-4:** One seller per Keycloak user and one seller per application.
- **BR-5:** The approval does **not** call Keycloak synchronously; the response returns while `provisioningStatus = PENDING`.
- **BR-6:** Company name and tax number are not checked for uniqueness; the Admin may search existing sellers before approving (UC-SELLER-007).
- **BR-7:** Sellers have no lifecycle status in v1 (no suspension).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `version` | Required integer ≥ 0 | `422 VALIDATION_FAILED` |
| `applicationId` | UUID | `400 VALIDATION_FAILED` |

## Data created or changed

- `seller_application`: status, decision columns, `version`.
- `seller`: new row (`provisioning_status = PENDING`).
- `keycloak_sync_job`: new `PENDING` row (`APPROVAL`).
- `outbox_event`: domain + audit event.
- `idempotency_record` if a key was sent.

## Events published / consumed

- Published: `seller.SellerApplicationApproved.v1` (topic `seller.seller-application.events`, key `applicationId`, `sellerid` extension set) — payload `applicationId`, `applicantUserId`, `sellerId`, `companyName`, `approvedByUserId`, `approvedAt`. Consumer: activity-service (notifies the applicant).
- Consumed: none.

## Authorization

- `ADMIN` only; all other roles `403`.

## Audit and traceability

- Audit `SELLER_APPLICATION_APPROVED`: `actorId` = Admin `sub`, `actorRoles` = `["ADMIN"]`, `sellerId` = new seller ID, `resourceType` = `SELLER_APPLICATION`, `resourceId` = `applicationId`, `details` = `sellerId`, `companyName`. Not seller-visible.

## Open decisions

- None.

## Acceptance criteria

- [ ] Approving a `PENDING` application with the correct `version` returns `200` with `status = APPROVED`, a `sellerId` and `provisioningStatus = PENDING`.
- [ ] After the call there is exactly one `seller` row (profile equal to the application) and exactly one `PENDING` `keycloak_sync_job` with `trigger = APPROVAL`.
- [ ] `SellerApplicationApproved` (with `sellerid` extension) and audit `SELLER_APPLICATION_APPROVED` are written in the same transaction.
- [ ] No Keycloak call is made inside the request.
- [ ] Approving an `APPROVED` or `REJECTED` application returns `409 APPLICATION_NOT_PENDING`.
- [ ] A stale `version` returns `409 CONCURRENT_MODIFICATION`; two concurrent approvals produce one seller.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
