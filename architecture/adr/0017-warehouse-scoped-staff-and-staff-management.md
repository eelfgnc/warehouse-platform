# ADR 0017: Warehouse-scoped staff, staff account management in the application, warehouses invisible to sellers

- **Status:** Accepted
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)
- **Partially supersedes:** ADR-0008 (only the "Warehouse scope" rule and the assumption that staff accounts are maintained in the Keycloak console). Everything else in ADR-0008 stays in force.

## Context

ADR-0008 decided that staff roles (`WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`) may access **all** warehouses in v1 and that a `warehouse_ids` restriction would come later through a new ADR. In phase 2 the product owner decided:

1. **Staff belong to warehouses.** Workers and managers are members of one or more specific warehouses. Tasks are assigned automatically to a worker of the warehouse where the goods are; a worker sees only the tasks assigned to them; a manager manages their own warehouse(s). `ADMIN` still sees everything.
2. **Staff accounts are managed in our application.** An Admin creates and deactivates worker and manager accounts and assigns them to warehouses on a screen in our UI. A backend service (owner fixed in the service design; currently proposed: warehouse-service, which owns warehouses and staff membership) provisions the users in Keycloak through the Admin API, the same mechanism ADR-0008 uses for approved sellers.
3. **Warehouses are invisible to sellers.** The system decides which warehouse receives an inbound shipment (v1: a default warehouse; the seller is shown its shipping address) and which warehouse fulfills an order (one with enough stock). Sellers see stock as totals per product, never per warehouse or location.

Constraints carried over from ADR-0008 and ADR-0004: tokens are verifiable without calling a central service; every service enforces authorization itself from the validated JWT; out-of-scope data returns `404`; a user request makes at most one synchronous call to another service; access tokens live 5 minutes; Keycloak 26.x is the identity provider. The system must stay small enough for one laptop (ADR-0014).

This ADR makes three decisions: **(A)** how warehouse membership reaches services and is enforced, **(B)** how staff accounts are provisioned in Keycloak, **(C)** how "warehouses invisible to sellers" is enforced at API level.

---

## Decision A: How warehouse membership reaches services

### Option A1: `warehouse_ids` claim in the access token (Keycloak user attribute + protocol mapper)
- **How:** The owning service stores membership and mirrors it to a multi-valued Keycloak user attribute `warehouse_ids`; a protocol mapper puts it into the access token as a JSON array of warehouse IDs. Services read it from the validated JWT, exactly like `seller_id`.
- **Pros:** Same pattern as seller tenancy (one mental model, one shared security setup per service); no runtime dependency on another service; no extra calls or read models; works in every service immediately.
- **Cons:** **Staleness:** a membership change becomes visible only when the user's access token is refreshed (at most 5 minutes, the access token lifetime). Token size grows with the number of warehouses (irrelevant at our scale). Ties membership enforcement to Keycloak claim mapping.

### Option A2: Services look up membership synchronously from the owning service on each request
- **Pros:** Always current.
- **Cons:** Every staff request in inbound, inventory and fulfillment needs an extra synchronous call; uses up the "one synchronous call per request" budget (ADR-0004 rule 4); couples availability of all services to the owner; contradicts ADR-0008's goal of authorization without a central call per request.

### Option A3: Membership read model in every service, fed by events
- **Pros:** Current within about a second; no token coupling; no runtime call.
- **Cons:** A consumer, a table and a backfill path in every scoped service (Kafka keeps events only 7 days, ADR-0005); more code in every service for little gain at our scale; two different tenancy mechanisms (claim for sellers, read model for staff).

### Decision A

**Option A1: a `warehouse_ids` claim**, with these rules:

