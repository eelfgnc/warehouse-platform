# View own application status

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-002` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Applicant (authenticated user with no role), Seller (approved applicant) |
| Goal | The applicant sees the status of their latest application (pending, rejected with reason, approved) so the SPA can show the right page. |

## Preconditions

- The user is logged in with a valid token (no role required).

## Trigger

The SPA loads for a user without a role (after login or token refresh) and calls `GET /api/v1/seller-applications/me`.

## Main flow

1. The SPA sends `GET /api/v1/seller-applications/me`.
2. seller-service validates the token and reads the caller's **latest** application (`applicant_user_id = sub`, highest `submitted_at`).
3. seller-service returns `200` with: `id`, `status`, submitted data (`companyName`, `contactName`, `phone`, `address`, `taxNumber`), `applicantEmail`, `submittedAt`, `decidedAt` (if decided), `rejectionReason` (only if `REJECTED`), `sellerId` (only if `APPROVED`), `version`.
4. The SPA decides the page:
   - `PENDING`: "Your application is being reviewed";
   - `REJECTED`: show the reason and a "Apply again" button (UC-SELLER-001);
   - `APPROVED`: "Approved; your access is being set up" with a hint to log in again / refresh (the `SELLER` role arrives with the next token after the Keycloak sync, UC-SELLER-006).

```mermaid
sequenceDiagram
    actor U as Applicant
    participant G as Gateway
    participant S as seller-service
    U->>G: GET /api/v1/seller-applications/me
    G->>S: forward (token)
    S->>S: latest seller_application WHERE applicant_user_id = sub
    alt found
        S-->>U: 200 application (status, reason if rejected)
    else none
        S-->>U: 404 RESOURCE_NOT_FOUND
    end
```

## Alternative flows

- **A1 — No application yet:** the caller never applied → `404 RESOURCE_NOT_FOUND`; the SPA shows the application form.
- **A2 — Several applications:** only the latest one is returned; earlier (rejected) applications are not listed to the applicant.
- **A3 — Caller already holds `SELLER`:** an approved seller may still read their (approved) application; same response.

## Error flows

- **E1 — Not authenticated:** → `401 UNAUTHENTICATED`.
- **E2 — Caller holds a staff or admin role:** `ADMIN`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` → `403 ACCESS_DENIED`.

## Business rules

- **BR-1:** The application is looked up only by the token's `sub`; there is no way to read another user's application through this endpoint.
- **BR-2:** `rejectionReason` is visible to the applicant.
- **BR-3:** The response contains no warehouse data and no data of other users (e.g. not the deciding Admin's ID).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| — | No input besides the token | — |

## Data created or changed

- None (read only).

## Events published / consumed

- None.

## Authorization

- Authenticated user with no role, or with `SELLER` (read-only, own data; TL-18).
- `ADMIN`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` → `403`.

## Audit and traceability

- Not audited (read). Correlation ID on the response.

## Open decisions

- Resolved: see phase-4-decisions.md TL-18 (no application → `404`; an approved `SELLER` may read `/seller-applications/me`).
- **Decider ID visibility:** the response omits the deciding Admin's ID; confirm.

## Acceptance criteria

- [ ] A user with a `PENDING` application gets `200` with `status = PENDING`.
- [ ] A user whose latest application is `REJECTED` gets `200` with `status = REJECTED` and the `rejectionReason`.
- [ ] A user with an older rejected and a newer pending application gets the pending one.
- [ ] An `APPROVED` application returns `sellerId`.
- [ ] A user without any application gets `404 RESOURCE_NOT_FOUND`.
- [ ] A caller holding `SELLER` gets `200` with their `APPROVED` application.
- [ ] A user never sees another user's application.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
