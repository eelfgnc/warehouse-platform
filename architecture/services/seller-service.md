# seller-service

Onboards sellers (application, admin approval or rejection, reapplication) and keeps the seller's business profile. It provisions approved sellers in Keycloak.

| Item | Value |
|---|---|
| Base package | `com.wfp.seller` |
| Host port (IDE) | 8081 |
| Database / roles | `seller`; roles `seller_owner` (migrations) and `seller_app` (runtime) (ADR-0007, ADR-0018) |
| Keycloak clients | `seller-service` (confidential, client credentials, realm role `SERVICE`) for service-to-service calls; `seller-provisioning` (confidential, client credentials) for Keycloak user provisioning. The provisioning client may only map the realm role `SELLER` and set the attribute `seller_id` (ADR-0017 B1) |
| Public path prefixes | `/api/v1/seller-applications`, `/api/v1/sellers` |

Roles: Seller = `SELLER`, Worker = `WAREHOUSE_WORKER`, Manager = `WAREHOUSE_MANAGER`, Admin = `ADMIN`. "Applicant" = authenticated user with **no role** (self-registered in Keycloak, ADR-0008 / README B4).

## Responsibilities

- Accept seller applications from self-registered, role-less users: company name, contact name, phone, address, optional tax number.
  - "Country" is the address country (a single value).
  - The applicant's e-mail is taken as a snapshot from the token's `email` claim (`applicantEmail`) and shown to the Admin when reviewing.
- Let Admins list, approve and reject applications (rejection with a reason). Rejected applicants may submit a new application.
- On approval: create the **Seller** (new `sellerId`) and provision the Keycloak user. Provisioning sets the `seller_id` attribute and grants `SELLER`, following ADR-0017 B2b: record first, then a desired-state sync job in the same transaction, pushed with retries. Expose the provisioning status.
- Keep the seller profile (contact data, address) and let the seller update it.
- Provide seller names and profiles to staff (frontend resolves seller names from here).

## Not responsible for

- Credentials, login, password reset, tokens (Keycloak).
- Staff accounts (warehouse-service) and Admin accounts (Keycloak console / realm import).
- Anything a seller stores or ships (catalog, inbound, inventory, fulfillment).
- Suspending/closing sellers (not in v1).

## Owned aggregates

| Aggregate | Description |
|---|---|
| Seller application | One application by one Keycloak user (`sub`). Holds the submitted company data, the `applicantEmail` snapshot and status `PENDING`, `APPROVED` or `REJECTED` (with reason, decider, time). A user may have several applications over time; at most one is `PENDING`, and none may be submitted after one was `APPROVED`. |
| Seller | The approved seller company: `sellerId`, profile (company, contact, phone, address incl. country, tax number), linked Keycloak user ID, Keycloak provisioning status (`PENDING`, `SYNCED`, `FAILED` with retry). Sellers have no lifecycle status in v1 (no suspension). |

## REST API

| Method | Path | Description | Roles |
|---|---|---|---|
| POST | `/api/v1/seller-applications` | Submit an application. The applicant ID comes from the token's `sub`. `409` if one is pending or the user is already a seller | Applicant (authenticated, no role) |
| GET | `/api/v1/seller-applications/me` | The caller's latest application and its status (drives the "pending / rejected" page) | Applicant |
| GET | `/api/v1/seller-applications` | List applications, filter `status`, `q`, `submittedFrom/To` | Admin |
| GET | `/api/v1/seller-applications/{applicationId}` | Application details incl. `applicantEmail` | Admin |
| POST | `/api/v1/seller-applications/{applicationId}/approve` | Approve: creates the Seller and queues the Keycloak sync | Admin |
| POST | `/api/v1/seller-applications/{applicationId}/reject` | Reject with a reason; the account stays enabled and role-less | Admin |
| GET | `/api/v1/sellers` | List sellers (name, country, provisioning status), filter `q`, `provisioningStatus` | Admin, Manager, Worker |
| GET | `/api/v1/sellers/{sellerId}` | Seller profile | Admin, Manager, Worker |
| GET | `/api/v1/sellers/me` | Own profile | Seller |
| PUT | `/api/v1/sellers/me` | Update own profile (contact, phone, address, tax number). Company name changes are Admin-only | Seller |
| PUT | `/api/v1/sellers/{sellerId}` | Update a seller profile | Admin |
| POST | `/api/v1/sellers/{sellerId}/retry-provisioning` | Re-run the Keycloak sync immediately. Allowed in any provisioning status; idempotent (pushes the full desired state) | Admin |

The seller schemas contain no warehouse data (ADR-0017 C). The endpoint that accepts role-less tokens (`/seller-applications` POST and `/me`) is the only role-less endpoint in the system. All other endpoints require a role.

Idempotency-Key: accepted on all POSTs, not required.

### Internal API

| Method | Path | Description | Caller |
|---|---|---|---|
| GET | `/internal/v1/sellers` | Paginated list for read-model backfill (no consumer in v1) | — |

## Events

Published (topic `seller.seller-application.events`, details in [`events.md`](events.md)):

| Event | When |
|---|---|
| `SellerApplicationSubmitted` | Application created |
| `SellerApplicationApproved` | Approval committed (includes `sellerId`) |
| `SellerApplicationRejected` | Rejection committed |

Consumed: none.

## Dependencies

| Type | Target | Purpose |
|---|---|---|
| Sync (outgoing) | Keycloak Admin API | Desired-state sync of `seller_id` + `SELLER` role for linked users only |
| Sync (incoming) | — | No service calls seller-service |
| Async | activity-service consumes application events | Notifications to admins and applicants |

Read models: none.

## Critical actions (audit, ADR-0015)

`SELLER_APPLICATION_SUBMITTED`, `SELLER_APPLICATION_APPROVED`, `SELLER_APPLICATION_REJECTED`, `SELLER_PROFILE_UPDATED`, `SELLER_PROVISIONING_RETRIED` (Admin retry-provisioning, phase-4 decision TL-19), `SELLER_PROVISIONING_FAILED` (after retries exhausted).

## Domain error codes

`APPLICATION_ALREADY_PENDING`, `ALREADY_A_SELLER`, `APPLICATION_NOT_PENDING`, `REJECTION_REASON_REQUIRED`.

## Notes

- The approval transaction stores the application decision, the Seller, the sync job, the outbox event and the audit event together. The Keycloak sync writes the complete desired state (attribute + role), so it is idempotent. The seller gets access at the next token refresh after the sync succeeds.
- The `seller_id` attribute must be admin-only in the realm user profile (ADR-0017 A2).