1. **Source of truth.** The service that owns staff membership (phase 2; proposed warehouse-service) stores membership in its own database. Keycloak holds only a **mirror** in the user attribute `warehouse_ids`, written exclusively by that service via the Admin API (Decision B).
2. **Claim.** A protocol mapper exposes the attribute as the claim `warehouse_ids` (JSON array of warehouse ID strings) in the access token, for staff users only. The attribute is declared in the realm's **user profile** with view/edit permission for admins only, so a user can never change it through the Keycloak account console. Same requirement applies to `seller_id` (ADR-0008).
3. **Staff identity.** One Keycloak user is one staff member, so staff are identified by the token's `sub`. No separate `staff_id` claim is introduced (unlike `seller_id`, there is no "several users per staff member" case).
4. **Enforcement in every service that holds warehouse-related data** (data that has a warehouse dimension: inbound shipments, stock and units, reservations, fulfillment orders, tasks, locations, and audit entries / attachments where they carry a warehouse; the concrete list is fixed per service in phase 2):
   - Caller has `ADMIN`: unrestricted (no `warehouse_ids` needed). `ADMIN` wins if a user holds several roles.
   - Caller has `WAREHOUSE_WORKER` or `WAREHOUSE_MANAGER`: every read and write is filtered by `warehouse_ids` taken **only from the token**, never from path, query or body. A missing or empty claim means **no warehouse access** (deny by default).
   - A single resource in a warehouse outside the caller's scope returns **`404`**, consistent with ADR-0008's tenancy rule; commands on such a resource also return `404`.
   - List endpoints always intersect with the caller's scope. A `warehouseId` filter outside the scope yields an empty page (no error, nothing revealed).
   - Data without a warehouse dimension (products, seller profiles) remains visible to staff as in ADR-0008.
5. **Owner uses its own data.** The membership owner (proposed warehouse-service) authorizes and auto-assigns tasks from **its own database**, which is always current. Only other services rely on the claim.
6. **Bounded staleness, accepted.** Keycloak re-evaluates mappers on every token refresh, so a membership change reaches all services within **at most 5 minutes** (access token lifetime). No forced logout is needed for membership changes. Deactivation is handled more strictly in Decision B (account disabled and sessions revoked, so refresh fails immediately; an already issued access token still works for at most 5 minutes).
7. **Task visibility.** "A worker sees only tasks assigned to them" and "a manager manages tasks of their own warehouses" are rules of the task-owning service on top of the warehouse scope; they are designed in phase 2 and need no extra claim.

---

## Decision B: How staff accounts are provisioned in Keycloak

### B.1 Which Keycloak client performs provisioning

#### Option B1a: One shared admin client (or the Keycloak `admin` user) for all services
- **Pros:** Simplest configuration.
- **Cons:** Every service could do everything in the realm, including creating `ADMIN` users; a bug or leaked secret in any service compromises the whole realm.

#### Option B1b: A dedicated client-credentials client per provisioning service, with least privilege
- **Pros:** Blast radius limited to the service's own job; clear audit trail in Keycloak per client; matches ADR-0008 ("its client-credentials client").
- **Cons:** More realm configuration; Keycloak's admin permission model is coarse at user level, so least privilege must be configured and tested carefully.

#### Option B1c: A separate identity/user-provisioning service in front of Keycloak
- **Pros:** Only one component holds Keycloak admin rights.
- **Cons:** A ninth backend service, over the ADR-0004/0014 budget; one more synchronous hop.

**Decision B1: Option B1b.** Each service that provisions users (seller-service for sellers per ADR-0008, the staff-owning service for staff) has **its own confidential client with a service account**. Requirements, verified by an integration test against the realm export:
- The staff-provisioning client can create, update, enable/disable users and log out their sessions, set the `warehouse_ids` attribute, and map **only** the realm roles `WAREHOUSE_WORKER` and `WAREHOUSE_MANAGER`. It **must not** be able to grant `ADMIN` or `SELLER`, nor change realm, client or role configuration.
- The seller-provisioning client may map only `SELLER` and set only `seller_id` (tightening of ADR-0008, same principle).
- The exact Keycloak permission set (`realm-management` client roles and, on Keycloak 26.2+, Fine-Grained Admin Permissions v2 with `map-role` permissions on specific roles) is chosen during implementation and committed in the realm export under `infra/`. Because Keycloak cannot fully confine user-level `manage` rights to a subset of users, the service additionally **only modifies Keycloak users it has linked in its own records** (by stored Keycloak user ID) and never touches others.
- Client secrets come from environment variables (`.env.example` holds placeholders only).
- `ADMIN` accounts are **not** managed in our UI; they are created through the realm import locally (bootstrap) or the Keycloak console.

