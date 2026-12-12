# Admin updates a seller profile

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-009` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Admin |
| Goal | An Admin corrects any seller profile field, including the company name. |

## Preconditions

- Caller has role `ADMIN`; the seller exists; the Admin loaded it (UC-SELLER-007) and knows `version`.

## Trigger

The Admin edits a seller and saves → `PUT /api/v1/sellers/{sellerId}`.

## Main flow

1. The SPA sends `companyName`, `contactName`, `phone`, `address`, `taxNumber` (optional), `version`.
2. seller-service validates token, role and body.
3. In one transaction: load the seller (else `404`), check `version`, replace the editable fields, set `updated_by = sub`, `version + 1`, write audit `SELLER_PROFILE_UPDATED`.
4. Return `200` with the updated seller.

```mermaid
sequenceDiagram
    actor A as Admin
    participant S as seller-service
    A->>S: PUT /api/v1/sellers/{sellerId} {companyName, ..., version}
    S->>S: check version, update, outbox audit
    S-->>A: 200 updated seller
```

## Alternative flows

- **A1 — Optional fields omitted:** cleared (PUT replaces the editable fields).
- **A2 — No-change `PUT`:** no write, no audit, `version` unchanged; `200` with the current seller (TL-7).

## Error flows

- **E1 — Unknown seller:** `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch:** `409 CONCURRENT_MODIFICATION`.
- **E3 — Validation:** `422 VALIDATION_FAILED`; invalid JSON `400 MALFORMED_REQUEST`.
- **E4 — Not Admin:** `403`; no token `401`.

## Business rules

- **BR-1:** Same field rules as UC-SELLER-008, plus `companyName` (Admin only).
- **BR-2:** Changing the company name does not touch Keycloak and does not change `sellerId`.
- **BR-3:** Company name is not unique.
- **BR-4:** The Keycloak link (`keycloakUserId`), `applicationId` and provisioning fields are not editable.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `companyName` | Required, not blank, max 200 | `422 VALIDATION_FAILED` |
| Other fields | As in UC-SELLER-008 | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |

## Data created or changed

- `seller` (editable fields, `updated_*`, `version`); `outbox_event` (audit).

## Events published / consumed

- None (audit only).

## Authorization

- `ADMIN` only; Managers, Workers, Sellers → `403`.

## Audit and traceability

- `SELLER_PROFILE_UPDATED`: actor = Admin, `actorRoles = ["ADMIN"]`, `sellerId` set, `resourceType = SELLER`, `details` = changed field names only, never values (TL-19). Seller-visible (shown to the seller with role `ADMIN` only, no actor ID).

## Open decisions

- Resolved: see phase-4-decisions.md TL-7 (no-change `PUT`) and TL-19 (audit `details` = changed field names only).

## Acceptance criteria

- [ ] An Admin can change every editable field including `companyName`; `200` and `version + 1`.
- [ ] Audit `SELLER_PROFILE_UPDATED` with `sellerId` is written atomically.
- [ ] Stale `version` returns `409 CONCURRENT_MODIFICATION`; unknown seller `404`.
- [ ] A `PUT` that changes nothing returns `200` with `version` unchanged and no audit event.
- [ ] A Manager or Worker gets `403`.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
