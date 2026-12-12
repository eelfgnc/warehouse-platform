# Reject a seller application

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-005` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Admin |
| Goal | A pending application becomes `REJECTED` with a reason that the applicant can read; the applicant may apply again. |

## Preconditions

- Caller has role `ADMIN`.
- The application exists and is `PENDING`; the Admin knows its `version`.

## Trigger

The Admin clicks "Reject", enters a reason → `POST /api/v1/seller-applications/{applicationId}/reject` with body `{ "reason": "...", "version": <n> }`.

## Main flow

1. seller-service validates token, role and body.
2. In one transaction:
   1. load the application `FOR UPDATE`; check `PENDING` (else E2) and `version` (else E3);
   2. set `status = REJECTED`, `rejection_reason = reason` (trimmed), `decided_by_user_id = sub`, `decided_at = now`, `version + 1`;
   3. write `seller.SellerApplicationRejected.v1` and audit `SELLER_APPLICATION_REJECTED` to the outbox;
   4. complete the idempotency record if a key was sent.
3. Return `200` with the updated application.
4. activity-service notifies the applicant (activity module). The applicant sees the reason via UC-SELLER-002 and may reapply (UC-SELLER-001).

```mermaid
sequenceDiagram
    actor A as Admin
    participant S as seller-service
    participant DB as seller DB
    participant K as Kafka
    A->>S: POST /seller-applications/{id}/reject {reason, version}
    S->>DB: BEGIN; SELECT FOR UPDATE (PENDING, version)
    S->>DB: UPDATE REJECTED, reason, decider
    S->>DB: INSERT outbox (SellerApplicationRejected, audit)
    S->>DB: COMMIT
    S-->>A: 200 REJECTED
    S--)K: relay events
```

## Alternative flows

- **A1 — Idempotent replay:** same key and body → stored `200`, nothing written again.

## Error flows

- **E1 — Unknown application:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Not pending:** `409 APPLICATION_NOT_PENDING`.
- **E3 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E4 — Reason missing or blank:** `422 REJECTION_REASON_REQUIRED`.
- **E5 — Reason longer than 1000 characters, or `version` missing/invalid:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E6 — Idempotency:** `422 IDEMPOTENCY_KEY_REUSED` / `409 IDEMPOTENCY_KEY_IN_PROGRESS` in progress.
- **E7 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** Only `PENDING` applications can be rejected.
- **BR-2:** A non-blank reason is mandatory and is visible to the applicant.
- **BR-3:** The Keycloak account is **not** changed: it stays enabled and role-less, so the applicant can log in and submit a new application.
- **BR-4:** The rejected application is kept unchanged forever (v1); reapplying creates a new application.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `reason` | Required, not blank after trim | `422 REJECTION_REASON_REQUIRED` |
| `reason` | Max 1000 characters | `422 VALIDATION_FAILED` |
| `version` | Required integer ≥ 0 | `422 VALIDATION_FAILED` |

## Data created or changed

- `seller_application`: status, `rejection_reason`, decision columns, `version`.
- `outbox_event`: domain + audit event. `idempotency_record` if a key was sent.

## Events published / consumed

- Published: `seller.SellerApplicationRejected.v1` (key `applicationId`, **no** `sellerid`) — payload `applicationId`, `applicantUserId`, `reason`, `rejectedByUserId`, `rejectedAt`. Consumer: activity-service (notifies the applicant).
- Consumed: none.

## Authorization

- `ADMIN` only.

## Audit and traceability

- Audit `SELLER_APPLICATION_REJECTED`: actor = Admin, `resourceType` = `SELLER_APPLICATION`, `resourceId` = `applicationId`, no `sellerId`, `details` = `reason`. Not seller-visible.

## Open decisions

- None.

## Acceptance criteria

- [ ] Rejecting a `PENDING` application with a reason returns `200`, `status = REJECTED` and the stored reason.
- [ ] A blank or missing reason returns `422 REJECTION_REASON_REQUIRED` and nothing changes.
- [ ] No Keycloak call is made; the applicant can submit a new application afterwards.
- [ ] `SellerApplicationRejected` (no `sellerid`) and audit `SELLER_APPLICATION_REJECTED` are written atomically with the status change.
- [ ] Rejecting a non-pending application returns `409 APPLICATION_NOT_PENDING`; a stale version returns `409 CONCURRENT_MODIFICATION`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
