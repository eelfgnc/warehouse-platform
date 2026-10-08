# ADR 0008: Authentication and authorization: Keycloak (OIDC/JWT), role-based access, seller tenancy

- **Status:** Accepted (partially superseded by ADR-0017: staff warehouse scope and staff management)
- **Date:** 2026-10-07
- **Decided by:** Product owner (proposed by: `architect`)

## Context

Users: **Seller**, **Warehouse Worker**, **Warehouse Manager**, **Admin**. Buyers and carriers never log in. A seller must only ever see their own products, shipments, inventory and orders (multi-tenancy by seller). Sellers register, must be approved by an Admin, then log in. Every service must enforce authorization independently; tokens must be verifiable without calling a central service on each request. Building secure login, password storage and token issuance by hand is error-prone.

## Options

### Option 1: Keycloak as identity provider (OpenID Connect, JWT access tokens)
- **Pros:** Standard OIDC/OAuth 2.1 flows (Authorization Code + PKCE) out of the box; login pages, password policies, email verification, admin console, user attributes and an Admin REST API; widely used, so the knowledge transfers; realm configuration can be exported to `infra/` and imported on startup. Current release line 26.x.
- **Cons:** Another heavy container (roughly 500–800 MB); onboarding customizations (approval) must be built around it via the Admin API.

### Option 2: Own identity service on Spring Authorization Server (now part of Spring Security 7)
- **Pros:** Same standard protocols; full control; same Java/Spring stack; lighter than Keycloak.
- **Cons:** Login UI, user store, password reset, registration and key rotation must be built and secured by us; more code and more risk.

### Option 3: Own service issuing JWTs from a custom login endpoint
- **Pros:** Simplest to understand.
- **Cons:** Non-standard; easy to get wrong (token lifetime, refresh, revocation); teaches anti-patterns.

### Option 4: Hosted provider (Auth0, Cognito, ...)
- **Pros:** No local container.
- **Cons:** External account and network dependency; does not run fully locally.

## Decision

**Option 1 (Keycloak 26.x)** for authentication; **authorization is enforced in every service**.
- One realm for the platform. The SPA is a **public OIDC client** using Authorization Code + PKCE. Access tokens are short-lived JWTs (5 min) with refresh tokens.
- **Roles** (realm roles, exposed in a flat `roles` claim): `SELLER`, `WAREHOUSE_WORKER`, `WAREHOUSE_MANAGER`, `ADMIN`. Fine-grained permissions are checked in code (`@PreAuthorize`) per endpoint as specified in phase 2.
- **Tenancy:** seller users carry a `seller_id` claim (Keycloak user attribute + protocol mapper). For callers with role `SELLER`, services take the seller ID **only from the token**, never from path, query or body, and filter every read and write by it. Access to another seller's resource returns `404` (do not reveal existence). Staff roles may access all sellers and may filter by `sellerId`.
- **One login per seller** in v1: exactly one Keycloak user per seller. The separate `seller_id` claim (instead of reusing `sub`) keeps several users per seller company possible later without changing services.
- **Warehouse scope:** staff roles can access **all warehouses** in v1. When more than one warehouse is operated, a `warehouse_ids` claim restricts staff, introduced by a new ADR.
- **Seller approval:** every seller registration requires **Admin approval** (approve/reject). At the identity level this means: a registering seller gets a Keycloak user that **cannot obtain a usable seller token until approved** — the account has no `SELLER` role and no `seller_id` (and may be disabled in Keycloak) while pending. On approval, the owning domain service creates the seller record, sets the `seller_id` attribute and grants the `SELLER` role (and enables the account) via the Keycloak Admin API using its client-credentials client. On rejection the account stays without access (disabled or deleted). Services therefore never see a token of an unapproved seller. The detailed flow (registration UI, pending state, notifications) is designed in phase 2.
- **Validation:** the gateway validates every token (signature via the realm's JWKS, issuer, expiry) and rejects invalid ones early; **each service is also an OAuth2 resource server** and validates the token again (defense in depth; services never trust identity headers set by the gateway).
- **Service-to-service:** user-initiated synchronous calls forward the caller's token; background/event-driven calls use the OAuth2 client-credentials grant with a per-service client and a technical role.
- Locally Keycloak stores its data in its own database on the shared PostgreSQL instance (ADR-0007).

## Consequences

- **Positive:** Proven, standard security; no password handling in our code; every service enforces tenancy itself.
- **Negative / accepted risks:** Keycloak memory; a dependency on Keycloak-specific claim mapping and Admin API for onboarding; tokens live in the browser (see ADR-0010).
- **Revisit when:** Keycloak's footprint is a problem (Option 2), or requirements demand a backend-for-frontend so tokens never reach the browser.

## Open questions

- None at architecture level. (Product owner decided: Keycloak; Admin approval required; one login per seller; staff access all warehouses in v1.)
- Phase 2: whether registration uses Keycloak self-registration or a registration API that creates the Keycloak user, and whether pending accounts are disabled or merely role-less.