**Protected accounts (added 2026-12-25, #229, decided by the product owner).** "Only modifies linked users" is enforced by our code and does not help against a stolen client secret. The realm therefore has a group `protected-accounts` that carries **no role** and only marks accounts, and a Fine-Grained Admin Permission that denies both provisioning clients `manage-members` on it. Members are all `ADMIN` accounts and all service-account users of the realm.
- **Covered:** neither provisioning client can read a member by ID, reset its password, change it (credentials, e-mail address, enabled flag), log it out, delete it or take it out of the group. User lists still show members.
- **Not covered:** seller and staff accounts, and any `ADMIN` that is not in the group. **Every new Admin must be added to it** (`infra/README.md`). With a stolen secret, new `SELLER` and staff accounts can still be created; a new account can also be created inside the protected group, where it gets no role.
- No group of the realm may carry a role: Keycloak does not check the groups of a user that such a client creates.

### B.2 How provisioning stays consistent with the service's database

#### Option B2a: Synchronous Admin API calls inside each request, no local state of the sync
- **Pros:** Simple; the Admin sees success or failure immediately.
- **Cons:** Dual write: if the database commit and the Keycloak call diverge (crash, timeout), membership in our database and in the token differ with nothing to repair it.

#### Option B2b: Local record first, then desired-state synchronization to Keycloak with retry
- **Pros:** Our database is authoritative; failures are retried automatically; each sync writes the **complete desired state** (enabled flag, role set, full `warehouse_ids` list), so it is idempotent and repeated or out-of-order attempts converge.
- **Cons:** Keycloak may lag our database for seconds (or longer while Keycloak is down); a sync status per staff member must be shown and handled.

#### Option B2c: Keycloak as the only store of staff (no local staff record)
- **Pros:** No synchronization at all.
- **Cons:** Querying "workers of warehouse X" for task assignment means querying Keycloak by attribute; no events or audit from our domain; business data in the identity store (rejected for sellers in the service design for the same reason).

**Decision B2: Option B2b**, with one synchronous exception for account creation:
- **Create staff account:** the Admin is waiting for the result (and for the initial password, see B.3), so creation calls Keycloak **synchronously** within the request: (1) commit the staff record with status `PROVISIONING`, (2) create the Keycloak user, set attributes, roles and initial credential, (3) store the Keycloak user ID and set status `ACTIVE`. If Keycloak fails, the record stays `PROVISIONING`, the Admin gets a problem response (`503`, ADR-conformant format) and can retry; the retry is idempotent: it first looks the user up by username and **links it only if it carries this service's marker** (the staff record ID stored as an admin-only attribute); a username already used by any other account (for example a seller) returns `409`.
- **All later changes** (warehouse membership, role change, deactivation, reactivation): the change and a sync job are committed in the **same local transaction** (outbox-style, ADR-0006 principle); a background worker pushes the desired state to Keycloak with retries and backoff. The membership owner's own rules (task assignment) apply immediately from its database.
- **Deactivation:** the sync disables the Keycloak user and revokes its sessions (Admin API logout), so token refresh fails at once; already issued access tokens expire within 5 minutes. Accounts are deactivated, never deleted, so audit entries keep resolving (ADR-0015).
- Every staff create, deactivate, reactivate, role change and membership change is a critical action and is written to the audit log (ADR-0015). Repeated sync failures are logged and visible to the Admin as a sync status.
- The same pattern is recommended for seller provisioning (ADR-0008 left the details to phase 2).

### B.3 How a new staff member gets a first password

There is no mail server decision yet, so Keycloak's "execute actions" e-mail cannot be used.

#### Option B3a: The service generates a one-time temporary password, shown once to the Admin
- **How:** Strong random password set via the Admin API with `temporary=true`; Keycloak forces a password change at first login. Returned once in the create (or "reset password") response, never stored, never logged.
- **Pros:** Works fully inside our UI; no mail server; the staff member chooses their own password at first login.
- **Cons:** A credential passes through our service and the Admin's screen once (a narrow exception to ADR-0008's "no password handling in our code"); the Admin must hand it over securely.

#### Option B3b: Our service creates the user without a credential; the Admin sets the first password in the Keycloak console
- **Pros:** Our code never touches a password.
- **Cons:** Breaks the product owner's goal of managing staff in our application; two tools for one task.

#### Option B3c: Keycloak e-mail with a "set your password" link
- **Pros:** Best practice; no password ever seen by anyone else.
- **Cons:** Needs a mail server and an ADR for it (none exists).

**Decision B3: Option B3a** in v1, subject to product owner confirmation (see Open questions). Revisit with B3c as soon as a mail ADR exists.

---

## Decision C: Warehouses are invisible to sellers (API and data-exposure principle)

### Option C1: Shared resources and schemas; warehouse fields omitted at runtime for `SELLER` callers
- **Pros:** Fewer endpoints and schemas.
- **Cons:** The OpenAPI schema (and the generated frontend client, ADR-0010) still advertises warehouse fields to the seller UI; easy to leak a field by forgetting a check; aggregated shapes (stock totals per product) cannot be produced by hiding fields anyway.

