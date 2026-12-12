# View and update own seller profile

## Use case info

| Field | Value |
|---|---|
| Use case code | `UC-SELLER-008` |
| Service(s) | `seller-service`, `frontend` |
| Actors | Seller |
| Goal | The seller sees their company profile and keeps contact data, phone, address and tax number up to date. |

## Preconditions

- Caller has role `SELLER` and a `seller_id` claim (provisioning succeeded, UC-SELLER-006).

## Trigger

The seller opens "Company profile" (`GET /api/v1/sellers/me`) and saves changes (`PUT /api/v1/sellers/me`).

## Main flow

1. `GET /api/v1/sellers/me`: seller-service loads `seller` with `id` = token `seller_id` and returns `id`, `companyName`, `contactName`, `phone`, `address`, `taxNumber`, `createdAt`, `updatedAt`, `version`.
2. The seller edits the form and the SPA sends `PUT /api/v1/sellers/me` with `contactName`, `phone`, `address` (all sub-fields), `taxNumber` (optional) and `version`.
3. seller-service validates the body.
4. In one transaction: load the seller, compare `version` (else E2), replace the editable fields, set `updated_by = sub`, `updated_at`, `version + 1`, and write audit `SELLER_PROFILE_UPDATED` to the outbox.
5. Return `200` with the updated profile.

```mermaid
sequenceDiagram
    actor S as Seller
    participant G as Gateway
    participant SS as seller-service
    S->>G: GET /api/v1/sellers/me
    G->>SS: forward
    SS-->>S: 200 profile (version)
    S->>G: PUT /api/v1/sellers/me {contactName, phone, address, taxNumber, version}
    G->>SS: forward
    SS->>SS: check version, update, outbox audit
    SS-->>S: 200 updated profile
```

## Alternative flows

- **A1 — Optional field omitted:** `PUT` replaces the editable fields; omitting `taxNumber`, `address.line2`, `address.postalCode` or `address.region` clears it.
- **A2 — No-change `PUT`:** all editable fields equal the stored values → no write, no audit, `version` unchanged; `200` with the current profile (TL-7).
- **A3 — Profile used as return address prefill:** the SPA reads `/sellers/me` to prefill the return-to-seller address of a quarantine decision (inventory module); no extra API.

## Error flows

- **E1 — Seller row missing** for the token's `seller_id` → `404 RESOURCE_NOT_FOUND`.
- **E2 — Version mismatch** (e.g. the provisioning worker bumped the version) → `409 CONCURRENT_MODIFICATION`; the SPA reloads.
- **E3 — Validation** → `422 VALIDATION_FAILED`; invalid JSON → `400 MALFORMED_REQUEST`.
- **E4 — Not a seller:** Admin/staff/role-less → `403 ACCESS_DENIED` (Admins use UC-SELLER-009). No token → `401`.

## Business rules

- **BR-1:** The seller is identified only by the token's `seller_id`; there is no path or body seller ID.
- **BR-2:** The seller can change `contactName`, `phone`, `address`, `taxNumber`. **Company name changes are Admin-only** (UC-SELLER-009).
- **BR-3:** Country = address country (one value).
- **BR-4:** The profile contains no warehouse data.

## Validations

| Field / operation | Rule | Error result |
|---|---|---|
| `contactName` | Required, not blank, max 200 | `422 VALIDATION_FAILED` |
| `phone` | Required, E.164 (`^\+[1-9][0-9]{1,14}$`) | `422 VALIDATION_FAILED` |
| `address.line1` / `city` | Required, not blank, max 200 / 100 | `422 VALIDATION_FAILED` |
| `address.line2` / `postalCode` / `region` | Optional, max 200 / 20 / 100 | `422 VALIDATION_FAILED` |
| `address.country` | Required, valid ISO 3166-1 alpha-2, upper case | `422 VALIDATION_FAILED` |
| `taxNumber` | Optional, max 50 | `422 VALIDATION_FAILED` |
| `version` | Required integer | `422 VALIDATION_FAILED` |
| `companyName` in the body | Not allowed for the seller (Admin only) | `422 VALIDATION_FAILED` |

## Data created or changed

- `seller`: editable fields, `updated_at`, `updated_by`, `version`.
- `outbox_event`: audit event.

## Events published / consumed

- No domain event (seller-service publishes only application events). Audit only.

## Authorization

- `SELLER` only, own profile only.

## Audit and traceability

- `SELLER_PROFILE_UPDATED`: actor = seller `sub`, `actorRoles = ["SELLER"]`, `sellerId` set, `resourceType = SELLER`, `resourceId = sellerId`, `details` = names of changed fields only, never old/new values (TL-19). This action is **seller-visible** in activity-service, so `details` must contain no warehouse data.

## Open decisions

- Resolved: see phase-4-decisions.md TL-27 (`companyName` sent by a seller → `422 VALIDATION_FAILED`).
- Resolved: see phase-4-decisions.md TL-7 (no-change `PUT`: no write, no audit, `version` unchanged).
- Resolved: see phase-4-decisions.md TL-19 (audit `details` records changed field names only).

## Acceptance criteria

- [ ] `GET /sellers/me` returns the profile of the token's `seller_id` only.
- [ ] A valid `PUT` with the current `version` returns `200`, persists the changes, increments `version` and writes audit `SELLER_PROFILE_UPDATED` atomically.
- [ ] The seller cannot change `companyName` through `/sellers/me`.
- [ ] A stale `version` returns `409 CONCURRENT_MODIFICATION`.
- [ ] A `PUT` that changes nothing returns `200`, leaves `version` unchanged and writes no audit event.
- [ ] Each validation rule returns `422 VALIDATION_FAILED` with the field path.
- [ ] Error flows return the specified HTTP status and error code.
- [ ] Unauthorized roles get 403; missing/invalid credentials get 401.
