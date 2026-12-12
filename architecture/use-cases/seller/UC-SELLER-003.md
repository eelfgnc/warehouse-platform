# List and view seller applications

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-003` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Admin |
| Goal | The Admin finds applications (especially the pending queue) and sees all details needed to approve or reject. |

## Preconditions

- The caller is logged in with role `ADMIN`.

## Trigger

The Admin opens the "Seller applications" screen (`GET /api/v1/seller-applications`) or one application (`GET /api/v1/seller-applications/{applicationId}`).

## Main flow

1. The SPA sends `GET /api/v1/seller-applications?status=PENDING&page=0&size=20` (filters optional).
2. seller-service validates the token and the `ADMIN` role.
3. seller-service applies the filters:
   - `status` (repeatable, OR): `PENDING`, `APPROVED`, `REJECTED`;
   - `q`: case-insensitive substring on `companyName`, `contactName`, `applicantEmail`, or exact match on `taxNumber`;
   - `submittedFrom` (inclusive) / `submittedTo` (exclusive), ISO-8601 instants.
4. Results are sorted by `submittedAt,desc` by default (allowed sort fields: `submittedAt`, `companyName`), with `id` as tie-breaker, and returned as a page (`content`, `page`).
5. Each list item contains: `id`, `companyName`, `contactName`, `country`, `applicantEmail`, `status`, `submittedAt`, `decidedAt`.
6. The Admin opens one item: `GET /api/v1/seller-applications/{applicationId}` returns all submitted data, `applicantUserId`, `applicantEmail`, `status`, `rejectionReason`, `decidedByUserId`, `decidedAt`, `sellerId` (if approved), `version`.

```mermaid
sequenceDiagram
    actor A as Admin
    participant G as Gateway
    participant S as seller-service
    A->>G: GET /api/v1/seller-applications?status=PENDING
    G->>S: forward
    S-->>A: 200 page of applications
    A->>G: GET /api/v1/seller-applications/{id}
    G->>S: forward
    S-->>A: 200 application details (incl. applicantEmail, version)
```

## Alternative flows

- **A1 — No filter:** all applications, newest first.
- **A2 — Empty result:** `200` with `content: []`.

## Error flows

- **E1 — Unknown application ID:** → `404 RESOURCE_NOT_FOUND`.
- **E2 — Invalid query parameter** (unknown `status` value, bad date, `size` > 100, unknown sort field) → `400 VALIDATION_FAILED`.
- **E3 — Not an Admin:** → `403 ACCESS_DENIED`. No token → `401 UNAUTHENTICATED`.

## Business rules

- **BR-1:** Only Admins may list or read applications other than their own.
- **BR-2:** Pagination per api-conventions: `page` default 0, `size` default 20, max 100.
- **BR-3:** The `version` in the detail response is the value the Admin sends with approve/reject (UC-SELLER-004, UC-SELLER-005).

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `status` | One of `PENDING`, `APPROVED`, `REJECTED` | `400 VALIDATION_FAILED` |
| `submittedFrom`, `submittedTo` | ISO-8601 instants | `400 VALIDATION_FAILED` |
| `page`, `size` | `page` ≥ 0; 1 ≤ `size` ≤ 100 | `400 VALIDATION_FAILED` |
| `sort` | `submittedAt` or `companyName`, `asc`/`desc` | `400 VALIDATION_FAILED` |
| `applicationId` | UUID | `400 VALIDATION_FAILED` |

## Data created or changed

- None (read only).

## Events published / consumed

- None.

## Authorization

- `ADMIN` only. `SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER` and role-less users → `403`.

## Audit and traceability

- Not audited. Correlation ID on every response.

## Open decisions

- Resolved: see phase-4-decisions.md TL-13 (allowed sort fields are those listed here: `submittedAt`, `companyName`; `submittedAt` is the application's creation time).
- Resolved: see phase-4-decisions.md TL-1 (invalid query parameters → `400 VALIDATION_FAILED`).

## Acceptance criteria

- [ ] `GET /seller-applications?status=PENDING` returns only pending applications, newest first.
- [ ] `q` matches company name, contact name and applicant e-mail case-insensitively (substring) and tax number exactly.
- [ ] `submittedFrom` is inclusive and `submittedTo` exclusive.
- [ ] The detail response contains `applicantEmail`, `version` and, for an approved application, `sellerId`.
- [ ] Unknown ID returns `404 RESOURCE_NOT_FOUND`; invalid query parameters return `400`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