### Option C2: Seller-facing representations that structurally contain no warehouse data
- **Pros:** Leaks are impossible by construction and visible in API review; the generated client for the seller area has no warehouse types; aggregation is explicit.
- **Cons:** Some resources need a second schema (and sometimes a second endpoint) for sellers.

### Option C3: Gateway strips warehouse fields from responses
- **Pros:** Central.
- **Cons:** The gateway has no business logic (ADR-0009); fragile string-level filtering; does not solve aggregation.

### Decision C

**Option C2.** Binding rules for all services:
1. **No warehouse data in any response to a `SELLER` caller:** no warehouse ID, code or name, no location, zone or bin, no per-warehouse breakdown. This includes error details, notifications and audit entries shown to sellers (the service that shows audit entries and notifications to sellers presents them without warehouse or location data).
2. **No warehouse input from sellers:** seller-facing request schemas have no warehouse field. The system chooses the warehouse (inbound: v1 default warehouse; fulfillment: a warehouse with enough stock); which service decides is fixed in the service design.
3. **The single permitted exposure** is the **shipping address** of the receiving warehouse on an inbound shipment, returned as a plain address value (no warehouse identifier), because the seller must know where to send goods.
4. **Stock for sellers is aggregated per product** (totals of on-hand, available, reserved and, if quarantined stock is shown, quarantined) across all warehouses. Serialized units may be shown to their seller with status but without location or warehouse. Seller-facing rules that were per warehouse (for example low-stock thresholds) become per product.
5. A shared URL for sellers and staff (api-conventions section 10) remains allowed **only** if its schema has no warehouse data; otherwise the service offers a separate seller-facing schema or endpoint. The concrete shape is decided per service in phase 2.
6. Internal events and `/internal/v1/...` APIs may carry warehouse IDs; the rule applies to what sellers can see, not to service-to-service data.

---

## Consequences

- **Positive:**
  - One consistent, token-based authorization model: `seller_id` for sellers, `warehouse_ids` for staff, `ADMIN` unrestricted; no extra runtime dependencies.
  - Staff lifecycle and membership are business data in our domain, with events, audit and a UI, while Keycloak keeps credentials and login.
  - Provisioning clients follow least privilege; no service can create an Admin.
  - The seller API cannot leak warehouse internals by construction, and warehouses can be added, split or relocated later without changing the seller experience.
- **Negative / accepted risks:**
  - Membership changes take up to 5 minutes to reach other services; an already issued access token of a deactivated user stays valid for up to 5 minutes.
  - Keycloak can lag our database while it is unavailable; a sync status and retries must be built.
  - One-time temporary passwords pass through our service and the Admin's screen (if B3a is confirmed).
  - Each scoped service carries warehouse filtering in every query (same discipline as seller tenancy; covered by tests per ADR-0013).
  - Some seller-facing endpoints need their own schemas.
  - Keycloak's admin permission model cannot fully restrict a client to a subset of users; mitigated by the "only touch linked users" rule and an integration test.
- **Revisit when:**
  - Membership changes must take effect within seconds, or staff are members of so many warehouses that the token grows noticeably: move to read models (Option A3).
  - A mail server ADR exists: switch initial passwords to Keycloak e-mail actions (Option B3c).
  - Sellers are allowed to choose warehouses (for example, regional inventory placement as a paid option): Decision C needs a new ADR.
  - More services need to provision users or Keycloak admin rights become hard to confine: consider a dedicated provisioning component (Option B1c), within the service budget.

## Open questions

1. **First password for new staff (B3).** Is it acceptable that, when an Admin creates a worker or manager account, the application shows a one-time password once, which the Admin passes to the person, who must change it at first login?
   *Recommendation:* yes for v1; switch to an e-mail invitation link once e-mail is introduced.
2. **Who changes warehouse membership.** Only the Admin, or may a manager also add or remove workers for their own warehouse(s)?
   *Recommendation:* Admin only in v1 (as decided for account creation); managers manage the tasks and locations of their warehouses.
3. **Is task assignment a lock?** A worker sees only their own tasks. May a worker also perform work (for example receive a shipment) in their warehouse that is not assigned to them, or must the system block it?
   *Recommendation:* the warehouse boundary is enforced strictly everywhere; within the warehouse, assignment controls what the worker sees but does not block the work screens in inbound and fulfillment, and the audit log records who did it. Blocking would require every executing service to keep a copy of task assignments.
